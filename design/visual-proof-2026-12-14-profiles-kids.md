# Visual proof — Ivriir Profiles + Kids mode (G4)

- Date: 2026-12-14 (host; emulator clock 2026-12-15 02:28–02:46)
- Harness/driver: adb (`emulator-5554`) + app D-pad flow + logcat `IvriirDiag`
- App URL: native Android TV app `com.ivriir.tv` (no URL)
- User viewport: 1920×1080, Fire TV layout
- Persisted state seeded: `pm clear com.ivriir.tv`, then created the KIDS profile in the app's
  Profiles screen, set PIN 1111 in the app, created Continue Watching by playing Bluey S1E1 past
  30 s in the kids profile; force-stop + relaunch used after playback and while main was active
- Runtime driver: adb input/screencap/logcat (Chrome DevTools does not apply to a native app)

## Acceptance path

> From **Home**, open the rail's **Profiles** entry, click **+ NEW PROFILE**, toggle **KIDS
> PROFILE** ON (cap `PG / TV-PG` shown), click **SAVE PROFILE**, then click the **KIDS** card to
> switch. Expect kids-only Home rows and a KIDS rail footer. Type "game of thrones" in Search and
> expect **no results**; type "bluey" and expect kid-safe results with a normal Detail. Expect a
> restricted title's Detail (forced via QA deep link) to show **BLOCKED IN KIDS PROFILE** with no
> PLAY. Play Bluey in the kids profile and restart: expect Continue Watching only in KIDS; switch
> to YOU (PIN-gated) and restart: Bluey must not appear there; switch back to KIDS with the PIN:
> Bluey's Continue Watching is still there.

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Home (main profile) | 1920×1080 | Rail shows `Profiles` entry; footer shows `PROFILE ● YOU` | `qa/runs/g4-home-main.png` | PASS |
| 2 | Profiles screen, first run | 1920×1080 | One `YOU` card (`ADULT · NO CAP`, `● ACTIVE`, focused), `+ NEW PROFILE`, `PIN · OFF`, cap footnote | `qa/runs/g4-profiles-screen.png` | PASS |
| 3 | Actions row focus | 1920×1080 | `+ NEW PROFILE` focused (signal fill); KIDS card active | `qa/runs/g4-profiles-kids-active.png` (and `qa/runs/g4-profiles-actions-focus.png`) | PASS |
| 4 | New profile editor | 1920×1080 | `NEW PROFILE` panel: avatar ▲, NAME `PROFILE 2`, `KIDS PROFILE OFF · NO CAP`, SAVE/CANCEL | `qa/runs/g4-profile-editor.png` | PASS |
| 5 | KIDS toggle ON | 1920×1080 | Toggle focused (signal border), amber `ON · MOVIES ≤ PG · SERIES ≤ TV-PG`, name auto-set `KIDS` | `qa/runs/g4-profile-editor-kids-on.png` | PASS |
| 6 | SAVE focused | 1920×1080 | `SAVE PROFILE` focused (white focus border) | `qa/runs/g4-profile-editor-save-focus.png` | PASS |
| 7 | Profiles screen after save | 1920×1080 | `YOU` + `KIDS · PG / TV-PG` cards; KIDS card focused (`OK = SWITCH`) | `qa/runs/g4-profiles-2-cards.png` | PASS |
| 8 | Kids Home after switching | 1920×1080 | Hero Home Alone (PG); `TOP 10 FOR KIDS` 10 ranked; rail footer `PROFILE ▲ KIDS · KIDS · PG / TV-PG` | `qa/runs/g4-home-kids.png` | PASS |
| 9 | Kids Search — restricted query | 1920×1080 | `game of thrones` → `NO MATCHES FOR “GAME OF THRONES”`, strip `NO RESULTS` | `qa/runs/g4-kids-search-blocked.png` | PASS |
| 10 | Kids Search — allowed query | 1920×1080 | `bluey` → 7 results (Bluey TV-Y, Bluey Minisodes, …), first card focused | `qa/runs/g4-kids-search-bluey.png` | PASS |
| 11 | Kids Detail — allowed title | 1920×1080 | Bluey Detail: `TV-Y`, genres, PLAY / TRAILER / + MY LIST, cast, S01 episode still; footer KIDS | `qa/runs/g4-kids-detail-allowed.png` | PASS |
| 12 | Kids Detail — restricted title | 1920×1080 | Amber `BLOCKED IN KIDS PROFILE` box: `TV-MA IS ABOVE THE KIDS PROFILE LIMIT (PG / TV-PG)`; no PLAY, no TRAILER, no episodes, no More like this; `BLOCKED` pill | `qa/runs/g4-kids-detail-blocked.png` | PASS |
| 13 | Kids Home after playing Bluey + restart | 1920×1080 | `CONTINUE` row: Bluey S1 E1 8% · 6:42 left; `BECAUSE YOU WATCHED BLUEY [12]` kid-safe posters | `qa/runs/g4-kids-continue.png` | PASS |
| 14 | Profiles, KIDS active | 1920×1080 | KIDS card focused, `● ACTIVE`; YOU `OK = SWITCH`; `PIN · OFF` | `qa/runs/g4-profiles-kids-active.png` | PASS |
| 15 | PIN focused | 1920×1080 | `PIN · OFF` focused (signal fill) | `qa/runs/g4-profiles-actions-focus.png` | PASS |
| 16 | Set PIN pad | 1920×1080 | `SET A NEW 4-DIGIT PIN`, 4 empty slots, 1–9 / DEL / 0 / CANCEL grid, digit 1 focused | `qa/runs/g4-pin-set-pad.png` | PASS |
| 17 | PIN enabled | 1920×1080 | `PIN · ON` (signal outline), hint `OK ON PIN = TURN OFF (ASKS PIN)` | `qa/runs/g4-pin-set-done.png` | PASS |
| 18 | Switch to YOU prompts PIN | 1920×1080 | `ENTER PIN TO SWITCH TO YOU` pad | `qa/runs/g4-pin-switch-pad.png` | PASS |
| 19 | Wrong PIN | 1920×1080 | Amber `WRONG PIN`, slots reset, stays on KIDS profile | `qa/runs/g4-pin-wrong.png` | PASS |
| 20 | Correct PIN → main Home | 1920×1080 | Normal rows (`TOP 10 THIS WEEK`), no Continue row (Bluey not leaked), footer `PROFILE ● YOU` | `qa/runs/g4-home-main-after-pin.png` | PASS |
| 21 | Profiles, YOU active after restart | 1920×1080 | YOU card focused/active, `PIN · ON`, KIDS card `OK = SWITCH` | `qa/runs/g4-profiles-main-active.png` | PASS |
| 22 | Switch to KIDS prompts PIN | 1920×1080 | `ENTER PIN TO SWITCH TO KIDS` pad | `qa/runs/g4-pin-switch-kids-pad.png` | PASS |
| 23 | Kids Home after PIN switch + restart | 1920×1080 | `CONTINUE` Bluey 8% and `BECAUSE YOU WATCHED BLUEY` still present in KIDS only | `qa/runs/g4-kids-continue-after-restart.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Engine `/v1/rows?cap=pg` | n/a (engine probe, no console) | HTTP 200 (668 ms cold, 55–122 ms warm) | `Top 10 for kids` 10 rank 1..10, `Kids movies` 12, `Kids series` 12, `Family top rated` 11; every item's `/v1/detail` cert verified allowed (G/PG and TV-Y/TV-Y7/TV-G/TV-PG) | PASS |
| 2 | Engine search with cap | n/a (engine probe, no console) | HTTP 200 | `q=game of thrones` cap=pg → 0; `q=bluey` cap=pg → 7 (TV-Y/G); `q=the dark knight` cap=pg → 0, cap=pg13 → 7 (PG-13) | PASS |
| 3 | Engine detail/for-you with cap | n/a (engine probe, no console) | HTTP 200 | detail 1399 cap=pg similar=0; detail 82728 (Bluey) similar=12 all TV-Y/TV-G/TV-Y7/TV-PG; for-you 82728 → 12 kid-safe items | PASS |
| 4 | Create KIDS profile | logcat: `profile add id=pmxo38tkw name=KIDS kids=true avatar=1`; 0 app errors | none (local) | KIDS card appears; logcat `profile switch … name=KIDS kids=true cap=pg` after selecting it | PASS |
| 5 | Kids Home | logcat: `home profile=pmxo38tkw kids=true cap=pg rows=Top 10 for kids:10, Kids movies:12, Kids series:12, Family top rated:11` | `/v1/rows?cap=pg` 200 | kids rows rendered; hero Home Alone (PG) | PASS |
| 6 | Kids Search | logcat: 0 errors; `nav detail tmdb=82728` on Bluey | `/v1/search?q=game+of+thrones&cap=pg` 0 items; `q=bluey&cap=pg` 7 items | restricted query shows NO MATCHES; Bluey list shows 7 | PASS |
| 7 | Blocked Detail | logcat: `detail info tmdb=1399 … cert=TV-MA … similar=0`, `detail blocked tmdb=1399 profile=pmxo38tkw cert=TV-MA`; no `detail vixsrc` / `resolve queued` / `premint` / `contract detail` for 1399 | `/v1/detail?id=1399&type=tv&cap=pg` 200 | amber BLOCKED box, no PLAY; nothing resolved or minted | PASS |
| 8 | Kids Continue Watching | logcat after Bluey playback: `home profile=pmxo38tkw kids=true cap=pg`, `home forYou seed=tv:82728 row=Because you watched Bluey items=12` after force-stop/relaunch | `/v1/for-you?…&cap=pg` 200 | CONTINUE Bluey + Because you watched Bluey rendered | PASS |
| 9 | PIN set + wrong + right | logcat: `profile pin set`; wrong 2222 produced no switch; correct 1111 → `profile switch id=main name=YOU kids=false cap=none`; `home profile=main kids=false cap=none rows=…` | `/v1/rows` 200 | WRONG PIN shown; main Home after PIN has no Continue row | PASS |
| 10 | Restart main → switch KIDS | logcat: after restart main `home profile=main kids=false cap=none … home forYou seed=null:null row=none`; after PIN `profile switch id=pmxo38tkw … kids=true cap=pg`, `home forYou seed=tv:82728 row=Because you watched Bluey items=12`; 0 FATAL EXCEPTION | `/v1/rows?cap=pg` + `/v1/for-you` 200 | Bluey absent in main across restart; present in KIDS after restart + PIN switch | PASS |

## What I saw

- Entry: the rail gained a `Profiles` entry (below Series) and the rail footer now shows the active
  profile on every page (`PROFILE ● YOU`, or amber `PROFILE ▲ KIDS / KIDS · PG / TV-PG`). The
  Profiles screen is one column: `WHO'S WATCHING` header, bordered profile cards (avatar glyph,
  name, `ADULT · NO CAP` or amber `KIDS · PG / TV-PG`, `● ACTIVE` / `OK = SWITCH`), the action row
  (`+ NEW PROFILE`, `PIN · OFF/ON`) and a one-line cap footnote.
- Result: the editor opens with the avatar focused; DOWN moves straight to the `KIDS PROFILE`
  toggle, OK flips it amber and changes the default name to `KIDS`; RIGHT reaches SAVE; saving adds
  the `KIDS` card and focuses it. Selecting KIDS switches with no PIN yet and lands on a Home whose
  hero is Home Alone (PG) and whose first shelf is `TOP 10 FOR KIDS` with kid-safe ranks; every row
  returned by the engine under `cap=pg` was verified against `/v1/detail` certification.
- Kids Search returns `NO MATCHES` for "game of thrones" and 7 results for "bluey"; Bluey's Detail
  is normal (TV-Y, cast, episode). A restricted title (QA deep link GoT) shows the amber
  `BLOCKED IN KIDS PROFILE` box (`TV-MA IS ABOVE THE KIDS PROFILE LIMIT (PG / TV-PG)`), a `BLOCKED`
  pill, and no PLAY / TRAILER / episodes / More like this; logcat shows no resolve, queue or mint.
- Continue Watching: after playing Bluey past 30 s and force-stopping, kids Home shows `CONTINUE`
  Bluey S1E1 8% and `BECAUSE YOU WATCHED BLUEY [12]` (kid-safe posters). Setting PIN 1111 shows
  `PIN · ON`; switching to YOU prompts `ENTER PIN TO SWITCH TO YOU`, 2222 shows amber `WRONG PIN`
  and stays on KIDS, 1111 switches to main Home with normal rows and **no Continue row** (Bluey not
  leaked). Restarting main keeps `home forYou seed=null`; switching back to KIDS prompts for the
  PIN, accepts 1111, and shows Bluey's Continue Watching and Because you watched row again.
- Mobile/dark: dark C — Signal Guide, Android TV only; amber is used only for the kids cap and the
  PIN pad / blocked notice; zero radius, mono labels, existing SgButton / SgPrimaryButton.
- Console/network: 0 FATAL EXCEPTION; engine cap endpoints measured in the table above.
- Defects found during the pass: the first editor build let D-pad focus jump from the avatar
  straight to CANCEL and the name field opened the IME on focus, so the KIDS toggle was not
  reachable with a simple D-pad path — fixed with explicit `focusProperties` (avatar DOWN → kids
  toggle, RIGHT → name, kids RIGHT → SAVE). Engine rows needed exact-certification discover plus a
  fail-closed cert verification after `certification.lte=PG` returned NR titles and `certification=PG`
  returned an NR title in `release_dates`; cert parsing for standalone endpoints was fixed
  (top-level `results`).

## Fixes made

- `Profiles.kt`: local profile store (`ivriir_profiles/state` JSON: profiles, active id, optional
  PIN hash), `AVATARS` glyph set, `capParam` (`pg` for kids), `certAllowed` fail-closed rule,
  `scopedKey` (main keeps legacy keys, other profiles namespaced), SHA-256 PIN hash.
- Engine `440d8a49-bd46-443d-b8ad-b92b2e82ba66`: `cap=pg|pg13` on `/v1/rows` (exact-cert discover
  G/PG and TV-Y/TV-Y7/TV-G/TV-PG/TV-Y7-FV + fail-closed cert verification of every returned item,
  kids rows `Top 10 for kids`, `Kids movies`, `Kids series`, `Family top rated`), `/v1/search`
  (cert-filtered candidates, ≤20 allowed), `/v1/detail` (similar filtered), `/v1/for-you`
  (recommendations filtered); certification cache (6 h per isolate).
- `ProfileScreens.kt`: Profiles screen (cards, editor with name/avatar/kids cap display, PIN pad
  for set/clear/switch, explicit focus map, `profile add/switch/pin` logcat lines).
- `MainActivity.kt`: `Screen.Profiles`, rail `Profiles` entry + active state, rail footer active
  profile block, `onProfileSwitched` clears Search cache and reloads Home, kids row rail-target
  mapping (`Top 10 for kids` etc.), Home/Search pass the profile cap, Detail waits for the
  enrichment certification, fails closed with an amber `BLOCKED IN <PROFILE>` box, hides
  PLAY/TRAILER/episodes/More like this and never resolves/queues/mints a blocked title.
- `EngineApi.kt`: `cap` parameter on `rows/forYou/search/detail`.
- `ContinueWatching.kt`, `MyList.kt`, `PlayerPrefs.kt`: keys scoped per profile via
  `Profiles.scopedKey` (main unchanged, so existing data stays on the main profile).
- Reports: `design/polish-2026-12-14-profiles-kids.md`,
  `design/visual-proof-2026-12-14-profiles-kids.md`.

## Evidence to present

- `qa/runs/g4-profiles-screen.png` — Profiles screen baseline.
- `qa/runs/g4-profile-editor-kids-on.png` — kids toggle ON with the cap shown.
- `qa/runs/g4-profiles-2-cards.png` — YOU + KIDS cards.
- `qa/runs/g4-home-kids.png` — kids Home rows + KIDS footer.
- `qa/runs/g4-kids-search-blocked.png` — restricted search returns nothing.
- `qa/runs/g4-kids-search-bluey.png` — kid-safe search results.
- `qa/runs/g4-kids-detail-allowed.png` — Bluey Detail (TV-Y).
- `qa/runs/g4-kids-detail-blocked.png` — restricted Detail blocked with explanation.
- `qa/runs/g4-kids-continue.png` — kids Continue Watching + Because you watched Bluey.
- `qa/runs/g4-pin-set-pad.png` / `qa/runs/g4-pin-wrong.png` / `qa/runs/g4-pin-switch-pad.png` — PIN set, wrong, prompt.
- `qa/runs/g4-home-main-after-pin.png` — main Home after PIN, no Bluey leak.
- `qa/runs/g4-kids-continue-after-restart.png` — kids Continue Watching intact after restart + PIN switch.

## Remaining gaps

- Verified on `emulator-5554` only; Fire TV pass not run (TV build predates G1–G4).
- Only one kids cap tier is exposed in the UI (`pg`: movies ≤ PG, series ≤ TV-PG); the engine also
  supports `cap=pg13` (PG-13 / TV-14) but there is no profile-editor toggle for a teen tier yet.
- PIN gates profile switching and turning the PIN off; creating a new profile does not itself ask
  for the PIN (the new profile still cannot be entered without the PIN), and there is no recovery
  flow beyond clearing app data.
- Profiles cannot be renamed, edited after creation, or deleted from the UI; avatars cycle through 6
  glyphs only.
- Per-profile `PlayerPrefs` quality scoping and per-profile My List are implemented through
  `Profiles.scopedKey` but were not exercised end-to-end via the player quality menu / My List in
  this pass (Continue Watching, the acceptance item, was verified live).
- The blocked-title test used the QA deep link (`--ei tmdb 1399 --es type tv --ei detail 1`) because
  the normal UI paths are filtered; logcat shows the app's `diag deeplink launch` diagnostic, which
  is expected for diagnostics and not an acceptance playback run.
- Profiles is a new page implemented inside the existing Signal Guide language (research + reports
  recorded) without a separate six-variation Design Chooser study.
