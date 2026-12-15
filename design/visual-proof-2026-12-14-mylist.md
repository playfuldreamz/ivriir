# Visual proof — Ivriir My List (G3)

- Date: 2026-12-14 (host; emulator clock 2026-12-15 01:51–01:57)
- Harness/driver: adb (`emulator-5554`) + app D-pad / remote MENU flow + logcat `IvriirDiag`
- App URL: native Android TV app `com.ivriir.tv` (no URL)
- User viewport: 1920×1080, Fire TV layout
- Persisted state seeded: `pm clear com.ivriir.tv`, then titles added through the real Detail
  action (`+ MY LIST`); force-stop + relaunch after adding two and after removing; no direct
  preference edits.
- Runtime driver: adb input/screencap/logcat (Chrome DevTools does not apply to a native app)

## Acceptance path

> From **Search**, click a result (Game of Thrones), click **+ MY LIST** on Detail, expect it to
> become **✓ MY LIST**; repeat with a second title (The Dark Knight). Expect **MY LIST** on Home
> with both posters (newest first), still there after an app restart. Press **MENU** on a focused
> My List card, expect it removed from the row; click the remaining title, click **✓ MY LIST**,
> expect it removed; when the list is empty the MY LIST row disappears and stays gone after a
> restart.

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Home after `pm clear` | 1920×1080 | Hero + Top 10 directly; **no** MY LIST row | `qa/runs/mylist-home-empty.png` | PASS |
| 2 | Detail — Game of Thrones, before adding | 1920×1080 | `+ MY LIST` bordered button after PLAY / TRAILER | `qa/runs/mylist-detail-add.png` | PASS |
| 3 | Detail — `+ MY LIST` focused | 1920×1080 | Solid signal fill, dark label `+ MY LIST` | `qa/runs/mylist-detail-add-focused.png` | PASS |
| 4 | Detail — after OK | 1920×1080 | Label becomes `✓ MY LIST` | `qa/runs/mylist-detail-added.png` | PASS |
| 5 | Detail — The Dark Knight, after adding | 1920×1080 | `✓ MY LIST` focused (signal fill), second entry saved | `qa/runs/mylist-detail-added2.png` | PASS |
| 6 | Home with two saved titles | 1920×1080 | `MY LIST [2]` + `MENU = REMOVE` hint; cards The Dark Knight then Game of Thrones | `qa/runs/mylist-home-two.png` | PASS |
| 7 | Home after force-stop + relaunch | 1920×1080 | `MY LIST [2]` with both posters persisted | `qa/runs/mylist-home-restart.png` | PASS |
| 8 | Home — My List row focused with D-pad | 1920×1080 | Game of Thrones card focused (2 dp signal ring); row auto-scrolled fully into view | `qa/runs/mylist-home-focused.png` | PASS |
| 9 | After remote MENU on the focused card | 1920×1080 | `MY LIST [1]` shows only The Dark Knight | `qa/runs/mylist-home-removed-one.png` | PASS |
| 10 | Detail — The Dark Knight reopened | 1920×1080 | `✓ MY LIST` shown with signal outline/text (saved state persisted) | `qa/runs/mylist-detail-saved.png` | PASS |
| 11 | Detail — after OK on `✓ MY LIST` | 1920×1080 | Label back to `+ MY LIST` (focused, solid signal) | `qa/runs/mylist-detail-removed2.png` | PASS |
| 12 | Home after last title removed | 1920×1080 | MY LIST row gone; Top 10 is first shelf under hero | `qa/runs/mylist-home-empty-after.png` | PASS |
| 13 | Home after restart, list empty | 1920×1080 | MY LIST row still gone | `qa/runs/mylist-home-empty-restart.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Fresh install Home | logcat: 0 app errors; `home myList size=0 ids=` | `/v1/rows` 200 | no personalised/My List row rendered | PASS |
| 2 | Add Game of Thrones | logcat: `nav detail tmdb=1399`, `mylist toggle tmdb=1399 in=true` | `/v1/detail?id=1399&type=tv` 200 | Home reload logs `home myList size=1 ids=tv:1399` | PASS |
| 3 | Add The Dark Knight | logcat: `nav detail tmdb=155 type=movie`, `mylist toggle tmdb=155 in=true` | `/v1/detail?id=155&type=movie` 200 | Home reload logs `home myList size=2 ids=movie:155,tv:1399` | PASS |
| 4 | Restart | logcat: `home myList size=2 ids=movie:155,tv:1399` after force-stop + launch | `/v1/rows` 200 | both entries loaded from SharedPreferences `ivriir_mylist/entries` | PASS |
| 5 | MENU remove | logcat: `mylist remove tmdb=1399 size=1` | none | row count 2 → 1; Game of Thrones card removed | PASS |
| 6 | Toggle off in Detail | logcat: `nav detail tmdb=155`, `mylist toggle tmdb=155 in=false` | `/v1/detail?id=155&type=movie` 200 | Home reload logs `home myList size=0 ids=` | PASS |
| 7 | Restart after empty | logcat: `home myList size=0 ids=`; 0 FATAL EXCEPTION lines | `/v1/rows` 200 | MY LIST row absent | PASS |

## What I saw

- Entry: a clean install shows the hero and Top 10 with no My List placeholder. On Detail the new
  `+ MY LIST` button sits to the right of PLAY and TRAILER in the same bordered SgButton style;
  when focused it fills signal green with dark text; pressing OK flips the label to `✓ MY LIST`
  and outlines it in signal.
- Result: after adding Game of Thrones and The Dark Knight, Home shows `MY LIST [2]` directly under
  the hero (no Continue row in this state), with `MENU = REMOVE` at the right of the header and the
  two poster cards, newest addition first. D-pad DOWN focuses the second card, the shelf scrolls
  into view and the focus ring is the shared 2 dp signal border. Remote MENU removes the focused
  card and the row updates immediately to `[1]`. Reopening The Dark Knight shows `✓ MY LIST` still
  saved; pressing it flips back to `+ MY LIST`; Home reloads with the MY LIST row gone. A restart
  confirms both the saved list and the empty list persist.
- Mobile/dark: dark C — Signal Guide, Android TV only; no palette, type or radius changes; the
  button reuses the existing SgButton and the row reuses Home's PosterCard + shelf header.
- Console/network: no FATAL EXCEPTION; logcat shows the expected toggle/remove lines; the only
  network calls are the existing `/v1/rows`, `/v1/search`, `/v1/detail` and `/v1/play` requests.
- Defects found: none in the feature. The emulator was also being driven by another session
  during the window, which interrupted some scripted key sequences; each captured step above is
  from a run where the app was foreground and confirmed by the logcat line and screenshot.

## Fixes made

- Added `MyList.kt`: SharedPreferences `ivriir_mylist` / `entries`, JSON array of full catalogue
  cards (tmdbId, type, title, year, rating, poster, backdrop, description, addedAt), newest first,
  one entry per `type:tmdbId`, max 100, `list/contains/toggle/remove`, local only.
- Detail: `+ MY LIST` / `✓ MY LIST` SgButton next to PLAY/TRAILER; membership initialised from disk
  on open and toggled with immediate label feedback; logcat `mylist toggle tmdb=… in=…`.
- Home: loads My List from disk with Continue Watching; renders `MY LIST` shelf directly under the
  hero/Continue and before Because you watched and the catalogue rows, only when non-empty; rail
  jump offsets and focus auto-scroll indices updated; `MENU = REMOVE` header hint; MENU on a focused
  My List card removes the entry (`mylist remove tmdb=… size=…`); PosterCard gained an optional
  `onRemove` handler.
- Reports: `design/polish-2026-12-14-mylist.md`, `design/visual-proof-2026-12-14-mylist.md`.

## Evidence to present

- `qa/runs/mylist-home-empty.png` — clean Home, no My List row.
- `qa/runs/mylist-detail-add.png` — Detail with `+ MY LIST`.
- `qa/runs/mylist-detail-add-focused.png` — `+ MY LIST` focused.
- `qa/runs/mylist-detail-added.png` — `✓ MY LIST` after OK.
- `qa/runs/mylist-home-two.png` — Home with two saved titles after adding.
- `qa/runs/mylist-home-restart.png` — same list after restart.
- `qa/runs/mylist-home-focused.png` — My List row focused with D-pad.
- `qa/runs/mylist-home-removed-one.png` — after MENU remove.
- `qa/runs/mylist-detail-saved.png` — saved state on Detail.
- `qa/runs/mylist-detail-removed2.png` — toggled off.
- `qa/runs/mylist-home-empty-restart.png` — row hidden after emptying and restarting.

## Remaining gaps

- Verified on `emulator-5554` only; TV not run for G3 (the installed TV build also predates G1–G3).
- The 100-entry cap and duplicate-add guard are enforced by `MyList.toggle/contains` but not
  exercised with that many entries live (duplicate add is prevented by toggling: pressing again
  removes).
- No reorder/edit mode in My List (newest first only); reordering/sorting is not in the G3
  acceptance.
- The emulator was shared with another session running launcher/icon checks during the pass;
  several scripted attempts were discarded when the launcher took foreground; only guarded,
  foreground-confirmed captures are listed above.
