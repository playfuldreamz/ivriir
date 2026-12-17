# TV Wi-Fi link resilience — operator guidance and app behaviour

Status: prepared 2026-12-16 (optional goal `ivriir-tv-wifi-resilience`).

## What happened

- On the living-room Fire TV AFTMM, the Wi-Fi receive rate once stayed stuck at
  `NSS2_MCS0_BW20` even though the PHY advertised high rates. Sustained LAN TCP to the TV was
  ~3.2-5.5 Mbps (gateway ping spikes, TX retries / RX FCS errors), so the app's `LinkProbe`
  measured ~5 Mbps and `QualityMenuPolicy` correctly capped playback at 480p/720p with 0 rebuffers.
- A TV Wi-Fi reconnect / Fire TV restart recovered the driver to `NSS2_MCS9_BW80` (RX MCS9 80 MHz):
  LAN test 64 MiB in 2.56 s = 209.5 Mbps, TV speed test 268.24 Mbps, 4K auto-selected with
  `LINK 45-80 Mbps`, `rend=3840x2160`, 0 rebuffers. A later 30-minute check still showed
  MCS9/MCS5 with no MCS0 recurrence.
- The TV has no wired Ethernet; do not assume a cable fix is available.

## Current app behaviour (safe by design)

- `LinkProbe` measures the real link before playback and `QualityMenuPolicy.sustainableRung`
  keeps a 45% headroom (480p requires ~2.4 Mbps, 720p ~5.6, 1080p ~11.0, 4K ~28.9). A slow link
  never gets forced 4K; it opens at a sustainable rung and can climb later.
- The debug OSD (`--ei debugOsd 1`, required for player QA screenshots — KF-006) shows
  `LINK <x> Mbps CEIL <rung> PIN/AUTO` and `ACTIVE <rung> <backend> BUF <s>`.
- The QUALITY rail now labels unreachable rows with the needed link (for example
  `2160p (4K) · needs ~29 Mbps` or `1080p ... · needs ~11 Mbps`), and refusing a row shows
  `<rung> needs ~X Mbps - link Y Mbps` in the OSD banner (see goal 4, commit `508ea36`).

## Recommendation

- Do **not** add an automatic in-app Wi-Fi off/on or reconnect action: Fire OS does not allow a
  normal app to change Wi-Fi state or credentials without system privileges, and deep-linking to
  Wi-Fi settings during playback would interrupt the session and still may not clear an MCS0
  driver state. Keep the adaptive cap and rail hints as the safe in-app response.
- Operator/user recovery steps when the link is stuck low (debug OSD `LINK` well below the
  desired rung, or rail rows show `needs ~X Mbps`):
  1. Open Fire TV **Settings → Network → Wi-Fi**, turn Wi-Fi off and back on (or forget/rejoin the
     5 GHz SSID `playfuldreamz`).
  2. If the PHY/RX rate stays poor, restart the Fire TV (Settings → My Fire TV → Restart) and/or
     toggle ADB debugging off/on if ADB dropped during the reconnect.
  3. Verify recovery: debug OSD `LINK` should rise well above 28.9 Mbps for 4K (or `wifi_log_levels`
     should show `lastrxrate=NSS2_MCS9_BW80`, not `MCS0_BW20`).
  4. If it recurs, reduce RF contention: check 5 GHz channel/AP placement, nearby APs on ch36-48,
     HDMI extension/placement; a USB Ethernet adapter is an option only if the user has one.
- Playback remains usable throughout at 480p/720p with no rebuffer loop; never force 4K on a slow
  or stuck link.

## Verification evidence (existing)

- Root `memory/current-state.md` TV Wi-Fi recovery section (2026-12-16) and
  `Ivriir/design/visual-proof-2026-12-16-episode-quality.md` recovery proof:
  `qa/runs/tv-osd-4k-recovered-20261216-1241/01-tv-4k-recovered-osd.png`, log `tv_4k_log.txt`.
- Degraded-link adaptive proof and slow-link rail test:
  `qa/runs/emu-quality-rail-slowlink-20261216-2340/04-rail-open-hints.png` and
  `05-rail-refusal-banner.png`; TV final rail screenshot
  `qa/runs/tv-quality-rail-final-20261216-2347/01-tv-quality-rail-final.png`.
