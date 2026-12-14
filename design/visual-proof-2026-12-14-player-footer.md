# Visual proof — Ivriir player OSD footer

- Date: 2026-12-14
- Harness/driver: adb (`emulator-5554` and `192.168.1.195:5555`) + app D-pad flow + logcat `IvriirDiag`
- App URL: native Android TV app `com.ivriir.tv` (no URL)
- User viewport: 1920×1080, Fire TV layout
- Persisted state seeded: saved quality 2160, OSD pinned (`--ei debugOsd 1`) for the emulator
  captures; TV run `pm clear` + `--visual`
- Runtime driver: adb input/screencap/logcat (Chrome DevTools does not apply to a native app)

## Acceptance path

> From **Search**, click the title, click **PLAY** while the 1080 mint is still running, and open
> the OSD: expect the footer to stay on ONE line with a spinner and a short state word
> (`SWITCHING 1080P · 2160p (4K) · vixsrc-direct · BUF 0S`), then settle to
> `● PLAYING · 1080p · vidfast-direct · BUF HEALTHY`; the legend is `UP = VIDEO · BACK = EXIT`.

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Emulator, switch in flight (mint → 1080) | 1920×1080 | `◐ SWITCHING 1080P · …` one line, spinner, short legend | `qa/runs/footer-switching.png` | PASS |
| 2 | Emulator, settled/loading 1080 | 1920×1080 | `◐ LOADING · 1080p · vidfast-direct · BUF 0S` one line | `qa/runs/footer-settled.png` | PASS |
| 3 | Fire TV, steady playback | 1920×1080 | `● PLAYING · 1080p · vidfast-direct · BUF HEALTHY`, one line | `qa/runs/tv-footer-20261214-2342/09-soak-end.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Emulator, switching | logcat: 0 app errors | `swap-mint asked=1080p top=1040p` | footer `SWITCHING 1080P` + spinner | PASS |
| 2 | Emulator, settled | logcat: 0 app errors | `swap trigger=proactive … outcome=committed` | footer `LOADING … 1080p vidfast-direct` | PASS |
| 3 | Fire TV, visual gate | logcat: 0 incidents | `/v1/play` + vidfast-direct | harness `PASS` (Proxies) | PASS |

## What I saw

- Entry: OSD pinned, QA badge now carries `QA · OSD PINNED` plus the muted
  `1080P/4K CAN RE-BUFFER ON WIFI` line.
- Result: the footer is a single line in every captured state; the leading dot becomes the signal
  spinner while switching/loading; the legend is only `UP = VIDEO · BACK = EXIT`.
- Mobile/dark: dark C — Signal Guide; Android TV only.
- Console/network: no app errors; the emulator swap landed on vidfast-direct 1920×1040.
- Defects found: none in the redesign; the previous footer wrapped because the phase text changed
  length every 350 ms (`.repeat(...)` dots) with no `maxLines`.

## Fixes made

- Footer: weighted single-line status with ellipsis; spinner while switching/applying/buffering;
  short `SWITCHING 4K` / `SWITCHING 1080P` / `LOADING` / `PLAYING` lead; legend shortened; Wi-Fi
  hint moved to the QA badge.

## Evidence to present

- `qa/runs/footer-switching.png` — switching state, one line with spinner.
- `qa/runs/footer-settled.png` — loading state.
- `qa/runs/tv-footer-20261214-2342/09-soak-end.png` — Fire TV steady state.

## Remaining gaps

- The 4K switching word (`SWITCHING 4K`) was verified by layout/logic on the emulator (which
  targets 1080 because it cannot decode 4K); the TV run settled at 1080p. The same code path maps
  `2160p (4K)` to `4K`, but a live 4K switch capture on the TV is still worth taking on the next
  hardware pass.
