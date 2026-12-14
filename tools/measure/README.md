# tools/measure

Latency measurements for the app's source path. Both hit the live engine and vixsrc; neither
touches the device, and neither writes outside `qa/runs/`.

- `measure_resolution.py` — the slow class: titles the engine reports missing. Times `/v1/play`,
  the on-device vixsrc attempt, then `/v1/request` plus polling, and writes
  `qa/runs/resolution-<ts>.json`.
- `probe_vixsrc_speed.py` — the fast class: lookup + vixsrc only, for titles vixsrc carries.

Run with the probe venv:

```powershell
C:\Users\obose\ivriir-build\venv\Scripts\python.exe tools/measure/probe_vixsrc_speed.py
C:\Users\obose\ivriir-build\venv\Scripts\python.exe tools/measure/measure_resolution.py
```

vixsrc tokens are IP-bound. Running these from the PC measures the same egress IP the emulator
uses (it NATs through the host); on the Fire TV the app mints its own token.
