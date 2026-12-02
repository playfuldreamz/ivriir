# Ivriir TV client (Android TV / Fire TV)

Kotlin + Jetpack Compose for TV. Thin client: no scraping, no provider lists — it asks the
engine what is playable and hands the result to the player.

**Package:** `com.ivriir.tv` · minSdk 23 · compile/targetSdk 34

## Build

Requires JDK 17, Gradle 8.11+, Android SDK 34.

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
Set-Location <repo>\app
C:\Users\obose\gradle\gradle-8.11.1\bin\gradle.bat assembleDebug --no-daemon
# -> app\build\outputs\apk\debug\app-debug.apk
```

`local.properties` (gitignored) must contain `sdk.dir=...`.

## Install on Fire TV / Android TV

Enable network ADB on the device, then:

```powershell
adb connect <device-ip>:5555
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.ivriir.tv/.MainActivity
```

## Flow

Search → results (from `GET /v1/search`) → select → `GET /v1/play` → if the engine has a
cached HLS URL, play it **natively with Media3/ExoPlayer inside this activity** (no external
app, no Intent); otherwise fall back to the vendor WebView player.

## Native playback

- `androidx.media3:media3-exoplayer` + `media3-exoplayer-hls` + `media3-ui`, version **1.5.1**
  (1.11.x requires compileSdk 36; this project is on 35 with AGP 8.7.3).
- `HlsMediaSource` with a `DefaultHttpDataSource` that sends
  `Referer: https://embed.vidrift.net/` — **without it the m3u8 returns 403** (measured).
- Verified on device: player reaches `STATE_READY`, video renders (screencap frame diff).

## Verified on hardware (2026-12-02)

Fire TV Stick 4K Max (AFTMM, Fire OS 7.1.2):
- installs and launches (cold start ~1.8 s)
- search renders live engine data (Dune 2021 ★7.8, Dune: Prophecy, Dune: Part Two)
- selection resolves play options and **plays video natively** ("via 7movies", status `playing`)

### Fixed on device

1. A plain `BasicTextField` **traps D-pad focus** on TV (Down moves the caret, not the
   selection), so the user could never reach the results. Fixed with `onPreviewKeyEvent`
   handing Down/Up to the focus system.
2. Black video in the WebView player: the stream host 403s requests without a Referer. The
   native player sends it; the WebView path is now only a fallback.

### Build note

This project sits in OneDrive, whose sync locks files mid-build and corrupts Gradle's
incremental state. `layout.buildDirectory` is redirected to `C:/Users/obose/ivriir-build/app`;
the APK lands there, not under `app/build`.
