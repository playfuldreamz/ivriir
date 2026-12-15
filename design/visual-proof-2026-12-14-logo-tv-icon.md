# Visual proof — Ivriir Acquire logo + TV launcher icon

- Date: 2026-12-14
- Harness/driver: DSH session `dsh-ivriir-logo-20261214-2008`; `adb` screenshots + `uiautomator` on Android TV emulator and Fire TV AFTMM; Chrome DevTools MCP for the brand sheet
- App URL: n/a — native Android TV / Fire TV app `com.ivriir.tv` (no web URL)
- User viewport: 1920×1080 Android TV emulator; 3840×2160 Fire TV AFTMM capture; 1600×1789 brand sheet
- Persisted state seeded: emulator Home favorites gained Ivriir through **Add app to favorites → Select app → Ivriir**; this persisted across the final APK reinstall. Fire TV AFTMM home row 3 already carried Ivriir. Settings → Apps opened on the emulator.
- Runtime driver: `adb` with explicit serials (`emulator-5554`, `192.168.1.195:5555`) plus Chrome DevTools MCP for the local brand-sheet HTML

## Acceptance path

From the emulator Home screen, click **Add app to favorites**, select **Ivriir**, expect the pure-black 16:9 Acquire banner tile with the IVRIIR lockup on Home. Open **Apps**, expect the same tile in the apps row. Open **Settings → Apps**, expect the square adaptive Acquire icon beside Ivriir. On the Fire TV, scroll to row 3 and click **Ivriir**, expect the black Acquire banner tile (unfocused and focused) and that clicking opens `com.ivriir.tv/.MainActivity` and returns Home.

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Android TV emulator: Home after Add app to favorites → Ivriir | 1920×1080 | Black 16:9 tile with focus brackets, green dot and IVRIIR, under the Ivriir name | `logo/evidence/emu-home-favorites-1920.png` | PASS — uiautomator `banner_image` "Ivriir" [668,295][876,412]; tile visually matches the master |
| 2 | Android TV emulator: Home → Apps tile → Apps row | 1920×1080 | Same banner tile in the apps row alongside System Tracing / Videos by Google | `logo/evidence/emu-apps-row-1920.png` | PASS — apps-row node "Ivriir" [1288,210][1496,327]; full lockup legible |
| 3 | Android TV emulator: Settings → Apps → Recently opened apps | 1920×1080 | Square adaptive Acquire icon (black field, ink brackets, green dot) | `logo/evidence/emu-app-list-square-icon-1920.png` | PASS — Ivriir shown with the adaptive icon at launcher size |
| 4 | Fire TV AFTMM: Home row 3, Ivriir unfocused | 3840×2160 capture | Pure-black TV banner tile with the complete mark + IVRIIR lockup | `logo/evidence/firetv-home-ivriir-tile-4k.png` | PASS — tile sits between Downloader and S0undTV; all artwork inside the tile |
| 5 | Fire TV AFTMM: Home row 3, Ivriir focused | 3840×2160 capture | System focus ring + "Ivriir" label, lockup still readable through the focus wash | `logo/evidence/firetv-home-ivriir-focused-4k.png` | PASS — focus card [969,770][1226,914], name "Ivriir" [983,936][1212,980]; clicking opened the app, then Home returned to `com.gathin.tvhome` |
| 6 | Brand sheet in Chrome DevTools MCP | 1600×1789 | Lockups, palette, one-colour/reversed, 64/32/16 icon sizes, TV banner preview, rules | `../brand/renders/ivriir-brand-sheet.png` | PASS — inspected; asset row shows the pure-black icon tile |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Verification APK installed on emulator-5554 and Fire TV AFTMM | n/a — native Android | n/a — local resources | Emulator: `versionName=0.2.2-tvpass`, `lastUpdateTime=2026-12-15 02:23:30`; Fire TV: same versionName, `lastUpdateTime=2026-12-14 21:23:49`. `aapt2 dump xmltree`: `android:icon=@0x7f0a0000`, `android:banner=@0x7f050066`; `aapt2 dump resources`: `tv_banner` in mdpi/hdpi/xhdpi/xxhdpi/xxxhdpi and `ic_launcher` in mdpi/hdpi/xhdpi/xxhdpi/xxxhdpi + anydpi-v26. | PASS |
| 2 | Emulator Home favorites | n/a — native launcher | n/a | `uiautomator`: `banner_image` with content-desc "Ivriir" at [668,295][876,412]; "Apps" channel at [192,273][352,433]. | PASS |
| 3 | Emulator Apps row | n/a — native launcher | n/a | `uiautomator`: "Ivriir" `banner_image` [1288,210][1496,327] after the same tile was visible in the Select app chooser. | PASS |
| 4 | Emulator Settings → Apps | n/a — native Settings | n/a | Ivriir title node [1328,286][1382,324] with the adaptive square icon rendered to its left. | PASS |
| 5 | Fire TV AFTMM: Home → Ivriir → Home | n/a — native Fire TV launcher | n/a | Focused card [969,770][1226,914]; name node "Ivriir" [983,936][1212,980]; after OK `mCurrentFocus=com.ivriir.tv/com.ivriir.tv.MainActivity`; after HOME `mCurrentFocus=com.gathin.tvhome/com.gathin.tvhome.MainActivity`. | PASS |
| 6 | Brand sheet local HTML in Chrome DevTools MCP | 0 console messages | 9 requests, 0 failed, all local `file://` assets HTTP 200 | SVG/PNG/woff2 loaded; `take_screenshot fullPage` produced 1600×1789 PNG and was inspected. | PASS |

## What I saw

- Entry: Android TV Home with Apps channel plus Add app to favorites; Fire TV Home with three app rows; emulator Settings app list.
- Result: the pure-black Acquire tile reads clearly at launcher size: four ink brackets around one green dot with the all-caps IVRIIR wordmark on the right. The Fire TV focused state keeps the mark legible under the focus wash and adds the "Ivriir" label. The square adaptive icon in Settings shows brackets + dot on black without clipping.
- Mobile/dark: native TV surfaces only (Android TV API 28 emulator, Fire TV AFTMM API 25); both dark. No mobile browser surface exists for this app.
- Console/network: brand sheet in Chrome produced 0 console messages and 9/9 successful local requests. The launcher checks are native, so console/network do not apply; runtime evidence is adb/uiautomator/package state instead.
- Pixel check on the Fire TV captures: the **unfocused** Ivriir tile background samples `(0, 0, 0)` (pure black); the same tile while **focused** samples `(67, 67, 67)` / `(34, 34, 34)` because Fire TV overlays its own focus wash. The artwork itself is `#000000`; the grey is launcher UI, not the banner.
- Defects found: none in the final captures. During the build, the shared repo's unrelated in-flight `ProfilesScreen` changes broke compilation, so the verification APK was built from a clean worktree at HEAD `0e58dfc` plus this kit's changes. An earlier nested-SVG lockup structure produced svg_audit overflow warnings; final lockups are flattened.

## Fixes made

- Replaced the manifest's shared placeholder drawable with `android:icon="@mipmap/ic_launcher"` and `android:banner="@drawable/tv_banner"`.
- Added five Android TV banner densities, five legacy launcher icon densities, the adaptive icon foreground vector + black background, and deleted the old `res/drawable/banner.xml`.
- Set the launcher icon and TV banner field to pure black `#000000` per the user's follow-up request; the Signal Guide UI page token remains `#080B0A`.
- Moved the wordmark from tracking 22 to 44 units for a calmer IVRIIR cadence; flattened lockups to top-level group transforms so bounds audits are clean.

## Evidence to present

![Ivriir brand sheet](../brand/renders/ivriir-brand-sheet.png)

![Emulator home favorites tile](logo/evidence/emu-home-favorites-1920.png)

![Emulator apps row](logo/evidence/emu-apps-row-1920.png)

![Emulator square adaptive icon](logo/evidence/emu-app-list-square-icon-1920.png)

![Fire TV home with Ivriir tile, unfocused](logo/evidence/firetv-home-ivriir-tile-4k.png)

![Fire TV home with Ivriir tile, focused](logo/evidence/firetv-home-ivriir-focused-4k.png)

## Remaining gaps

- No Fire TV / Amazon Appstore listing upload was made; the store-ready square assets and 1280×720 Fire TV App Icon are in `brand/store/`.
- Android TV's layered "adaptive banner" format is not implemented; the APK ships the tested legacy 16:9 banner densities plus the adaptive square icon.
- Trademark clearance / legal review is out of scope; the kit is original artwork, not legal advice.
- Only the emulator and the AFTMM Fire TV were tested; other launchers and Android TV devices are not measured.
- The shared working tree currently has unrelated in-flight code changes that do not compile; the verified APK is the clean HEAD `0e58dfc` + this kit's changes.
