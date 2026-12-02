// Ivriir engine — Cloudflare Worker (health engine MVP)
// Routes:
//   GET /v1/registry     — providers joined with latest health state
//   GET /v1/spike        — run an L0 reachability probe on every provider domain now
//   GET /v1/status/:id   — last 50 probe rows for a provider
// Cron: every 15 min — L0 probes + state recompute.

import registry from './registry.json'

interface Env {
  DB: D1Database
}

interface ProviderEntry {
  id: string
  name: string
  kind: string
  tier: string
  domains: string[]
  language: string[]
  nsfw: boolean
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

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data, null, 2), {
    status,
    headers: { 'content-type': 'application/json', 'access-control-allow-origin': '*' },
  })
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const { pathname } = new URL(request.url)
    if (request.method !== 'GET') return json({ error: 'GET only' }, 405)

    if (pathname === '/v1/registry') {
      const { results } = await env.DB.prepare('SELECT * FROM provider_state').all<StateRow>()
      const stateById = new Map(results.map((r) => [r.provider_id, r]))
      const providers = (registry as unknown as ProviderEntry[]).map((p) => {
        const s = stateById.get(p.id)
        return {
          id: p.id,
          name: p.name,
          domains: p.domains,
          tier: p.tier,
          state: s?.state ?? 'unknown',
          score: s?.score ?? null,
          last_success_at: s?.last_success_at ?? null,
        }
      })
      return json({ schema: 1, count: providers.length, providers })
    }

    if (pathname === '/v1/spike') {
      const results = await runL0(env)
      await recomputeStates(env)
      const okCount = results.filter((r) => r.ok).length
      return json({ ran_at: new Date().toISOString(), ok: okCount, total: results.length, results })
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

    return json({ error: 'not found', routes: ['/v1/registry', '/v1/spike', '/v1/status/:id'] }, 404)
  },

  async scheduled(_event: ScheduledController, env: Env): Promise<void> {
    await runL0(env)
    await recomputeStates(env)
  },
}
