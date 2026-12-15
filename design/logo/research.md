# Ivriir logo — live reference pass

Accessed 2026-12-14. This study records what was actually inspected for the logo / TV launcher art decision. A URL is provenance; the notes below describe what the pages and diagrams showed.

| # | Source | URL | Accessed | Inspected? | What it does | Category | Adopt | Reject |
|---|---|---|---|---|---|---|---|---|
| 1 | Android Developers — TV app icon design guidelines | https://developer.android.com/design/ui/tv/guides/system/tv-app-icon-guidelines | 2026-12-14 | yes — live page, A11y snapshot, and official size/safe-zone diagrams | Defines the two mandatory Android TV icon resources (`android:icon` + `android:banner`), adaptive icons, banner densities and launcher sizes. Banner is 16:9 with text; adaptive banner uses two layers; the 640×360 diagram marks a 40px inset (560×280 content zone). | product | Design a **full logo lockup** (symbol + IVRIIR) for the 16:9 banner, keep all essential art inside the 40px inset, and ship a separate 1:1 launcher icon with a 108dp / 72dp-safe-zone adaptive composition. | Do not crop the wordmark, add misleading badges, or rely on themed-icon support — Android TV does not support themed icons. |
| 2 | Amazon Developer — Step 2: Add Store Listing Information (Fire TV assets) | https://www.developer.amazon.com/docs/app-submission/add-store-listing-information | 2026-12-14 | yes — live page and official Fire TV safe-area diagram | Defines the Fire TV launcher App Icon as **1280×720 PNG, no transparency**, with a **882×448** content safe area; badges can cover 228px left, 170px right, 70px top, 180px bottom. Also lists 512×512 and 114×114 transparent listing icons for the Appstore. | adjacent (platform) | Design the primary TV banner at 1280×720, full-bleed, with the complete mark + wordmark inside the 882×448 safe area. Keep a square master for the 512/114 listing icons. | No transparency, borders, rounded corners, or edge-to-edge art in the Fire TV launcher image; no subject or title art outside the safe area. |
| 3 | Vitsœ — “Good design” (Dieter Rams’s ten principles, with Braun product imagery) | https://www.vitsoe.com/us/about/good-design | 2026-12-14 | yes — live page text and product-image descriptions for the Braun T 1000, ET 66, L 450, etc. | A concise statement of functional, understandable, unobtrusive, honest, long-lasting design, illustrated with Braun radios, audio equipment and the ET 66 calculator. | outside | Carry the instrument-panel logic to its conclusion: one signal, unambiguous geometry, a mark that reads as a control/readout rather than decoration, and restraint in every secondary detail. | Do not make a Braun/ET 66 pastiche, a retro beige-and-orange appliance homage, or a literal calculator/radio glyph. The reference gives principles, not forms to copy. |
| 4 | Android Developers — Adaptive icons (Compose) | https://developer.android.com/develop/ui/compose/system/icon_design_adaptive | 2026-12-14 | yes — live page consulted alongside the TV-specific guideline | Explains foreground/background layers, 108×108dp layers, the 72×72 safe-zone behavior and mask-driven icon shapes. | product | Build the square launcher icon from separate foreground/background layers so it survives round/squircle masks. | Do not bake a fixed corner or rely on a single flattened square PNG as the only launcher asset. |

## What the category looks like

The local logo library's `media-entertainment` sample (30 marks) was also read with the logo skill's
`search_library.py --industry media-entertainment --summary`. It skews toward combination marks (30%),
red/blue/cyan (53% combined), and play triangles in containers; a `--subject play` search returned the
expected YouTube/Google Play triangle-in-a-tile family. That is the convention to avoid copying.

## Anti-reuse call

There is no existing Ivriir logo to inherit, and no app record outside Ivriir's own locked Signal Guide
world is being reused. Specifically: not Commute & Outfit's Departure C stop-block (red, editorial),
not Design Chooser/Northstar's D/geometric brand marks, and not a stock play-triangle-in-a-rounded-square
or red-on-black streaming pastiche. Ivriir's own language — near-black instrument panel, mono labels, one
phosphor-green signal — is the foundation; the new mark has to belong to an app whose promise is
**one search → it plays** and whose visual signature is visible live state, not cinematic drama.

## Working research aids

The raw snapshots and the official size/safe-zone diagrams are third-party reference material
kept only for this session under `work/research/` (gitignored): the Android TV and Fire TV page
snapshots, the Vitsœ page snapshot and screenshot, and `research-refs/` with the official Android
banner/launcher diagrams and Fire TV safe-area diagram. The public deliverable cites the live
sources above rather than redistributing the diagrams.
