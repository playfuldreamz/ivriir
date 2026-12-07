# qa/ — device test harness

Two rules drive everything here: **never guess the target**, and **never test a stale APK**.

## Files

| file | purpose |
|---|---|
| `adb-target.ps1` | `Resolve-AdbTarget` — refuses to pick a device, requires `-AllowPhysical` for a hardware serial |
| `harness.py` | the adb harness: target guard, build+install freshness proof, screenshots, Home navigation, the `player` diag parser |
| `smoke_check.py` | the automated 6-step physical-TV sign-off (see `pc-emulator/PARITY.md`) |
| `logcat_diff.py` | prints only NEW `IvriirDiag` lines since the last run (per-tag cursor in a temp file); `--grep`, `--serial`, `--tags`, `--reset` |
| `ui_assert.py` | asserts the on-screen UI tree (uiautomator) as pass/fail: named checks + `--contains`; `--list` prints every labelled node. Complementary to a screenshot, not a replacement |
| `visual-sweep/`, `pc-emulator/` | earlier sweep tooling and the emulator parity/decoder notes |

## Target

A script that does not name its target throws. Day to day:

```powershell
$env:IVRIIR_ADB_TARGET = 'emulator-5554'
```

Physical sign-off only, deliberately:

```powershell
py qa\smoke_check.py --target 192.168.1.195:5555 --allow-physical
```

## harness.py commands

```
py qa\harness.py check                     # build, install, prove the device runs THIS build
py qa\harness.py home                      # fresh launch, screenshot Home
py qa\harness.py find "Breaking Bad"       # locate a card by title (from contentDescription), open it
py qa\harness.py play <tmdb> --native      # play through ExoPlayer, sample the player line
py qa\harness.py screenshot name           # raw-bytes screenshot
```

## Reading the log during a swap

A swap writes dozens of `IvriirDiag` lines per second, so the one line that changed scrolls
away. Run the diff before and after an action and read only the delta:

```powershell
py qa\logcat_diff.py --serial emulator-5554          # new lines since last call
py qa\logcat_diff.py --serial emulator-5554 --grep swap
py qa\logcat_diff.py --serial emulator-5554 --reset  # forget the cursor
```

## Traps this harness exists to avoid

- **Stale APK.** Gradle reports `assembleRelease` UP-TO-DATE and leaves the old APK, so an install
  silently reuses a build hours old and a working fix looks broken. `install_fresh` deletes the APK
  first, rebuilds, then compares build *age* on the device with the APK's. It compares ages, not
  timestamps, because the device clock and host mtime are in different zones.
- **Corrupt screenshots.** PowerShell `>` re-encodes the byte stream. Use `exec-out` raw bytes with
  a PNG-signature check (`dev.shot`).
- **Blind navigation.** `input tap` does not move Compose TV focus on this build; it is D-pad only.
  Cards carry `contentDescription`, so `find_card` reads a whole row per accessibility dump instead
  of opening each card to learn its title.
- **Log-only stall misreads.** `IvriirDiag` emits one `player ...` line per second; parse that, not
  the segment-load lines, which go silent while the buffer is full.
- **Restored Search screen.** The app reopens on its last screen; the Search text field swallows
  keys, so `launch_home` BACKs out until the Home grid is visible.
