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

Search → results (from `GET /v1/search`) → select → `GET /v1/play` returns ranked options
→ the first playable one opens in a WebView player.

## Verified on hardware (2026-12-02)

Fire TV Stick 4K Max (AFTMM, Fire OS 7.1.2):
- installs and launches (cold start ~1.8 s)
- search renders live engine data (Dune 2021 ★7.8, Dune: Prophecy, Dune: Part Two)
- result selection resolves play options and opens the player ("via 7movies")

### Known issue

The WebView player shows a black video area — the stream does not render (the player reports
"Unable to play media", and logcat shows a Chromium SSL handshake failure). The player UI and
provider attribution load, so this is playback, not navigation.

Next step: stop relying on the vendor's WebView — have the runner resolve the HLS URL and serve
it from the engine, then play with **Media3/ExoPlayer** (hardware decode, proper TV controls,
no cross-origin/TLS surprises).

### Fixed on device

A plain `BasicTextField` **traps D-pad focus** on TV (Down moves the caret, not the selection),
so the user could never reach the results. Fixed with `onPreviewKeyEvent` handing Down/Up to the
focus system. Classic example of the unintuitive-TV-UX class Ivriir targets.
