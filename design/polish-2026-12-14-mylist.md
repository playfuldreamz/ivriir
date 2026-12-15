# Polish report — Ivriir My List (G3)

- Date: 2026-12-14
- Repo / route(s): `Ivriir/` — Detail action row (`+ MY LIST` / `✓ MY LIST`) and Home My List shelf
- Viewport(s): 1920×1080 (Fire TV layout; emulator `firetv-api28`)
- Theme(s): dark (C — Signal Guide)
- Device: Android TV emulator (`emulator-5554`)
- Persisted state or fixture: `pm clear com.ivriir.tv`; titles added through the real Detail
  action; force-stop + relaunch used for persistence checks; list emptied via MENU remove and
  Detail toggle-off
- Workflow: Polish Your Product — five passes, in order (break-ui → fix-layout-shift →
  mobile-native → review-animations → emil-design-eng)
- Related evidence: `qa/runs/mylist-home-empty.png`, `qa/runs/mylist-detail-add.png`,
  `qa/runs/mylist-detail-add-focused.png`, `qa/runs/mylist-detail-added.png`,
  `qa/runs/mylist-detail-added2.png`, `qa/runs/mylist-home-two.png`,
  `qa/runs/mylist-home-restart.png`, `qa/runs/mylist-home-focused.png`,
  `qa/runs/mylist-home-removed-one.png`, `qa/runs/mylist-detail-saved.png`,
  `qa/runs/mylist-detail-removed2.png`, `qa/runs/mylist-home-empty-after.png`,
  `qa/runs/mylist-home-empty-restart.png`;
  `design/visual-proof-2026-12-14-mylist.md`

## Verdict

- Ready. No P0/P1.
- Passes not applicable: **mobile native** (Android TV / D-pad surface); **motion** — nothing new
  animates (instant label/border change, static poster shelf).

## 1. Break UI — worst-case data

- Worst case is a long list on Home: the My List shelf is a horizontal `LazyRow` sharing
  `HomeCatalogueRow` (signal caret + title + count, optional `MENU = REMOVE` hint), so long titles
  ellipsize in the 2-line PosterCard label and the shelf scrolls horizontally without wrapping.
- Long row header: `MY LIST` + `[n]` + right-aligned `MENU = REMOVE` uses `Spacer(weight(1f))`, so
  the hint sits at the far right and never pushes the count.
- Exercised: empty list (row hidden), one item, two items (movie + series, newest first), focused
  second card, MENU removal while focused, toggle-off in Detail, empty again and restart.

| Before | After | Why |
|---|---|---|
| No way to save a title for later; Detail offered only PLAY / TRAILER and Home had no saved shelf | Detail action row gains a labelled toggle: `+ MY LIST` (not saved) ↔ `✓ MY LIST` (saved, signal outline + signal text), placed right of TRAILER; Home shows a `MY LIST [n]` poster shelf (with `MENU = REMOVE`) directly under the hero/Continue, hidden while empty | matches top-app expectations (Netflix/Apple add-from-title + a home shelf) with honest state and no placeholder row |
| Continue Watching was the only way to get back to a title (and only after 20 s of playback) | My List entries store the full catalogue card (title, year, rating, poster, backdrop, description) in local SharedPreferences, newest addition first; rail jumps and auto-scroll indices account for the extra shelf | saving is instant on a TV remote, survives restarts, and needs no engine round trip or account |
| Removing would require opening Detail | Remote MENU on a focused My List card removes it in place (same interaction as Continue Watching's `MENU = REMOVE`), and toggling `✓ MY LIST` in Detail also removes | low-effort removal from either surface; row disappears the moment the last entry is removed |

## 2. Layout shift

- `SgButton` keeps a fixed 30 dp height and 1 dp border in both states (`go` only changes border and
  text colour), so flipping `+ MY LIST` ↔ `✓ MY LIST` does not change the row height or move PLAY.
- The My List shelf is an ordinary `HomeCatalogueRow` item; it is inserted above Because you watched
  and the catalogue rows only when non-empty; the focus auto-scroll uses the explicit
  `listIndex = hero + Continue` and `-96` offset, so the whole shelf clears the fixed top bar.
- PosterCard geometry is unchanged (no new overlay on My List cards; badges are not used here).

## 3. Mobile native

- Not applicable: Android TV / Fire TV D-pad surface. Focus order verified: Detail opens with PLAY
  focused; RIGHT moves TRAILER → `+ MY LIST`; OK toggles; Home DOWN from hero enters the My List
  shelf; remote MENU removes the focused card.

## 4. Motion review

- No new animation: focus and saved state swap border/fill/label instantly, matching SgButton and
  PosterCard's existing focus treatment. Motion search: n/a — no motion added.

## 5. Design engineering details

- `MyList.kt`: SharedPreferences `ivriir_mylist` / `entries`; JSON array of
  `Entry(tmdbId, type, title, year, rating, poster, backdrop, description, addedAt)`; sorted by
  `addedAt` descending; key `type:tmdbId`; `MAX_ENTRIES = 100`; `list/contains/toggle/remove`.
  Local only, no accounts, no telemetry. `toRowItem()` converts back to `EngineApi.RowItem`.
- `MainActivity.kt`: Home holds `myList: List<EngineApi.RowItem>` loaded in the same
  `LaunchedEffect(Unit)` as Continue Watching (disk only); `forgetFromMyList` logs
  `mylist remove tmdb=… size=…`; `LaunchedEffect(scrollTarget, rows, resume, forYou, myList)`
  offsets include `myListOffset`; Detail holds `inMyList` initialised from `MyList.contains` and
  `SgButton(... go = inMyList)` calls `MyList.toggle`, logging `mylist toggle tmdb=… in=…`;
  `HomeCatalogueRow` gained optional `onRemove`/`hint`; `PosterCard` gained optional `onRemove`
  wired to the remote `Key.Menu` preview key handler.
- No engine change for G3; no new dependencies; `assembleRelease` green.
- QA harness `qa/app_flow.py` untouched for G3.

## Evidence

- User path driven: clean install Home → Search "game of thrones" → first result → Detail →
  RIGHT×2, OK (`+ MY LIST` → `✓ MY LIST`) → BACK Home (MY LIST [1]) → Search "the dark knight" →
  first result → Detail → RIGHT×2, OK → BACK Home (MY LIST [2], newest first) → force-stop/relaunch
  (still [2]) → DOWN focus My List card → MENU remove (row [1]) → Search "the dark knight" → Detail
  shows `✓ MY LIST` → RIGHT×2, OK (removed) → Home (no MY LIST row) → force-stop/relaunch (still
  hidden).
- Persisted state seeded: `pm clear` then real app actions; verified across force-stop/relaunch
  after adding two titles and after emptying the list.
- Screenshots inspected and presented: `qa/runs/mylist-home-empty.png`,
  `qa/runs/mylist-detail-add.png`, `qa/runs/mylist-detail-add-focused.png`,
  `qa/runs/mylist-detail-added.png`, `qa/runs/mylist-detail-added2.png`,
  `qa/runs/mylist-home-two.png`, `qa/runs/mylist-home-restart.png`,
  `qa/runs/mylist-home-focused.png`, `qa/runs/mylist-home-removed-one.png`,
  `qa/runs/mylist-detail-saved.png`, `qa/runs/mylist-detail-removed2.png`,
  `qa/runs/mylist-home-empty-after.png`, `qa/runs/mylist-home-empty-restart.png`.
- Runtime evidence: logcat `home myList size=0 ids=`, `mylist toggle tmdb=1399 in=true`,
  `mylist toggle tmdb=155 in=true`, `home myList size=2 ids=movie:155,tv:1399` (twice across a
  restart), `mylist remove tmdb=1399 size=1`, `mylist toggle tmdb=155 in=false`,
  `home myList size=0 ids=` (twice across a restart); 0 FATAL EXCEPTION.
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md` and
  `memory/Ivriir/current-state.md`.
- Build: `assembleRelease` green; installed on emulator-5554; reports validated clean.
- No new visual direction: additions reuse the locked C — Signal Guide language and existing
  SgButton / PosterCard / Home shelf components (studies `ivriir-detail`, `ivriir-home`).

## Research

Live references inspected 2026-12-14 (also recorded in the session memory `## Research` table):

| # | Source | URL | Saw | Adopt / reject |
|---|---|---|---|---|
| 1 | Netflix Help Center — How to use 'My List' | https://help.netflix.com/en/node/10523 | Add from a title page ("Add to My List"), remove from a title ("Remove from My List"), My List row on the home/menu; titles ordered starting with recently added | Adopt: labelled add/remove toggle on Detail and a My List row on Home, newest first. Reject: 2000-entry edit/delete management and mobile swipe gestures (not needed on a TV; remote MENU remove matches the Continue row) |
| 2 | Apple TV User Guide — Watch Now in the Apple TV app | https://support.apple.com/guide/tv/atvbe160da08/14.0/tvos/14.0 | Add to Up Next changes to "In Up Next" once saved; remove by selecting In Up Next or long-press on the Up Next row | Adopt: button label reflects membership (`+ MY LIST` ↔ `✓ MY LIST`) and removal from the row via the remote's MENU key. Reject: merging saved titles into Continue Watching — Continue keeps resume progress, My List keeps planned titles |
| 3 | NN/g — Shopping Cart or Wishlist? Saving Products for Later in Ecommerce (outside product category) | https://www.nngroup.com/articles/wishlist-or-cart | Save for Later must be discoverable, clearly labelled, low-effort and must not require registration; "My List" is a neutral name; immediate feedback matters | Adopt: visible `MY LIST` button next to PLAY, local with no account, immediate label/outline feedback. Reject: login prompts and dual wishlist / save-for-later systems |

Anti-reuse call: the toggle reuses Ivriir's own `SgButton` and the shelf reuses Home's
`HomeCatalogueRow`/`PosterCard` inside the locked Signal Guide language; no other design-chooser
app's world, palette, type pairing or card recipe was reused.
