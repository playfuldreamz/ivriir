---
repo: Ivriir
status: active
stack: kotlin, compose-tv, media3, cloudflare-worker, d1, python
memory: ../memory/Ivriir/
updated: 2026-12-08
card-version: 1
---

# Ivriir — repo contract

Android TV / Fire TV streaming app backed by a server-side provider health engine.
Mission: **one search → it plays**. Users never see provider lists, dead links or source pickers;
the engine only surfaces backends that currently work and fails over silently.

## Read first

1. [`../memory/Ivriir/current-state.md`](../memory/Ivriir/current-state.md) — canonical state, live
   URLs, open items, do-not-re-derive list.
2. The **last** `## Handoff` in
   [`../memory/Ivriir/session-2026-12-02-0048.md`](../memory/Ivriir/session-2026-12-02-0048.md)
   (active rolling log; current handoff 2026-12-04 ~00:10 UTC).
3. [`../memory/Ivriir/backends-research.md`](../memory/Ivriir/backends-research.md) — in full,
   before touching any provider/backend/stream.
4. **`.agentbus/` — live claim check, mandatory before working a goal.** This repo is its own git
   repo, so a harness opened here loads *this* card and never walks up to `../agents.md`. The bus
   rule therefore has to live here too: run
   `powershell -NoProfile -ExecutionPolicy Bypass -File ../utility/agent-bus/status.ps1 -All`,
   then `... -Goal <g> -Print -Session <your-id>`. Claim before work, `log.ps1` at checkpoints
   (it renews the heartbeat), release at the end. A goal held by another session is read-only
   work. Details: [`../utility/agent-bus/README.md`](../utility/agent-bus/README.md).

Workspace contract: `../agents.md` · machine toolchain: `../workspace/toolchain.md` ·
install: [`INSTALL.md`](INSTALL.md) · client: [`app/README.md`](app/README.md) ·
engine: [`engine/README.md`](engine/README.md).

**Memory:** write the session to `../memory/Ivriir/session-YYYY-MM-DD-HHMM.md` (template:
`../memory/README.md`), overwrite `../memory/Ivriir/current-state.md` at session end, and put
backend findings in `../memory/Ivriir/backends-research.md`.

## Architecture

Thin client → engine → cache; the runner resolves what the Worker cannot.

- `app/` — Kotlin + Compose for TV + Media3 1.5.1, package `com.ivriir.tv`, version 0.2.2.
- `engine/` — Cloudflare Worker + D1: registry, health state, `stream_cache`, request queue,
  coverage. Cannot resolve alone (vidrift gates on TLS fingerprint; browser backends need Chrome).
- `tools/probe/` — resolver (`curl_cffi` + `puppeteer-core`) run by GitHub Actions; drains the
  request queue, then probes/warms.
- `registry/` — git-tracked provider/backend JSON (source of truth) → generated
  `engine/src/registry.json`.
- `plans/01–05` (04 playback quality, 05 4K); `qa/` + `screenshots/` hold device evidence.
- **Backends are the health axis; sites are frontends.** One backend answers identically for every
  registry domain, so one outage can take out many "providers".

## Commands (paths verified 2026-12-04)

### Client build

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$env:ANDROID_HOME = "$env:LOCALAPPDATA%\Android\Sdk"
Set-Location "C:\Users\obose\Documents\Projects\Ivriir\app"
C:\Users\obose\gradle\gradle-8.11.1\bin\gradle.bat assembleDebug --no-daemon
# -> C:\Users\obose\ivriir-build\app\outputs\apk\debug\app-debug.apk
```

`assembleRelease` → `...\ivriir-build\app\outputs\apk\release\app-release.apk`. Signing comes from
`app/local.properties` (gitignored); without it the release falls back to the debug key. The build
directory is outside the repo — never move it back into one.

### Engine

```powershell
$nodeDir = "C:\Users\obose\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\node\bin"
$env:PATH = "$nodeDir;$env:PATH"   # required: pnpm scripts invoke `node`
$node = "$nodeDir\node.exe"
$pnpm = "C:\Users\obose\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\pnpm\bin\pnpm.mjs"
Set-Location "C:\Users\obose\Documents\Projects\Ivriir\engine"
& $node $pnpm run dev        # wrangler dev
& $node $pnpm run typecheck  # tsc --noEmit; clean 2026-12-04
```

Deploy: pipe the vault token `cloudflare-api-token` into `$env:CLOUDFLARE_API_TOKEN`, then
`& $node $pnpm run db:schema` (idempotent) and `& $node $pnpm run deploy`. Never write the token
to a file.

### Tests

```powershell
Set-Location "C:\Users\obose\Documents\Projects\Ivriir"
C:\Users\obose\ivriir-build\venv\Scripts\python.exe -m pytest tools/probe/tests -q
# 35 passed, 1 skipped (2026-12-04)
```

CI `.github/workflows/probe.yml` installs `curl_cffi` + `pytest` + `puppeteer-core`, runs the tests,
then `tools/probe/probe.py` (420 s budget, 10-min limit). The Worker cron `*/30` dispatches it;
GitHub's native `schedule` never fires.

### Device verification

**Two targets exist. Development and QA belong on the emulator; the living-room Fire TV is for
final hardware sign-off only.**

| target | serial | use |
|---|---|---|
| PC emulator (`firetv-api28`, Android 9 / API 28, 1920×1080) | `emulator-5554` | dev, QA sweeps, UI/playback iteration |
| Fire TV AFTMM (mantis; **Android 7.1.2 / API 25**, 32-bit, ~1.79 GB total RAM — measured 2026-12-08) | `192.168.1.195:5555` | **final sign-off only** |

Both can be attached at once, and a bare `adb install` picks the only attached device — so with the
emulator stopped it would write to the TV. Never use an implicit target:

```powershell
# Resolve-AdbTarget THROWS unless a serial is named, and refuses a physical device without
# -AllowPhysical. Every QA/install script must go through it.
. 'C:\Users\obose\Documents\Projects\Ivriir\qa\adb-target.ps1'

$env:IVRIIR_ADB_TARGET = 'emulator-5554'                        # normal work
$Serial = Resolve-AdbTarget                                     # -> emulator-5554
Resolve-AdbTarget -Target '192.168.1.195:5555' -AllowPhysical    # explicit sign-off
```

```powershell
$adb = "C:\Users\obose\AppData\Local\Android\Sdk\platform-tools\adb.exe"
& $adb -s $Serial connect <fire-tv-ip>:5555       # only when signing off on hardware
& $adb -s $Serial install -r "C:\Users\obose\ivriir-build\app\outputs\apk\release\app-release.apk"
& $adb -s $Serial shell am start -n com.ivriir.tv/.MainActivity
# Diagnostics only (NOT acceptance - use qa/app_flow.py)
& $adb -s $Serial shell am start -n com.ivriir.tv/.MainActivity --ei tmdb 157336
& $adb -s $Serial shell am start -n com.ivriir.tv/.MainActivity --ei tmdb 1399 --es type tv --ei season 2 --ei episode 3 --ei startAt 1295000
& $adb -s $Serial logcat -s IvriirDiag
```

Emulator lifecycle: `%LOCALAPPDATA%\Android\Sdk\emulator\emulator.exe -avd firetv-api28`
(~4 min cold boot). Guard test: `qa/visual-sweep/test-target-isolation.ps1`.

**Never ship on emulator evidence alone when the change touches decode, WebView internals, Fire OS
lifecycle or memory.** The emulator has only *software* decoders with no 4K
(`OMX.google.h264.decoder` vs the TV's `OMX.MTK.VIDEO.DECODER.AVC` at 3840×2160@60), a different
WebView (`com.google.android.webview` 66 vs `com.amazon.webview.chromium` 118), and none of Fire
OS's renderer/screensaver behaviour. Measured parity table and the short TV checklist:
`qa/pc-emulator/PARITY.md`. Skill: `.commandcode/skills/android-tv-emulator-target/`.

Release builds are **not debuggable** (`run-as` fails) — use logcat or `uiautomator dump`. Switching
debug ↔ release signatures needs `adb uninstall` (wipes Continue Watching and saved quality). Wake
the TV (`KEYCODE_WAKEUP`) before screenshots; a real 4K UI frame is > 1 MB.

**Player QA OSD is mandatory for visual proof (added 2026-12-16, KF-006):** every direct/QA
player launch used for a screenshot or visual claim must pass `--ei debugOsd 1`. The pinned debug
OSD shows `QA · OSD PINNED`, `LINK <x> Mbps CEIL <rung> PIN/AUTO`, `ACTIVE <rung> <backend> BUF
<s>` alongside the footer. Do not launch player QA without it and do not prove playback quality,
link adaptation or source behavior from logcat alone when the OSD can show it in the same
screenshot. A normal launch (no extra) clears the flag; clear it again when leaving the TV by
launching normally. Direct deep-link/QA runs are diagnostics only — acceptance still goes through
`qa/app_flow.py` (which already passes `--ei debugOsd 1`).

### Where to look

The `IvriirDiag` tag is one stream; these are the lines that answer the usual questions (all
verified present in the source, 2026-12-06). Use `py qa\logcat_diff.py` to see only new lines.

| question | file | log line |
|---|---|---|
| why did the swap rewind / stall | `SwapCoordinator.kt`, `SwapTiming.kt` | `swap trigger=... pos_drift_ms= blackout_ms=` |
| which segments were prefetched | `SwapPolicy.kt`, `SegmentWarmer.kt`, `MediaPlaylist.kt` | `swap-prefetch from= playheadSeg= segs= offsetWaste=` |
| was the prefetch a cache write | `SwapCache.kt` | `prefetch: ... cache=true` |
| why ABR dropped a rendition | `PlaybackPolicy.kt` | `renditions attempt=`, `pstate`, `player attempt=` |
| why a segment was slow | `HttpEngine.kt` | `httpSlow host= totalMs= dnsMs= connectMs= ttfbMs= status=` |
| can this device decode X | `DeviceCapabilities.kt` | `decoderCaps | H.264: ... HEVC: ...` |
| is B really rendering | `SwapCoordinator.kt` | `standby state= surface= rend=` |
| which quality is pinned | `PlayerPrefs.kt` | quality menu / `player attempt=... rend=` |
| what the engine returned | `EngineApi.kt` | `load#n host= type= bytes= ms= mbps=` |

### Registry

`registry/providers/*.json` and `registry/backends/*.json` are the source of truth;
`engine/src/registry.json` is generated. Regeneration snippet: `engine/README.md`.

## Backends and portability

In use: **vidrift** (primary HTTP, TLS-gated), **vixsrc** (coverage, IP-bound → `VixsrcDirect`
on-device), **cinesrc** (headless Chrome, portable, dash-separated TV URLs), **vidlink** (headless
Chrome, portable). **vidfast** is implemented but excluded: IP-bound, 2160p AVC ~16 Mbps.

A URL is only cacheable if it plays from a **different IP** than the one that minted it. Test with
`GET /v1/diag/fetch?url=&referer=` (ingest token) or on the TV. Measured: vidrift, cinesrc, vidlink
portable; **vixsrc and vidfast IP-bound** (403 everywhere else). Cross-IP test every new backend
**before** it enters the cache. Cache is keyed per **episode** (`season`, `episode`; movies 0/0);
only `stream_cache.portable` rows are served.

## Playback / quality verification

**Testing contract: [`qa/README.md`](qa/README.md). Enforced by `python qa/verify_run.py <run-dir>`;
a PASS without a verifier-clean run directory is not a pass.**

- Real app flow only: Home/Search -> title searched in the app's own Search -> Detail -> PLAY (Home
  *resume* is the only shortcut). `--ei tmdb`, `--ei vidfastPlay`, `--ei qualityAfterMs` and
  `--ei swapAfterMs` are diagnostics and are **not exempt when debugging**. The app logs
  `diag deeplink launch ...` for every such extra, `qa/app_flow.py` aborts on it, and
  `qa/verify_run.py` rejects any run whose logs contain it. If you need to isolate a code path,
  reproduce it through the visual flow and read that run's logcat - never launch by title.
- Random cached title, never the same twice in a row; the pool is play-checked (`/v1/play` returns
  candidates) and search-checked at pick time.
- **5-minute soak minimum**, zero incidents: `rebufferStart`, `playerError`, `watchdog trigger`,
  `swap trigger=`, FATAL, ANR, lost pid. `--allow-short` is iteration-only and fails the verifier.
- Quality is proven by `rend=`, never by a label: 4K means `rend=3840x2160` during the soak. A
  "1080p" title decoding 1280x720 is a quality failure.
- Visual evidence is mandatory: screenshot per step + `uiautomator` XML + OCR text under
  `qa/runs/<ts>/`. **If your model cannot read images, say so before acting** and use the OCR/XML;
  never describe a screenshot you did not see. **Player screenshots must include the pinned debug
  OSD (`--ei debugOsd 1`)**: read `LINK`, `CEIL`, `PIN/AUTO`, `ACTIVE` and `BUF` from the OSD in
  the screenshot and cite them; a bare video frame or logcat-only claim is not sufficient proof of
  quality, link adaptation or source behavior (KF-006).
- A manual quality change must log `apply ui target=` and land (`apply done`); source switches must
  log `switch ui phase=` / `switch rend`. A silent switch is a bug.
- **Navigation invariants:** read `qa/README.md` section 'Navigation invariants' BEFORE editing
  the harness. Never press ENTER without a geometric focus assertion; the results grid is two
  columns with repeated titles (identity = title+year, move UP/DOWN + LEFT/RIGHT); a screen
  check must match `N RESULTS` and the root package, not the word 'Search'. `python qa/test_nav.py`
  must pass before device work. Visual gate (`--visual --soak-seconds 25`) first; a 300 s soak is
  a separate deliberate run, never the first signal.
- Measured baseline (AFTMM, 2026-12-09): native cinesrc 4K (The Odyssey) 300 s, 0 incidents; rail
  switch 2160->1080 **627 ms**, 1080->2160 **392 ms**, indicator logged both ways. vidfast 4K is
  offered on 1080-cached titles (`2160p (4K) - vidfast (~12s)`): mint+swap commits with
  `blackout_ms~1.6 s`, but the last mint opened at 720p - **vidfast 4K playback is not proven**.
- `GET /v1/coverage`: `coveragePct` = portable cached only; `playablePct` adds `deviceOnly`
  (vixsrc) titles and is the honest number. 2026-12-04: ~67% cached, ~85% playable.

## Repo rules

- **Signing:** `C:\Users\obose\ivriir-keys\ivriir-release.jks`, alias `ivriir`, passphrase in the
  vault as `ivriir-keystore-pass`. **Never regenerate** — a new key cannot install over an existing
  install.
- **Git:** public repo, branch `master`. Commit only verified changes with a message saying what was
  verified; push only when asked or when the goal includes shipping. Never commit secrets,
  `local.properties`, keystores or build outputs.
- **Release:** GitHub releases; latest **v0.2.2** (in-app self-update proven on the Fire TV).
  Sideload steps in `INSTALL.md`. Known limits: no fast portable 4K source; a fully cold 1080p
  title may cost one stall while the warmer catches up.
- **Editing MainActivity.kt (3520 lines): never script blind.** `python`/`sed` edits that
  locate blocks by "the next `}`" or by a fixed slice offset have left the file half-edited
  repeatedly (2026-12-07: dozens of broken builds chasing a swap change). Rules that work:
  1. Read the exact lines first (`sed -n 'A,Bp'`), edit by line number, and re-read after.
  2. Keep one backup (`/tmp/MainActivity.before`) and restore with Git for Windows
     (`"/mnt/c/Program Files/Git/cmd/git.exe" checkout -- <file>`) the moment a script fails
     mid-way; a WSL `git` here also reports false "modified" files on clean text files.
  3. Re-add QA hooks from a saved, idempotent script (`.upskill/qa_swap_hook.py`) instead of
     recreating them by hand, and build after EVERY edit, not after a batch.
- **Measuring a swap:** the quality rail IS reachable - `qa/app_flow.py` opens the OSD, walks to the
  QUALITY pill and selects a row, and the app logs `apply ui target=` / `apply done` (rung change)
  or `switch ui phase=` / `switch rend` (source switch). `--ei swapAfterMs N` and
  `--ei forceFallback 1` remain diagnostics only. `blackout_ms` varies 1588-3217 between identical
  runs, so compare repeats, never one run.
