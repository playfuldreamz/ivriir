// Ivriir engine — Cloudflare Worker (health engine MVP)
// Routes:
//   GET /v1/registry       — providers joined with latest health state
//   GET /v1/spike          — L0 reachability probe of every provider domain
//   GET /v1/deep           — L1/L2 probes for providers with an adapter (+ /v1/deep/:id)
//   GET /v1/status/:id     — last 50 probe rows for a provider
// Cron: every 15 min — L0 probes + deep probes + state recompute.

import registry from './registry.json'
import { ADAPTERS, CANARIES } from './adapters'
import puppeteer from '@cloudflare/puppeteer'

interface Env {
  DB: D1Database
  /** Shared secret for POST /v1/ingest (set with `wrangler secret put INGEST_TOKEN`). */
  INGEST_TOKEN?: string
  /** TMDB API key for catalog rows (set with `wrangler secret put TMDB_API_KEY`). */
  TMDB_API_KEY?: string
  /** GitHub token used to dispatch the probe workflow (set with `wrangler secret put GITHUB_TOKEN`). */
  GITHUB_TOKEN?: string
  /** "1" when the standalone queue worker (`probe.py --queue-loop`) is online: `/v1/request`
   * delegates new rows to `/v1/queue` polling instead of Browser Run + GitHub workflow dispatch. */
  QUEUE_DAEMON?: string
  /** Cloudflare Browser Run binding (headless Chrome for on-demand resolution). */
  BROWSER: Fetcher
}

/**
 * SQLite datetime('now') format in UTC (YYYY-MM-DD HH:MM:SS).
 *
 * Ingest used `new Date().toISOString()` (T/Z format) while cron defaults use datetime('now');
 * mixing them broke lexicographic comparisons against `datetime('now', '-24 hours')` and the
 * `checked_at` index range scans. All checked_at writes must use this format.
 */
function sqliteNow(): string {
  return new Date().toISOString().slice(0, 19).replace('T', ' ')
}

/** Drop probe/backend history older than this. Keeps D1 small and bounds index maintenance. */
const HISTORY_RETENTION_DAYS = 30

async function pruneHistory(env: Env): Promise<void> {
  await env.DB.batch([
    env.DB.prepare("DELETE FROM probe_history WHERE checked_at < datetime('now', ?)").bind(
      `-${HISTORY_RETENTION_DAYS} days`,
    ),
    env.DB.prepare("DELETE FROM backend_history WHERE checked_at < datetime('now', ?)").bind(
      `-${HISTORY_RETENTION_DAYS} days`,
    ),
  ])
}

interface ProviderEntry {
  id: string
  name: string
  kind: string
  tier: string
  domains: string[]
  language: string[]
  nsfw: boolean
  /** Backend this site fronts, if known (e.g. "vidrift"). Most sites share backends. */
  backend?: string | null
}

interface DomainProbe {
  ok: boolean
  status: number | null
  ms: number
  detail: string
}

interface ProbeResult extends DomainProbe {
  provider: string
  domain: string
  level?: string
}

interface StateRow {
  provider_id: string
  state: string
  score: number | null
  last_success_at: string | null
  updated_at: string
}

const BROWSER_UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'

/** L0 probe: is this domain reachable from Workers, and does it serve real HTML (not a bot-wall)? */
async function probeDomain(domain: string): Promise<DomainProbe> {
  const started = Date.now()
  try {
    const res = await fetch(`https://${domain}/`, {
      headers: {
        'User-Agent': BROWSER_UA,
        Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
        'Accept-Language': 'en-US,en;q=0.9',
      },
      redirect: 'follow',
      signal: AbortSignal.timeout(10_000),
    })
    const ms = Date.now() - started
    const body = await res.text()
    const challenge =
      /just a moment|cf-chl|challenge-platform|__cf_chl|attention required|verify you are human/i.test(
        body,
      )
    const html = body.length > 500
    return {
      ok: res.ok && !challenge && html,
      status: res.status,
      ms,
      detail: challenge ? 'challenge/bot-wall' : html ? 'html ok' : `thin body ${body.length}b`,
    }
  } catch (err) {
    return { ok: false, status: null, ms: Date.now() - started, detail: String(err).slice(0, 160) }
  }
}

async function runL0(env: Env): Promise<ProbeResult[]> {
  const providers = registry as unknown as ProviderEntry[]
  const jobs: Array<Promise<ProbeResult>> = []
  for (const p of providers) {
    for (const domain of p.domains) {
      jobs.push(probeDomain(domain).then((r) => ({ provider: p.id, domain, ...r })))
    }
  }
  const results = await Promise.all(jobs)
  await env.DB.batch(
    results.map((r) =>
      env.DB.prepare(
        "INSERT INTO probe_history (provider_id, level, ok, http_status, latency_ms, detail) VALUES (?, 'L0', ?, ?, ?, ?)",
      ).bind(r.provider, r.ok ? 1 : 0, r.status, r.ms, r.detail),
    ),
  )
  return results
}

/**
 * Mirror-aware score = share of probe cycles where at least one domain worked,
 * over the trailing 24h (a provider is available if ANY of its mirrors is up).
 * green >= 0.9, yellow >= 0.5, red below.
 */
async function recomputeStates(env: Env): Promise<void> {
  const { results } = await env.DB.prepare(
    `SELECT provider_id,
            CAST(SUM(ok_cycle) AS REAL) / COUNT(*) AS rate,
            MAX(ok_time) AS last_success
     FROM (
       SELECT provider_id,
              checked_at,
              MAX(ok) AS ok_cycle,
              MAX(CASE WHEN ok = 1 THEN checked_at END) AS ok_time
       FROM probe_history
       WHERE checked_at >= datetime('now', '-24 hours')
       GROUP BY provider_id, checked_at
     )
     GROUP BY provider_id`,
  ).all<{ provider_id: string; rate: number; last_success: string | null }>()
  if (!results.length) return
  await env.DB.batch(
    results.map((row) =>
      env.DB.prepare(
        `INSERT INTO provider_state (provider_id, state, score, last_success_at, updated_at)
         VALUES (?, ?, ?, ?, datetime('now'))
         ON CONFLICT(provider_id) DO UPDATE SET
           state = excluded.state, score = excluded.score,
           last_success_at = excluded.last_success_at, updated_at = excluded.updated_at`,
      ).bind(
        row.provider_id,
        row.rate >= 0.9 ? 'green' : row.rate >= 0.5 ? 'yellow' : 'red',
        row.rate,
        row.last_success,
      ),
    ),
  )
}

/**
 * L1/L2 probes for providers that expose an API (see adapters.ts).
 * L1 = the canary title is found; L2 = metadata/availability resolves for its id.
 */
async function runDeep(env: Env, providerId?: string): Promise<ProbeResult[]> {
  const providers = (registry as unknown as ProviderEntry[]).filter(
    (p) => ADAPTERS[p.id] !== undefined && (providerId === undefined || p.id === providerId),
  )
  const jobs: Array<Promise<ProbeResult>> = []
  for (const p of providers) {
    const adapter = ADAPTERS[p.id]
    for (const canary of CANARIES) {
      if (adapter.search) {
        jobs.push(
          (async (): Promise<ProbeResult> => {
            const started = Date.now()
            try {
              const res = await fetch(adapter.search!.url(canary.query), {
                headers: adapter.search!.headers,
                signal: AbortSignal.timeout(10_000),
              })
              const ms = Date.now() - started
              const body: unknown = await res.json().catch(() => null)
              const ids = adapter.search!.ids(body)
              const hit = ids.includes(canary.tmdbId)
              return {
                provider: p.id,
                domain: `search:${canary.query}`,
                ok: res.ok && hit,
                status: res.status,
                ms,
                detail: res.ok
                  ? hit
                    ? `found ${canary.tmdbId}`
                    : `no canary id (${ids.length} results)`
                  : `http ${res.status}`,
                level: 'L1',
              }
            } catch (err) {
              return {
                provider: p.id,
                domain: `search:${canary.query}`,
                ok: false,
                status: null,
                ms: Date.now() - started,
                detail: String(err).slice(0, 120),
                level: 'L1',
              }
            }
          })(),
        )
      }
      if (adapter.detail) {
        jobs.push(
          (async (): Promise<ProbeResult> => {
            const started = Date.now()
            try {
              const res = await fetch(adapter.detail!.url(canary.tmdbId), {
                headers: adapter.detail!.headers,
                signal: AbortSignal.timeout(10_000),
              })
              const ms = Date.now() - started
              const body: unknown = await res.json().catch(() => null)
              const ok = res.ok && adapter.detail!.ok(body)
              return {
                provider: p.id,
                domain: `detail:${canary.tmdbId}`,
                ok,
                status: res.status,
                ms,
                detail: ok ? 'metadata ok' : `http ${res.status}`,
                level: 'L2',
              }
            } catch (err) {
              return {
                provider: p.id,
                domain: `detail:${canary.tmdbId}`,
                ok: false,
                status: null,
                ms: Date.now() - started,
                detail: String(err).slice(0, 120),
                level: 'L2',
              }
            }
          })(),
        )
      }
    }
  }
  const results = await Promise.all(jobs)
  await env.DB.batch(
    results.map((r) =>
      env.DB.prepare(
        'INSERT INTO probe_history (provider_id, level, ok, http_status, latency_ms, detail) VALUES (?, ?, ?, ?, ?, ?)',
      ).bind(r.provider, r.level, r.ok ? 1 : 0, r.status, r.ms, r.detail),
    ),
  )
  return results
}

/** Backend-level score, same mirror-aware rule as providers. */
async function recomputeBackendStates(env: Env): Promise<void> {
  const { results } = await env.DB.prepare(
    `SELECT backend_id,
            CAST(SUM(ok_cycle) AS REAL) / COUNT(*) AS rate,
            MAX(ok_time) AS last_success
     FROM (
       SELECT backend_id, checked_at, MAX(ok) AS ok_cycle,
              MAX(CASE WHEN ok = 1 THEN checked_at END) AS ok_time
       FROM backend_history
       WHERE checked_at >= datetime('now', '-24 hours')
       GROUP BY backend_id, checked_at
     )
     GROUP BY backend_id`,
  ).all<{ backend_id: string; rate: number; last_success: string | null }>()
  if (!results.length) return
  await env.DB.batch(
    results.map((row) =>
      env.DB.prepare(
        `INSERT INTO backend_state (backend_id, state, score, last_success_at, updated_at)
         VALUES (?, ?, ?, ?, datetime('now'))
         ON CONFLICT(backend_id) DO UPDATE SET
           state = excluded.state, score = excluded.score,
           last_success_at = excluded.last_success_at, updated_at = excluded.updated_at`,
      ).bind(
        row.backend_id,
        row.rate >= 0.9 ? 'green' : row.rate >= 0.5 ? 'yellow' : 'red',
        row.rate,
        row.last_success,
      ),
    ),
  )
}

/** Worst-of: a frontend can't be healthy if its backend is down. */
function combineStates(site: string, backend: string | undefined): string {
  const rank: Record<string, number> = { green: 3, yellow: 2, unknown: 1, red: 0 }
  if (backend === undefined || backend === 'unknown') return site
  return (rank[backend] ?? 1) < (rank[site] ?? 1) ? backend : site
}

/**
 * GitHub's own scheduler proved unreliable for this repo (a 15-minute cron produced zero
 * scheduled runs in 14 h), which left the stream-request queue frozen. Our Cloudflare cron
 * does fire every 30 min, so it dispatches the warm runner explicitly instead.
 *
 * [workflow] lets a waiting user take the short queue-only workflow instead of waiting behind
 * the ~6-8 minute warm run (they share nothing except the GitHub API).
 */
async function kickRunner(env: Env, workflow = 'probe.yml'): Promise<string> {
  if (!env.GITHUB_TOKEN) return 'no-token'
  try {
    const res = await fetch(
      `https://api.github.com/repos/playfuldreamz/ivriir/actions/workflows/${workflow}/dispatches`,
      {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${env.GITHUB_TOKEN}`,
          Accept: 'application/vnd.github+json',
          'User-Agent': 'ivriir-engine',
          'content-type': 'application/json',
        },
        body: JSON.stringify({ ref: 'master' }),
        signal: AbortSignal.timeout(8000),
      },
    )
    return `dispatch:${res.status}`
  } catch (err) {
    return `dispatch-error:${String(err).slice(0, 60)}`
  }
}

/**
 * On-demand browser resolver for cinesrc, the portable 1080p/4K source.
 *
 * The Worker cannot run its own browser; Browser Run gives it a real Chromium session. The page
 * only reveals its HLS URL after the player JS runs, so we load it, click through any frames, and
 * capture the first media response. The result is written straight to stream_cache so /v1/play
 * serves it on the client's next poll.
 *
 * Workers Free allows 10 browser minutes/day and one new browser every 20 s, so this is an
 * ON-DEMAND resolver only: the cron warm stays on the GitHub runner. On any failure the caller
 * falls back to the queue-only workflow.
 */
const CINESRC_PAGE = (type: string, id: number, season: number, episode: number) =>
  type === 'tv'
    ? `https://cinesrc.st/embed/tv/${id}-${season}-${episode}?back=close&subtitles=auto&subtitlelang=English`
    : `https://cinesrc.st/embed/movie/${id}?back=close&subtitles=auto&subtitlelang=English`

const MEDIA_RE = /\.m3u8(\?|$)|\.mpd(\?|$)|master\.m3u8|\.mp4(\?|$)/i
const NOT_MEDIA_RE = /\.vfm(\?|$)|\.vfs(\?|$)|\/_protection\//i

interface BrowserResolveResult {
  url: string
  referer: string
  contentType: string | null
}

async function resolveWithBrowser(
  env: Env,
  tmdbId: number,
  type: string,
  season: number,
  episode: number,
): Promise<BrowserResolveResult | null> {
  const pageUrl = CINESRC_PAGE(type, tmdbId, season, episode)
  let result: BrowserResolveResult | null = null
  let browser: Awaited<ReturnType<typeof puppeteer.launch>> | null = null
  try {
    browser = await puppeteer.launch(env.BROWSER)
    const page = await browser.newPage()
    await page.setUserAgent(
      'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36',
    )
    page.on('response', (res) => {
      if (result) return
      try {
        const u = res.url()
        const ct = (res.headers()['content-type'] || '').toLowerCase()
        if (NOT_MEDIA_RE.test(u)) return
        if (MEDIA_RE.test(u) || ct.includes('mpegurl')) {
          result = { url: u, referer: pageUrl, contentType: ct || null }
          console.log('browser media candidate', u.slice(0, 140), ct)
        }
      } catch {
        // A response we cannot inspect is not a stream.
      }
    })
    await page.goto(pageUrl, { waitUntil: 'domcontentloaded', timeout: 20000 })
    console.log('browser loaded', pageUrl)
    // Many of these players need a gesture and some live in an iframe; click every frame.
    for (let round = 0; round < 2 && !result; round++) {
      await new Promise((r) => setTimeout(r, 1200))
      for (const frame of page.frames()) {
        const dims = await frame
          .evaluate(() => {
            const g = globalThis as unknown as { innerWidth: number; innerHeight: number }
            return { w: g.innerWidth, h: g.innerHeight }
          })
          .catch(() => null)
        if (!dims) continue
        await frame
          .evaluate((d: { w: number; h: number }) => {
            // This callback runs inside the browser page, not the Worker.
            const g = globalThis as any
            const doc: any = g.document
            const fire = (el: any) => {
              for (const t of ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click']) {
                el.dispatchEvent(
                  new g.MouseEvent(t, { bubbles: true, cancelable: true, clientX: d.w / 2, clientY: d.h / 2 }),
                )
              }
            }
            const v: any = doc.querySelector('video')
            if (v) {
              try {
                v.muted = true
                void v.play()
              } catch {
                // Autoplay may be blocked; the click below is the fallback.
              }
            }
            for (const s of ['button', '[class*=play]', '[id*=play]', '.vjs-big-play-button', 'video']) {
              const el: any = doc.querySelector(s)
              if (el) {
                try {
                  el.click()
                  fire(el)
                } catch {
                  // ignore one bad element
                }
              }
            }
          }, dims)
          .catch(() => undefined)
      }
      try {
        await page.mouse.click(480, 320)
      } catch {
        // ignore
      }
    }
    const deadline = Date.now() + 10000
    while (!result && Date.now() < deadline) {
      await new Promise((r) => setTimeout(r, 500))
    }
    // Verify with the SAME browser: cinesrc's CDN redirects a plain Worker fetch to
    // /hls/dontscrape (measured 2026-12-11), so Chrome's own TLS/UA/cookies are the proof.
    const captured = result as BrowserResolveResult | null
    if (captured) {
      const verify = await browser.newPage()
      try {
        await verify.setExtraHTTPHeaders({ Referer: captured.referer })
        const resp = await verify.goto(captured.url, { waitUntil: 'domcontentloaded', timeout: 12000 })
        const body = resp ? await resp.text() : ''
        const ok = (resp?.status() ?? 0) === 200 && body.includes('#EXTM3U')
        console.log('browser verify', resp?.status() ?? 0, ok ? 'ok' : body.slice(0, 60))
        if (!ok) result = null
      } catch (e) {
        // Browser Run blocks a direct media navigation (ERR_BLOCKED_BY_CLIENT). The player's own
        // response already proved the URL exists; the host's Chrome-TLS fetch confirms #EXTM3U.
        console.log('browser verify blocked; accepting capture', String(e).slice(0, 120))
      } finally {
        await verify.close().catch(() => undefined)
      }
    }
  } catch (err) {
    console.log('browser resolve failed', String(err).slice(0, 200))
  } finally {
    try {
      await browser?.close()
    } catch {
      // ignore close errors
    }
  }
  if (!result) {
    console.log('browser no media captured')
    return null
  }
  const found: BrowserResolveResult = result
  return found
}

/** Write a browser-resolved stream into the same cache /v1/play reads, and clear the request. */
async function cacheResolvedStream(
  env: Env,
  tmdbId: number,
  type: string,
  season: number,
  episode: number,
  r: BrowserResolveResult,
): Promise<void> {
  const stype = type === 'tv' ? 'tv' : 'movie'
  const sseason = stype === 'tv' ? season : 0
  const sepisode = stype === 'tv' ? episode : 0
  await env.DB.batch([
    env.DB.prepare(
      `INSERT INTO stream_cache
         (tmdb_id, media_type, season, episode, backend, url, checked_at, referer, portable)
       VALUES (?, ?, ?, ?, 'cinesrc', ?, datetime('now'), ?, 1)
       ON CONFLICT(tmdb_id, media_type, season, episode, backend) DO UPDATE SET
         url = excluded.url, checked_at = excluded.checked_at,
         referer = excluded.referer, portable = 1`,
    ).bind(tmdbId, stype, sseason, sepisode, r.url.slice(0, 500), r.referer.slice(0, 300)),
    env.DB.prepare(
      `UPDATE stream_requests SET resolved_at = datetime('now')
       WHERE tmdb_id = ? AND media_type = ? AND season = ? AND episode = ?
         AND resolved_at IS NULL`,
    ).bind(tmdbId, stype, sseason, sepisode),
  ])
}

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data, null, 2), {
    status,
    headers: { 'content-type': 'application/json', 'access-control-allow-origin': '*' },
  })
}

// ---------------------------------------------------------------- intro segments

interface IntroSegment {
  startMs: number
  endMs: number
  confidence: number | null
}

interface IntroPayload {
  imdbId: string | null
  intro: IntroSegment | null
  recap: IntroSegment | null
  outro: IntroSegment | null
  noIntro: boolean
  noRecap: boolean
  noOutro: boolean
  source: 'introdb' | 'none'
}

// A day is enough: IntroDB timestamps change rarely, and a miss should retry reasonably soon.
const INTRO_TTL_MS = 24 * 60 * 60_000

/**
 * IntroDB (community intro/recap/outro timestamps). Reads are anonymous and take an IMDb id;
 * TMDB is the only id this app has, so map once via TMDB external_ids and cache the normalized
 * result in D1. Every failure path returns a truthful empty payload, never an invented window.
 */
async function fetchIntro(
  env: Env,
  tmdb: number,
  type: string,
  season: number,
  episode: number,
): Promise<IntroPayload> {
  const none: IntroPayload = {
    imdbId: null,
    intro: null,
    recap: null,
    outro: null,
    noIntro: false,
    noRecap: false,
    noOutro: false,
    source: 'none',
  }
  if (!env.TMDB_API_KEY) return none
  try {
    const extRes = await fetch(
      `https://api.themoviedb.org/3/${type}/${tmdb}/external_ids?api_key=${env.TMDB_API_KEY}`,
      { signal: AbortSignal.timeout(8000) },
    )
    if (!extRes.ok) return none
    const ext = (await extRes.json()) as { imdb_id?: string | null }
    const imdb = (ext.imdb_id ?? '').trim()
    if (!imdb) return none

    const url = new URL('https://api.introdb.app/segments')
    url.searchParams.set('imdb_id', imdb)
    if (type === 'tv') {
      url.searchParams.set('season', String(season))
      url.searchParams.set('episode', String(episode))
    }
    const res = await fetch(url.toString(), { signal: AbortSignal.timeout(8000) })
    if (!res.ok) return { ...none, imdbId: imdb }
    const body = (await res.json()) as Record<string, unknown>
    const segment = (value: unknown): IntroSegment | null => {
      if (!value || typeof value !== 'object') return null
      const s = value as Record<string, unknown>
      const startMs = Number(s.start_ms)
      const endMs = Number(s.end_ms)
      if (!Number.isFinite(startMs) || !Number.isFinite(endMs) || endMs <= startMs) return null
      const confidence = Number(s.confidence)
      return { startMs, endMs, confidence: Number.isFinite(confidence) ? confidence : null }
    }
    return {
      imdbId: imdb,
      intro: segment(body.intro),
      recap: segment(body.recap),
      outro: segment(body.outro),
      noIntro: body.no_intro === true,
      noRecap: body.no_recap === true,
      noOutro: body.no_outro === true,
      source: 'introdb',
    }
  } catch {
    return none
  }
}

/** The catalogue rows the TV home screen shows; coverage is measured against these. */
const ROW_SPECS = [
  { id: 'trending', title: 'Trending this week', path: '/trending/all/week' },
  { id: 'popular-movies', title: 'Popular movies', path: '/movie/popular' },
  { id: 'top-rated', title: 'Top rated', path: '/movie/top_rated' },
  { id: 'popular-tv', title: 'Popular series', path: '/tv/popular' },
]

/** Recently released/updated window for the NEW badge on catalogue rows. */
const NEW_WINDOW_MS = 60 * 24 * 60 * 60 * 1000

/**
 * Maturity caps for kids/teen profiles (TMDB certification). Only titles whose US certification
 * is in the list are allowed; an unknown certification is NOT allowed (fail closed).
 */
type CapRule = { movie: string[]; tv: string[] }
const CAPS: Record<string, CapRule> = {
  pg: { movie: ['G', 'PG'], tv: ['TV-Y', 'TV-Y7', 'TV-Y7-FV', 'TV-G', 'TV-PG'] },
  pg13: {
    movie: ['G', 'PG', 'PG-13'],
    tv: ['TV-Y', 'TV-Y7', 'TV-Y7-FV', 'TV-G', 'TV-PG', 'TV-14'],
  },
}
function capRule(cap: string | null | undefined): CapRule | null {
  if (!cap) return null
  return CAPS[cap.toLowerCase()] ?? null
}

// Certifications barely change; cache them per isolate so search/rows/recs do not refetch.
const certCache = new Map<string, { at: number; cert: string | null }>()
const CERT_TTL_MS = 6 * 60 * 60_000

function parseMovieCert(body: Record<string, unknown>): string | null {
  type ReleaseDateEntry = { iso_3166_1?: string; release_dates?: Array<{ certification?: string }> }
  const rd = ((body.release_dates as { results?: ReleaseDateEntry[] } | undefined)?.results) ?? []
  const pick = (x: ReleaseDateEntry | undefined) =>
    (x?.release_dates ?? []).map((d) => (d.certification ?? '').trim()).find((c) => c.length > 0) ?? null
  return pick(rd.find((x) => x.iso_3166_1 === 'US')) ?? rd.map(pick).find((c) => !!c) ?? null
}
function parseTvCert(body: Record<string, unknown>): string | null {
  const cr =
    ((body.content_ratings as { results?: Array<{ iso_3166_1?: string; rating?: string }> } | undefined)
      ?.results) ?? []
  const us = cr.find((x) => x.iso_3166_1 === 'US' && (x.rating ?? '').trim().length > 0)
  const any = cr.find((x) => (x.rating ?? '').trim().length > 0)
  return (us?.rating ?? any?.rating ?? '').trim().toUpperCase() || null
}
async function fetchCert(key: string, type: string, tmdbId: number): Promise<string | null> {
  const t = type === 'tv' ? 'tv' : 'movie'
  const ck = `${t}:${tmdbId}`
  const hit = certCache.get(ck)
  if (hit && Date.now() - hit.at < CERT_TTL_MS) return hit.cert
  try {
    const url =
      t === 'tv'
        ? `https://api.themoviedb.org/3/tv/${tmdbId}/content_ratings?api_key=${key}`
        : `https://api.themoviedb.org/3/movie/${tmdbId}/release_dates?api_key=${key}`
    const res = await fetch(url, { signal: AbortSignal.timeout(6000) })
    if (!res.ok) return null
    const body = (await res.json()) as Record<string, unknown>
    // Standalone /release_dates and /content_ratings return { results } at the top level; the
    // append_to_response parsers expect the wrapped key, so wrap it here.
    const cert = t === 'tv' ? parseTvCert({ content_ratings: body }) : parseMovieCert({ release_dates: body })
    certCache.set(ck, { at: Date.now(), cert })
    return cert
  } catch {
    return null
  }
}
function certAllowed(cert: string | null, type: string, rule: CapRule): boolean {
  if (!cert) return false
  const list = type === 'tv' ? rule.tv : rule.movie
  return list.includes(cert.toUpperCase())
}
/** Keep only titles allowed by the cap, in order, batched so the Worker stays within subrequest limits. */
async function filterByCap<T extends { tmdbId: number; type: string }>(
  key: string,
  rule: CapRule,
  items: T[],
  max: number,
): Promise<T[]> {
  const out: T[] = []
  for (let i = 0; i < items.length && out.length < max; i += 16) {
    const batch = items.slice(i, i + 16)
    const checked = await Promise.all(
      batch.map(async (it) => ({ it, cert: await fetchCert(key, it.type, it.tmdbId) })),
    )
    for (const { it, cert } of checked) {
      if (out.length >= max) break
      if (certAllowed(cert, it.type, rule)) out.push(it)
    }
  }
  return out
}

/**
 * One TMDB catalogue row item → the app's RowItem shape. `isNew` is honest: release/first-air
 * date within the last 60 days (a future or old title is never badged NEW).
 */
function mapTmdbItem(r: Record<string, unknown>, defaultType: string, nowMs = Date.now()) {
  const dateStr = String(r.release_date ?? r.first_air_date ?? '')
  const dateMs = dateStr ? Date.parse(dateStr) : NaN
  const isNew = Number.isFinite(dateMs) && dateMs <= nowMs && nowMs - dateMs <= NEW_WINDOW_MS
  const mediaType =
    r.media_type === 'movie' || r.media_type === 'tv' ? (r.media_type as string) : defaultType
  return {
    tmdbId: Number(r.id),
    title: String(r.title ?? r.name ?? ''),
    year: dateStr.slice(0, 4) || null,
    type: mediaType,
    rating: typeof r.vote_average === 'number' ? Math.round(r.vote_average * 10) / 10 : null,
    poster: r.poster_path ? `https://image.tmdb.org/t/p/w342${r.poster_path}` : null,
    backdrop: r.backdrop_path ? `https://image.tmdb.org/t/p/w780${r.backdrop_path}` : null,
    description: (r.overview as string) || null,
    isNew,
  }
}

interface CatalogTitle {
  tmdbId: number
  type: string
  title: string
  /** Release (movie) or first-air (TV) date. Empty when TMDB did not provide one. */
  releaseDate?: string
  /** True when the date is in the future: the title cannot exist on any backend yet. */
  unreleased?: boolean
}

// TMDB rows barely change between two coverage calls; cache them per isolate for a few minutes
// so /v1/coverage (and the runner's sweep) does not burn the TMDB rate limit.
let catalogCache: { at: number; items: CatalogTitle[] } | null = null
const CATALOG_TTL_MS = 5 * 60_000

async function fetchCatalog(env: Env, perRow = 20): Promise<CatalogTitle[]> {
  if (catalogCache && Date.now() - catalogCache.at < CATALOG_TTL_MS) return catalogCache.items
  const key = env.TMDB_API_KEY
  if (!key) return []
  const seen = new Map<number, CatalogTitle>()
  await Promise.all(
    ROW_SPECS.map(async (spec) => {
      try {
        const res = await fetch(
          `https://api.themoviedb.org/3${spec.path}?api_key=${key}&language=en-US&page=1`,
          { signal: AbortSignal.timeout(8000) },
        )
        if (!res.ok) return
        const body = (await res.json()) as { results?: Array<Record<string, unknown>> }
        for (const r of (body.results ?? [])
          .filter((item) => item && (item.media_type ?? 'movie') !== 'person')
          .slice(0, perRow)) {
          const id = Number(r.id)
          if (!Number.isFinite(id) || id <= 0 || seen.has(id)) continue
          const type = (r.media_type as string) ?? (spec.path.includes('/tv/') ? 'tv' : 'movie')
          // A future release date means no backend can have it yet. Counting those as "missing"
          // makes coverage look like a resolver failure when the title simply does not exist:
          // measured 2026-12-05, Dune: Part Three (2026-12-15) was one of 5 "missing" titles.
          const releaseDate = String(r.release_date ?? r.first_air_date ?? '').slice(0, 10)
          const releaseMs = releaseDate ? Date.parse(releaseDate) : NaN
          const unreleased = Number.isFinite(releaseMs) ? releaseMs > Date.now() : false
          seen.set(id, {
            tmdbId: id,
            type,
            title: String(r.title ?? r.name ?? ''),
            releaseDate: releaseDate || undefined,
            unreleased,
          })
        }
      } catch {
        // one dead TMDB row must not fail the catalogue
      }
    }),
  )
  const items = [...seen.values()]
  if (items.length > 0) catalogCache = { at: Date.now(), items }
  return items
}

/**
 * The honest rung for a source: the highest stored ladder rung whose declared bitrate
 * the origin can carry, with a bitrate floor so an upscaled "1080p" (a 1.7 Mbps
 * rendition) is not sold as 1080p. Measured rows only: a declared row (vidsrc.sh
 * filename tag) has no bitrate and is reported separately as `declaredRung`.
 */
const RUNG_FLOOR_KBPS: Record<number, number> = {
  // Measured ladders: real 1080p encodes sit at 2 905-5 692 kbps and the upscaled
  // "1080p" that motivated this floor was 1 692, so 2 500 separates them; real 720p
  // encodes sit at 1 328-2 628 and the token one was 928, so 800 keeps a genuine 720.
  // 4K is 12 256 (cinesrc) and 16 220 (vidfast), so 10 000 is a real 4K floor.
  2160: 10_000,
  1440: 6_000,
  1080: 2_500,
  720: 800,
  480: 0,
}

function guaranteedRung(
  variants: Array<{ rung: number; kbps: number; tier: string }>,
  originKbps: number | null,
): number | null {
  let best: number | null = null
  for (const v of variants) {
    // rung 0 = an audio-only #EXT-X-STREAM-INF with no RESOLUTION; it must never win.
    if (v.tier !== 'measured' || v.rung <= 0) continue
    if (v.kbps < (RUNG_FLOOR_KBPS[v.rung] ?? 0)) continue
    if (originKbps !== null && originKbps * 0.85 < v.kbps) continue
    if (best === null || v.rung > best) best = v.rung
  }
  return best
}

const RUNGS = [2160, 1440, 1080, 720, 480] as const

/** Mirror of the probe runner's standard_rung: height wins when near a standard rung. */
function standardRung(width: number, height: number): number {
  for (const r of RUNGS) {
    if (height && height >= Math.floor((r * 9) / 10) && height <= Math.floor((r * 11) / 10)) {
      return r
    }
  }
  if (width >= 3400) return 2160
  if (width >= 2300) return 1440
  if (width >= 1700) return 1080
  if (width >= 1100) return 720
  if (width >= 700) return 480
  return height || 0
}

interface ParsedVariant {
  rung: number
  width: number
  height: number
  kbps: number
  codecs: string
  url: string
}

/** Parse an HLS master playlist into rungs, best first (mirror of backends.parse_master_ladder). */
function parseMasterLadder(body: string, masterUrl: string): ParsedVariant[] {
  if (!body.includes('#EXT-X-STREAM-INF')) return []
  const out: ParsedVariant[] = []
  let pending: Omit<ParsedVariant, 'url'> | null = null
  for (const raw of body.split(/\r?\n/)) {
    const line = raw.trim()
    if (line.startsWith('#EXT-X-STREAM-INF')) {
      const res = /RESOLUTION=(\d+)x(\d+)/.exec(line)
      const bw = /BANDWIDTH=(\d+)/.exec(line)
      const codecs = /CODECS="([^"]+)"/.exec(line)
      const width = res ? Number(res[1]) : 0
      const height = res ? Number(res[2]) : 0
      pending = {
        width,
        height,
        rung: width || height ? standardRung(width, height) : 0,
        kbps: bw ? Math.floor(Number(bw[1]) / 1000) : 0,
        codecs: codecs ? codecs[1] : '',
      }
    } else if (pending && line && !line.startsWith('#')) {
      let url = line
      try {
        url = new URL(line, masterUrl).toString()
      } catch {
        // keep the raw line; the ladder is still usable for rung reporting
      }
      out.push({ ...pending, url })
      pending = null
    }
  }
  const best = new Map<string, ParsedVariant>()
  for (const v of out) {
    const key = `${v.rung}|${v.codecs}`
    const prev = best.get(key)
    if (!prev || v.kbps > prev.kbps) best.set(key, v)
  }
  return [...best.values()].sort((a, b) => b.rung - a.rung || b.kbps - a.kbps)
}

// Each backend's CDN rejects requests without ITS referer (measured: vidrift and
// vixsrc both 403 without one, and they are different origins).
const BACKEND_REFERERS: Record<string, string> = {
  vidrift: 'https://embed.vidrift.net/',
  vixsrc: 'https://vixsrc.to/',
  vidrock: 'https://vidrock.net/',
}
// Backends whose CDN requires an Origin header in addition to Referer (vidrock: 403
// "Forbidden Origin: (none)" without it; Origin + page Referer returns 200).
const BACKEND_ORIGIN_HEADERS: Record<string, Record<string, string>> = {
  vidrock: { Origin: 'https://vidrock.net' },
}

interface CachedStreamRow {
  tmdb_id: number
  media_type: string
  season: number
  episode: number
  backend: string
  url: string
  referer: string | null
}

const LADDER_PROBE_FAIL_TTL_MS = 5 * 60_000
/** In-isolate backoff for failed lazy master probes (avoids 24 × 4s retries every 3s poll). */
const ladderProbeFailedAt = new Map<string, number>()

/**
 * Lazy ladder backfill for a cached portable stream whose master was never parsed.
 *
 * The queue-only runner posts resolved streams immediately with no variants, and the full
 * probe's backfill has a per-run cap, so freshly batch-prewarmed episodes often have a
 * playable URL but "unknown" quality. Fetching the master here (short timeout, same Referer/
 * Origin rules as playback) turns it into a real rung, persists it for subsequent calls, and
 * lets Detail show 1080p and PLAY prefer the native cached source instead of a 720p mint.
 * Returns the best rung parsed (0 on failure or non-HLS).
 */
async function probeLadderForCacheRow(env: Env, row: CachedStreamRow): Promise<number> {
  // Cloudflare Workers egress is trapped in a redirect loop by cinesrc's CDN
  // (nebula.bright67.online -> /hls/dontscrape/... -> itself). The app probes that master
  // on-device instead; skip the doomed subrequest so /v1/play stays fast.
  if (row.backend === 'cinesrc') return 0
  const path = row.url.toLowerCase().split('?')[0]
  if (!path.includes('.m3u8') && row.backend !== 'vixsrc') return 0
  const probeKey =
    `${row.tmdb_id}|${row.media_type}|${row.season}|${row.episode}|${row.backend}|${row.url}`
  const failedAt = ladderProbeFailedAt.get(probeKey)
  if (failedAt !== undefined && Date.now() - failedAt < LADDER_PROBE_FAIL_TTL_MS) return 0
  const markFailed = (): number => {
    ladderProbeFailedAt.set(probeKey, Date.now())
    if (ladderProbeFailedAt.size > 500) {
      const cutoff = Date.now() - LADDER_PROBE_FAIL_TTL_MS
      for (const [k, t] of ladderProbeFailedAt) {
        if (t < cutoff) ladderProbeFailedAt.delete(k)
      }
    }
    return 0
  }
  const referer = row.referer ?? BACKEND_REFERERS[row.backend] ?? ''
  const headers: Record<string, string> = {
    'User-Agent': BROWSER_UA,
    Accept: '*/*',
  }
  if (referer) headers.Referer = referer
  const origin = BACKEND_ORIGIN_HEADERS[row.backend]
  if (origin) Object.assign(headers, origin)
  try {
    const res = await fetch(row.url, {
      headers,
      redirect: 'follow',
      signal: AbortSignal.timeout(4_000),
    })
    if (!res.ok) return markFailed()
    const ladder = parseMasterLadder(await res.text(), row.url)
    if (ladder.length === 0) return markFailed()
    const now = sqliteNow()
    const stmts = [
      // A re-resolve mints a new URL per backend; drop stale rungs for this exact episode
      // and backend so old variant URLs cannot linger.
      env.DB.prepare(
        `DELETE FROM stream_variants
         WHERE tmdb_id = ? AND media_type = ? AND season = ? AND episode = ? AND backend = ?`,
      ).bind(row.tmdb_id, row.media_type, row.season, row.episode, row.backend),
      ...ladder.map((v) =>
        env.DB.prepare(
          `INSERT INTO stream_variants
             (tmdb_id, media_type, season, episode, backend, variant_key, standard_rung,
              width, height, kbps, codecs, variant_url, source_tier, checked_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'measured', ?)
           ON CONFLICT(tmdb_id, media_type, season, episode, backend, variant_key)
           DO UPDATE SET standard_rung = excluded.standard_rung, width = excluded.width,
             height = excluded.height, kbps = excluded.kbps, codecs = excluded.codecs,
             variant_url = excluded.variant_url, source_tier = excluded.source_tier,
             checked_at = excluded.checked_at`,
        ).bind(
          row.tmdb_id,
          row.media_type,
          row.season,
          row.episode,
          row.backend,
          `${v.rung}|${v.kbps}|${v.codecs}`,
          v.rung,
          v.width,
          v.height,
          v.kbps,
          v.codecs.slice(0, 64),
          v.url.slice(0, 500),
          now,
        ),
      ),
    ]
    await env.DB.batch(stmts)
    ladderProbeFailedAt.delete(probeKey)
    return ladder.reduce((m, v) => Math.max(m, v.rung), 0)
  } catch {
    return markFailed()
  }
}

export default {
  async fetch(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
    const { pathname } = new URL(request.url)

    // Ingest: the free probe runner posts deep results here.
    if (pathname === '/v1/ingest' && request.method === 'POST') {
      const token = request.headers.get('x-ingest-token') ?? ''
      if (!env.INGEST_TOKEN || token !== env.INGEST_TOKEN) {
        return json({ error: 'unauthorized' }, 401)
      }
      const body = (await request.json().catch(() => null)) as {
        runner?: string
        results?: Array<{
          provider?: string
          level?: string
          ok?: boolean
          status?: number | null
          ms?: number
          detail?: string
        }>
        backends?: Array<{
          backend?: string
          level?: string
          ok?: boolean
          status?: number | null
          ms?: number
          detail?: string
        }>
        streams?: Array<{
          tmdbId?: number
          type?: string
          season?: number
          episode?: number
          backend?: string
          url?: string
          referer?: string
          portable?: boolean
        }>
        // Availability only (no URL): a backend HAS the title even though the URL it would mint
        // is IP-bound and cannot be cached. vixsrc is the case that matters - the app mints its
        // own token on the device, so "vixsrc has it" means "the user can play it".
        capabilities?: Array<{
          tmdbId?: number
          type?: string
          backend?: string
          available?: boolean
        }>
        // The real HLS ladder for a resolved stream (P0). Written per title/episode/
        // backend so the client can promise a rung without fetching the master at PLAY.
        variants?: Array<{
          tmdbId?: number
          type?: string
          season?: number
          episode?: number
          backend?: string
          rung?: number
          width?: number
          height?: number
          kbps?: number
          codecs?: string
          variantUrl?: string
          tier?: string
        }>
        // Measured origin throughput per backend host (TTFB + sustained kbps).
        origins?: Array<{
          backend?: string
          host?: string
          kbps?: number
          ttfbMs?: number
        }>
      } | null
      const incoming = body?.results
      const incomingBackends = body?.backends
      const incomingStreams = body?.streams
      const incomingCaps = body?.capabilities
      const incomingVariants = body?.variants
      const incomingOrigins = body?.origins
      if ((!Array.isArray(incoming) || incoming.length === 0)
        && (!Array.isArray(incomingBackends) || incomingBackends.length === 0)
        && (!Array.isArray(incomingStreams) || incomingStreams.length === 0)
        && (!Array.isArray(incomingCaps) || incomingCaps.length === 0)
        && (!Array.isArray(incomingVariants) || incomingVariants.length === 0)
        && (!Array.isArray(incomingOrigins) || incomingOrigins.length === 0)) {
        return json({ error: 'results[] or backends[] or streams[] required' }, 400)
      }

      const now = sqliteNow()
      const valid = (Array.isArray(incoming) ? incoming : []).filter(
        (r) => typeof r.provider === 'string' && r.provider.length > 0,
      )
      const validBackends = (Array.isArray(incomingBackends) ? incomingBackends : []).filter(
        (r) => typeof r.backend === 'string' && r.backend.length > 0,
      )
      const validStreams = (Array.isArray(incomingStreams) ? incomingStreams : []).filter(
        (s) => typeof s.url === 'string' && s.url.length > 0 && typeof s.tmdbId === 'number',
      )
      const validCaps = (Array.isArray(incomingCaps) ? incomingCaps : []).filter(
        (c) => typeof c.backend === 'string' && (c.backend as string).length > 0
          && typeof c.tmdbId === 'number',
      )
      const validVariants = (Array.isArray(incomingVariants) ? incomingVariants : []).filter(
        (v) =>
          typeof v.backend === 'string' && v.backend.length > 0
          && typeof v.tmdbId === 'number'
          && typeof v.rung === 'number' && v.rung > 0,
      )
      const validOrigins = (Array.isArray(incomingOrigins) ? incomingOrigins : []).filter(
        (o) => typeof o.backend === 'string' && o.backend.length > 0
          && typeof o.host === 'string' && o.host.length > 0,
      )
      if (valid.length === 0 && validBackends.length === 0 && validStreams.length === 0
        && validCaps.length === 0 && validVariants.length === 0
        && validOrigins.length === 0) {
        return json({ error: 'no valid results' }, 400)
      }

      // A re-resolve is authoritative for that (title, backend, tier): a rung that
      // disappeared from the new master must not survive as a stale row with a dead URL.
      // cinesrc mints a new UUID per resolve, so ON CONFLICT alone leaves orphans.
      const variantScopes = new Map<
        string,
        { tmdbId: number; stype: string; season: number; episode: number; backend: string; tier: string }
      >()
      for (const v of validVariants) {
        const stype = String(v.type ?? 'movie').slice(0, 8)
        const scope = {
          tmdbId: Number(v.tmdbId),
          stype,
          season: stype === 'tv' ? Number(v.season ?? 0) || 0 : 0,
          episode: stype === 'tv' ? Number(v.episode ?? 0) || 0 : 0,
          backend: String(v.backend ?? 'unknown').slice(0, 32),
          tier: String(v.tier ?? 'measured') === 'declared' ? 'declared' : 'measured',
        }
        variantScopes.set(
          `${scope.tmdbId}|${scope.stype}|${scope.season}|${scope.episode}|${scope.backend}|${scope.tier}`,
          scope,
        )
      }
      const statements: D1PreparedStatement[] = [
        ...[...variantScopes.values()].map((s) =>
          env.DB.prepare(
            `DELETE FROM stream_variants
             WHERE tmdb_id = ? AND media_type = ? AND season = ? AND episode = ?
               AND backend = ? AND source_tier = ?`,
          ).bind(s.tmdbId, s.stype, s.season, s.episode, s.backend, s.tier),
        ),
        ...valid.map((r) =>
          env.DB.prepare(
            'INSERT INTO probe_history (provider_id, level, ok, http_status, latency_ms, detail, checked_at) VALUES (?, ?, ?, ?, ?, ?, ?)',
          ).bind(
            String(r.provider).slice(0, 64),
            String(r.level ?? 'L2').slice(0, 8),
            r.ok === true ? 1 : 0,
            typeof r.status === 'number' ? r.status : null,
            typeof r.ms === 'number' ? r.ms : null,
            String(r.detail ?? '').slice(0, 200),
            now,
          ),
        ),
        ...validBackends.map((r) =>
          env.DB.prepare(
            'INSERT INTO backend_history (backend_id, level, ok, http_status, latency_ms, detail, checked_at) VALUES (?, ?, ?, ?, ?, ?, ?)',
          ).bind(
            String(r.backend).slice(0, 64),
            String(r.level ?? 'L2+').slice(0, 8),
            r.ok === true ? 1 : 0,
            typeof r.status === 'number' ? r.status : null,
            typeof r.ms === 'number' ? r.ms : null,
            String(r.detail ?? '').slice(0, 200),
            now,
          ),
        ),
        ...validCaps.map((c) =>
          env.DB.prepare(
            `INSERT INTO title_capability (tmdb_id, media_type, backend, available, checked_at)
             VALUES (?, ?, ?, ?, ?)
             ON CONFLICT(tmdb_id, media_type, backend) DO UPDATE SET
               available = excluded.available, checked_at = excluded.checked_at`,
          ).bind(
            Number(c.tmdbId),
            String(c.type ?? 'movie').slice(0, 8),
            String(c.backend).slice(0, 32),
            c.available === false ? 0 : 1,
            now,
          ),
        ),
        ...validStreams.map((s) => {
          // Movies use the 0/0 sentinel: SQLite treats NULLs as distinct in a PRIMARY KEY, so a
          // nullable episode key would let the same movie/backend be inserted over and over.
          const stype = String(s.type ?? 'movie').slice(0, 8)
          const sseason = stype === 'tv' ? Number(s.season ?? 0) || 0 : 0
          const sepisode = stype === 'tv' ? Number(s.episode ?? 0) || 0 : 0
          const sbackend = String(s.backend ?? 'unknown').slice(0, 32)
          const surl = String(s.url).slice(0, 500)
          // Backends measured to bind stream tokens to the resolver's IP. Enforced here rather
          // than trusting the runner, so an older runner can never publish an unplayable URL.
          const ipBound =
            sbackend === 'vixsrc' ||
            sbackend === 'vidfast' ||
            surl.includes('vixsrc.to/playlist/') ||
            surl.includes('goldenkite.top/vd/') ||
            surl.includes('stormhive.top/vd/')
          return env.DB.prepare(
            `INSERT INTO stream_cache
               (tmdb_id, media_type, season, episode, backend, url, checked_at, referer, portable)
             VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
             ON CONFLICT(tmdb_id, media_type, season, episode, backend) DO UPDATE SET
               url = excluded.url, checked_at = excluded.checked_at, referer = excluded.referer,
               portable = excluded.portable`,
          ).bind(
            Number(s.tmdbId),
            stype,
            sseason,
            sepisode,
            sbackend,
            surl,
            now,
            String(s.referer ?? '').slice(0, 300) || null,
            ipBound || s.portable === false ? 0 : 1,
          )
        }),
        ...validVariants.map((v) => {
          // variant_key is NOT NULL with no nullable component: SQLite treats NULLs as
          // distinct inside a PRIMARY KEY, so a nullable kbps/codecs would make ON CONFLICT
          // never match and duplicate a row on every probe run.
          const stype = String(v.type ?? 'movie').slice(0, 8)
          const sseason = stype === 'tv' ? Number(v.season ?? 0) || 0 : 0
          const sepisode = stype === 'tv' ? Number(v.episode ?? 0) || 0 : 0
          const sbackend = String(v.backend ?? 'unknown').slice(0, 32)
          const codecs = String(v.codecs ?? '').slice(0, 64)
          const rung = Number(v.rung) || 0
          const kbps = Number(v.kbps ?? 0) || 0
          return env.DB.prepare(
            `INSERT INTO stream_variants
               (tmdb_id, media_type, season, episode, backend, variant_key, standard_rung,
                width, height, kbps, codecs, variant_url, source_tier, checked_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
             ON CONFLICT(tmdb_id, media_type, season, episode, backend, variant_key)
             DO UPDATE SET
               standard_rung = excluded.standard_rung, width = excluded.width,
               height = excluded.height, kbps = excluded.kbps, codecs = excluded.codecs,
               variant_url = excluded.variant_url, source_tier = excluded.source_tier,
               checked_at = excluded.checked_at`,
          ).bind(
            Number(v.tmdbId),
            stype,
            sseason,
            sepisode,
            sbackend,
            // kbps in the key: two variants at the same rung with absent CODECS (or two
            // bitrates under the same codec) are distinct and must not overwrite each other.
            `${rung}|${kbps}|${codecs}`,
            rung,
            Number(v.width ?? 0) || 0,
            Number(v.height ?? 0) || 0,
            Number(v.kbps ?? 0) || 0,
            codecs,
            String(v.variantUrl ?? '').slice(0, 500) || null,
            String(v.tier ?? 'measured') === 'declared' ? 'declared' : 'measured',
            now,
          )
        }),
        ...validOrigins.map((o) =>
          env.DB.prepare(
            `INSERT INTO origin_sample (backend, host, kbps, ttfb_ms, checked_at)
             VALUES (?, ?, ?, ?, ?)
             ON CONFLICT(backend, host) DO UPDATE SET
               kbps = excluded.kbps, ttfb_ms = excluded.ttfb_ms,
               checked_at = excluded.checked_at`,
          ).bind(
            String(o.backend).slice(0, 32),
            String(o.host).slice(0, 120),
            Number(o.kbps ?? 0) || 0,
            Number(o.ttfbMs ?? 0) || 0,
            now,
          ),
        ),
      ]
      await env.DB.batch(statements)
      // A resolved stream answers any outstanding request for that exact title *and* episode.
      // Only portable streams count: an IP-bound URL cannot play on the device that asked.
      const servableStreams = validStreams.filter(
        (s) =>
          s.portable !== false &&
          String(s.backend ?? '') !== 'vixsrc' &&
          String(s.backend ?? '') !== 'vidfast',
      )
      if (servableStreams.length > 0) {
        await env.DB.batch(
          servableStreams.map((s) => {
            const stype = String(s.type ?? 'movie').slice(0, 8)
            const sseason = stype === 'tv' ? Number(s.season ?? 0) || 0 : 0
            const sepisode = stype === 'tv' ? Number(s.episode ?? 0) || 0 : 0
            return env.DB.prepare(
              `UPDATE stream_requests SET resolved_at = datetime('now')
               WHERE tmdb_id = ? AND media_type = ? AND season = ? AND episode = ?
                 AND resolved_at IS NULL`,
            ).bind(Number(s.tmdbId), stype, sseason, sepisode)
          }),
        )
      }
      await recomputeStates(env)
      await recomputeBackendStates(env)
      return json({
        ok: true,
        runner: body?.runner ?? 'unknown',
        accepted: valid.length,
        passed: valid.filter((r) => r.ok === true).length,
        backends_accepted: validBackends.length,
        backends_passed: validBackends.filter((r) => r.ok === true).length,
        capabilities_accepted: validCaps.length,
        // Streams were being ingested invisibly: the response reported provider/backend counts
        // only, so a run that resolved nothing for home rows looked identical to one that did.
        // Report all three numbers the runner needs to tell those apart:
        //   streams_accepted      - rows written to stream_cache
        //   streams_portable      - of those, ones a client can actually play (portable = 1)
        //   streams_mark_resolved - requests this run was able to answer
        streams_accepted: validStreams.length,
        streams_portable: validStreams.filter(
          (s) =>
            s.portable !== false &&
            String(s.backend ?? '') !== 'vixsrc' &&
            String(s.backend ?? '') !== 'vidfast',
        ).length,
        streams_mark_resolved: servableStreams.length,
        // Ladder rows are how many rungs were stored this run; a run that resolved streams
        // but stored no rungs means the master parse failed, which must be visible.
        variants_accepted: validVariants.length,
        origins_accepted: validOrigins.length,
      })
    }

    // Ladder backfill: cached portable URLs whose master has never been parsed. The probe
    // fetches these masters directly (no browser resolve), which is how a title that is
    // already covered gets a ladder without paying for a re-resolution.
    if (pathname === '/v1/ladders/pending') {
      const token = request.headers.get('x-ingest-token') ?? ''
      if (!env.INGEST_TOKEN || token !== env.INGEST_TOKEN) {
        return json({ error: 'unauthorized' }, 401)
      }
      const limit = Math.min(
        Math.max(Number(new URL(request.url).searchParams.get('limit') ?? '30') || 30, 1),
        60,
      )
      const { results } = await env.DB.prepare(
        `SELECT c.tmdb_id, c.media_type, c.season, c.episode, c.backend, c.url, c.referer
         FROM stream_cache c
         WHERE c.portable = 1 AND c.checked_at >= datetime('now', '-12 hours')
           AND NOT EXISTS (
             SELECT 1 FROM stream_variants v
             WHERE v.tmdb_id = c.tmdb_id AND v.media_type = c.media_type
               AND v.season = c.season AND v.episode = c.episode
               AND v.backend = c.backend
               AND v.checked_at >= datetime('now', '-12 hours')
           )
         ORDER BY c.checked_at DESC LIMIT ?`,
      )
        .bind(limit)
        .all<{
          tmdb_id: number
          media_type: string
          season: number
          episode: number
          backend: string
          url: string
          referer: string | null
        }>()
      return json({
        count: results.length,
        pending: results.map((r) => ({
          tmdbId: r.tmdb_id,
          type: r.media_type,
          season: r.season,
          episode: r.episode,
          backend: r.backend,
          url: r.url,
          referer: r.referer,
        })),
      })
    }

    // Allow the other POST routes (clients may request a title or a whole TV season) through.
    if (
      request.method !== 'GET' &&
      !(pathname === '/v1/request' && request.method === 'POST') &&
      !(pathname === '/v1/request/season' && request.method === 'POST') &&
      !(pathname === '/v1/resolve' && request.method === 'POST')
    ) {
      return json({ error: 'GET only' }, 405)
    }

    if (pathname === '/v1/registry') {
      const { results } = await env.DB.prepare('SELECT * FROM provider_state').all<StateRow>()
      const stateById = new Map(results.map((r) => [r.provider_id, r]))
      const backendRows = await env.DB.prepare('SELECT * FROM backend_state').all<{
        backend_id: string
        state: string
        score: number | null
        last_success_at: string | null
      }>()
      const backendById = new Map(backendRows.results.map((r) => [r.backend_id, r]))

      const providers = (registry as unknown as ProviderEntry[]).map((p) => {
        const s = stateById.get(p.id)
        const ownState = s?.state ?? 'unknown'
        const backend = p.backend ?? null
        const b = backend ? backendById.get(backend) : undefined
        const backendState = b?.state ?? (backend ? 'unknown' : undefined)
        const effective = combineStates(ownState, backendState)
        return {
          id: p.id,
          name: p.name,
          domains: p.domains,
          tier: p.tier,
          backend,
          backend_state: backendState ?? null,
          own_state: ownState,
          state: effective,
          score: s?.score ?? null,
          last_success_at: s?.last_success_at ?? null,
        }
      })

      const backends = backendRows.results.map((b) => ({
        id: b.backend_id,
        state: b.state,
        score: b.score,
        last_success_at: b.last_success_at,
        frontends: providers.filter((p) => p.backend === b.backend_id).map((p) => p.id),
      }))

      return json({
        schema: 2,
        count: providers.length,
        providers,
        backends,
        healthy: providers.filter((p) => p.state === 'green').length,
      })
    }

    if (pathname === '/v1/backends') {
      const rows = await env.DB.prepare(
        'SELECT * FROM backend_state ORDER BY backend_id',
      ).all<{ backend_id: string; state: string; score: number | null; last_success_at: string | null }>()
      const reg = registry as unknown as ProviderEntry[]
      return json({
        backends: rows.results.map((b) => ({
          ...b,
          frontends: reg.filter((p) => p.backend === b.backend_id).map((p) => p.id),
        })),
      })
    }

    // ---- client-facing API -------------------------------------------------
    // Catalog rows for the TV home screen. TMDB stays server-side; the app never sees a key.
    if (pathname === '/v1/rows') {
      const key = env.TMDB_API_KEY
      if (!key) return json({ error: 'TMDB_API_KEY not configured' }, 500)
      // Top 10 carries rank 1..10; New releases are current theatrical releases and carry the
      // NEW badge; the other rows badge NEW only for genuinely recent release dates.
      // With ?cap=pg|pg13 (kids/teen profile) the rows are rebuilt from TMDB discover filtered
      // by US certification, so restricted titles never reach the device.
      const capName = new URL(request.url).searchParams.get('cap')?.toLowerCase() ?? null
      const rule = capRule(capName)
      if (rule) {
        // Kids/teen rows. TMDB's certification.lte treats NR as <= PG (measured: Tagesschau NR,
        // 12 Angry Men NR slipped into ?cap=pg), so each list is built from EXACT certification
        // discover queries (8 subrequests total) — NR/unrated can never appear.
        const movieCerts = capName === 'pg13' ? ['G', 'PG', 'PG-13'] : ['G', 'PG']
        const tvCerts =
          capName === 'pg13'
            ? ['TV-Y', 'TV-Y7', 'TV-G', 'TV-PG', 'TV-14']
            : ['TV-Y', 'TV-Y7', 'TV-G', 'TV-PG']
        type DiscEntry = { item: ReturnType<typeof mapTmdbItem>; popularity: number; rating: number }
        const discover = async (kind: 'movie' | 'tv', params: string): Promise<DiscEntry[]> => {
          try {
            const res = await fetch(
              `https://api.themoviedb.org/3/discover/${kind}?api_key=${key}&language=en-US&page=1&include_adult=false&${params}`,
              { signal: AbortSignal.timeout(8000) },
            )
            if (!res.ok) return []
            const body = (await res.json()) as { results?: Array<Record<string, unknown>> }
            return (body.results ?? [])
              .map((r) => ({
                item: mapTmdbItem(r, kind),
                popularity: typeof r.popularity === 'number' ? r.popularity : 0,
                rating: typeof r.vote_average === 'number' ? r.vote_average : 0,
              }))
              .filter((x) => x.item.tmdbId > 0 && x.item.title.length > 0)
          } catch {
            return []
          }
        }
        const mergeEntries = (lists: DiscEntry[][], limit: number, byRating = false): DiscEntry[] => {
          const seen = new Set<number>()
          return lists
            .flat()
            .sort((a, b) => (byRating ? b.rating - a.rating || b.popularity - a.popularity : b.popularity - a.popularity))
            .filter((x) => {
              if (seen.has(x.item.tmdbId)) return false
              seen.add(x.item.tmdbId)
              return true
            })
            .slice(0, limit)
        }
        const [popMovies, topMovies, tvLists] = await Promise.all([
          Promise.all(
            movieCerts.map((c) =>
              discover(
                'movie',
                `sort_by=popularity.desc&certification_country=US&certification=${encodeURIComponent(c)}&vote_count.gte=50`,
              ),
            ),
          ),
          Promise.all(
            movieCerts.map((c) =>
              discover(
                'movie',
                `sort_by=vote_average.desc&certification_country=US&certification=${encodeURIComponent(c)}&vote_count.gte=500`,
              ),
            ),
          ),
          Promise.all(
            tvCerts.map((c) =>
              discover(
                'tv',
                `sort_by=popularity.desc&certification_country=US&certification=${encodeURIComponent(c)}&vote_count.gte=20`,
              ),
            ),
          ),
        ])
        const popCandidates = mergeEntries(popMovies, 14)
        const topRatedCandidates = mergeEntries(topMovies, 12, true)
        const tvCandidates = mergeEntries(tvLists, 12)
        // Verify each candidate with the same fail-closed US-cert rule the client uses: TMDB's
        // discover exact-cert index can disagree with the title's primary US cert (measured:
        // Grave of the Fireflies / tmdb 12477 came back from certification=PG but is NR in
        // release_dates). 8-10 discover + <=38 cert calls stays under the Worker subrequest limit.
        const verified = new Map<string, boolean>()
        const uniqueCandidates = new Map<string, DiscEntry>()
        for (const e of [...popCandidates, ...topRatedCandidates, ...tvCandidates]) {
          uniqueCandidates.set(`${e.item.type}:${e.item.tmdbId}`, e)
        }
        const candList = [...uniqueCandidates.entries()].slice(0, 38)
        for (let i = 0; i < candList.length; i += 16) {
          const batch = candList.slice(i, i + 16)
          await Promise.all(
            batch.map(async ([k, e]) => {
              const cert = await fetchCert(key, e.item.type, e.item.tmdbId)
              verified.set(k, certAllowed(cert, e.item.type, rule))
            }),
          )
        }
        const keep = (e: DiscEntry) => verified.get(`${e.item.type}:${e.item.tmdbId}`) === true
        const popularMovies = popCandidates.filter(keep).slice(0, 12).map((x) => x.item)
        const rows = [
          {
            id: 'top10',
            title: 'Top 10 for kids',
            items: popularMovies.slice(0, 10).map((it, idx) => ({ ...it, rank: idx + 1 })),
          },
          { id: 'kids-movies', title: 'Kids movies', items: popularMovies },
          { id: 'kids-series', title: 'Kids series', items: tvCandidates.filter(keep).map((x) => x.item) },
          { id: 'family-top-rated', title: 'Family top rated', items: topRatedCandidates.filter(keep).map((x) => x.item) },
        ]
        return json({ rows: rows.filter((r) => r.items.length > 0) })
      }
      const rowsSpec = [
        { id: 'top10', title: 'Top 10 this week', path: '/trending/all/week' },
        { id: 'new-releases', title: 'New releases', path: '/movie/now_playing' },
        { id: 'popular-movies', title: 'Popular movies', path: '/movie/popular' },
        { id: 'top-rated', title: 'Top rated', path: '/movie/top_rated' },
        { id: 'popular-tv', title: 'Popular series', path: '/tv/popular' },
      ]
      const rows = await Promise.all(
        rowsSpec.map(async (spec) => {
          try {
            const res = await fetch(
              `https://api.themoviedb.org/3${spec.path}?api_key=${key}&language=en-US&page=1`,
              { signal: AbortSignal.timeout(8000) },
            )
            if (!res.ok) return { id: spec.id, title: spec.title, items: [] }
            const body = (await res.json()) as { results?: Array<Record<string, unknown>> }
            const limit = spec.id === 'top10' ? 10 : 20
            const defaultType = spec.path.includes('/tv/') ? 'tv' : 'movie'
            const items = (body.results ?? [])
              .filter((r) => r && r.media_type !== 'person')
              .map((r) => mapTmdbItem(r, defaultType))
              .filter((it) => it.tmdbId > 0 && it.title.length > 0)
              .slice(0, limit)
              .map((it, idx) => ({
                ...it,
                ...(spec.id === 'top10' ? { rank: idx + 1 } : {}),
                ...(spec.id === 'new-releases' ? { isNew: true } : {}),
              }))
            return { id: spec.id, title: spec.title, items }
          } catch {
            return { id: spec.id, title: spec.title, items: [] }
          }
        }),
      )
      return json({ rows: rows.filter((r) => r.items.length > 0) })
    }

    /**
     * Coverage: how much of what the TV actually shows can play NATIVELY from the cache right
     * now. This replaces the manual "sweep 14 home-row titles through every backend" script:
     * it compares the live catalogue against portable cache rows (vixsrc rows are excluded
     * because their tokens are IP-bound - the app mints those on the device).
     *
     * ?perRow=12 keeps the TMDB cost low; ?detail=1 adds the covered list.
     */
    if (pathname === '/v1/coverage') {
      const params = new URL(request.url).searchParams
      const perRow = Math.min(Math.max(Number(params.get('perRow') ?? '12') || 12, 1), 20)
      const detail = params.get('detail') === '1'
      const catalog = await fetchCatalog(env, perRow)
      if (catalog.length === 0) return json({ error: 'catalogue unavailable (TMDB)' }, 502)

      const { results: cacheRows } = await env.DB.prepare(
        `SELECT tmdb_id, media_type, backend FROM stream_cache
         WHERE portable = 1 AND checked_at >= datetime('now', '-12 hours')`,
      ).all<{ tmdb_id: number; media_type: string; backend: string }>()

      const byTitle = new Map<string, Set<string>>()
      for (const row of cacheRows) {
        const key = `${row.media_type}:${row.tmdb_id}`
        const backends = byTitle.get(key) ?? new Set<string>()
        backends.add(row.backend)
        byTitle.set(key, backends)
      }

      // Titles a backend HAS but whose URL cannot be cached (IP-bound: vixsrc). The app mints
      // its own token on the device, so these are playable for the user even though they are
      // not "covered" by stream_cache.
      const { results: capRows } = await env.DB.prepare(
        `SELECT tmdb_id, media_type, backend FROM title_capability
         WHERE available = 1 AND checked_at >= datetime('now', '-7 days')`,
      ).all<{ tmdb_id: number; media_type: string; backend: string }>()
      const capsByTitle = new Map<string, Set<string>>()
      for (const row of capRows) {
        const key = `${row.media_type}:${row.tmdb_id}`
        const set = capsByTitle.get(key) ?? new Set<string>()
        set.add(row.backend)
        capsByTitle.set(key, set)
      }

      const covered: Array<CatalogTitle & { backends: string[] }> = []
      const deviceOnly: Array<CatalogTitle & { backends: string[] }> = []
      const missing: CatalogTitle[] = []
      const unreleased: CatalogTitle[] = []
      for (const item of catalog) {
        const key = `${item.type}:${item.tmdbId}`
        // A title that has not been released cannot be covered by anyone, so it is neither a
        // resolver failure nor a gap. Checked first so it never lands in `missing`.
        if (item.unreleased && !byTitle.has(key)) {
          unreleased.push(item)
          continue
        }
        const backends = byTitle.get(key)
        if (backends && backends.size > 0) {
          covered.push({ ...item, backends: [...backends].sort() })
          continue
        }
        const caps = capsByTitle.get(key)
        if (caps && caps.size > 0) {
          deviceOnly.push({ ...item, backends: [...caps].sort() })
        } else {
          missing.push(item)
        }
      }

      // Redundancy measured over the WHOLE portable cache, not just the home rows. The home-row
      // number can read 0 while the cache holds genuine multi-source titles, because the rows
      // rotate and the backend canaries are not on them: 2026-12-05, tmdb 603 had two portable
      // backends in D1 while /v1/coverage reported multiSource 0. Reporting both makes the
      // difference visible instead of looking like no redundancy exists anywhere.
      const cacheWideTitles = byTitle.size
      // Distinct BACKENDS per title, not row count: TV has one row per episode, so counting rows
      // would call a single-backend series "multi-source" just for having several episodes.
      const cacheWideMulti = [...byTitle.values()].filter((set) => set.size > 1).length

      // Quality coverage (P0): how many of the visible catalogue have a stored 1080p /
      // 2160p rung. This is the number that makes "guarantee" measurable; `coveragePct`
      // alone cannot tell a 720p-only title from a 4K one.
      const { results: ladderRows } = await env.DB.prepare(
        `SELECT tmdb_id, media_type, MAX(standard_rung) AS rung
         FROM stream_variants
         WHERE checked_at >= datetime('now', '-12 hours')
           AND source_tier = 'measured'
           AND kbps >= CASE standard_rung
               WHEN 2160 THEN 10000 WHEN 1440 THEN 6000 WHEN 1080 THEN 2500
               WHEN 720 THEN 800 ELSE 0 END
         GROUP BY tmdb_id, media_type`,
      ).all<{ tmdb_id: number; media_type: string; rung: number }>()
      const rungByTitle = new Map<string, number>()
      for (const row of ladderRows) {
        rungByTitle.set(`${row.media_type}:${row.tmdb_id}`, row.rung)
      }
      let with1080 = 0
      let with2160 = 0
      for (const item of catalog) {
        const rung = rungByTitle.get(`${item.type}:${item.tmdbId}`) ?? 0
        if (rung >= 1080) with1080++
        if (rung >= 2160) with2160++
      }

      const perBackend: Record<string, number> = {}
      for (const item of covered) {
        for (const backend of item.backends) perBackend[backend] = (perBackend[backend] ?? 0) + 1
      }

      // Denominators that exclude titles which cannot exist yet, so a scheduled release does not
      // read as a resolver miss.
      const resolvable = catalog.length - unreleased.length

      return json({
        generatedAt: new Date().toISOString(),
        source: `home rows (TMDB, ${perRow}/row) vs portable stream_cache (12h)`,
        note:
          'Engine-served coverage. The client can also mint a vixsrc token from its own IP ' +
          '(app VixsrcDirect), so on-device coverage is higher than this number. vixsrc and ' +
          'vidfast URLs are IP-bound (403 for any other IP) and are never counted or served.',
        titles: catalog.length,
        covered: covered.length,
        // Playable without a cached URL (device mints its own token, e.g. vixsrc).
        deviceOnly: deviceOnly.length,
        // Nothing anywhere AND released: genuinely unavailable right now.
        missing: missing.length,
        // Not out yet (release_date / first_air_date in the future). Cannot be covered by anyone,
        // so it is reported separately instead of inflating `missing`.
        unreleased: unreleased.length,
        // Denominators excluding titles that cannot exist yet.
        resolvableTitles: resolvable,
        // Engine-cache coverage over released titles only.
        coveragePct: resolvable
          ? Math.round((covered.length / resolvable) * 1000) / 10
          : 0,
        // Same, including titles the device can mint itself.
        playablePct: resolvable
          ? Math.round(((covered.length + deviceOnly.length) / resolvable) * 1000) / 10
          : 0,
        // Titles with a second source ON THE HOME ROWS: what makes failover real for what the
        // user is looking at right now.
        multiSource: covered.filter((item) => item.backends.length > 1).length,
        // Redundancy over the WHOLE 12h portable cache. Differs from `multiSource` because the
        // home rows rotate and the backend canaries are not on them, so a canary-resolved
        // two-source title is invisible to the home-row number.
        multiSourceCacheWide: cacheWideMulti,
        cacheWideTitles,
        // Ladder coverage of the SAME catalogue. `ladderTitles` is how many titles have
        // any stored rung at all, so a 0 here means "never probed", not "720p only".
        ladderTitles: rungByTitle.size,
        with1080Titles: with1080,
        with2160Titles: with2160,
        q1080Pct: resolvable ? Math.round((with1080 / resolvable) * 1000) / 10 : 0,
        q2160Pct: resolvable ? Math.round((with2160 / resolvable) * 1000) / 10 : 0,
        perBackend,
        missingTitles: missing,
        unreleasedTitles: unreleased,
        ...(detail ? { coveredTitles: covered, deviceOnlyTitles: deviceOnly } : {}),
      })
    }

    // TV shape for the episode picker: which seasons exist and how many episodes each has.
    if (pathname === '/v1/tv') {
      const key = env.TMDB_API_KEY
      if (!key) return json({ error: 'TMDB_API_KEY not configured' }, 500)
      const id = Number(new URL(request.url).searchParams.get('id'))
      if (!Number.isFinite(id) || id <= 0) return json({ error: 'id required' }, 400)
      try {
        const res = await fetch(
          `https://api.themoviedb.org/3/tv/${id}?api_key=${key}&language=en-US`,
          { signal: AbortSignal.timeout(8000) },
        )
        if (!res.ok) return json({ error: `tmdb ${res.status}` }, 502)
        const body = (await res.json()) as {
          name?: string
          number_of_seasons?: number
          seasons?: Array<{ season_number?: number; episode_count?: number; name?: string }>
        }
        const seasons = (body.seasons ?? [])
          .filter((x) => typeof x.season_number === 'number' && (x.season_number ?? 0) > 0)
          .map((x) => ({ n: x.season_number as number, episodes: x.episode_count ?? 0, name: x.name ?? '' }))
        return json({ tmdbId: id, name: body.name ?? '', seasons })
      } catch (err) {
        return json({ error: String(err).slice(0, 120) }, 502)
      }
    }

    // Season episodes for the detail shelf: names, runtimes and air dates from TMDB. The TV
    // shape above only carries season counts; the detail page needs the actual episodes.
    if (pathname === '/v1/season') {
      const key = env.TMDB_API_KEY
      if (!key) return json({ error: 'TMDB_API_KEY not configured' }, 500)
      const params = new URL(request.url).searchParams
      const id = Number(params.get('id'))
      const season = Number(params.get('season'))
      if (!Number.isFinite(id) || id <= 0 || !Number.isFinite(season) || season < 0) {
        return json({ error: 'id and season required' }, 400)
      }
      try {
        const res = await fetch(
          `https://api.themoviedb.org/3/tv/${id}/season/${season}?api_key=${key}&language=en-US`,
          { signal: AbortSignal.timeout(8000) },
        )
        if (!res.ok) return json({ error: `tmdb ${res.status}` }, 502)
        const body = (await res.json()) as {
          name?: string
          episodes?: Array<{
            episode_number?: number
            name?: string
            runtime?: number | null
            air_date?: string | null
            overview?: string
            still_path?: string | null
          }>
        }
        const episodes = (body.episodes ?? [])
          .filter((e) => typeof e.episode_number === 'number')
          .map((e) => ({
            n: e.episode_number as number,
            name: e.name ?? '',
            runtime: e.runtime ?? 0,
            airDate: e.air_date ?? '',
            overview: (e.overview ?? '').slice(0, 400),
            still: e.still_path ? `https://image.tmdb.org/t/p/w300${e.still_path}` : null,
          }))
        return json({ tmdbId: id, season, name: body.name ?? '', episodes })
      } catch (err) {
        return json({ error: String(err).slice(0, 120) }, 502)
      }
    }

    // Detail enrichment: cast, genres, certification, runtime, trailer and "More like this" in
    // ONE TMDB request via append_to_response. Nothing here is invented — TMDB data only, and
    // the client omits empty sections instead of rendering placeholder rows.
    if (pathname === '/v1/detail') {
      const key = env.TMDB_API_KEY
      if (!key) return json({ error: 'TMDB_API_KEY not configured' }, 500)
      const params = new URL(request.url).searchParams
      const id = Number(params.get('id'))
      const type = params.get('type') === 'tv' ? 'tv' : 'movie'
      if (!Number.isFinite(id) || id <= 0) return json({ error: 'id required' }, 400)
      try {
        const append =
          type === 'movie'
            ? 'credits,videos,recommendations,similar,release_dates'
            : 'credits,videos,recommendations,similar,content_ratings'
        const res = await fetch(
          `https://api.themoviedb.org/3/${type}/${id}?api_key=${key}&language=en-US&append_to_response=${append}`,
          { signal: AbortSignal.timeout(9000) },
        )
        if (!res.ok) return json({ error: `tmdb ${res.status}` }, 502)
        const body = (await res.json()) as Record<string, unknown>

        const genres = Array.isArray(body.genres)
          ? (body.genres as Array<{ name?: string }>)
              .map((g) => g.name)
              .filter((n): n is string => typeof n === 'string' && n.length > 0)
              .slice(0, 4)
          : []

        let certification: string | null = null
        if (type === 'movie') {
          type ReleaseDateEntry = { iso_3166_1?: string; release_dates?: Array<{ certification?: string }> }
          const rd = ((body.release_dates as { results?: ReleaseDateEntry[] } | undefined)?.results) ?? []
          const pick = (x: ReleaseDateEntry | undefined) =>
            (x?.release_dates ?? []).map((d) => (d.certification ?? '').trim()).find((c) => c.length > 0) ?? null
          certification = pick(rd.find((x) => x.iso_3166_1 === 'US')) ?? rd.map(pick).find((c) => !!c) ?? null
        } else {
          type ContentRatings = { results?: Array<{ iso_3166_1?: string; rating?: string }> }
          const cr = (body.content_ratings as ContentRatings | undefined)?.results ?? []
          const us = cr.find((x) => x.iso_3166_1 === 'US' && (x.rating ?? '').trim().length > 0)
          const any = cr.find((x) => (x.rating ?? '').trim().length > 0)
          certification = (us?.rating ?? any?.rating ?? '').trim() || null
        }

        const runtime =
          type === 'movie'
            ? typeof body.runtime === 'number' && body.runtime > 0
              ? body.runtime
              : null
            : Array.isArray(body.episode_run_time) && typeof body.episode_run_time[0] === 'number'
              ? (body.episode_run_time[0] as number)
              : null

        type CastRaw = { cast?: Array<Record<string, unknown>> }
        // Detail shows the top-billed cast in one focusable horizontal row (D-pad scrolls through
        // all of them); 15 keeps the payload tiny (~2 KB of names/characters/w185 URLs).
        const DETAIL_CAST_LIMIT = 15
        const cast = (((body.credits as CastRaw | undefined)?.cast) ?? [])
          .slice(0, DETAIL_CAST_LIMIT)
          .map((c) => ({
            name: String(c.name ?? ''),
            character: String(c.character ?? ''),
            profile: c.profile_path ? `https://image.tmdb.org/t/p/w185${c.profile_path}` : null,
          }))
          .filter((c) => c.name.length > 0)

        type VideosRaw = { results?: Array<Record<string, unknown>> }
        const yt = (((body.videos as VideosRaw | undefined)?.results) ?? []).filter(
          (v) => v.site === 'YouTube' && typeof v.key === 'string',
        )
        const pickVideo =
          yt.find((v) => v.type === 'Trailer' && v.official === true) ??
          yt.find((v) => v.type === 'Trailer') ??
          yt.find((v) => v.type === 'Teaser') ??
          null
        const trailer = pickVideo
          ? { key: String(pickVideo.key), name: String(pickVideo.name ?? 'Trailer') }
          : null

        type ListRaw = { results?: Array<Record<string, unknown>> }
        const seen = new Set<number>([id])
        const similar: Array<ReturnType<typeof mapTmdbItem>> = []
        for (const list of [
          (body.recommendations as ListRaw | undefined)?.results ?? [],
          (body.similar as ListRaw | undefined)?.results ?? [],
        ]) {
          for (const r of list) {
            const rid = Number(r.id)
            if (!Number.isFinite(rid) || rid <= 0 || seen.has(rid) || !r.poster_path) continue
            seen.add(rid)
            similar.push(mapTmdbItem(r, type))
            if (similar.length >= 12) break
          }
          if (similar.length >= 12) break
        }
        // Kids/teen profile: "More like this" must not surface titles above the cap.
        const capRuleDetail = capRule(params.get('cap'))
        const similarOut = capRuleDetail
          ? await filterByCap(key, capRuleDetail, similar, 12)
          : similar
        return json({ tmdbId: id, type, genres, certification, runtime, cast, trailer, similar: similarOut })
      } catch (err) {
        return json({ error: String(err).slice(0, 120) }, 502)
      }
    }

    // "Because you watched X": recommendations for the device's most recent Continue Watching
    // title. The device sends only type + tmdb id (no history, no identity); the row is omitted
    // when TMDB has no recommendations, so Home never shows an empty placeholder.
    if (pathname === '/v1/for-you') {
      const key = env.TMDB_API_KEY
      if (!key) return json({ error: 'TMDB_API_KEY not configured' }, 500)
      const params = new URL(request.url).searchParams
      const id = Number(params.get('id'))
      const type = params.get('type') === 'tv' ? 'tv' : 'movie'
      if (!Number.isFinite(id) || id <= 0) return json({ error: 'id required' }, 400)
      try {
        const res = await fetch(
          `https://api.themoviedb.org/3/${type}/${id}?api_key=${key}&language=en-US&append_to_response=recommendations,similar`,
          { signal: AbortSignal.timeout(8000) },
        )
        if (!res.ok) return json({ error: `tmdb ${res.status}` }, 502)
        const body = (await res.json()) as Record<string, unknown>
        const seedTitle = String(body.title ?? body.name ?? '').trim()
        type ListRaw = { results?: Array<Record<string, unknown>> }
        const seen = new Set<number>([id])
        const items: Array<ReturnType<typeof mapTmdbItem>> = []
        for (const list of [
          (body.recommendations as ListRaw | undefined)?.results ?? [],
          (body.similar as ListRaw | undefined)?.results ?? [],
        ]) {
          for (const r of list) {
            const rid = Number(r.id)
            if (!Number.isFinite(rid) || rid <= 0 || seen.has(rid) || !r.poster_path) continue
            seen.add(rid)
            items.push(mapTmdbItem(r, type))
            if (items.length >= 16) break
          }
          if (items.length >= 16) break
        }
        const capRuleRecs = capRule(params.get('cap'))
        const itemsOut = capRuleRecs ? await filterByCap(key, capRuleRecs, items, 12) : items
        if (!seedTitle || itemsOut.length === 0) return json({ row: null })
        return json({ row: { id: 'for-you', title: `Because you watched ${seedTitle}`, items: itemsOut } })
      } catch (err) {
        return json({ error: String(err).slice(0, 120) }, 502)
      }
    }

    // Search: proxy the provider search that works from Workers (7movies).
    if (pathname === '/v1/search') {
      const searchParams = new URL(request.url).searchParams
      const q = searchParams.get('q')?.trim() ?? ''
      const capRuleSearch = capRule(searchParams.get('cap'))
      if (q.length < 2) return json({ error: 'q required (min 2 chars)' }, 400)
      try {
        type SearchItem = {
          tmdbId: number
          title: string
          year: string | null
          type: string
          rating: number | null
          poster: string | null
          description: string | null
          popularity?: number
        }
        // Two sources in parallel: the aggregator upstream (its own catalogue) and TMDB
        // multi-search. The upstream alone missed the canonical title: "game of thrones" returned
        // 12 documentaries/specials and not the 2011 series (tmdb 1399), so the app listed
        // spinoffs first and could not open the show (measured 2026-12-14).
        const key = env.TMDB_API_KEY
        const upstreamP: Promise<SearchItem[]> = fetch(
          `https://7movies.ws/api/search?q=${encodeURIComponent(q)}`,
          {
            headers: { 'User-Agent': BROWSER_UA, Accept: 'application/json' },
            signal: AbortSignal.timeout(10_000),
          },
        ).then(async (res): Promise<SearchItem[]> => {
          if (!res.ok) throw new Error(`upstream ${res.status}`)
          const body = (await res.json()) as { results?: Array<Record<string, unknown>> }
          return (body.results ?? []).slice(0, 40).map((r) => ({
            tmdbId: Number(r.id),
            title: String(r.title ?? r.name ?? ''),
            year: r.year == null ? null : String(r.year),
            type: String(r.mediaType ?? 'movie'),
            rating: (r.rating as number | null) ?? null,
            poster: (r.poster as string | null) ?? null,
            description: (r.description as string | null) ?? null,
          }))
        }).catch(() => [] as SearchItem[])

        const tmdbP: Promise<SearchItem[]> = key
          ? fetch(
              `https://api.themoviedb.org/3/search/multi?api_key=${key}&language=en-US&include_adult=false&page=1&query=${encodeURIComponent(q)}`,
              { signal: AbortSignal.timeout(8000) },
            ).then(async (res): Promise<SearchItem[]> => {
              if (!res.ok) return []
              const body = (await res.json()) as { results?: Array<Record<string, unknown>> }
              return (body.results ?? [])
                .filter((r) => r.media_type === 'movie' || r.media_type === 'tv')
                .map((r) => {
                  const date = String(r.release_date ?? r.first_air_date ?? '')
                  return {
                    tmdbId: Number(r.id),
                    title: String(r.title ?? r.name ?? ''),
                    year: date ? date.slice(0, 4) : null,
                    type: String(r.media_type),
                    rating: typeof r.vote_average === 'number' ? r.vote_average : null,
                    poster: r.poster_path ? `https://image.tmdb.org/t/p/w780${r.poster_path}` : null,
                    description: (r.overview as string) || null,
                    popularity: typeof r.popularity === 'number' ? r.popularity : 0,
                  }
                })
            }).catch(() => [] as SearchItem[])
          : Promise.resolve([] as SearchItem[])

        const [upstream, tmdb] = await Promise.all([upstreamP, tmdbP])
        if (!upstream.length && !tmdb.length && !key) return json({ error: 'upstream empty' }, 502)

        // Merge on tmdbId+type: TMDB is canonical, upstream fills anything it lacks.
        const merged = new Map<string, SearchItem>()
        for (const it of [...tmdb, ...upstream]) {
          if (!Number.isFinite(it.tmdbId) || it.tmdbId <= 0) continue
          const k = `${it.type}:${it.tmdbId}`
          const prev = merged.get(k)
          if (!prev) {
            merged.set(k, it)
            continue
          }
          merged.set(k, {
            ...prev,
            poster: prev.poster ?? it.poster,
            description: prev.description ?? it.description,
            rating: prev.rating ?? it.rating,
            year: prev.year ?? it.year,
            popularity: Math.max(prev.popularity ?? 0, it.popularity ?? 0),
          })
        }

        // Relevance: exact normalized title first, then prefix, then contains, then the rest;
        // popularity and rating break ties so the canonical series/film leads its spinoffs.
        const norm = (s: string) =>
          s.toLowerCase().normalize('NFKD').replace(/[^a-z0-9 ]+/g, ' ').replace(/\s+/g, ' ').trim()
        const nq = norm(q)
        const tierOf = (it: SearchItem): number => {
          const nt = norm(it.title)
          if (nt === nq) return 0
          if (nt.startsWith(nq)) return 1
          if (nt.includes(nq)) return 2
          return 3
        }
        const sorted = [...merged.values()]
          .sort((a, b) => {
            const ta = tierOf(a)
            const tb = tierOf(b)
            if (ta !== tb) return ta - tb
            const pa = a.popularity ?? 0
            const pb = b.popularity ?? 0
            if (pa !== pb) return pb - pa
            const ra = a.rating ?? 0
            const rb = b.rating ?? 0
            if (ra !== rb) return rb - ra
            return String(b.year ?? '').localeCompare(String(a.year ?? ''))
          })
          .slice(0, 40)
        // Kids/teen profile: keep only titles whose TMDB certification is inside the cap. Check
        // at most 28 candidates (1 search + 1 upstream + 28 cert calls stays under the Worker
        // subrequest limit) and return up to 20 allowed results.
        const items = capRuleSearch
          ? await filterByCap(key ?? '', capRuleSearch, sorted.slice(0, 28), 20)
          : sorted
        return json({ query: q, count: items.length, items })
      } catch (err) {
        return json({ error: String(err).slice(0, 120) }, 502)
      }
    }

    // Intro/recap/outro timestamps for the player's Skip Intro and credits-time Next Episode
    // controls. TMDB id in (the app's id), IntroDB behind the scenes; cached in D1.
    if (pathname === '/v1/intro') {
      const params = new URL(request.url).searchParams
      const tmdb = Number(params.get('tmdb'))
      const type = params.get('type') === 'tv' ? 'tv' : 'movie'
      const season = type === 'tv' ? Number(params.get('season') ?? '1') || 1 : 0
      const episode = type === 'tv' ? Number(params.get('episode') ?? '1') || 1 : 0
      if (!Number.isFinite(tmdb) || tmdb <= 0) return json({ error: 'tmdb required' }, 400)

      const row = await env.DB.prepare(
        `SELECT payload, checked_at FROM intro_cache
          WHERE tmdb_id = ? AND media_type = ? AND season = ? AND episode = ?`,
      )
        .bind(tmdb, type, season, episode)
        .first<{ payload: string; checked_at: string }>()
      if (row) {
        const checked = Date.parse(row.checked_at.replace(' ', 'T') + 'Z')
        if (Number.isFinite(checked) && Date.now() - checked < INTRO_TTL_MS) {
          try {
            return json(JSON.parse(row.payload))
          } catch {
            // corrupt cache row: fall through and refetch
          }
        }
      }

      const payload = await fetchIntro(env, tmdb, type, season, episode)
      await env.DB.prepare(
        `INSERT INTO intro_cache (tmdb_id, media_type, season, episode, payload, checked_at)
         VALUES (?, ?, ?, ?, ?, datetime('now'))
         ON CONFLICT(tmdb_id, media_type, season, episode)
         DO UPDATE SET payload = excluded.payload, checked_at = excluded.checked_at`,
      )
        .bind(tmdb, type, season, episode, JSON.stringify(payload))
        .run()
      return json(payload)
    }

    // Compact per-episode cache status for one selected TV season. The client polls this once
    // per few seconds after POST /v1/request/season instead of hitting /v1/play N times.
    // "top" mirrors /v1/play's primary-backend ladder (latest live cache row's backend).
    if (pathname === '/v1/season-status') {
      const params = new URL(request.url).searchParams
      const id = Number(params.get('id'))
      if (!Number.isFinite(id) || id <= 0) return json({ error: 'id (tmdb) required' }, 400)
      const season = Math.max(1, Number(params.get('season') ?? '1') || 1)
      const rawEpisodes = (params.get('episodes') ?? '')
        .split(',')
        .map((s) => Number(s.trim()))
        .filter((n) => Number.isInteger(n) && n > 0 && n <= 200)
      const episodes = Array.from(new Set(rawEpisodes)).sort((a, b) => a - b).slice(0, 100)
      if (episodes.length === 0) return json({ error: 'episodes required' }, 400)
      const placeholders = episodes.map(() => '?').join(',')
      const { results: cacheRows } = await env.DB.prepare(
        `SELECT episode, backend, url, referer FROM stream_cache
         WHERE tmdb_id = ? AND media_type = 'tv' AND season = ? AND episode IN (${placeholders})
           AND portable = 1 AND checked_at >= datetime('now', '-12 hours')
         ORDER BY checked_at DESC`,
      )
        .bind(id, season, ...episodes)
        .all<{ episode: number; backend: string; url: string; referer: string | null }>()
      const loadVariants = () =>
        env.DB.prepare(
          `SELECT episode, backend, standard_rung FROM stream_variants
           WHERE tmdb_id = ? AND media_type = 'tv' AND season = ? AND episode IN (${placeholders})
             AND checked_at >= datetime('now', '-12 hours')`,
        )
          .bind(id, season, ...episodes)
          .all<{ episode: number; backend: string; standard_rung: number }>()
      let { results: variantRows } = await loadVariants()
      const rowsByEpisode = new Map<
        number,
        Array<{ backend: string; url: string; referer: string | null }>
      >()
      const primaryRow = new Map<number, { backend: string; url: string; referer: string | null }>()
      for (const c of cacheRows) {
        const ep = Number(c.episode)
        const row = { backend: c.backend, url: c.url, referer: c.referer }
        const list = rowsByEpisode.get(ep)
        if (list) list.push(row)
        else rowsByEpisode.set(ep, [row])
        // First row per episode is the latest checked_at (used for lazy ladder probing).
        if (!primaryRow.has(ep)) primaryRow.set(ep, row)
      }
      // Queue-only runner resolves land without ladder rows; parse missing masters lazily
      // (bounded per poll). Cached episodes we could not probe yet are omitted so the app
      // keeps them pending rather than latching "cached, 0p".
      const haveVariant = new Set(variantRows.map((v) => `${Number(v.episode)}|${v.backend}`))
      // Probe EVERY cached backend row lacking a ladder, not just the newest row per episode:
      // an older cached backend (e.g. vidrock 1080p) must get its real rung too or it would rank
      // as unknown/0 against a newer row.
      const toProbe: Array<
        [number, { backend: string; url: string; referer: string | null }]
      > = []
      for (const [ep, rows] of rowsByEpisode.entries()) {
        for (const row of rows) {
          if (!haveVariant.has(`${ep}|${row.backend}`)) toProbe.push([ep, row])
        }
      }
      const probed = new Set<number>()
      if (toProbe.length > 0) {
        await Promise.all(
          toProbe.slice(0, 24).map(async ([ep, row]) => {
            await probeLadderForCacheRow(env, {
              tmdb_id: id,
              media_type: 'tv',
              season,
              episode: ep,
              backend: row.backend,
              url: row.url,
              referer: row.referer,
            })
            probed.add(ep)
          }),
        )
        ;({ results: variantRows } = await loadVariants())
      }
      const variantTop = new Map<string, number>()
      for (const v of variantRows) {
        const key = `${Number(v.episode)}|${v.backend}`
        const rung = Number(v.standard_rung) || 0
        if (rung > (variantTop.get(key) ?? 0)) variantTop.set(key, rung)
      }
      // Pick the cached backend with the highest measured rung for each episode (ties keep the
      // newest cached row). The old "first row is primary" rule ignored a better backend.
      const primaryBackend = new Map<number, string>()
      const topByEpisode = new Map<number, number>()
      for (const [ep, rows] of rowsByEpisode.entries()) {
        let best = rows[0]
        let bestTop = variantTop.get(`${ep}|${best.backend}`) ?? 0
        for (const row of rows.slice(1)) {
          const top = variantTop.get(`${ep}|${row.backend}`) ?? 0
          if (top > bestTop) {
            best = row
            bestTop = top
          }
        }
        primaryBackend.set(ep, best.backend)
        topByEpisode.set(ep, bestTop)
      }
      return json({
        type: 'tv',
        tmdbId: id,
        season,
        episodes: episodes
          .filter((episode) => {
            const backend = primaryBackend.get(episode)
            if (backend === undefined) return true
            return haveVariant.has(`${episode}|${backend}`) || probed.has(episode)
          })
          .map((episode) => {
            const backend = primaryBackend.get(episode) ?? null
            return {
              episode,
              cached: backend !== null,
              top: topByEpisode.get(episode) ?? 0,
              backend,
            }
          }),
      })
    }

    // Play target: which backend/embed to hand the player, gated on health.
    if (pathname === '/v1/play') {
      const params = new URL(request.url).searchParams
      const type = params.get('type') === 'tv' ? 'tv' : 'movie'
      const id = Number(params.get('id'))
      if (!Number.isFinite(id) || id <= 0) return json({ error: 'id (tmdb) required' }, 400)
      const season = Number(params.get('season') ?? '1') || 1
      const episode = Number(params.get('episode') ?? '1') || 1

      const reg = registry as unknown as ProviderEntry[]
      const { results: states } = await env.DB.prepare('SELECT * FROM provider_state').all<StateRow>()
      const { results: bstates } = await env.DB.prepare(
        'SELECT * FROM backend_state',
      ).all<{ backend_id: string; state: string }>()
      const stateById = new Map(states.map((s) => [s.provider_id, s.state]))
      const backendState = new Map(bstates.map((b) => [b.backend_id, b.state]))

      const qs = new URLSearchParams({
        type,
        id: String(id),
        source: '0',
        provider: '',
        mobileSheets: 'false',
        fs: 'parent',
        hide: 'episodes',
        exit: '1',
        seek: '10',
        autonext: '1',
        autoskip: '0',
        waitForGrant: '0',
        attempt: '0',
        shell: '1',
      })
      if (type === 'tv') {
        qs.set('season', String(season))
        qs.set('episode', String(episode))
      }

      const options = reg
        .filter((p) => p.backend)
        .map((p) => {
          const own = stateById.get(p.id) ?? 'unknown'
          const b = p.backend ? (backendState.get(p.backend) ?? 'unknown') : 'unknown'
          const effective = combineStates(own, b)
          return {
            provider: p.id,
            backend: p.backend,
            state: effective,
            playable: effective === 'green' || effective === 'yellow',
            embedUrl: `https://embed.vidrift.net/embed2/play#${qs.toString()}`,
          }
        })
        .sort((a, b) => (a.state === 'green' ? -1 : 1) - (b.state === 'green' ? -1 : 1))

      // Prefer a cached HLS URL: it lets the client play natively with Media3 (no WebView).
      // The cache is keyed per episode for TV (a show's S1E1 URL does not serve S2E3), and
      // movies use the 0/0 sentinel.
      const cacheSeason = type === 'tv' ? season : 0
      const cacheEpisode = type === 'tv' ? episode : 0
      const { results: cached } = await env.DB.prepare(
        `SELECT backend, url, referer FROM stream_cache
         WHERE tmdb_id = ? AND media_type = ? AND season = ? AND episode = ?
           AND portable = 1 AND checked_at >= datetime('now', '-12 hours')
         ORDER BY checked_at DESC LIMIT 5`,
      )
        .bind(id, type, cacheSeason, cacheEpisode)
        .all<{ backend: string; url: string; referer: string | null }>()

      const REFERERS = BACKEND_REFERERS
      const ORIGIN_HEADERS = BACKEND_ORIGIN_HEADERS

      // Play-time failover: hand the client every cached backend, best-rung first, so it can try
      // the next one natively instead of dropping to the WebView player. Ranking happens after
      // ladders load (below); cached[0] is only the newest row, not necessarily the best source.
      const candidateBase = cached.map((c) => {
        const originHeaders = ORIGIN_HEADERS[c.backend]
        return {
          backend: c.backend,
          url: c.url,
          referer: c.referer ?? REFERERS[c.backend] ?? 'https://embed.vidrift.net/',
          mimeType:
            c.url.toLowerCase().includes('.m3u8') || c.backend === 'vixsrc'
              ? 'application/x-mpegURL'
              : c.url.toLowerCase().includes('.mp4')
                ? 'video/mp4'
                : null,
          ...(originHeaders ? { headers: originHeaders } : {}),
        }
      })

      // Quality contract inputs (P0). Stored by the probe for this exact episode;
      // empty means "never ladder-probed", which the client must read as unknown, not 720p.
      type LadderRow = {
        backend: string
        standard_rung: number
        width: number
        height: number
        kbps: number
        codecs: string
        variant_url: string | null
        source_tier: string
      }
      const loadLadderRows = () =>
        env.DB.prepare(
          `SELECT backend, standard_rung, width, height, kbps, codecs, variant_url, source_tier
           FROM stream_variants
           WHERE tmdb_id = ? AND media_type = ? AND season = ? AND episode = ?
             AND checked_at >= datetime('now', '-12 hours')
           ORDER BY standard_rung DESC, kbps DESC`,
        )
          .bind(id, type, cacheSeason, cacheEpisode)
          .all<LadderRow>()
      let { results: ladderRows } = await loadLadderRows()
      // Lazy ladder backfill: queue-only resolves can land in stream_cache with no variant
      // rows (e.g. cinesrc 1080p stored as "unknown"). Probe any cached backend lacking a
      // fresh ladder so the response carries the real rung and persists it for later calls.
      const haveLadder = new Set(ladderRows.map((r) => r.backend))
      const missingLadders = cached.filter((c) => !haveLadder.has(c.backend))
      if (missingLadders.length > 0) {
        await Promise.all(
          missingLadders.slice(0, 5).map((c) =>
            probeLadderForCacheRow(env, {
              tmdb_id: id,
              media_type: type,
              season: cacheSeason,
              episode: cacheEpisode,
              backend: c.backend,
              url: c.url,
              referer: c.referer,
            }),
          ),
        )
        ;({ results: ladderRows } = await loadLadderRows())
      }
      // Origin throughput is measured from the probe machine, so it answers "is this
      // origin throttled", not "can the TV's link hold it" (the client measures that).
      const { results: originRows } = await env.DB.prepare(
        'SELECT backend, kbps FROM origin_sample',
      ).all<{ backend: string; kbps: number }>()
      const originKbps = new Map(originRows.map((r) => [r.backend, r.kbps]))
      const qualityFor = (backend: string) => {
        const rows = ladderRows.filter((r) => r.backend === backend)
        const variants = rows.map((r) => ({
          rung: r.standard_rung,
          width: r.width,
          height: r.height,
          kbps: r.kbps,
          codecs: r.codecs,
          variantUrl: r.variant_url,
          tier: r.source_tier,
        }))
        const declared = variants
          .filter((v) => v.tier === 'declared')
          .reduce<number | null>((m, v) => Math.max(m ?? 0, v.rung) || null, null)
        return {
          variants,
          guaranteedRung: guaranteedRung(variants, originKbps.get(backend) ?? null),
          declaredRung: declared,
          sourceKbps: originKbps.get(backend) ?? null,
        }
      }

      // Rank every cached candidate by its measured ladder (rung, then bitrate); a tile/ladder
      // whose backend returns 1080p must beat a newer row that only holds 480p. Candidates with
      // no ladder tie-break by the newest cached row (original order) so unknown sources still work.
      const rankedCandidates = candidateBase
        .map((c, idx) => {
          const q = qualityFor(c.backend)
          const topRung = q.variants.reduce((m, v) => Math.max(m, v.rung || 0), 0)
          const topKbps = q.variants.reduce((m, v) => Math.max(m, v.kbps || 0), 0)
          return { ...c, ...q, _idx: idx, _topRung: topRung, _topKbps: topKbps }
        })
        .sort(
          (a, b) =>
            b._topRung - a._topRung ||
            b._topKbps - a._topKbps ||
            a._idx - b._idx,
        )
        .map(({ _idx, _topRung, _topKbps, ...rest }) => rest)
      const primary = rankedCandidates[0] ?? null
      const primaryBackend = primary?.backend ?? ''
      const primaryHeaders = primary?.headers ?? ORIGIN_HEADERS[primaryBackend]
      return json({
        type,
        tmdbId: id,
        season: type === 'tv' ? season : null,
        episode: type === 'tv' ? episode : null,
        hlsUrl: primary?.url ?? null,
        hlsBackend: primary?.backend ?? null,
        hlsMimeType: primary?.mimeType ?? null,
        hlsReferer: primary?.referer ?? null,
        ...(primaryHeaders ? { headers: primaryHeaders } : {}),
        // Every candidate carries its own ladder so a failover source's quality is known
        // before the client switches to it.
        candidates: rankedCandidates,
        // The primary source's contract at top level (the client should not have to know
        // which candidate is primary to render the badge).
        ...qualityFor(primaryBackend),
        // Fallback target: the provider's OWN watch page. Loading the bare embed in a WebView
        // often renders the player chrome with no video, because the site normally posts a
        // grant token into the iframe; the watch page does that itself.
        watchUrl: `https://7movies.ws/${type === 'tv' ? 'tv' : 'movie'}/${id}/watch`,
        // English subtitles come from a stable per-title URL, so the client can attach them
        // without another resolution round-trip.
        //
        // The TV shape needs season AND episode in the path: `/api/subtitles/tv/<id>/en` returns
        // 404 for every episode, which made subtitles silently dead for the whole series
        // catalogue while movies worked. Measured 2026-12-03:
        // `/api/subtitles/tv/1420/1/1/en` -> 200 `text/vtt` (real dialogue), es/fr/de likewise.
        subtitles: [
          {
            lang: 'en',
            label: 'English',
            mimeType: 'text/vtt',
            url: `https://embed.vidrift.net/api/subtitles/${
              type === 'tv' ? `tv/${id}/${season}/${episode}` : `movie/${id}`
            }/en`,
            referer: 'https://embed.vidrift.net/',
          },
        ],
        options: options.map((o) => ({
          ...o,
          hlsUrl: primary && primary.backend === o.backend ? primary.url : null,
        })),
        primary: options.find((o) => o.playable) ?? null,
      })
    }

    // Direct Browser Run probe (ops/diagnostics): resolve one title now and return the result.
    // /v1/request uses the same function in the background.
    if (pathname === '/v1/resolve' && request.method === 'POST') {
      const token = request.headers.get('x-ingest-token') ?? ''
      if (!env.INGEST_TOKEN || token !== env.INGEST_TOKEN) return json({ error: 'unauthorized' }, 401)
      const body = (await request.json().catch(() => null)) as {
        tmdbId?: number
        type?: string
        season?: number
        episode?: number
      } | null
      const tmdbId = Number(body?.tmdbId)
      const rtype = body?.type === 'tv' ? 'tv' : 'movie'
      const season = rtype === 'tv' ? Math.max(1, Number(body?.season ?? 1) || 1) : 0
      const episode = rtype === 'tv' ? Math.max(1, Number(body?.episode ?? 1) || 1) : 0
      if (!Number.isFinite(tmdbId) || tmdbId <= 0) return json({ error: 'tmdbId required' }, 400)
      const got = await resolveWithBrowser(env, tmdbId, rtype, season, episode)
      if (!got) return json({ ok: false, reason: 'no media captured' })
      await cacheResolvedStream(env, tmdbId, rtype, season, episode, got)
      return json({ ok: true, backend: 'cinesrc', url: got.url.slice(0, 120) })
    }

    // Client asks for a title we have no cached stream for; the runner resolves it later.
    if (pathname === '/v1/request' && request.method === 'POST') {
      const body = (await request.json().catch(() => null)) as {
        tmdbId?: number
        type?: string
        season?: number
        episode?: number
        title?: string
      } | null
      const tmdbId = Number(body?.tmdbId)
      const type = body?.type === 'tv' ? 'tv' : 'movie'
      if (!Number.isFinite(tmdbId) || tmdbId <= 0) return json({ error: 'tmdbId required' }, 400)
      // A TV request is for ONE episode: S2E3 must never be answered by S1E1's stream.
      const season = type === 'tv' ? Math.max(0, Number(body?.season ?? 1) || 1) : 0
      const episode = type === 'tv' ? Math.max(0, Number(body?.episode ?? 1) || 1) : 0
      // A resolved request only means anything while its stream is still SERVABLE. /v1/play
      // filters portable rows to a 12-hour window, so a title whose only cache row is older than
      // that is unplayable even though resolved_at says done. Asking again must re-queue it, not
      // answer alreadyResolved:true and leave Detail dead forever. Measured 2026-12-11: tmdb 238
      // (The Godfather) had resolved_at 12-03 and a cinesrc row from 12-07; /v1/play was empty
      // and every request short-circuited.
      const live = await env.DB.prepare(
        `SELECT 1 AS live FROM stream_cache
         WHERE tmdb_id = ? AND media_type = ? AND season = ? AND episode = ?
           AND portable = 1 AND checked_at >= datetime('now', '-12 hours')
         LIMIT 1`,
      )
        .bind(tmdbId, type, season, episode)
        .first<{ live: number }>()
      const hasLiveStream = live !== null
      await env.DB.prepare(
        `INSERT INTO stream_requests (tmdb_id, media_type, season, episode, title, requested_at)
         VALUES (?, ?, ?, ?, ?, datetime('now'))
         ON CONFLICT(tmdb_id, media_type, season, episode) DO UPDATE SET
           requested_at = datetime('now'),
           -- A real user asking again means "retry": attempts may have been burned against
           -- a backend that has since been joined by others.
           attempts = 0,
           -- Keep resolved_at only when a fresh portable row still backs it; otherwise the
           -- queue must see this title again.
           resolved_at = CASE WHEN ? THEN stream_requests.resolved_at ELSE NULL END,
           title = COALESCE(excluded.title, title)`,
      )
        .bind(
          tmdbId,
          type,
          season,
          episode,
          String(body?.title ?? '').slice(0, 160) || null,
          hasLiveStream ? 1 : 0,
        )
        .run()
      // Browser Run first: a real Chromium on Cloudflare, no GitHub round trip. On a failed
      // launch/capture (quota, rate limit, provider block) fall back to the queue workflow.
      // With QUEUE_DAEMON=1 an always-on queue worker polls /v1/queue every 5 s, so skip both
      // Browser Run and the GitHub dispatch to keep one consumer (no duplicate resolves/attempts).
      const delegated = !hasLiveStream && env.QUEUE_DAEMON === '1'
      if (!hasLiveStream && !delegated) {
        ctx.waitUntil(
          (async () => {
            const got = await resolveWithBrowser(env, tmdbId, type, season, episode)
            if (got) {
              await cacheResolvedStream(env, tmdbId, type, season, episode, got)
              return
            }
            await kickRunner(env, 'probe-queue.yml')
          })(),
        )
      }
      return json({
        queued: true,
        dispatched: !hasLiveStream && !delegated,
        delegated,
        season,
        episode,
        alreadyResolved: hasLiveStream,
      })
    }

    // Batch prewarm for one selected TV season. Every episode still gets its own
    // stream_requests row because a URL serves one episode; only episodes without a live
    // portable cache row are queued, and the runner is dispatched once for the whole batch.
    if (pathname === '/v1/request/season' && request.method === 'POST') {
      const body = (await request.json().catch(() => null)) as {
        tmdbId?: number
        type?: string
        season?: number
        episodes?: number[]
        title?: string
      } | null
      const tmdbId = Number(body?.tmdbId)
      if (!Number.isFinite(tmdbId) || tmdbId <= 0) return json({ error: 'tmdbId required' }, 400)
      if (body?.type === 'movie') return json({ error: 'season batch request is TV-only' }, 400)
      const season = Math.max(1, Number(body?.season ?? 1) || 1)
      const rawEpisodes = Array.isArray(body?.episodes) ? body.episodes : []
      const episodes = Array.from(
        new Set(
          rawEpisodes
            .map((e) => Number(e))
            .filter((e) => Number.isInteger(e) && e > 0 && e <= 200),
        ),
      )
        .sort((a, b) => a - b)
        .slice(0, 100)
      if (episodes.length === 0) return json({ error: 'episodes required' }, 400)
      const placeholders = episodes.map(() => '?').join(',')
      const { results: liveRows } = await env.DB.prepare(
        `SELECT DISTINCT episode FROM stream_cache
         WHERE tmdb_id = ? AND media_type = 'tv' AND season = ? AND episode IN (${placeholders})
           AND portable = 1 AND checked_at >= datetime('now', '-12 hours')`,
      )
        .bind(tmdbId, season, ...episodes)
        .all<{ episode: number }>()
      const live = new Set(liveRows.map((r) => Number(r.episode)))
      const missing = episodes.filter((e) => !live.has(e))
      if (missing.length > 0) {
        const title = String(body?.title ?? '').slice(0, 160) || null
        const statements = missing.map((episode) =>
          env.DB.prepare(
            `INSERT INTO stream_requests (tmdb_id, media_type, season, episode, title, requested_at)
             VALUES (?, 'tv', ?, ?, ?, datetime('now'))
             ON CONFLICT(tmdb_id, media_type, season, episode) DO UPDATE SET
               requested_at = datetime('now'),
               attempts = 0,
               resolved_at = NULL,
               title = COALESCE(excluded.title, title)`,
          ).bind(tmdbId, season, episode, title),
        )
        await env.DB.batch(statements)
        if (env.QUEUE_DAEMON !== '1') {
          ctx.waitUntil(kickRunner(env, 'probe-queue.yml'))
        }
      }
      return json({
        queued: missing.length > 0,
        tmdbId,
        season,
        requested: episodes.length,
        missing,
        alreadyResolved: live.size,
        delegated: missing.length > 0 && env.QUEUE_DAEMON === '1',
        dispatched: missing.length > 0 && env.QUEUE_DAEMON !== '1',
      })
    }

    // Runner pulls work. Same shared secret as ingest.
    if (pathname === '/v1/queue') {
      const token = request.headers.get('x-ingest-token') ?? ''
      if (!env.INGEST_TOKEN || token !== env.INGEST_TOKEN) return json({ error: 'unauthorized' }, 401)
      const limit = Math.min(Number(new URL(request.url).searchParams.get('limit') ?? '20') || 20, 50)
      const { results } = await env.DB.prepare(
        `SELECT tmdb_id, media_type, season, episode, title, attempts FROM stream_requests
         WHERE resolved_at IS NULL AND attempts < 6
         ORDER BY requested_at ASC LIMIT ?`,
      )
        .bind(limit)
        .all<{
          tmdb_id: number
          media_type: string
          season: number
          episode: number
          title: string | null
          attempts: number
        }>()
      if (results.length > 0) {
        await env.DB.batch(
          results.map((r) =>
            env.DB.prepare(
              `UPDATE stream_requests SET attempts = attempts + 1, last_attempt_at = datetime('now')
               WHERE tmdb_id = ? AND media_type = ? AND season = ? AND episode = ?`,
            ).bind(r.tmdb_id, r.media_type, r.season, r.episode),
          ),
        )
      }
      return json({
        count: results.length,
        requests: results.map((r) => ({
          tmdbId: r.tmdb_id,
          type: r.media_type,
          season: r.season,
          episode: r.episode,
          title: r.title,
        })),
      })
    }

    // Stream: resolved HLS URL for a title, straight from the runner's cache.
    if (pathname === '/v1/stream') {
      const params = new URL(request.url).searchParams
      const tmdbId = Number(params.get('id'))
      const type = params.get('type') === 'tv' ? 'tv' : 'movie'
      if (!Number.isFinite(tmdbId) || tmdbId <= 0) return json({ error: 'id (tmdb) required' }, 400)
      const season = type === 'tv' ? Number(params.get('season') ?? '1') || 1 : 0
      const episode = type === 'tv' ? Number(params.get('episode') ?? '1') || 1 : 0
      const { results } = await env.DB.prepare(
        `SELECT backend, url, checked_at FROM stream_cache
         WHERE tmdb_id = ? AND media_type = ? AND season = ? AND episode = ?
           AND portable = 1 AND checked_at >= datetime('now', '-12 hours')
         ORDER BY checked_at DESC LIMIT 5`,
      )
        .bind(tmdbId, type, season, episode)
        .all<{ backend: string; url: string; checked_at: string }>()
      return json({
        tmdbId,
        type,
        season,
        episode,
        count: results.length,
        streams: results,
        // A null/empty list means "the runner has not resolved this title yet" - the client
        // should fall back rather than treat the provider as broken.
      })
    }

    // Manual kick (used for testing / recovery).
    if (pathname === '/v1/kick') {
      return json({ result: await kickRunner(env) })
    }

    /**
     * Cross-IP portability probe (ops only, token + host allowlist).
     *
     * A stream URL is only useful if a client on ANOTHER ip can fetch it. This endpoint lets the
     * runner ask the Worker to fetch a resolved URL from Cloudflare's egress, which is exactly
     * how the vixsrc "works only where it was minted" bug was found. Hosts are allowlisted and
     * the response body is truncated, so this cannot be used as a general proxy.
     */
    if (pathname === '/v1/diag/fetch') {
      const token = request.headers.get('x-ingest-token') ?? ''
      if (!env.INGEST_TOKEN || token !== env.INGEST_TOKEN) return json({ error: 'unauthorized' }, 401)
      const params = new URL(request.url).searchParams
      const target = params.get('url') ?? ''
      const referer = params.get('referer') ?? undefined
      const origin = params.get('origin') ?? undefined
      const allowed = [
        'vixsrc.to',
        'goldenkite.top',
        'stormhive.top',
        'vidfast.vc',
        'vidfast.pro',
        'bright67.online',
        'flooderrr.store',
        'vidrift.net',
        'vidrock.net',
        'planetaryodyssey.xyz',
      ]
      let host = ''
      try {
        host = new URL(target).hostname
      } catch {
        return json({ error: 'bad url' }, 400)
      }
      if (!allowed.some((h) => host === h || host.endsWith(`.${h}`))) {
        return json({ error: `host not allowlisted: ${host}` }, 400)
      }
      try {
        const manual = params.get('manual') === '1'
        const res = await fetch(target, {
          headers: {
            'User-Agent':
              'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36',
            ...(referer ? { Referer: referer } : {}),
            ...(origin ? { Origin: origin } : {}),
          },
          redirect: manual ? 'manual' : 'follow',
          signal: AbortSignal.timeout(15000),
        })
        const rawBody = await res.text()
        const body = rawBody.slice(0, 300)
        return json({
          host,
          status: res.status,
          location: res.headers.get('location'),
          contentType: res.headers.get('content-type'),
          looksLikePlaylist: body.replace(/^\uFEFF/, '').trimStart().startsWith('#EXTM3U'),
          bodyHead: body.slice(0, 160),
        })
      } catch (err) {
        return json({ host, error: String(err).slice(0, 400) }, 502)
      }
    }

    if (pathname === '/v1/diag/boot') {
      const ua =
        'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36'
      const qs =
        'type=movie&id=438631&source=0&provider=&mobileSheets=false&fs=parent&hide=episodes&exit=1&seek=10&autonext=1&autoskip=0&waitForGrant=0&attempt=0&shell=1'
      const out: Record<string, unknown> = {}
      try {
        const warm = await fetch('https://embed.vidrift.net/embed2/play', {
          headers: { 'User-Agent': ua },
          redirect: 'follow',
        })
        out.warm_status = warm.status
        out.warm_setcookie = warm.headers.get('set-cookie')
        const boot = await fetch(`https://embed.vidrift.net/api/boot/movie/438631?${qs}`, {
          headers: { 'User-Agent': ua, 'x-embed-parent': 'ivriir-engine', Referer: 'https://embed.vidrift.net/' },
          redirect: 'follow',
        })
        out.boot_status = boot.status
        const text = await boot.text()
        out.boot_len = text.length
        out.boot_head = text.slice(0, 160)
        out.m3u8_refs = (text.match(/\.m3u8/g) || []).length
      } catch (err) {
        out.error = String(err).slice(0, 200)
      }
      return json(out)
    }

    if (pathname === '/v1/spike') {
      const results = await runL0(env)
      await recomputeStates(env)
      const okCount = results.filter((r) => r.ok).length
      return json({ ran_at: new Date().toISOString(), ok: okCount, total: results.length, results })
    }

    if (pathname === '/v1/deep' || pathname.startsWith('/v1/deep/')) {
      const only = pathname.startsWith('/v1/deep/') ? pathname.slice('/v1/deep/'.length) : undefined
      const results = await runDeep(env, only)
      await recomputeStates(env)
      const ok = results.filter((r) => r.ok).length
      return json({
        ran_at: new Date().toISOString(),
        adapters: Object.keys(ADAPTERS),
        ok,
        total: results.length,
        results,
      })
    }

    const m = pathname.match(/^\/v1\/status\/([a-z0-9-]+)$/)
    if (m) {
      const { results } = await env.DB.prepare(
        'SELECT * FROM probe_history WHERE provider_id = ? ORDER BY id DESC LIMIT 50',
      )
        .bind(m[1])
        .all()
      return json({ provider: m[1], history: results })
    }

    return json(
      {
        error: 'not found',
        routes: ['/v1/registry', '/v1/spike', '/v1/deep', '/v1/deep/:id', '/v1/status/:id'],
      },
      404,
    )
  },

  async scheduled(_event: ScheduledController, env: Env, ctx: ExecutionContext): Promise<void> {
    await runL0(env)
    await runDeep(env)
    await recomputeStates(env)
    await pruneHistory(env)
    // Keep the resolution pipeline alive even if GitHub's scheduler does not.
    ctx.waitUntil(kickRunner(env))
  },
}
