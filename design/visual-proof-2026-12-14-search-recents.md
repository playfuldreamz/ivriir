# Visual proof — Ivriir Search recent searches

- Date: 2026-12-14 (host; emulator clock 2026-12-15 00:45)
- Harness/driver: adb (`emulator-5554`) + app D-pad/IME flow + logcat `IvriirDiag`
- App URL: native Android TV app `com.ivriir.tv` (no URL)
- User viewport: 1920×1080, Fire TV layout
- Persisted state seeded: `pm clear com.ivriir.tv` first; then the query "game of thrones" was typed in
  the app's own field and the first result opened. Force-stop + relaunch checked persistence after a
  recorded search and after Clear.
- Runtime driver: adb input/screencap/logcat (Chrome DevTools does not apply to a native app)

## Acceptance path

> From **Search** with an empty field, type "game of thrones", click the first result (Game of
> Thrones, 2011, tmdb 1399), expect the query to be committed to Recent; restart the app and expect
> the RECENT list with `GAME OF THRONES`; click the recent row and expect the search to run again
> with the series first; click **CLEAR RECENT SEARCHES** and expect the list gone and still gone
> after a restart. Backspacing the query to empty must return to RECENT, not stale results.

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Search, fresh install, empty query | 1920×1080 | Field focused with caret, no RECENT block, footer `OK = TYPE · BACK = HOME`, strip silent | `qa/runs/recents-1-empty.png` | PASS |
| 2 | Query typed, result focused | 1920×1080 | 20 RESULTS, first card Game of Thrones 2011 (SERIES) with signal border, footer `OK = PLAY · UP = QUERY · BACK = HOME` | `qa/runs/recents-2-results.png` | PASS |
| 3 | Relaunch after opening the result | 1920×1080 | RECENT header + `GAME OF THRONES` row + CLEAR row, footer `OK = TYPE · DOWN = RECENT · BACK = HOME` | `qa/runs/recents-3-persisted.png` | PASS |
| 4 | Recent row focused | 1920×1080 | Row shows 2 dp signal border and panel fill, footer `OK = SEARCH AGAIN · UP = QUERY · BACK = HOME`, strip `ENGINE LIVE` only | `qa/runs/recents-4-focused.png` | PASS |
| 5 | OK on the recent row | 1920×1080 | Query re-runs, field shows `game of thrones`, 20 RESULTS with Game of Thrones first | `qa/runs/recents-5-rerun.png` | PASS |
| 6 | Query backspaced to empty | 1920×1080 | Placeholder + caret, keyboard open, RECENT list restored, strip has no `NO RESULTS`, footer `OK = TYPE · DOWN = RECENT · BACK = HOME` | `qa/runs/recents-6-cleared-query.png` | PASS |
| 7 | Recent row focused again | 1920×1080 | Same as #4 after keyboard dismissed and DOWN | `qa/runs/recents-7-recent-focused.png` | PASS |
| 8 | CLEAR RECENT SEARCHES focused | 1920×1080 | Amber border + amber label, footer `OK = CLEAR · UP = RECENT · BACK = HOME` | `qa/runs/recents-8-clear-focused.png` | PASS |
| 9 | After OK on Clear | 1920×1080 | RECENT block gone, focus returns to the field, footer `OK = TYPE · BACK = HOME` | `qa/runs/recents-9-cleared.png` | PASS |
| 10 | Relaunch after Clear | 1920×1080 | Empty state with no RECENT block (clear persisted) | `qa/runs/recents-10-clear-persisted.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Search → first result → Detail | logcat: 0 app errors; `nav detail tmdb=1399 type=tv ep=1/1 autoStart=false` | `/v1/search?q=game+of+thrones` 200 (20 items) | Detail opened for tmdb 1399 | PASS |
| 2 | Relaunch Search | logcat: 0 FATAL | no search request on show (prefs only) | SharedPreferences `ivriir_search/recent_queries` holds `game of thrones`; row rendered | PASS |
| 3 | OK on recent row | logcat: 0 app errors | `/v1/search?q=game+of+thrones` 200 again | field `game of thrones`, 20 RESULTS, first card 1399 | PASS |
| 4 | Backspace to empty | logcat: 0 app errors | no request for an empty query | results cleared, RECENT restored, strip has no `NO RESULTS` | PASS |
| 5 | Clear + relaunch | logcat: 0 FATAL | none | prefs key removed; empty state after relaunch | PASS |

## What I saw

- Entry: Search on a cleared install shows the focused hero field, no RECENT block and the short
  footer `OK = TYPE · BACK = HOME`; the status strip carries only `ENGINE LIVE`.
- Result: after opening "Game of Thrones" and relaunching, RECENT sits under the field with one
  row (`GAME OF THRONES`, magnifier glyph, return glyph, quiet mono row) and an amber-bordered
  `CLEAR RECENT SEARCHES` row. DOWN focuses the row (signal border), OK re-runs the query. Backspacing
  the field to empty returns to RECENT with the keyboard open. Clear removes the block and hands
  focus back to the field; the cleared state survives a restart.
- Mobile/dark: dark C — Signal Guide, Android TV only; no palette, type or layout language added.
- Console/network: logcat has 0 app errors and 0 FATAL EXCEPTION lines; the only network call is
  the existing `/v1/search`.
- Defects found during the pass: (1) a late search response could repopulate results after the
  field was cleared — now discarded when the query no longer matches; (2) the strip showed
  `NO RESULTS` with a blank field — now only shown when the query is non-blank; (3) the footer said
  `OK = PLAY` / `OK = SEARCH AGAIN` over the Clear row — now `OK = CLEAR · UP = RECENT`, and the
  empty field no longer advertises `DOWN = RESULTS` when nothing is below.

## Fixes made

- Added `SearchRecents` (SharedPreferences, newest first, max 6, case-insensitive dedupe, local
  only) and recorded a query on result open and on the IME search action (never on debounced
  keystrokes).
- RECENT block + `RecentQueryRow` + `ClearRecentsRow` on the Search screen (chosen Search B /
  Signal Guide row anatomy); DOWN from the field enters RECENT when no results exist; focus
  handoff updated for recents.
- Clearing the field returns to RECENT and drops stale results; a response whose query no longer
  matches the field is ignored.
- Footer hints are focus-aware: `OK = SEARCH AGAIN · UP = QUERY`, `OK = CLEAR · UP = RECENT`,
  `OK = TYPE · DOWN = RECENT/RESULTS` (DOWN omitted when nothing is below), `OK = TYPE · BACK = HOME`.
- Strip shows `NO RESULTS` only while the query is non-blank.

## Evidence to present

- `qa/runs/recents-3-persisted.png` — Recent list after relaunch.
- `qa/runs/recents-4-focused.png` — recent row focused, `OK = SEARCH AGAIN`.
- `qa/runs/recents-5-rerun.png` — OK re-runs the query, series first.
- `qa/runs/recents-6-cleared-query.png` — backspace to empty returns to Recent.
- `qa/runs/recents-8-clear-focused.png` — Clear row focused, `OK = CLEAR`.
- `qa/runs/recents-9-cleared.png` — after Clear, focus back in the field.
- `qa/runs/recents-10-clear-persisted.png` — cleared state after restart.

## Remaining gaps

- Fire TV AFTMM not run for this change: pure Compose + SharedPreferences, no decode/WebView/Fire OS
  path touched; the emulator is the iteration target.
- The IME search-action commit path (`KeyboardActions(onSearch = ...)`) shares `SearchRecents.add`
  with result-open but was not exercised live; result-open was.
- Max-6 cap and case-insensitive dedupe are covered by the `SearchRecents.add` logic, not by a
  live six-query run.
