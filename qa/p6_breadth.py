"""P6 breadth: real app flow across uncached classics + currently cached catalogue titles.

QA device by default is the emulator (`emulator-5554`); pass `--serial <ip>:5555` only for a
deliberate hardware sign-off pass. Uncached cases pin a classic the engine has NOT resolved
(device vixsrc-direct and/or the on-demand request-queue/Cloudflare Browser Run path); cached
cases sample the current engine-covered movies so the table stays reproducible when the 12 h
stream_cache TTL turns over.

Each case is a clean child `qa/app_flow.py` run (default flow: real Search -> Detail -> PLAY,
25 s soak, then the 720p down-switch; the emulator has no 4K decoder, so the TV 4K decode proof
is separate sign-off evidence). The engine ladder (`/v1/play` variants + guaranteedRung) is
recorded next to the decoded `rend=` so the published table shows why each rung was (or was not)
reached.

    python qa/p6_breadth.py [--serial emulator-5554] [--only substring] [--out DIR]

Writes TABLE.md under qa/runs/p6-breadth-<ts>/ (publish the result as qa/P6-BREADTH.md).
"""
import argparse
import json
import os
import re
import subprocess
import sys
import time

ROOT = r"C:\Users\obose\Documents\Projects\Ivriir"
PY = sys.executable
ADB = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe")
DEFAULT_SERIAL = "emulator-5554"
N_UNCACHED = 5
N_CACHED = 4
# Classic candidates in priority order. At run time the first N whose /v1/play has no candidates
# and whose exact title is findable in Search are used; this survives the engine warming a title.
UNCACHED_POOL = [
    "Pulp Fiction", "Fight Club", "Goodfellas", "Se7en", "The Silence of the Lambs",
    "Interstellar", "Forrest Gump", "Jurassic Park", "Back to the Future", "Gladiator",
    "The Prestige", "The Departed", "Parasite", "Alien", "The Matrix",
]


def reset(serial: str):
    for s in (["shell", "am", "force-stop", "com.ivriir.tv"],
              ["shell", "pm", "clear", "com.ivriir.tv"],
              ["shell", "input", "keyevent", "4"],
              ["shell", "input", "keyevent", "224"]):
        try:
            subprocess.run([ADB, "-s", serial] + s, capture_output=True, timeout=30)
        except Exception:  # noqa: BLE001
            pass
    try:
        os.remove(os.path.join(ROOT, "qa", ".harness.lock"))
    except OSError:
        pass


def pick_uncached(af, limit: int = N_UNCACHED):
    out = []
    for title in UNCACHED_POOL:
        items = af.engine_search(title) or []
        hit = next((it for it in items[:8] if af.norm(str(it.get("title") or "")) == af.norm(title)), None)
        if not hit:
            continue
        tmdb = int(hit.get("tmdbId") or 0)
        if not tmdb:
            continue
        play = af.engine_get(f"/v1/play?id={tmdb}&type=movie") or {}
        if play.get("candidates"):
            continue
        out.append(title)
        if len(out) >= limit:
            break
    return out


def pick_cached(af, limit: int = N_CACHED):
    return [x[0] for x in af.cached_movies()[:limit]]


def ladder_for(af, title: str) -> str:
    """Engine view after the run: rung list + guaranteedRung, or none when device-only."""
    try:
        items = af.engine_search(title) or []
        hit = next((it for it in items[:8] if af.norm(str(it.get("title") or "")) == af.norm(title)), None)
        if not hit:
            return "search-miss"
        tmdb = int(hit.get("tmdbId") or 0)
        kind = str(hit.get("type") or "movie")
        p = af.engine_get(f"/v1/play?id={tmdb}&type={kind}") or {}
        rungs = sorted({int(v.get("rung") or 0) for v in (p.get("variants") or []) if int(v.get("rung") or 0) > 0})
        g = p.get("guaranteedRung")
        if rungs or g:
            return f"{'/'.join(str(r) for r in rungs) or '-'} (g={g or '-'})"
        if p.get("candidates"):
            return f"cands={len(p.get('candidates') or [])} (g=-)"
        return "none (device-only)"
    except Exception as exc:  # noqa: BLE001
        return f"ladder-error: {exc}"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", default=DEFAULT_SERIAL,
                    help="adb serial (QA default emulator-5554; TV only for explicit sign-off)")
    ap.add_argument("--only", default=None, help="run only cases whose title contains this")
    ap.add_argument("--reuse", action="store_true",
                    help="reuse existing report.json run dirs in --out (skip already-run cases)")
    ap.add_argument("--soak", type=int, default=25, help="short P6 soak seconds (default 25)")
    ap.add_argument("--out", default=os.path.join(ROOT, "qa", "runs",
                                                 time.strftime("p6-breadth-%Y%m%d-%H%M%S")))
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)
    sys.path.insert(0, os.path.join(ROOT, "qa"))
    import app_flow as af

    manifest = os.path.join(args.out, "cases.json")
    if args.reuse and os.path.exists(manifest):
        all_cases = json.load(open(manifest, encoding="utf-8"))
    else:
        uncached = pick_uncached(af)
        cached = pick_cached(af)
        all_cases = [["uncached", t] for t in uncached] + [["cached", t] for t in cached]
        json.dump(all_cases, open(manifest, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    cases = [(k, t) for k, t in all_cases]
    if args.only:
        cases = [c for c in cases if args.only.lower() in c[1].lower()]
    if not cases:
        raise SystemExit("no P6 cases selected (manifest=%r)" % (all_cases,))
    rows = []
    for kind, title in cases:
        run_dir = os.path.join(args.out, f"{kind}-{title.replace(' ', '_').replace(':', '').replace(chr(39), '')}")
        rj = os.path.join(run_dir, "report.json")
        meta_path = os.path.join(run_dir, "_p6_meta.json")
        meta = json.load(open(meta_path, encoding="utf-8")) if os.path.exists(meta_path) else {}
        if args.reuse and os.path.exists(rj):
            rc = meta.get("rc", 0)
            took = meta.get("took_s", "-")
            tail_out = []
            report = json.load(open(rj, encoding="utf-8"))
        else:
            cmd = [PY, os.path.join(ROOT, "qa", "app_flow.py"), "--serial", args.serial,
                   "--soak-seconds", str(args.soak), "--allow-short", "--title", title,
                   "--out", run_dir]
            if kind == "uncached":
                cmd.append("--uncached")
            reset(args.serial)
            t0 = time.time()
            try:
                p = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8",
                                   errors="replace", cwd=ROOT, timeout=480)
                rc = p.returncode
                tail_out = (p.stdout or "").strip().splitlines()[-3:]
            except subprocess.TimeoutExpired:
                rc = 124
                tail_out = ["child timed out"]
            took = int(time.time() - t0)
            report = {}
            if os.path.exists(rj):
                report = json.load(open(rj, encoding="utf-8"))
            os.makedirs(run_dir, exist_ok=True)
            json.dump({"rc": rc, "took_s": took}, open(meta_path, "w", encoding="utf-8"))
        soak = report.get("soak") or {}
        tail = " ".join(soak.get("tail") or [""])
        m = re.search(r"rend=(\d+)x(\d+)", tail)
        decode = f"{m.group(1)}x{m.group(2)}" if m else "?"
        mb = re.search(r"backend=(\S+)", tail)
        source = mb.group(1) if mb else "-"
        sw = report.get("switch") or {}
        if sw:
            if sw.get("landed"):
                switch = f"{sw.get('want')}p landed"
            elif report.get("switch_refused") or sw.get("error") == "row not found":
                switch = "clean refusal (stayed source)"
            elif sw.get("skipped"):
                switch = "skipped"
            else:
                switch = f"{sw.get('want')}p not landed"
        else:
            switch = "-"
        row = {
            "kind": kind,
            "title": report.get("title") or title,
            "ladder": ladder_for(af, report.get("title") or title),
            "decode": decode,
            "source": source,
            "ttff_ms": report.get("ttff_ms"),
            "switch": switch,
            "switch_outcome": report.get("switch_outcome"),
            "incidents": {k: v for k, v in (soak.get("incidents") or {}).items() if v},
            "result": report.get("result") or f"no-report(rc={rc})",
            "reason": report.get("reason"),
            "took_s": took,
            "rc": rc,
            "run_dir": run_dir,
        }
        rows.append(row)
        print(json.dumps(row, ensure_ascii=False), flush=True)
        if not report and tail_out:
            print("  child tail:", " | ".join(tail_out), flush=True)

    head = subprocess.run(["git", "rev-parse", "--short", "HEAD"], cwd=ROOT,
                          capture_output=True, text=True).stdout.strip()
    md = [
        "# P6 breadth table",
        "",
        f"Build `{head}` | device `{args.serial}` | generated {time.strftime('%Y-%m-%d %H:%M:%S')} | "
        f"real app flow only (`qa/app_flow.py --allow-short`, {args.soak} s soak per title, 720p down-switch) | "
        "ladder = engine `/v1/play` variants + guaranteedRung after the run",
        "",
        "| kind | title | ladder | decode | source | switch | incidents | result | wall |",
        "|---|---|---|---|---|---|---|---|---|",
    ]
    for r in rows:
        md.append(
            f"| {r['kind']} | {r['title']} | {r['ladder']} | {r['decode']} | {r['source']} | "
            f"{r['switch']} | {r['incidents'] or 'none'} | "
            f"**{r['result']}** (rc={r['rc']}) | {r['took_s']}s |"
        )
        if r["result"] != "PASS" and r.get("reason"):
            md.append(f"|  |  |  |  |  |  |  | _{r['reason'][:160]}_ |  |")
    out_md = os.path.join(args.out, "TABLE.md")
    open(out_md, "w", encoding="utf-8").write("\n".join(md) + "\n")
    print("TABLE", out_md)


if __name__ == "__main__":
    main()
