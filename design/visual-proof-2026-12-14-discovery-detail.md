# Visual proof — Ivriir discovery rows + Detail enrichment (G2)

- Date: 2026-12-14 (host; emulator clock 2026-12-15 01:07–01:34)
- Harness/driver: adb (`emulator-5554`) + app D-pad flow + logcat `IvriirDiag`
- App URL: native Android TV app `com.ivriir.tv` (no URL)
- User viewport: 1920×1080, Fire TV layout
- Persisted state seeded: `pm clear com.ivriir.tv` for the no-history state; Continue Watching was
  then created through the real app flow (Search → Game of Thrones → Detail → PLAY, watched past
  20 s, force-stop, relaunch Home) for the personalised row. Clear + relaunch again for the
  no-history capture.
- Runtime driver: adb input/screencap/uiautomator/logcat (Chrome DevTools does not apply to a
  native app)

## Acceptance path

> From **Home** expect the **TOP 10 THIS WEEK** row with rank badges `#1..#10` and `NEW` badges and
> the **NEW RELEASES** row; expect **BECAUSE YOU WATCHED GAME OF THRONES** after Continue Watching
> only once history exists (no placeholder row with empty history). Click a Top 10 card and a
> personalised card with the D-pad, expect its Detail. On **Detail** expect genres, certification,
> cast (real headshots), trailer entry, episode stills + overviews, and **MORE LIKE THIS**; click a
> More-like-this card, expect that title's Detail to open.

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Home, fresh install (no history) | 1920×1080 | Hero + `TOP 10 THIS WEEK` rank badges `#1..#8` and amber `NEW` tags; no personalised row | `qa/runs/g2-home-no-history.png` | PASS |
| 2 | Home, Top 10 card focused | 1920×1080 | `#2` card focused (signal border), rank + NEW badges readable, `NEW RELEASES` row below with NEW tags | `qa/runs/g2-home-top10-final.png` | PASS |
| 3 | Home, after watching Game of Thrones | 1920×1080 | Continue table + `BECAUSE YOU WATCHED GAME OF THRONES 16` row with real posters, seed excluded | `qa/runs/g2-home-history.png` | PASS |
| 4 | Home, personalised row focused | 1920×1080 | `Legend of the Seeker` card focused; whole shelf visible; Top 10 row below still shows ranks/NEW | `qa/runs/g2-home-foryou-focused.png` | PASS |
| 5 | Detail — Game of Thrones (TV), opened | 1920×1080 | Meta `2011 · TV · ★ 8.476`, quality pills, RESUME/START OVER, title, description, `TV-MA` + genres, PLAY + TRAILER, CAST 8 headshots, SEASON 1 shelf with still + overview | `qa/runs/g2-detail-top.png` | PASS |
| 6 | Detail — TRAILER focused | 1920×1080 | Secondary `TRAILER` button focused (solid signal fill); no layout break | `qa/runs/g2-detail-trailer-focus.png` | PASS |
| 7 | Detail — DOWN from PLAY | 1920×1080 | Season selector focused; episode rows show 16:9 stills + one-line overviews + runtime/NEXT | `qa/runs/g2-detail-down1.png` | PASS |
| 8 | Detail — More like this | 1920×1080 | `MORE LIKE THIS 12` poster row, The Witcher card focused after 12 DOWNs | `qa/runs/g2-detail-more-like-this.png` | PASS |
| 9 | Detail — opened from More like this | 1920×1080 | The Witcher (tmdb 71912) Detail: `2019 · TV · ★ 7.9`, pills, TV-MA, genres, own cast, S1 shelf | `qa/runs/g2-detail-similar-open.png` | PASS |
| 10 | Detail — movie (The Dark Knight) | 1920×1080 | `2008 · MOVIE · ★ 8.542 · 152M`, `PG-13`, genres, PLAY + TRAILER, CAST 8, `MORE LIKE THIS 12` directly below (no episode shelf) | `qa/runs/g2-detail-movie.png` | PASS |
| 11 | Detail — trailer with no handler | 1920×1080 | Amber note `NO YOUTUBE OR BROWSER ON THIS DEVICE FOR THE TRAILER` under the PLAY row; no crash | `qa/runs/g2-detail-movie-trailer-note.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Engine `/v1/rows` | n/a (engine probe, no console) | HTTP 200 | `top10` 10 items rank 1..10, isNew true 7; `new-releases` 20 items all isNew; `popular-movies` 20 (new 13); `top-rated` 20 (new 0); `popular-tv` 20 (new 0) | PASS |
| 2 | Engine `/v1/detail` TV 1399 | n/a (engine probe, no console) | HTTP 200, 430 ms | genres 3, cert `TV-MA`, cast 8, trailer `KPLWWIOCOOQ`, similar 12 | PASS |
| 3 | Engine `/v1/detail` movie 155 | n/a (engine probe, no console) | HTTP 200, 72 ms | genres 3, cert `PG-13`, runtime 152, cast 8, trailer `_PZpmTj1Q8Q`, similar 12 | PASS |
| 4 | Engine `/v1/for-you` TV 1399 | n/a (engine probe, no console) | HTTP 200, 103 ms | row `Because you watched Game of Thrones`, 16 items | PASS |
| 5 | Home, fresh install | logcat: 0 app errors; `home forYou seed=null:null row=none items=0` | `/v1/rows` 200 | no personalised row rendered | PASS |
| 6 | Home, with history | logcat: `home forYou seed=tv:1399 row=Because you watched Game of Thrones items=16` | `/v1/rows` + `/v1/for-you` 200 | Continue row + personalised row rendered; seed excluded | PASS |
| 7 | Detail → similar title | logcat: `detail info tmdb=1399 … similar=12`, `nav detail tmdb=71912`, `detail info tmdb=71912 … similar=12` | `/v1/detail` ×2 200 | ENTER on More-like-this card opened the new Detail | PASS |
| 8 | Detail — movie + trailer | logcat: `detail info tmdb=155 genres=3 cert=PG-13 cast=8 trailer=_PZpmTj1Q8Q similar=12`; `detail trailer tmdb=155 key=_PZpmTj1Q8Q`; `trailer launch failed: No Activity found` | `/v1/detail` 200 | amber fallback note shown; 0 FATAL EXCEPTION lines in logcat | PASS |

## What I saw

- Entry: Home opens on the hero; the first catalogue shelf is `TOP 10 THIS WEEK` with a solid
  signal `#1..#10` badge on each poster and an amber `NEW` tag on the seven titles whose release
  dates fall inside the 60-day window; `NEW RELEASES` follows with `NEW` on all 20 items. With no
  watch history there is no `BECAUSE YOU WATCHED` row and no placeholder.
- Result: after watching Game of Thrones S1E1 past 20 s, Home shows `CONTINUE` (3%) and
  `BECAUSE YOU WATCHED GAME OF THRONES [16]` right beneath it (House of the Dragon, Emerald City,
  Legend of the Seeker, The Witcher, …), seed excluded. D-pad DOWN enters Top 10; UP returns to
  the personalised shelf, which auto-scrolls fully into view. ENTER on Legend of the Seeker opened
  its Detail (tmdb 7704, TV-14, cast 4, similar 12).
- Detail (TV): opens at the top with meta + quality pills visible, title, description, amber
  `TV-MA` box + genres, signal PLAY + bordered TRAILER, `CAST 8` with real TMDB headshots on one
  row, `SEASON 1` shelf with 16:9 episode stills and one-line overviews. DOWN from PLAY focuses
  the season selector; DOWN through the 10 episodes reaches `MORE LIKE THIS 12`; ENTER on The
  Witcher opened its Detail at scroll 0.
- Detail (movie): The Dark Knight shows `152M` in the meta line, `PG-13`, ACTION · THRILLER · CRIME,
  PLAY + TRAILER, CAST 8, and MORE LIKE THIS 12 directly below the cast strip.
- Mobile/dark: dark C — Signal Guide, Android TV only; no new palette/type; badges are flat
  zero-radius rectangles using the existing signal green and amber.
- Console/network: no FATAL EXCEPTION / app errors; engine calls return 72–430 ms.
- Defects found during the pass: (1) client parsed the NEW flag from `new` while the engine emits
  `isNew`, so badges never drew — fixed to one name end to end; (2) the Detail page auto-scrolled
  ~192 px when the initial PLAY focus settled (Compose bring-into-view), hiding the meta line and
  quality pills — the page now returns to the top once after the initial focus settles; (3) the
  trailer button was a silent dead end on a device with neither YouTube nor a browser — now logs
  the launch failure and shows an amber note.

## Fixes made

- Engine (`9a24599f-c52b-4693-ad66-023fea6114db`): `/v1/rows` adds `Top 10 this week` (ranks 1..10)
  and `New releases`, plus `isNew` computed from release/first-air dates (60-day window);
  new `/v1/detail` (TMDB `append_to_response`: credits, videos, recommendations, similar,
  release_dates/content_ratings) and `/v1/for-you` (recommendations for the device's latest
  Continue Watching title; null row when none).
- Client: `EngineApi` RowItem `rank`/`isNew`, `forYou()`, `detail()` + DetailInfo; Home renders the
  personalised shelf (hidden with no history / no recommendations), extracted `HomeCatalogueRow`
  for both personalised and catalogue shelves; PosterCard rank + NEW badges; Detail renders
  genres, certification box, runtime, cast strip, trailer entry with honest fallback note,
  episode stills + overviews, and a `MORE LIKE THIS` poster row wired to open the selected title's
  Detail; Detail focus root moved outside the scrolling column and the initial scroll is reset to
  the top after PLAY focus settles; rail item renamed Top 10 → target `Top 10 this week`; QA
  harness side-menu set includes `TOP 10`.
- Reports: `design/polish-2026-12-14-discovery-detail.md`,
  `design/visual-proof-2026-12-14-discovery-detail.md`.

## Evidence to present

- `qa/runs/g2-home-no-history.png` — Home without history: Top 10 rank + NEW badges, New releases,
  no personalised row.
- `qa/runs/g2-home-top10-final.png` — Top 10 card focused.
- `qa/runs/g2-home-history.png` — Continue + `BECAUSE YOU WATCHED GAME OF THRONES`.
- `qa/runs/g2-home-foryou-focused.png` — personalised row focused with D-pad.
- `qa/runs/g2-detail-top.png` — Game of Thrones Detail with meta, pills, cert/genres, cast, shelf.
- `qa/runs/g2-detail-down1.png` — episode stills + overviews.
- `qa/runs/g2-detail-more-like-this.png` — More like this row focused.
- `qa/runs/g2-detail-similar-open.png` — opened The Witcher from More like this.
- `qa/runs/g2-detail-movie.png` — movie Detail with runtime, PG-13, cast, More like this.
- `qa/runs/g2-detail-movie-trailer-note.png` — honest trailer fallback on a device with no handler.

## Remaining gaps

- Verified on `emulator-5554` only; not yet installed/checked on the Fire TV AFTMM. The trailer
  external Intent was only exercised on the emulator (no YouTube/browser there), so the successful
  hand-off to YouTube/browser is expected on Fire TV but not yet measured there.
- "Because you watched" uses the single most recent Continue Watching entry as the seed (no
  per-genre weighting or multi-seed); recommendations come from TMDB for that title.
- NEW badges are based on TMDB release/first-air dates (60-day window) and the New releases row,
  not on a real "added to catalogue" timestamp (none exists in the data).
- Top 10 is TMDB's trending-all-week ranking, not watch hours (no watch-hour data exists).
- Episode overviews are clamped to one line, like Netflix's collapsed row; no per-episode detail
  panel yet.
- `qa/app_flow.py --visual` was not re-run for this change (it is a playback-soak gate; the Detail
  PLAY path was exercised manually on the emulator: Game of Thrones S1E1 played via vixsrc-direct
  then vidfast-direct 1920×1080, pos advanced to 131 s, 0 FATAL).
