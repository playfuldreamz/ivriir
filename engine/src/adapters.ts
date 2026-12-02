// Ivriir adapters — per-provider probe contracts.
//
// Reality check (2026-12-02, measured):
//  - 7movies: clean JSON APIs.  GET /api/search?q=  and  GET /api/tmdb?path=/movie/{id}
//    The playback-token endpoint (POST /api/playback-token) is browser-fingerprint gated,
//    so true stream resolution needs a real browser (Cloudflare Browser Rendering).
//  - movy.sx / shuttletv.pk: Next.js, client-rendered search, no public API → L0 only for now.
//  - flystream.net: serves a bot-wall to plain HTTP clients (Workers got through at L0).
//
// So: capabilities are declared per provider, and the engine only runs probes a provider
// can actually answer. No fake green.

export interface SearchProbe {
  /** Build the search URL for a canary query. */
  url: (query: string) => string
  /** Extra request headers. */
  headers?: Record<string, string>
  /** Pull the item ids out of the provider's search response body. */
  ids: (body: unknown) => Array<number | string>
}

export interface DetailProbe {
  url: (tmdbId: number) => string
  headers?: Record<string, string>
  /** A 200 with a usable payload? */
  ok: (body: unknown) => boolean
}

export interface Adapter {
  /** L1: can the provider find a known title? */
  search?: SearchProbe
  /** L2: does the provider serve metadata/availability for a known id? */
  detail?: DetailProbe
}

const UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36'

function asRecord(v: unknown): Record<string, unknown> {
  return v !== null && typeof v === 'object' ? (v as Record<string, unknown>) : {}
}

/** 7movies-family: /api/search?q= returns { results: [{ id, title, mediaType }] }. */
const sevenMovies: Adapter = {
  search: {
    url: (q) => `https://7movies.ws/api/search?q=${encodeURIComponent(q)}`,
    headers: { 'User-Agent': UA, Accept: 'application/json' },
    ids: (body) => {
      const results = asRecord(body).results
      if (!Array.isArray(results)) return []
      return results
        .map((r) => asRecord(r).id)
        .filter((id): id is number => typeof id === 'number')
    },
  },
  detail: {
    url: (tmdbId) => `https://7movies.ws/api/tmdb?path=/movie/${tmdbId}`,
    headers: { 'User-Agent': UA, Accept: 'application/json' },
    ok: (body) => {
      const r = asRecord(body)
      // TMDB payloads always carry an id + title for a real movie.
      return typeof r.id === 'number' && (typeof r.title === 'string' || typeof r.name === 'string')
    },
  },
}

export const ADAPTERS: Record<string, Adapter> = {
  '7movies': sevenMovies,
}

/** Canary titles used for L1 — stable, well-known, TMDB ids fixed. */
export interface Canary {
  query: string
  tmdbId: number
}

export const CANARIES: Canary[] = [
  { query: 'Dune', tmdbId: 438631 },
  { query: 'Inception', tmdbId: 27205 },
]
