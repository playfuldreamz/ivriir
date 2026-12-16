# QA contract — read this before testing Ivriir

**Any agent, any harness.** If you are about to claim Ivriir works, this file is the acceptance
test. `qa/verify_run.py` enforces it; a PASS without a verifier-clean run directory is not a pass.

## Non-negotiable rules

1. **Real app flow only.** Home/Search → search the title in the app's own Search screen → open
   Detail → PLAY (or the Home *resume* row). Never launch with `--ei tmdb`, `--ei vidfastPlay`,
   `--ei vidfastProbe` or `--ei qualityAfterMs` for an acceptance run. Those are diagnostics and
   the verifier rejects a run whose recorded launch used them.
2. **Random title, never the same twice in a row** (the harness persists the last title in
   `qa/.last_title.json`). The pool is verified at pick time: engine-covered **and** `/v1/play`
   returns candidates **and** the title is findable at a known row in `/v1/search`.
3. **5 minutes minimum** (`--soak-seconds 300`) with zero incidents before claiming PASS.
   Incidents: `rebufferStart`, `playerError`, `watchdog trigger`, `swap trigger=`, `FATAL`, `ANR`,
   or the player pid disappearing. `--allow-short` exists for iteration only and the verifier
   rejects short runs.
4. **Quality must be proven, not asserted.** Read `rend=` from the player line. A 4K claim needs
   `rend=3840x2160` during the soak, or a switch whose `apply done want=2160 rend=2160`.
   A "1080p" title whose decode is `1280x720` is a FAIL for the quality claim.
5. **Visual evidence is mandatory.** Every run keeps a screenshot per step plus `uiautomator` XML
   under `qa/runs/<ts>/`. Claiming a UI behaviour needs the screenshot; claiming focus/labels needs
   the XML. **If your model cannot read images, say so up front** and use the OCR text
   (`qa/ocr.ps1`) plus the XML; never describe a screenshot you did not see.
6. **Switch indicator.** A manual quality change must log `apply ui target=` and land
   (`apply done`) — or, for a source switch, `switch ui phase=` and `switch rend`. A silent switch
   is a bug, not a pass.
7. **Deploy is not verification.** Probe the already-deployed engine; batch engine deploys.

## Running it

```powershell
# acceptance (5 min, random cached title, real search flow)
python qa/app_flow.py --serial <fire-tv-ip>:5555 --soak-seconds 300 --out qa/runs/<ts>

# 4K acceptance (picks a title whose measured ladder has 2160)
python qa/app_flow.py --serial <ip>:5555 --soak-seconds 300 --prefer-4k --out qa/runs/<ts>

# a specific title while debugging
python qa/app_flow.py --serial <ip>:5555 --soak-seconds 60 --title Gallerist --allow-short

# living-room TV signoff without wiping profile/Continue (skips pm clear + Auto teardown)
python qa/app_flow.py --serial 192.168.1.195:5555 --title "Bad Day" --prefer-4k --keep-data --soak-seconds 300
```

`--keep-data` is the TV-safe mode: it still opens the app's own Search screen and runs the full real
flow, and every `verify_run.py` assertion applies. `verify_run.py` accepts a 4K decode when either
width >= 3840 or height >= 2160 (native 3840x2160 and cinema 3840x1600/3840x2076).

Then, always:

```powershell
python qa/verify_run.py qa/runs/<ts>
```

`verify_run.py` exits non-zero and prints the exact violation when a run is not acceptance-grade.

### P6 breadth table (QA sweep on the emulator)

QA sweeps belong on `emulator-5554` (the living-room TV is final hardware sign-off only; running
`app_flow.py` on it pm-clears the app data). The published P6 table lives at
[`P6-BREADTH.md`](P6-BREADTH.md); regenerate it with:

```powershell
python qa/p6_breadth.py --serial emulator-5554
# resume/rebuild from an existing run directory (skips cases that already have report.json)
python qa/p6_breadth.py --serial emulator-5554 --out qa/runs/p6-breadth-<ts> --reuse
```

Each case is a clean `app_flow.py --allow-short --soak-seconds 25` child run; the table records
the engine ladder (`/v1/play` variants + guaranteedRung), decoded `rend=`, source backend, switch
outcome, incidents and the raw child `report.json` path. The emulator has no UHD decoder: 4K decode
is TV sign-off evidence, while the ladder column shows engine 2160 availability.

## What a run directory must contain

| file | meaning |
|---|---|
| `report.json` | result, args, launch command, soak incidents, switch details, evidence counts |
| `report.md` | human summary |
| `NN-<step>.png` | screenshot per step (search, results, detail/playing, soak end, rail, switching) |
| `report.json: evidence` | shot count and OCR lines, so a verifier does not have to trust prose |

## Findings are part of the test

Watching a flow is not only asserting its goal. Every run reports what it *saw*: a documentary
result instead of the film, a keyboard that swallows the D-pad, a fallback WebView player, a
`FAILED` switch phase. Those go in `report.json: log` (the harness already records them) and the
verifier requires the log to be present, not empty.

## Navigation invariants (learned the hard way - encode these, do not rediscover)

1. **Never press ENTER without a focus assertion.** Every action is `screenshot -> assert -> act`.
   The gate must be geometric: the focused node's bounds contain the target's title node. A blind
   ENTER opened a featured hero, then a wrong film, then soaked it for 5 minutes.
2. **The Search screen is a TWO-COLUMN grid and titles repeat.** The Gallerist (2026) sits left of
   The Gallerist (2021) on one visual row. Card identity is `(title, year)`; position is
   `(visual row, column)` derived from `(y, x)`. Move UP/DOWN between rows, LEFT/RIGHT between
   columns. `qa/test_nav.py` pins this model offline - run it before any device work
   (`python qa/test_nav.py`).
3. **A screen check must match `N RESULTS`, not the word "Search".** Home's side rail contains
   "Search", so a substring check passes on the wrong screen and the next ENTER leaves the app.
   Also assert the dump's root `package` is `com.ivriir.tv`.
4. **Cinema aspect:** encodes report `1920x860`/`3840x1600`. Judge a rung by WIDTH or HEIGHT, never
   height alone, or a healthy 1080/4K picture scores as a drop.
5. **"No 4K available" is a PASS when it refuses cleanly.** New cinema rips have no 4K anywhere;
   the correct behaviour is to keep the healthy source (`switch-failed` + still 1080-class). The
   harness records `switch_outcome: no-4k-available`.
6. **Visual gate first, endurance second.** `--visual --soak-seconds 25` gives six reviewable PNGs
   per title in ~1-2 minutes; a 300 s soak is a separate, deliberate run on flagship paths only,
   after the visual step-through is green. A 5-minute blind soak must never be the first signal.

## Known limitation: repeated runs can poison the leanback IME

Measured 2026-12-10 across several back-to-back runs: after a few Start/Stop cycles the search field
stops accepting text (`TYPE A TITLE` stays empty with the keyboard up, query UPPERCASE), and the run
then fails or appears to hang in the typing step. It is the IME's state, not the app or the network.

Rules that keep the next agent out of that trap:

1. Run **one title per shell invocation** and reset state between them:
   `am force-stop com.ivriir.tv`, `pm clear com.ivriir.tv`, remove `qa/.harness.lock`, wake the panel
   (`input keyevent 224`), then run. The single-title visual flow is the reliable gate.
2. Never start a second harness while one is running. `qa/app_flow.py` holds `qa/.harness.lock`, and
   `qa/sweep.py` reaps stale children under a kill-on-close Windows Job Object, but two shells
   started by hand still collide.
3. If the field will not accept text: `BACK` once (dismiss IME), then retry the run — do not add
   more key events. A permanently wedged IME needs a device reboot; document it rather than pushing
   on.
4. A multi-title sweep is therefore a *sequence of independent single-title runs*, not one long
   process: the sweep script is correct, but the device's IME is not reusable indefinitely.

## No diagnostics exemption (added 2026-12-10)

`--ei tmdb`, `--ei vidfastPlay`, `--ei startAt`, `--ei qualityAfterMs`, `--ei swapAfterMs` and the
`--es hls` shortcut are **not** a debugging tool for this repo, not even to isolate one code path.
A session used `--ei tmdb` "just to diagnose" the automatic 4K upgrade and that is exactly how a
test suite drifts into fiction. The guard is now mechanical:

- the app logs `diag deeplink launch <extras>` for every such extra;
- `qa/app_flow.py` aborts the run the moment it sees that marker;
- `qa/verify_run.py` scans the run directory's logs and rejects any run containing it.

If you need to observe a path in isolation, use `--no-switch` (real flow: search -> detail -> PLAY,
then leave the remote alone and let the logcat show the automatic behaviour). That mode is for
observation, never for acceptance.

## Vision: a text-only model must say so, and pixels are checked mechanically

Some harness models cannot read images (`read_image` answers "model does not declare image input").
That is a real limitation - the tree and OCR tell you WHAT is on screen, not whether it LOOKS right.

What the suite does about it:

1. `qa/pixelcheck.py <run-dir>` asserts what pixels can prove without a VLM: no blank/all-black
   frames, no byte-identical step-to-step screens (a stuck screen), and a steady player frame that is
   not mostly black. `qa/verify_run.py` runs it as part of acceptance, so a blank or frozen run
   cannot pass on text alone.
2. `uiautomator` XML + OCR still supply meaning (labels, pill states, rail rows, TMDB ids).
3. **A human (or a vision model) remains the only judge of visual polish.** When a reply makes a UI
   claim under a text-only model, it must say so and present the PNGs by path so the user can look.

A model that says "the pills look good" without image input is guessing; say "tree says the pill
text is X; I cannot see the rendering".
