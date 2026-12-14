# Polish report — Ivriir player OSD footer

- Date: 2026-12-14
- Repo / route(s): `Ivriir/` — Player OSD footer (and QA-pinned badge)
- Viewport(s): 1920×1080 (Fire TV layout; emulator `firetv-api28` and Fire TV AFTMM)
- Theme(s): dark (C — Signal Guide)
- Device: Android TV emulator + Fire TV AFTMM
- Persisted state or fixture: OSD pinned for the QA capture (`--ei debugOsd 1`), saved quality 2160;
  Only Murders S2E1 (vixsrc 720 → vidfast 1080 mint) on the emulator; Proxies on the TV
- Workflow: Polish Your Product — five passes, in order
- Related evidence: `qa/runs/footer-switching.png`, `qa/runs/footer-settled.png`,
  `qa/runs/tv-footer-20261214-2342/09-soak-end.png`

## Verdict

- Ready. No P0/P1.
- Passes not applicable: **mobile native** (Android TV / D-pad surface); **motion** beyond reusing
  the existing spinner (nothing new animates).

## 1. Break UI — worst-case data

- Worst case is the longest status: a switch in flight on a title with a saved 4K preference
  (`SWITCHING 2160p (4K)...`) while the legend still shows the static Wi-Fi hint.
- Cases exercised: switching (emulator, mint in flight, `footer-switching.png`), settling/loading
  (`footer-settled.png`), steady playback on the TV (`tv-footer-20261214-2342/09-soak-end.png`).

| Before | After | Why |
|---|---|---|
| footer status appended `· SWITCHING 2160p (4K)...` / `· <PHASE> <target>...` with 1–3 animated dots that changed every 350 ms | status is `◐ SWITCHING 4K` / `◐ SWITCHING 1080P` / `◐ LOADING` / `● PLAYING` plus `· 1080p · vidfast-direct · BUF 2S` | the dots made the string length oscillate, so the row re-wrapped three times a second |
| left status label had no `maxLines` and no weight → wrapped onto a second line when crowded, pushing the OSD taller | left status is `weight(1f)`, `maxLines = 1`, ellipsis; legend is `maxLines = 1` | one line in every state; it can truncate but never wrap |
| `●` dot at rest and during switches | `SgSpinner(9dp)` replaces the dot while switching, applying a quality or buffering; the dot returns when settled | a spinner is fixed-width and reads as progress |
| legend `UP = VIDEO · BACK = EXIT · 1080P/4K CAN RE-BUFFER ON WIFI` ate ~40% of the row | legend `UP = VIDEO · BACK = EXIT`; the Wi-Fi hint moved under the `QA · OSD PINNED` badge | static advice no longer competes with live status; QA keeps it |
| failed switch text `· FAILED 2160p (4K)...` stayed in the footer | no failed/ready phase words in the footer; the active height is the truth, failure stays in log/pills | removes the crowded failure banner from the picture |

## 2. Layout shift

- Footer height is constant (one line) in every state; no vertical shift of the OSD.
- The status label truncates with ellipsis instead of reflowing; the spinner is 9 dp in a 7 dp dot
  slot with the same 7 dp gap, so the lead word does not move.
- The QA badge grows from one to two lines only when `--ei debugOsd 1` is set.

## 3. Mobile native

- Not applicable: Android TV / Fire TV D-pad surface.

## 4. Motion review

- Removed the `".".repeat(...)` progress dots (text-length animation that caused the re-wrap).
- Reuses the existing `SgSpinner` (280° arc, 1 s linear rotation) already on Detail; the motion
  list search (2026-12-14, `search-motion.py "spinner loader loading"`) returns React-only loader
  packages, so the first-principles arc stays the single spinner in the app.

## 5. Design engineering details

- `switchUi.phase` (`SWITCHING`/`PREPARING`) and `applyTarget` drive both the spinner and the lead
  word; `READY`/`FAILED` contribute nothing to the footer.
- `2160p (4K)` is shortened to `4K` in `SWITCHING 4K` so the switching line is shorter than the
  steady line.
- `BUF HEALTHY` / `BUF 2S` logic unchanged.

## Evidence

- User path driven: Search → Only Murders (emulator) / Proxies (TV) → Detail → PLAY, OSD pinned.
- Persisted state seeded: saved quality 2160, OSD pinned (`--ei debugOsd 1`), Continue Watching
  empty (`pm clear` on the TV).
- Screenshots inspected and presented: `footer-switching.png`, `footer-settled.png`,
  `tv-footer-20261214-2342/09-soak-end.png`.
- Runtime evidence: logcat `swap-mint asked=1080p top=1040p`, `swap trigger=proactive ...
  outcome=committed`; TV visual gate `PASS` (`tv-footer-20261214-2342`, Proxies, 0 incidents).
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md` and
  `memory/Ivriir/current-state.md`.
- Build: `assembleRelease` green; installed on emulator and Fire TV.
- No new visual direction: correction inside the locked C — Signal Guide language.

## Research

Not applicable — no new visual direction; this is a layout correction inside the locked C —
Signal Guide player surface (no new palette, type, component or language).
