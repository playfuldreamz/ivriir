# Polish report — Ivriir Search recent searches

- Date: 2026-12-14
- Repo / route(s): `Ivriir/` — Search screen, RECENT state (G1 of `plans/09-top-app-parity.md`)
- Viewport(s): 1920×1080 (Fire TV layout; emulator `firetv-api28`)
- Theme(s): dark (C — Signal Guide)
- Device: Android TV emulator (`emulator-5554`)
- Persisted state or fixture: `pm clear com.ivriir.tv`, then query "game of thrones" typed in the
  app field and first result opened; force-stop + relaunch for persistence
- Workflow: Polish Your Product — five passes, in order (break-ui → fix-layout-shift →
  mobile-native → review-animations → emil-design-eng)
- Related evidence: `qa/runs/recents-1-empty.png` … `qa/runs/recents-10-clear-persisted.png`,
  `design/visual-proof-2026-12-14-search-recents.md`

## Verdict

- Ready. No P0/P1.
- Passes not applicable: **mobile native** (Android TV / D-pad surface); **motion** beyond the
  existing caret/blinking cursor (no new animation).

## 1. Break UI — worst-case data

- Worst case is a long recent title (e.g. a 60-character title) in the full-width row: the mono
  query label is `weight(1f)` with `maxLines = 1` and ellipsis, the magnifier and return glyphs are
  fixed at the ends so the row never grows.
- Cases exercised live: empty install, 20 results with the first card focused, persisted recent
  row, recent row focused, re-run, query backspaced to empty with the keyboard open, Clear row
  focused, cleared state, cleared state after relaunch. Six-query overflow is bounded by
  `SearchRecents.MAX = 6` and list scrolling is the existing column behavior.

| Before | After | Why |
|---|---|---|
| An empty Search field offered nothing to recall a past query; every TV search meant retyping on the remote | `RECENT` block under the field: mono rows with magnifier/return glyphs and the shared 2 dp signal focus border, plus an amber `CLEAR RECENT SEARCHES` row | one OK re-runs a past query; typing is the expensive action on a TV remote |
| Backspacing the query to empty left the previous results on screen and the strip said `NO RESULTS` | clearing the field clears results and returns to RECENT; the strip shows `NO RESULTS` only when the query is non-blank; a late response for a stale query is discarded | the field and the list tell the same truth |
| Footer always said `OK = PLAY` for a focused row, or `DOWN = RESULTS` with nothing below the field | focus-aware footer: `OK = SEARCH AGAIN · UP = QUERY`, `OK = CLEAR · UP = RECENT`, `OK = TYPE · DOWN = RECENT` (or `RESULTS`, omitted when empty), `OK = TYPE · BACK = HOME` | the legend is the only button map on a TV |
| No record of searches | queries committed on result open and IME search (never partial debounced words), max 6, newest first, case-insensitive dedupe, local SharedPreferences | useful history without a trail of half-typed fragments |

## 2. Layout shift

- The RECENT block is inserted inside the existing 630 dp max-width Search column below the field,
  so the field never moves and its height is unchanged.
- `RecentQueryRow` uses a 2 dp border in both focus states (signal when focused, transparent when
  not) plus 8/9 dp padding, so focus does not change row height and the grid does not reflow.
- There is no scale transform on the row; the border is painted inside the row's own bounds so
  neighbouring rows are not overpainted.

## 3. Mobile native

- Not applicable: Android TV / Fire TV D-pad surface. The IME is the platform leanback keyboard; the
  app only intercepts DOWN/UP from the field (existing behavior) and now hands DOWN to the first
  recent row when no results exist.

## 4. Motion review

- No new animation: focus changes swap border/fill instantly, matching `SgResultRow` and the chosen
  Search B direction. No motion-list entry applies (`n/a — no motion`); no transition, hover,
  loading state or micro-interaction was added. The caret keeps the existing blinking signal caret.

## 5. Design engineering details

- `SearchRecents.kt`: SharedPreferences `ivriir_search` / `recent_queries`, newline-joined, local
  only, no telemetry, `list/add/clear`; ignores queries shorter than 2 chars and strips newlines.
- `MainActivity.kt`: `recents` Compose state loaded once from `SearchRecents.list(ctx)`;
  `showRecents = query.isBlank() && results.isEmpty() && recents.isNotEmpty()`.
- `doSearch` discards a response when `query.trim() != q`; `LaunchedEffect(query)` calls
  `doSearch("")` when the field is emptied and results were non-empty.
- Existing root-level DOWN interception and the field's `onPreviewKeyEvent` both fall back to
  `firstRecentFocus.requestFocus()` when `showRecents`.
- `clearFocused` is hoisted from `ClearRecentsRow` only to pick the footer wording; it has no other
  state effect.
- No new dependencies; build `assembleRelease` green; installed on `emulator-5554`.

## Evidence

- User path driven: Search (empty) → typed "game of thrones" → DOWN → OK on the first result →
  force-stop/relaunch → DOWN on `GAME OF THRONES` → OK re-runs → tap field, backspace to empty →
  keyboard hide → DOWN → DOWN to Clear → OK → force-stop/relaunch.
- Persisted state seeded: `pm clear com.ivriir.tv`, then the app's own search; recents verified
  across two force-stop/relaunch cycles (present, then cleared).
- Screenshots inspected and presented: `qa/runs/recents-1-empty.png`,
  `qa/runs/recents-2-results.png`, `qa/runs/recents-3-persisted.png`,
  `qa/runs/recents-4-focused.png`, `qa/runs/recents-5-rerun.png`,
  `qa/runs/recents-6-cleared-query.png`, `qa/runs/recents-7-recent-focused.png`,
  `qa/runs/recents-8-clear-focused.png`, `qa/runs/recents-9-cleared.png`,
  `qa/runs/recents-10-clear-persisted.png`.
- Runtime evidence: logcat `nav detail tmdb=1399 type=tv ep=1/1 autoStart=false`, 0 app errors,
  0 FATAL EXCEPTION; `/v1/search?q=game+of+thrones` returned 20 items with Game of Thrones first.
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md` and
  `memory/Ivriir/current-state.md`.
- Build: `assembleRelease` green; installed on emulator-5554; visited report validator clean.
- No new visual direction: extension of the locked C — Signal Guide Search page (study
  `ivriir-search`, chosen direction B "Oversized Query").

## Research

Live references inspected 2026-12-14 (search-recents pass; record also in the session memory):

| Source | URL | What I actually saw | Adopt / reject |
|---|---|---|---|
| Android Developers — Search within TV apps | https://developer.android.com/training/tv/discovery/in-app-search?hl=en | TV apps can query their own catalogue and show results inside the app UI; system/global search uses a ContentProvider + `searchable.xml` suggestions per keystroke; slow queries belong off the UI thread | Adopt: keep in-app search self-contained and asynchronous (existing 650 ms debounce + IO). Reject: Leanback `SearchFragment`/global suggestions — replaces the Signal Guide field and D-pad handoff |
| Apple Support — Use the Search app on Apple TV 4K | https://support.apple.com/guide/tv/search-atvb8f84a271/tvos | Enter a query, results appear below; selecting a result opens details; categories sit below search | Adopt: quiet results list under the hero field, selection opens Detail; keep this familiarity. Reject: category tabs and Siri/voice (out of scope for G1) |
| NN/g — Search: Visible and Simple (outside product category: web search usability) | https://www.nngroup.com/articles/search-visible-and-simple | A wide type-in search field at the top is the baseline; the field must be wide enough for a typical query | Adopt: wide hero field with recent queries directly beneath for one-press reuse. Reject: web top-right placement — TV field is the centered hero per chosen Search B |

Anti-reuse call: no other design-chooser app's world, palette, type pairing or card recipe was
reused; the RECENT rows reuse this app's own `SgResultRow` focus anatomy inside the locked Signal
Guide language (no new component recipe beyond the existing row style).
