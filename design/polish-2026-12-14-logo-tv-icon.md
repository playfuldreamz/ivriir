# Polish report — Ivriir Acquire logo + TV launcher icon

- Date: 2026-12-14
- Repo / route(s): `Ivriir/` — launcher surface: `AndroidManifest.xml`, adaptive + legacy launcher icons, TV banner drawables and `brand/`
- Viewport(s): Android TV emulator 1920×1080; Fire TV AFTMM 3840×2160 capture; brand sheet 1600×1789; icon checks 16, 32, 64, 114, 512 px
- Theme(s): dark / black (`#000000` icon + banner field; Signal Guide ink/signal accents); light-ground lockup checked separately
- Device: Android TV emulator `emulator-5554` (API 28) and Fire TV AFTMM `192.168.1.195:5555` (API 25, 4K capture)
- Persisted state or fixture: emulator Home favorites seeded with Ivriir; Settings → Apps list; Fire TV Home row 3; final signed release APK installed on both; brand sheet built from local final SVGs and PNGs
- Workflow: [Polish Your Product](https://aiforui.dev/polish) — five passes, in order (break-ui → fix-layout-shift → mobile-native → review-animations → emil-design-eng)
- Related evidence: `brand/renders/ivriir-brand-sheet.png`, `design/logo/evidence/*.png`, `design/visual-proof-2026-12-14-logo-tv-icon.md`

## Verdict

- Ready. No P0/P1.
- Passes not applicable: **mobile native** (Android TV / Fire TV D-pad surface; no touch inputs, no web page, safe areas handled by the platform launchers) and **motion review** (static emblem and launcher assets; no animation added). **Layout shift** is checked as fixed image aspect/safe-area geometry rather than an interactive layout.

## 1. Break UI — worst-case data

- Worst cases for a static mark are spatial, not textual: 16 px symbol, 32/64 px tiles, one-colour black/white, reversed light/dark, light ground, the 882×448 Fire TV safe area, the 40 px Android TV inset, the adaptive 72 dp safe zone, and the focused Fire TV tile under the system focus wash.
- Cases exercised live: emulator Home favorites tile, emulator Apps row, emulator Settings square icon, Fire TV Home unfocused and focused tile, app open from the tile, brand sheet at full size. The placeholder state was a `#12121A` shape XML referenced as both icon and banner — no logo could be recognized.

| Before | After | Why |
|---|---|---|
| `android:icon` and `android:banner` both pointed at `res/drawable/banner.xml`, a plain `#12121A` rounded rectangle | Distinct adaptive launcher icon and TV banner set using the Acquire mark and IVRIIR lockup | A launcher needs separate 1:1 and 16:9 art; the old shape gave the app no recognizable identity |
| App icon field was Signal Guide page `#080B0A` | Pure black `#000000` field on the icon tile, adaptive background and TV banner | User's explicit follow-up: black app-icon background; the app UI page colour itself is unchanged |
| Wordmark at tracking 22 units looked dense around the three I's | Tracking 44 units; Space Grotesk 600 wordmark outlined | Calmer, more cinematic cadence while keeping every letter clear at launcher size |

## 2. Layout shift

- Static launcher assets only: no interactive layout, scroll, loading or stateful component was added. All app banner drawables are fixed 16:9 PNGs at 160×90 → 640×360 (plus the 1280×720 master), so the launcher receives a stable aspect ratio at every density.
- The Fire TV banner's ink sits at x 235–1055, y 238–482 inside the 882×448 content safe area (x 228–1110, y 70–518); no art spills into badge/progress regions. Adaptive foreground ink is a 60 dp box centred in the 72 dp safe zone.
- Before/after evidence: `design/logo/evidence/firetv-home-ivriir-tile-4k.png`, `design/logo/evidence/emu-apps-row-1920.png`; no CLS measure applies to a native launcher icon.

| Before | After | Why |
|---|---|---|
| A shape drawable with no intrinsic 16:9 bitmap was used as the banner | Density-specific 16:9 PNGs with the lockup held inside launcher safe areas | Stable tile proportions and no edge/badge collision on the two tested launchers |
| One bitmap target for both square and banner slots | Separate adaptive/legacy square icon resources and TV banner resources | Each launcher slot gets its native aspect and mask behaviour |

## 3. Mobile native

- Not applicable: Android TV and Fire TV are D-pad surfaces, not touch screens. The focus state, focus ring and app label are rendered by the Fire TV launcher. No HTML input zoom, hover gating, safe-area inset, scroll lock or keyboard-avoidance surface exists.
- Adaptive icon: `mipmap-anydpi-v26/ic_launcher.xml` uses 108 dp layers; foreground is a vector, background is `@color/ic_launcher_background` = `#000000`. The emulator Settings list renders the square icon without clipping. Android TV does not use themed icons, so no monochrome layer is needed.

## 4. Motion review

- Not applicable: this change is a static logo/icon system. No intro animation, splash, launcher motion or loading state was added, so no motion-list entry applies (`n/a — no motion`).

## 5. Design engineering details

- `AndroidManifest.xml`: `android:icon="@mipmap/ic_launcher"`, `android:banner="@drawable/tv_banner"`, label unchanged.
- Deleted `res/drawable/banner.xml`; added `values/colors.xml`, `drawable/ic_launcher_foreground.xml`, `mipmap-anydpi-v26/ic_launcher.xml`, five density-specific TV banner PNGs (`tv_banner`) and five legacy launcher PNGs (`ic_launcher`), one pair per density from mdpi to xxxhdpi.
- Final lockups use top-level group transforms and tight viewBoxes. `svg_audit.py`: symbol 100/100, horizontal lockup 90, stacked 89, TV banner 91, icon tile 100 — no FAIL and no overflow warning (only the expected Space Grotesk diagonal near-miss-angle note on the wordmark).
- `aapt2 dump xmltree/resources` confirms the manifest references and all resource configurations in the final APK. The APK was built from a clean `0e58dfc` worktree plus this change (`BUILD SUCCESSFUL`) and installed on both targets; the shared working tree's unrelated in-flight Profiles changes currently fail to compile and were not touched.
- Palette tokens: icon/banner field `#000000`, ink `#D8E6DF`, signal `#3DDC84`, light-ground signal `#0B6A3F`. The Signal Guide UI page token `#080B0A` is unchanged.

| Before | After | Why |
|---|---|---|
| Nested `<svg>` wrappers in lockups; audit flagged artwork outside the viewBox | Flattened lockups with top-level `transform`s and tight viewBoxes | Clean bounds, predictable scaling, 90/89 audit scores, no overflow |
| Old placeholder shape had rounded 8dp corners and no art | Full-bleed black icon tile and 16:9 banner, no baked rounding/border | System launchers own the mask and focus treatment; the art stays crisp |
| Source paths mixed research aids at `design/research-*` | Research aids moved under gitignored `design/logo/work/research/`; study record cites live URLs | The deliverable stays clean and does not redistribute third-party diagrams |

## Evidence

- User path driven: emulator Home → Add app to favorites → Select app → Ivriir (tile on Home), Home → Apps tile → Apps row, Settings → Apps list; Fire TV Home → row 3 → Ivriir tile (unfocused and focused) → OK opens app → HOME returns to launcher.
- Persisted state seeded: emulator favorite tile persisted through the final APK reinstall; Fire TV existing app tile; brand sheet loaded from the final local assets.
- Screenshots inspected and presented: `design/logo/evidence/emu-home-favorites-1920.png`, `design/logo/evidence/emu-apps-row-1920.png`, `design/logo/evidence/emu-app-list-square-icon-1920.png`, `design/logo/evidence/firetv-home-ivriir-tile-4k.png`, `design/logo/evidence/firetv-home-ivriir-focused-4k.png`, `brand/renders/ivriir-brand-sheet.png`.
- Runtime evidence: package `versionName=0.2.2-tvpass` and install timestamps on both targets; `aapt2` manifest/resource dump; uiautomator bounds for banner and app nodes; Fire TV open/return focus transitions (`com.ivriir.tv` → `com.gathin.tvhome`); Chrome DevTools MCP brand sheet run with 0 console messages and 9/9 local HTTP 200 requests.
- Axe / accessibility: n/a — no web UI; native launcher focus/label is provided by the platform. Symbol has `<title>`; Fire TV shows the app name "Ivriir" beneath the tile.
- Unit / integration / build: isolated `assembleRelease` BUILD SUCCESSFUL; installed successfully on `emulator-5554` and Fire TV AFTMM; app launched from the Fire TV tile and returned home.
- Report linked from session and current-state: yes — `memory/Ivriir/session-2026-12-14-2008.md` and `memory/Ivriir/current-state.md` (updated this session).

## Research

Live platform and visual references are recorded in `design/logo/research.md` (Android TV icon guidelines, Amazon Fire TV image assets, Vitsœ “Good design”, Android adaptive icons; accessed 2026-12-14). The concept pick and longlist are in `design/logo/concepts.md`; the Acquire record is `design/logo/concepts/a-acquire.svg`.
