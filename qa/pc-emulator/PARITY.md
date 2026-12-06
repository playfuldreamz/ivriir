# PC emulator test target — setup, parity, and the sign-off gap

## Why

Day-to-day dev and QA ran against the living-room Fire TV (`192.168.1.195:5555`), which means
every test interrupted whatever was being watched. The PC emulator is now the default target for
development; the physical TV is reserved for final hardware sign-off.

## The target

| | |
|---|---|
| AVD name | `firetv-api28` |
| Image | `system-images;android-28;android-tv;x86` |
| OS | Android 9.0 (Pie) — **exact match for Fire OS 7 on AFTMM** |
| Form factor | `tv_1080p`, **1920×1080 @ 320 dpi** — matches the TV panel |
| ABI | x86 (32-bit, same word size as the AFTMM) |
| RAM / heap | 3072 MB / 384 MB (tuned up from the 1536 MB default) |
| GPU | `-gpu auto` (host GPU passthrough) |
| Acceleration | **WHPX 10.0.26300**, reported usable by `emulator -accel-check` |
| adb serial | `emulator-5554` |

Create / boot:

```powershell
$sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$env:ANDROID_HOME = $sdk
& "$sdk\cmdline-tools\latest\bin\sdkmanager.bat" 'emulator' 'system-images;android-28;android-tv;x86' 'platforms;android-28'
& "$sdk\cmdline-tools\latest\bin\avdmanager.bat" create avd -n firetv-api28 `
    -k 'system-images;android-28;android-tv;x86' -d 'tv_1080p' --force
# config.ini tweaks: hw.ramSize=3072, vm.heapSize=384, hw.gpu.enabled=yes, disk.dataPartition.size=6G
& "$sdk\emulator\emulator.exe" -avd firetv-api28 -no-snapshot-load -no-boot-anim -gpu auto
```

Boot takes ~4 min cold. Then `adb -s emulator-5554 wait-for-device` and poll
`getprop sys.boot_completed` for `1`.

## Target isolation (the important part)

`qa/adb-target.ps1` provides `Resolve-AdbTarget`. **A script that does not name its target
throws instead of picking a device.** This matters because bare `adb install` targets the only
connected device — so with the emulator stopped it would install onto the living-room TV.

Rules, in order:

1. `-Target <serial>` given → must exist and be `device`.
2. else `$env:IVRIIR_ADB_TARGET` → same checks.
3. else → **throw**, listing what is attached.

A serial matching `^\d+\.\d+\.\d+\.\d+:\d+$` is treated as physical and additionally requires
`-AllowPhysical`, so final sign-off is deliberate:

```powershell
# day to day
$env:IVRIIR_ADB_TARGET = 'emulator-5554'

# final hardware sign-off, explicitly
Resolve-AdbTarget -Target '192.168.1.195:5555' -AllowPhysical
```

Verified (`test-target-isolation.ps1`, all PASS):

| case | result |
|---|---|
| no target, env unset | **THROWS**: refuses to guess between the two attached devices |
| `192.168.1.195:5555` without `-AllowPhysical` | **THROWS**: "is a PHYSICAL device" |
| `emulator-5554` | resolves |
| env-var fallback | resolves |

## Parity: what is PROVEN to match

Verified on `firetv-api28` with the real **release-signed** `app-release.apk`:

| behaviour | evidence |
|---|---|
| Release APK installs | `adb install -r` → `Success`, `versionName 0.2.0` |
| Launches by real launcher intent | `monkey -c LEANBACK_LAUNCHER` → `mResumedActivity: com.ivriir.tv/.MainActivity` |
| Compose TV Home renders | screenshot shows full cards, labels, focus ring, real engine posters |
| Layout fix holds | same build that fixed the 764 dp overflow; nothing clipped at 1080p |
| Real engine/network path | posters and rows are live from `ivriir-engine` |
| `VidfastDirect` WebView mint | **works**: `_protection/v3` cleared, master captured, `probe {"status":200,"has2160":true}` in **6.3 s** |
| WebView header capture | `headers sent = Accept,Origin,Referer,User-Agent` — identical set to the TV |
| Logcat QA harness | `IvriirDiag` lines read normally; `decoderCaps` probe ran |
| D-pad navigation | `input keyevent` drives focus exactly as on hardware |

## Parity: what is NOT trustworthy (measured)

### 1. No hardware video decode — 4K cannot be tested at all

The app's own `DeviceCapabilities` probe, run on both:

```
PC emulator : H.264: OMX.google.h264.decoder (SW) max=1920 x 1088, 3840x2160@[-]
              HEVC : OMX.google.hevc.decoder (SW) max=2048 x 2048, 3840x2160@[-]
Fire TV     : H.264: OMX.MTK.VIDEO.DECODER.AVC  (HW) max=4096 x 2304, 3840x2160@[24/30/60]
              HEVC : OMX.MTK.VIDEO.DECODER.HEVC (HW) max=4096 x 2176, 3840x2160@[24/30/60]
```

Consequences, all of which must be signed off on the TV:

- **2160p playback is untestable on PC.** The software decoder reports no 4K support.
- **Dropped-frame / stall behaviour is meaningless on PC.** SW decode on a desktop CPU has no
  relationship to the AFTMM's OMX.MTK pipeline, which is what dropped 410 frames on 4K H.264.
- **PSS / memory pressure is not representative.** The TV probes 644 MB free with a 3 MB Java
  heap; the emulator has multi-GB headroom. The OOM/black-screen class of bug will not reproduce.
- **HEVC max 2048×2048 on PC** vs 4096×2176 — some HEVC renditions cannot even be opened.

### 2. Different WebView engine

| | |
|---|---|
| PC emulator | `com.google.android.webview` **66.0.3359.158** |
| Fire TV | `com.amazon.webview.chromium` **118** (`118.amazon-webview-v118-5993-tv-fix`) |

`vidfast` minting happened to work on 66 and on 118, and the captured header set was identical.
That is two data points, not a guarantee: API-28 images ship an old Chromium, so any site JS using
newer platform features can fail on PC and pass on TV, or vice versa. **Any change to the minting
path must be re-run on the TV.**

### 3. Form-factor / OS integration

- `ro.build.characteristics = emulator` and model `sdk_google_atv_x86`, not `AFTMM`.
  Code that keys off the model string (our UA string does) is exercising the *TV* constant on PC.
- **No Fire OS 7 quirks**: no ActivityManager renderer reaping (`isolated not needed`), no Amazon
  WebView service lifecycle, no Fire TV screensaver, no `svc power stayon` behaviour.
  The WebView reaping bug that forced attaching the pre-warm WebView to a view hierarchy **will not
  reproduce**.
- **WHPX rank**: `emulator -accel-check` reports `WHPX(10.0.26300) is installed and usable`, so the
  image runs near-native — good for UI work, but it also means timing-sensitive results (mint
  latency, load times) are optimistic vs the TV.

## The short final smoke check before shipping

Everything above reduces to one short pass on the real TV, only when a change touches one of the
four untrusted areas:

1. **Install** the release APK on the TV.
2. **One 1080p title** → play 60 s, confirm `rend=1998x1080`-class and 0 rebuffers.
3. **One 4K title** → Quality Menu → 2160p, confirm `rend=3840x2160`, 0 rebuffers, 0 dropped frames.
4. **`VidfastDirect`** → confirm `mint result ... ok=true` and `headers sent = Accept,Origin,Referer,User-Agent`.
5. **PSS** → `dumpsys meminfo com.ivriir.tv` during 4K, expect ~220 MB, not a crash.
6. **Home layout** → screenshot at 1080p; confirm no clipped cards or labels.

Anything not touching decode, WebView internals, Fire OS lifecycle, or memory can ship on
emulator evidence alone.
