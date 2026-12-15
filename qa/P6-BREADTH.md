# P6 breadth table - 2026-12-15

Published P6 metric + QA table: real app flow across 5 currently-uncached classics and 4 currently
engine-covered catalogue movies, with the engine ladder recorded next to the decoded rung.

- Build: Ivriir `280419c` (gk108; gk107 + resolve-effect hygiene). Emulator-5554, Android 9 / API 28,
  1920x1080 density 2.0, software decoders (no UHD decoder).
- QA device: `emulator-5554` per the testing contract (QA sweeps belong on the emulator; the Fire TV
  AFTMM was used for the G1-G7 final sign-off on gk107 and was not wiped for this sweep).
- Harness: `qa/p6_breadth.py --serial emulator-5554 --out qa/runs/p6-breadth-20261215` - each case is
  a clean `qa/app_flow.py --allow-short --soak-seconds 25 --title <title>` child run (default flow:
  real Search -> Detail -> PLAY, 25 s soak, then the 720p down-switch). Device data is reset in
  front of each case. Selected cases are frozen in `cases.json` in the run directory.
- Ladder column: `GET /v1/play?id=<tmdb>&type=movie` variants + `guaranteedRung` read after the run
  (`none (device-only)` = engine has no candidates, playback came from the device path).
- Raw run directories: `qa/runs/p6-breadth-20261215/<kind>-<title>/` (screenshots, `report.json`,
  `report.md`); generated `TABLE.md` in the same directory (qa/runs is gitignored local evidence).

## Engine catalogue snapshot at run start

`GET /v1/coverage?detail=1&perRow=20` at 2026-12-15T10:18:16Z: 68 titles, 13 covered (coveragePct
19.1), 21 device-only (playablePct 50.0), 34 missing; ladderTitles 22, with1080Titles 9,
with2160Titles 0; q1080Pct 13.2, q2160Pct 0; perBackend cinesrc 13. Covered movie ladders at run
time were `[720,1080]` (guaranteed 720 or 1080); no portable 2160 variant is currently stored in
the engine, so 4K is a device source-switch path (vidfast pre-mint), not an engine ladder rung.
(Note: `/v1/coverage` counts the engine's portable ladder only; device vixsrc/vidfast capability is
reported separately as `deviceOnlyTitles`/`playablePct`.)

## Table

| kind | title | ladder | decode | source | switch | incidents | result | wall |
|---|---|---|---|---|---|---|---|---|
| uncached | Pulp Fiction | none (device-only) | 1920x1080 | vidfast-direct | 720p landed | none | **PASS** | 204s |
| uncached | Fight Club | none (device-only) | 1920x1080 | vidfast-direct | 720p landed | none | **PASS** | 136s |
| uncached | GoodFellas | none (device-only) | 1920x1080 | vidfast-direct | 720p landed | none | **PASS** | 135s |
| uncached | Se7en | none (device-only) | 1920x1080 | vidfast-direct | 720p landed | none | **PASS** | 130s |
| uncached | The Silence of the Lambs | none (device-only) | 1328x720 | vidfast-direct | 720p landed | none | **PASS** | 119s |
| cached | Demon Slayer: Kimetsu no Yaiba Infinity Castle | 720/1080 (g=1080) | 1920x1080 | cinesrc | 720p landed | none | **PASS** | 132s |
| cached | Avengers: Doomsday | 720/1080 (g=720) | 1920x1080 | cinesrc | 720p switch not landed | none | **FAIL** | 153s |
| cached | Clayface | 720/1080 (g=1080) | 1920x1080 | cinesrc | 720p landed | none | **PASS** | 194s |
| cached | Bad Day | 720/1080 (g=1080) | 1920x1080 | cinesrc | 720p switch not landed | none | **FAIL** | 181s |

Notes on the two FAIL rows (both are harness 720p down-switch scoring, not playback incidents):

- **Avengers: Doomsday**: the cinesrc source for this title is a 1:00 countdown/promo clip ("is not
  out until December 18, 2026"), not the feature. Playback was healthy 1920x1080 cinesrc for the
  25 s soak with 0 incidents; by the time the harness opened the quality menu and picked 720p the
  60 s clip had ended and the player returned to Home, so the switch could not land. This is a
  source-data observation (unreleased title's placeholder asset) and an honest FAIL on the switch
  step; it should not be read as 1080p decode failure.
- **Bad Day**: healthy 1920x1080 cinesrc playback through the 25 s soak and through the switch
  attempt (0 incidents, picture stayed 1080p; the 720p menu row highlighted, menu closed, no
  `apply ui target=720` landed within the harness window). Likely the cold-link/rescue/watchdog
  guard deferred the manual 720 pin; the harness requires a landed switch or a logged refusal, so
  it scores FAIL. Earlier in the same build `--visual` trial on Bad Day (`qa/runs/p6-trial3`) got
  PASS with decode 1920x1080 and a clean refusal of the 2160 vidfast row (emulator has no UHD
  decoder); that run is not mixed into this uniformly-switched table.

## P6 findings

1. **Uncached classics reach 1080p on this build without engine candidates** (4/5 at 1920x1080,
   1/5 at 1328x720) via the device vidfast-direct pre-mint path triggered by Search warm. Engine
   `/v1/play` still reports `none` for all five afterwards (no `/v1/request` was needed because the
   device path satisfied PLAY). This is good product breadth on the emulator, but engine-side
   portable coverage remains 13/68 (19.1%) for cold devices/titles that vixsrc/vidfast cannot mint.
2. **Silence of the Lambs is 720-class** (1328x720 decode at 720p pin, vidfast-direct) - the P6
   rung table must report decode, not the title's expected tier; this is the one uncached sample
   below 1080p.
3. **Cached engine movies** all decoded 1920x1080 from cinesrc with ladders `[720,1080]` (g 720 or
   1080); 0 portable 2160 rungs exist in the engine coverage sample. 4K playback is device
   vidfast-direct and was proven on hardware in the gk107 TV sign-off (GoT S1E1 `rend=3840x2160`
   state=3 after warm-search pre-mint; earlier Bad Day/Odyssey 4K TV runs).
4. **The emulator has no UHD decoder**, so the 4K rows/switches are not judged here; the
   `--visual` trial on Bad Day cleanly refused 2160 and stayed on cinesrc 1080. TV AFTMM sign-off
   remains the authority for 4K decode.
5. **Harness fixes needed to make the table reproducible** (all in this commit): G1's empty Search
   screen has no `RESULTS` count until typing (`r.require("RESULTS")` moved after typing); the
   focused Search `EditText` carries the query text and could be mistaken for a right-column result
   card in `card_index_at`; long titles failed the old centre-x 220 px column check (now left-edge
   compare); uiautomator on API 28 intermittently returns null-root so `dump()` retries 6 times and
   `_focus_and_open` never presses a direction key on a failed dump; the IME check requires the
   keyboard to be hidden, not just RESULTS visible.

## Reproduce

```powershell
# QA device (emulator) - fresh table in qa/runs/p6-breadth-<timestamp>/TABLE.md
python qa/p6_breadth.py --serial emulator-5554

# resume/rebuild only missing cases from a previous --out directory
python qa/p6_breadth.py --serial emulator-5554 --out qa/runs/p6-breadth-20261215 --reuse

# optional: run only one case (substring match) against the same out
python qa/p6_breadth.py --serial emulator-5554 --out qa/runs/p6-breadth-20261215 --reuse --only "Bad Day"
```
