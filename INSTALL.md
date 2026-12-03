# Installing Ivriir on a Fire TV / Android TV

Ivriir is a sideloaded app. It needs **no configuration**: the engine URL is baked in, there is no
account, no login and no API key to paste.

**Download (8.5 MB):**
<https://github.com/playfuldreamz/ivriir/releases/download/v0.2.0/ivriir-0.2.0.apk>

---

## Fire TV Stick (tested on Fire OS 7.1.2, AFTMM)

1. **Allow sideloading.** Settings → My Fire TV → Developer Options → turn on
   *Apps from Unknown Sources*. If Developer Options is hidden: Settings → My Fire TV → About →
   click the device name 7 times.
2. **Install Downloader** (free, Amazon Appstore) — search for "Downloader" by AFTVnews, install,
   open it, allow it access to storage when asked.
3. In Downloader, enter the URL above. The file is ~8.5 MB, so it takes a few seconds.
4. When it finishes, Downloader offers **Install** → confirm. (It may also offer to delete the
   APK; either is fine.)
5. Open **Ivriir** from *Your Apps & Channels* → *See All*. It appears as "Ivriir".

### With `adb` instead (faster if you already have it)

```powershell
adb connect <fire-tv-ip>:5555      # Developer Options -> ADB Debugging must be ON
adb install -r ivriir-0.2.0.apk
```

## Android TV / Google TV

Download the APK on a phone or PC and sideload with *Send files to TV*, or:

```powershell
adb install -r ivriir-0.2.0.apk
```

## Using it

- **Home**: catalogue rows plus a **Continue watching** row. Tapping a title opens its detail.
- **Search** (top right): type a title; results appear as you type. Movies start playing on OK;
  series open the episode picker first.
- **Detail**: `< SEASON >` / `< EPISODE >` steppers, then **PLAY**.
- **In the player**: OK = play/pause, LEFT/RIGHT = ±10 s, DOWN = controls,
  BACK = leave. The controls hold **Subtitles** and **Quality**; your quality choice is
  remembered for the next title on that device.
- **Up next**: when an episode ends, a 10 s countdown rolls into the next one. OK plays it now,
  BACK stays on the finished episode.
- **Continue watching**: highlight a card and press **MENU** to forget it.

## Requirements and notes

- Android 6.0+ (`minSdk 23`). Built and tested on a Fire TV Stick 4K Max.
- Video is capped at 1080p by default, because the sources' 4K renditions exceed what a WiFi
  stick can sustain; pick 1080p or 4K explicitly from the **Quality** menu if your network is good.
- The app streams from third-party sources that come and go; when a source fails it fails over
  automatically, and if nothing is cached yet it resolves the title in the background (first play
  may show a short "preparing" step).
- Subtitle language is English.

## Rebuilding a release

The signing material is deliberately **not** in the repository:

- keystore: `C:\Users\obose\ivriir-keys\ivriir-release.jks` (alias `ivriir`)
- passphrase: DPAPI vault entry `ivriir-keystore-pass`
  (`utility/credential-vault/read-credential.ps1 -Name ivriir-keystore-pass -Reveal`)

`app/local.properties` (gitignored) points at them:

```properties
sdk.dir=C\:\\Users\\obose\\AppData\\Local\\Android\\Sdk
IVRIIR_KEYSTORE=C\:/Users/obose/ivriir-keys/ivriir-release.jks
IVRIIR_KEY_ALIAS=ivriir
IVRIIR_KEYSTORE_PASS=<from the vault>
```

Then:

```powershell
$env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot'
cd app
C:\Users\obose\gradle\gradle-8.11.1\bin\gradle.bat assembleRelease --no-daemon
# -> C:\Users\obose\ivriir-build\app\outputs\apk\release\app-release.apk
```

Without the key, `assembleRelease` still builds, signing with the debug key (the config falls back
so CI or a fresh clone is never blocked).
