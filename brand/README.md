# Ivriir brand — Acquire

Chosen by the user on **2026-12-14** from the three concepts in
[`../design/logo/concepts.md`](../design/logo/concepts.md). Brief and research:
[`../design/logo/brief.md`](../design/logo/brief.md) ·
[`../design/logo/research.md`](../design/logo/research.md).

## The idea

**Acquire** is four focus brackets locking onto one phosphor-green dot: the moment a search resolves
into a playable signal. It is a search reticle, a signal indicator and an app mark in one shape,
built from the Signal Guide palette. It is deliberately not a play triangle, clapperboard, popcorn
box or red-on-black streaming tile.

## Palette

| Role | HEX | RGB | Use |
|---|---|---|---|
| Icon / banner field | `#000000` | 0, 0, 0 | App icon tile, adaptive icon background, TV banner field |
| Ink | `#D8E6DF` | 216, 230, 223 | Brackets, wordmark, primary artwork on dark |
| Signal | `#3DDC84` | 61, 220, 132 | The single dot; live signal; the only green event |
| Signal / light | `#0B6A3F` | 11, 106, 63 | The dot on light grounds where `#3DDC84` is too weak |
| UI page (not logo field) | `#080B0A` | 8, 11, 10 | Signal Guide app page background — unchanged by the black icon request |
| UI surface (not logo field) | `#0E1310` | 14, 19, 16 | Signal Guide panels; not used as the shipped icon/banner background |

Use **#000000** for the launcher icon and TV banner. On a light ground use ink `#080B0A`, not
off-white, and the darker signal `#0B6A3F`. The brackets stay ink in every colour version; the dot is
the only element allowed to carry signal green.

## Construction

- Symbol master: 192 × 192 units. Each bracket is an L with 64 × 64 outer span and 24-unit bar/arm
  thickness; the dot is centred at (96, 96), radius 28. The dot is 56 units across; the nearest
  bracket edge is 4 units away.
- Clear space: keep at least **24 units** (one bar thickness; 12.5% of the symbol height) clear on
  every side of the symbol and lockups.
- Colour-bearing master: off-white brackets + green dot on dark (`#000000` field). On light grounds:
  near-black brackets + dark green dot. One-colour black and white versions carry the same geometry.
- Minimum symbol size: **16 px**. For anything smaller or more cramped than the supplied TV banner,
  use the symbol only, never a squeezed lockup.

## Wordmark and typography

- Wordmark: **IVRIIR**, all caps, **Space Grotesk 600**, outlined paths, tracking **+44/1000 em**
  (44 units at a 1000-unit em). All SVGs contain outlines; never typeset the logo with live text.
- Space Grotesk is licensed under the SIL Open Font License 1.1; the license is in
  [`licenses/SpaceGrotesk-OFL.txt`](licenses/SpaceGrotesk-OFL.txt). The typeface is not required to
  display the outlined logo.
- UI typography is unchanged (Signal Guide system sans + mono): this wordmark does not replace the
  app's text fonts.
- Do not set the name in lower case, substitute another typeface, add a tagline to the TV banner, or
  stretch or rotate the lockup.

## Masters

| File | What it is |
|---|---|
| [`symbol/ivriir-symbol-dark.svg`](symbol/ivriir-symbol-dark.svg) | Colour symbol for dark/black grounds (primary) |
| [`symbol/ivriir-symbol-light.svg`](symbol/ivriir-symbol-light.svg) | Colour symbol for light grounds |
| [`symbol/ivriir-symbol-black.svg`](symbol/ivriir-symbol-black.svg) · [`-white.svg`](symbol/ivriir-symbol-white.svg) | One-colour symbols |
| [`wordmark/ivriir-wordmark-dark.svg`](wordmark/ivriir-wordmark-dark.svg) | Outlined wordmark on dark |
| [`wordmark/ivriir-wordmark-light.svg`](wordmark/ivriir-wordmark-light.svg) | Outlined wordmark on light (same ink as black) |
| [`wordmark/ivriir-wordmark-black.svg`](wordmark/ivriir-wordmark-black.svg) · [`-white.svg`](wordmark/ivriir-wordmark-white.svg) | One-colour wordmarks |
| [`lockups/ivriir-lockup-horizontal-dark.svg`](lockups/ivriir-lockup-horizontal-dark.svg) | Primary horizontal lockup, symbol 176 / wordmark cap 92 / gap 52 units |
| [`lockups/ivriir-lockup-horizontal-light.svg`](lockups/ivriir-lockup-horizontal-light.svg) | Horizontal on light |
| [`lockups/ivriir-lockup-horizontal-black.svg`](lockups/ivriir-lockup-horizontal-black.svg) · [`-white.svg`](lockups/ivriir-lockup-horizontal-white.svg) | One-colour horizontal lockups |
| [`lockups/ivriir-lockup-stacked-dark.svg`](lockups/ivriir-lockup-stacked-dark.svg) | Stacked lockup for square/vertical placements |
| [`lockups/ivriir-lockup-stacked-light.svg`](lockups/ivriir-lockup-stacked-light.svg) · [`-black.svg`](lockups/ivriir-lockup-stacked-black.svg) · [`-white.svg`](lockups/ivriir-lockup-stacked-white.svg) | Stacked variants |
| [`icons/ivriir-icon-tile.svg`](icons/ivriir-icon-tile.svg) | 512-unit full-bleed black app icon master |
| [`ivriir-tv-banner.svg`](ivriir-tv-banner.svg) | 1280 × 720 TV banner master; lockup 820 wide at (235, 238), 244.1 high |

All lockups use top-level group transforms and tight viewBoxes (no nested-SVG overflow surprises).
The symbol and horizontal lockups are flat-shape SVGs, no gradients, filters, rasters or live text.

## App icons and TV launcher assets

| Surface | Files | Spec |
|---|---|---|
| Fire TV / launcher banner | [`renders/ivriir-tv-banner-1280x720.png`](renders/ivriir-tv-banner-1280x720.png), [`store/fire-tv-app-icon-1280x720.png`](store/fire-tv-app-icon-1280x720.png), app `drawable-*/tv_banner.png` | **1280×720, PNG, opaque RGB**; complete lockup sits inside the Fire TV **882×448** content safe area (actual ink x 235–1055, y 238–482). No border, transparency or rounded corners. |
| Android TV banners | app `res/drawable-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/tv_banner.png` | **160×90, 240×135, 320×180, 480×270, 640×360** (16:9, text included). At 640×360 the lockup sits inside the 40px inset. |
| Adaptive launcher icon | app `res/mipmap-anydpi-v26/ic_launcher.xml`, `drawable/ic_launcher_foreground.xml`, `values/colors.xml` | **108dp** layers; foreground mark is a **60dp** box centred in the **72dp** safe zone; background `#000000`. Android TV does not use themed icons, so no monochrome layer. |
| Legacy launcher icons | app `res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png` | Android TV launcher sizes **80, 120, 160, 240, 320 px**; black tile with the Acquire symbol. |
| Store / listing square | [`store/icon-512.png`](store/icon-512.png), [`store/icon-114.png`](store/icon-114.png) | **512×512 and 114×114**, 32-bit RGBA PNG (alpha channel present; artwork is full-bleed so alpha is 255), no rounded corners baked in. |
| Brand sheet | [`renders/ivriir-brand-sheet.png`](renders/ivriir-brand-sheet.png) | 1600×1789 visual overview: lockups, one-colour, app icon at 64/32/16, banner preview, palette and rules. |

The APK resources are the shipped copy: app manifest points `android:icon="@mipmap/ic_launcher"` and
`android:banner="@drawable/tv_banner"`. The old placeholder `res/drawable/banner.xml` is deleted.

## Do and do not

- **Do** put the mark on flat black `#000000` for icon/banner use; flat light `#F5F7F6` if a light
  lockup is needed. Keep the clear space.
- **Do** keep the brackets and wordmark ink; the dot is the only green.
- **Do** use the outlined SVGs, or PNGs exported from them.
- **Do not** add a play triangle, border, glow, gradient, drop shadow, container, tagline, badge or
  rounded-corner mask to the TV banner.
- **Do not** recolour the brackets green, remove the dot, outline the brackets, make the dot square, or
  set IVRIIR in lower case or another face.
- **Do not** use the icon on a photograph without a solid panel of clear space.

**Fire TV focus note:** Fire TV adds its own grey highlight wash to whichever app tile is focused.
The stored icon/banner field is still pure black `#000000`; unfocused Fire TV pixels measure
`(0, 0, 0)`. The grey is platform UI, not part of the artwork, and cannot be removed by changing the
app's banner image. Judge the field colour from the unfocused tile (or the icons/banner masters).

## Verification

- App + assets verified on **emulator-5554** (Android TV API 28) and **Fire TV AFTMM** (API 25):
  launcher tile in the emulator favorites/Apps row, adaptive square icon in Settings → Apps, and the
  Fire TV home row tile (unfocused and focused). Evidence in [`../design/logo/evidence/`](../design/logo/evidence/),
  with the visual proof in [`../design/visual-proof-2026-12-14-logo-tv-icon.md`](../design/visual-proof-2026-12-14-logo-tv-icon.md).
- `aapt2 dump xmltree` confirms manifest references `@mipmap/ic_launcher` and `@drawable/tv_banner`;
  the resource table carries all five banner densities, five legacy icon densities and the
  `anydpi-v26` adaptive icon.
- SVG audit: symbols 100/100, horizontal/stacked lockups 90/89 (only the expected Space Grotesk
  diagonal near-miss-angle note), banner 91, icon tile 100 — no FAIL, no overflow.
- Chrome run of the brand sheet: 0 console messages, 9/9 local requests HTTP 200.
- Rebuild after the final black-background change: `assembleRelease` **BUILD SUCCESSFUL** from a clean
  `0e58dfc` worktree plus the icon/banner/manifest changes, signed `CN=Ivriir`; installed on both
  targets.

## Regenerating exports

The SVGs are the source of truth. In this workspace, render them to exact PNG sizes with the logo
skill's `render_png.py` (Chrome backend), e.g.:

```powershell
python skills/design/art-direction/logo-design/scripts/render_png.py `
  brand/ivriir-tv-banner.svg -o brand/renders/ivriir-tv-banner-1280x720.png --width 1280 --height 720
```

App resource PNGs live at the sizes listed above; the adaptive foreground and background are XML
resources. If the mark changes, update `brand/symbol/*`, `brand/wordmark/*`, `brand/lockups/*`,
`brand/ivriir-tv-banner.svg`, the Android resources and this README together.

## Limits

The wordmark is outlined from Space Grotesk 600; the logo is original artwork for Ivriir, but this kit
is **not a legal or trademark clearance**. Fire TV's manifest banner uses the Android TV banner
resources; Fire TV's 1280×720 App Icon spec is satisfied by the standalone store asset and the same
16:9 master. Android TV's newer "adaptive banner" (layered) format was not added; the tested legacy
banner densities + adaptive square icon are what ship in this APK.
