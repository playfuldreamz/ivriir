# Polish report — Ivriir discovery rows + Detail enrichment (G2)

- Date: 2026-12-14
- Repo / route(s): `Ivriir/` — Home (Top 10, New releases, Because you watched) and Detail (cast,
  genres, certification, runtime, trailer, episode stills/overviews, More like this)
- Viewport(s): 1920×1080 (Fire TV layout; emulator `firetv-api28`)
- Theme(s): dark (C — Signal Guide)
- Device: Android TV emulator (`emulator-5554`)
- Persisted state or fixture: `pm clear com.ivriir.tv` for no-history; Continue Watching created
  through the app flow by playing Game of Thrones S1E1 past 20 s; force-stop/relaunch for history
- Workflow: Polish Your Product — five passes, in order (break-ui → fix-layout-shift →
  mobile-native → review-animations → emil-design-eng)
- Related evidence: `qa/runs/g2-home-no-history.png`, `qa/runs/g2-home-top10-final.png`,
  `qa/runs/g2-home-history.png`, `qa/runs/g2-home-foryou-focused.png`,
  `qa/runs/g2-detail-top.png`, `qa/runs/g2-detail-trailer-focus.png`,
  `qa/runs/g2-detail-down1.png`, `qa/runs/g2-detail-more-like-this.png`,
  `qa/runs/g2-detail-similar-open.png`, `qa/runs/g2-detail-movie.png`,
  `qa/runs/g2-detail-movie-trailer-note.png`;
  `design/visual-proof-2026-12-14-discovery-detail.md`

## Verdict

- Ready. No P0/P1.
- Passes not applicable: **mobile native** (Android TV / D-pad surface); **motion** — nothing new
  animates (static badges, existing focus border, existing LazyRow scroll).

## 1. Break UI — worst-case data

- Worst case on Home is the personalised shelf title: `BECAUSE YOU WATCHED GAME OF THRONES` with a
  16-item count box; a longer seed title truncates? The shelf header is a single Row without
  maxLines on the title — it can wrap on very long names. Exercised with the 29-char seed and the
  16-item count; headers render on the row as expected. Cast names wrap to two lines; characters
  and episode overviews ellipsize on one line; long certification/genres ellipsize on one line.
- Detail with the richest data: 8 cast, 4 genres, trailer, 12 similar, 10 episodes; movie layout
  (More like this directly under cast) and TV layout (episode shelf between cast and More like
  this) both exercised.

| Before | After | Why |
|---|---|---|
| Home had five static TMDB rows (Trending, Popular movies, Top rated, Popular series); no ranks, no NEW signal, no personalisation | `TOP 10 THIS WEEK` with solid signal `#1..#10` rank tags and amber `NEW` tags; `NEW RELEASES` row; `BECAUSE YOU WATCHED <seed>` row after Continue Watching (hidden with no history / no recommendations) | parity with top apps' discovery: ranked shelf, freshness, explainable personalisation; no placeholder rows |
| Detail showed poster, year/type/rating, quality pills, synopsis, PLAY, seasons, episode name/runtime | adds amber-boxed certification (`TV-MA`/`PG-13`), genres, movie runtime, `▶ TRAILER` beside PLAY (external Intent, amber note when no handler), `CAST` strip with real TMDB headshots, episode 16:9 stills + one-line overviews, `MORE LIKE THIS` poster row opening that title's Detail | gives the detail page the decision-making metadata top apps carry |
| Rail item `Trending` pointed at `Trending this week`; a client/server mismatch on the NEW key meant badges silently never drew; Detail auto-scrolled ~192 px on first PLAY focus hiding the meta line/pills; trailer OK was a silent dead end without a browser | rail item `Top 10` → `Top 10 this week`; one field name (`isNew`) end to end; Detail returns to the top once after the initial PLAY focus settles; trailer failure shows an amber note and logs it | every visible element is truthful; the page opens showing the quality pills |

## 2. Layout shift

- PosterCard badges are overlays inside the poster Box (`TopStart` rank, `TopEnd` NEW) with 4 dp
  inset, so card height and row geometry are unchanged when a badge appears.
- Home shelves use the extracted `HomeCatalogueRow`; the personalised shelf is inserted above the
  catalogue rows and its `listIndex` is passed explicitly so the focus auto-scroll (`scrollOffset
  -96`) still aligns the whole shelf below the fixed top bar; rail jumps account for the extra
  item.
- Detail's enrichment arrives asynchronously (~130–430 ms): the genres/certification row appears
  under the synopsis (the PLAY row shifts down by one row, then stays); cast strip and More like
  this insert below the header; the initial scroll is reset to 0 after PLAY focus settles so the
  page opens on the meta/pills rather than scrolled down.
- Cast strip is a plain 8-column Row (8 × 92 dp + 7 × 10 dp = 806 dp inside 841 dp), no nested
  horizontal scroller.

## 3. Mobile native

- Not applicable: Android TV / Fire TV D-pad surface. Focus order verified: Search → Detail opens
  with PLAY focused; RIGHT = TRAILER; DOWN = season selector → episode rows → More-like-this cards;
  UP from Top 10 returns to the personalised shelf; ENTER on a personalised card opens its Detail.

## 4. Motion review

- No new animation: rank/NEW badges are static; focus uses the existing 2 dp signal border; cast
  and More-like-this rows use the existing LazyRow scroll. Motion search: n/a — no motion added.
- The only new transient is the existing spinner on the quality pill while the vidfast mint runs
  (unchanged from G1/shipping).

## 5. Design engineering details

- Engine: `mapTmdbItem()` shared by `/v1/rows`, `/v1/detail`, `/v1/for-you`; `isNew` computed from
  release/first-air dates (60-day window, released only); `Top 10 this week` = TMDB
  `/trending/all/week` top 10 with `rank`; `New releases` = `/movie/now_playing` (isNew true);
  `/v1/detail` one upstream call with `append_to_response=credits,videos,recommendations,similar,
  release_dates|content_ratings`; `/v1/for-you` returns `{row:null}` when no recommendations.
- Client: `RowItem.rank/isNew`, `EngineApi.forYou()`, `EngineApi.detail()`; Home `forYou` loaded
  from `resume.firstOrNull()` only, excluding Continue Watching ids; Detail `detailInfo` loaded in
  its own `LaunchedEffect(item.tmdbId, item.type)` (failure logged, optional sections omitted);
  trailer opens `https://www.youtube.com/watch?v=<key>` via `ACTION_VIEW` with `FLAG_ACTIVITY_NEW_TASK`;
  `EpisodeRow` renders `ep.still`/`ep.overview` already returned by `/v1/season`.
- Detail focus root moved outside the scrolling Column (`Box` viewport root + inner scrolling
  `Column`) and `detailScroll.scrollTo(0)` runs once after the initial PLAY focus settles.
- QA harness `qa/app_flow.py` side-menu OCR set now includes `TOP 10`.
- Build: `assembleRelease` green; engine typecheck clean; deployed
  `9a24599f-c52b-4693-ad66-023fea6114db`.

## Evidence

- User path driven: Home (fresh install) → Search → "game of thrones" → first result → Detail
  (inspect, RIGHT trailer, DOWN season/pisodes, 12×DOWN to More like this, ENTER The Witcher) →
  BACK/Home; Search → "the dark knight" → Detail (movie) → TRAILER (amber note); Search → Game of
  Thrones → PLAY (S1E1 played to 131 s) → force-stop/relaunch Home → Continue + Because you
  watched → DOWN/UP focus shelf → ENTER Legend of the Seeker Detail; then `pm clear` + relaunch
  for the no-history state.
- Persisted state seeded: `pm clear` first; Continue Watching created by real playback (>20 s) and
  verified after force-stop/relaunch. Clear again before the final no-history capture.
- Screenshots inspected and presented: `qa/runs/g2-home-no-history.png`,
  `qa/runs/g2-home-top10-final.png`, `qa/runs/g2-home-history.png`,
  `qa/runs/g2-home-foryou-focused.png`, `qa/runs/g2-detail-top.png`,
  `qa/runs/g2-detail-trailer-focus.png`, `qa/runs/g2-detail-down1.png`,
  `qa/runs/g2-detail-more-like-this.png`, `qa/runs/g2-detail-similar-open.png`,
  `qa/runs/g2-detail-movie.png`, `qa/runs/g2-detail-movie-trailer-note.png`.
- Runtime evidence: logcat `detail info tmdb=1399 genres=3 cert=TV-MA cast=8 trailer=KPLWWIOCOOQ
  similar=12`; `detail info tmdb=71912 …`; `detail info tmdb=155 genres=3 cert=PG-13 cast=8
  trailer=_PZpmTj1Q8Q similar=12`; `home forYou seed=tv:1399 row=Because you watched Game of
  Thrones items=16`; `home forYou seed=null:null row=none items=0`; 0 FATAL EXCEPTION.
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md` and
  `memory/Ivriir/current-state.md`.
- Build: `assembleRelease` green; installed on emulator-5554; reports validated clean.
- No new visual direction: additions stay inside the locked C — Signal Guide language and the
  chosen Home language and Detail page (`ivriir-detail` direction A "A Poster + Spec").

## Research

Live references inspected 2026-12-14 (also recorded in the session memory `## Research` table):

| # | Source | URL | Saw | Adopt / reject |
|---|---|---|---|---|
| 1 | Netflix — Top 10 Things to Know About Our Weekly Top 10 | https://about.netflix.com/news/top-10-things-about-netflix-top-10 | Weekly ranked Top 10 lists by hours viewed; titles in Top 10 lists carry a Top 10 badge wherever they appear | Adopt: ranked shelf with explicit rank badges. Reject: the watch-hours methodology — no watch-hour data exists; the row is TMDB trending and titled "Top 10 this week" |
| 2 | Apple Support — Manage recommendations that appear in the Apple TV app | https://support.apple.com/guide/tv/manage-recommendations-atvb0916ba14/tvos | Personalised recommendations (Genius Browse), explainable "If You Like: X" / "For All of You" rows, suggested titles per profile | Adopt: explainable "Because you watched X" row and "More like this" on Detail. Reject: multi-profile aggregation/filters (profiles are G4) |
| 3 | NN/g — UX Guidelines for Recommended Content (outside product category) | https://www.nngroup.com/articles/recommendation-guidelines | Personalised recommendations should be prioritised over generic content; explicit headings ("Because You Watched", "Recommended For You") signal personalisation; segment categories; optional feedback controls | Adopt: explicit seed title in the row heading directly under Continue Watching; reject feedback capture (no accounts) |
| 4 | TMDB — Append To Response | https://developer.themoviedb.org/docs/append-to-response | One request can append several sub-endpoints (comma separated, up to 20) | Adopt: single `/v1/detail` call with credits, videos, recommendations, similar, release_dates/content_ratings |

Anti-reuse call: all additions reuse Ivriir's own Signal Guide language (PosterCard, 2 dp signal
focus border, mono labels, signal/amber flat tags, the chosen `ivriir-detail` poster+spec layout);
no other design-chooser app's world, palette, type pairing or card recipe was reused.
