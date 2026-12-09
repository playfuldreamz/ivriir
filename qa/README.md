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
```

Then, always:

```powershell
python qa/verify_run.py qa/runs/<ts>
```

`verify_run.py` exits non-zero and prints the exact violation when a run is not acceptance-grade.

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
