# Ivriir probe runner and queue worker

`probe.py` resolves what the Cloudflare Worker cannot: the Worker has no browser TLS
fingerprint or headless Chrome, so the request queue and the 30-minute catalogue warm run here.
`backends.py` holds the portable resolver registry; `browser_resolve.js` is the headless-Chrome
fallback for `cinesrc`/`vidlink`.

## Modes

| Mode | Command | Where it runs |
|---|---|---|
| Full probe (canaries, backend health, home-row warm, ladder backfill) | `python probe.py` | GitHub-hosted Actions `probe.yml`, dispatched by the Worker cron (`*/30`) |
| On-demand queue drain | `python probe.py --queue-only` | GitHub-hosted Actions `probe-queue.yml` (fallback when the daemon is off) |
| Standalone queue loop | `python probe.py --queue-loop --poll-seconds 5` | Always-on Linux VM (`ivriir-queue` Oracle E2.1.Micro) |

Queue-loop details:

- Polls `GET /v1/queue?limit=10`; when a batch exists, resolves it with the same portable
  backend registry and 120 s batch budget as `--queue-only`, then `POST /v1/ingest` with
  `"runner": "queue-worker"`.
- `--once` with `--queue-loop` polls one batch and exits (smoke test / one-shot cron).
- `IVRIIR_QUEUE_POLL` sets the default poll interval (seconds, default 5).
- Needs `IVRIIR_INGEST_URL=https://<worker>/v1/ingest` and `IVRIIR_INGEST_TOKEN` (the shared
  ingest secret; never commit it). Optional: `CHROME_PATH`, `NODE_BIN`,
  `IVRIIR_BACKEND_TIMEOUT` (seconds; default 40 for GitHub Actions, `queue-worker.service` sets
  55 for the slower E2.1.Micro).
- Each poll of a non-empty queue increments the engine's `attempts` counter for those rows
  (the worker's existing retry limit is 6). An idle worker does not increment anything.

## Local checks (Windows workspace)

```powershell
C:\Users\obose\ivriir-build\venv\Scripts\python.exe -m pytest tools/probe/tests -q
C:\Users\obose\ivriir-build\venv\Scripts\python.exe -m py_compile tools/probe/probe.py
```

The offline suite covers the backend contract and queue loop (`tools/probe/tests/test_queue.py`).

## GitHub Actions status — measured 2026-12-15

- `playfuldreamz/ivriir` is **public** (GitHub API `private=false`).
- GitHub's current docs: standard GitHub-hosted runners are **free and unlimited on public
  repositories**; job execution is capped at 6 h, Free plan allows 20 concurrent jobs;
  self-hosted runner usage is free. So cost is not the restriction.
- Current queue workflow timings (GitHub Actions jobs API, recent `probe-queue` runs):
  job queue start wait normally 2–3 s (one measured outlier 57 s), checkouts + Python/Node
  setup + dependency install ~19 s, then the "Drain the request queue" step ~146–154 s while
  working through pending/unavailable titles; total runs 92–222 s. Full `probe` runs are
  390–422 s every 30 min.
- The real restriction is that GitHub-hosted runners are **fresh ephemeral VMs**: no warm
  Python/Node/Chrome, no persistent browser, and jobs cannot listen for the queue themselves.
- **Do not put a self-hosted GitHub runner on this public repo.** GitHub's docs warn against
  self-hosted runners on public repositories (forks/PRs can run untrusted code); a standalone
  queue loop pulling only `/v1/queue` avoids exposing a GitHub runner to workflow code.

## Free cloud options for the standalone queue loop

Checked against vendor docs on 2026-12-15. This is a small outbound-only Python + Node +
headless-Chrome job, so the useful free tier is an always-on Linux VM — free web-service tiers
that sleep or forbid workers do not fit.

| Option | Free allowance (official docs) | Fit and caveats |
|---|---|---|
| **Oracle Cloud Always Free** | `VM.Standard.A1.Flex`: 2 OCPUs total + 12 GB RAM (1,500 OCPU-hours / 9,000 GB-hours per month; reduced from 4/24 in June 2026), 200 GB block storage; or up to two `VM.Standard.E2.1.Micro` AMD VMs. Home region only. | Best CPU/RAM for Chrome, but A1 returned "Out of capacity" in AD-1/2/3 on 2026-12-10 and 2026-12-15. The second Always Free E2.1.Micro (`1/8 OCPU`, 1 GB RAM) is deployed as the working fallback; ARM64 A1 Chrome remains untested here. Oracle may reclaim Always Free VMs it deems idle over 7 days; PAYG upgrade avoids that (account/billing decision). |
| **Google Cloud Always Free** | 1 non-preemptible `e2-micro` VM per month (billing account required) in `us-west1`, `us-central1` or `us-east1`; 30 GB-months standard persistent disk; 1 GB outbound data transfer/month from North America (excluding China/Australia). Limit is by time (hours equal to the month), not by instance. | No idle-reclaim rule, but 1 GB RAM is tight for Python + headless Chrome; use swap and one worker. Unexplored fallback while Oracle E2.1.Micro works. |
| **Cloudflare Browser Run** (already wired in the Worker) | Workers Free: 10 browser-minutes/day, 3 concurrent browsers, one new browser per 20 s, 60 s browser timeout. Workers Paid ($5/mo) includes 10 browser-hours/month, then $0.09/hour. | Fast (~8 s cinesrc) but only 10 min/day free and only the browser resolver. Disabled for `/v1/request` while `QUEUE_DAEMON="1"` is set; can be re-enabled by the Worker var fallback below. |
| **Render / Koyeb / Fly.io** | Render: 750 free instance hours/month, web services only, spin down after 15 min idle, no free background workers. Koyeb: one 512 MB / 0.1 vCPU web service, scales to zero after 1 h idle, not a worker. Fly.io: $1 one-time credit (7 days) or $5 usage/month with a card. | Not suitable for an always-on queue daemon (spin-down, no worker, or a usage cap that can run out). |

Sources:

- GitHub-hosted runners: <https://docs.github.com/en/actions/reference/runners/github-hosted-runners>
  and billing: <https://docs.github.com/en/billing/concepts/product-billing/github-actions>
- GitHub Actions limits: <https://docs.github.com/en/actions/reference/limits>
- Self-hosted runner security: <https://docs.github.com/en/actions/reference/security/secure-use>
- Oracle Always Free: <https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm>
  and FAQ: <https://www.oracle.com/cloud/free/faq/>
- Google Cloud Free Tier: <https://docs.cloud.google.com/free/docs/free-cloud-features>
- Cloudflare Browser Run pricing/limits: <https://developers.cloudflare.com/browser-run/pricing/>
  and <https://developers.cloudflare.com/browser-run/limits/>
- Chrome for Linux ARM64: <https://googlechromelabs.github.io/chrome-for-testing/>
- Render free: <https://render.com/docs/free>; Koyeb pricing FAQ: <https://www.koyeb.com/docs/faqs/pricing>;
  Fly.io free plan: <https://docs.fly.io/about/free-plan>

## Current deployment and rollback (2026-12-15)

**Active production path: Browser Run first, GitHub `probe-queue.yml` fallback.** The Oracle
E2.1.Micro trial was rolled back the same day after live measurement showed it made the app's
on-demand cache fill slower.

1. Keep GitHub-hosted Actions for `probe.yml` and the fallback `probe-queue.yml` (public repo:
   free unlimited standard minutes). Do not register a self-hosted runner on this public repo.
2. **What happened with Oracle:** user chose Oracle; `VM.Standard.A1.Flex` 1 OCPU/6 GB returned
   `Out of capacity` in AD-3/AD-1/AD-2 again (2026-12-10 and 2026-12-15), so we created the second
   Always Free `VM.Standard.E2.1.Micro` named `ivriir-queue` (Canonical Ubuntu 24.04 Minimal
   x86_64, AD-3 FD-3, 46.6 GB boot, 2 GB swap, public IPv4 `141.148.10.217`, private
   `10.0.0.55`, VCN `vcn-20250101-1823` / subnet `subnet-20250110-2312`, SSH key `ivriir-oracle`;
   OCID `ocid1.instance.oc1.iad.anuwcljt4pg27dactc2nneorl4z5a7xkvbpurigfho76b43tj76dtfln2wuq`;
   existing `vite-react-app` untouched).
   - VM stack: `/opt/ivriir/venv` (curl_cffi 0.17.1), Node **v22.24.0** under `/opt/node`
     (apt Node 18.19 fails `puppeteer-core` 25 ESM with `ERR_REQUIRE_ESM`), Chrome
     **159.0.8154.58**, `puppeteer-core`; `/etc/ivriir-queue.env` `root:ivriir 0640` contains only
     `IVRIIR_INGEST_URL` + the 48-char ingest token (piped from DPAPI vault, never echoed);
     `ivriir-queue-worker.service` installed with `HOME=/tmp`, `NODE_BIN`, `CHROME_PATH`,
     `IVRIIR_BACKEND_TIMEOUT=55`.
   - Optimizations found while measuring (kept): `browser_resolve.js` passes `--disable-gpu`
     (headless SwiftShader software GL was burning CPU on CPU-only hosts): direct cinesrc
     resolve on E2.1.Micro 155 = 22.5 s / 278 = 32.4 s vs 35 s / 70 s before; `probe.py` supports
     `IVRIIR_BACKEND_TIMEOUT` (default 40 s GitHub, 55 s on the VM unit).
   - **Why rolled back:** Worker deploy `56a1b4d4-6851-4489-b4fe-859187d3622f` set
     `QUEUE_DAEMON="1"`, so `/v1/request` delegated (`delegated:true, dispatched:false`) and skipped
     Browser Run/GitHub. A live Dark Knight (155) request took **42 s** for `queue movie/155 :
     resolved via cinesrc` + ingest (1 portable stream), with `/v1/play` hls=true at **~46 s**;
     a pre-tuning request 278 took 124 s (two 40 s browser timeouts then a 35 s cinesrc retry).
     For comparison, the already-integrated Cloudflare Browser Run resolves cinesrc in ~8 s, and
     historical GitHub queue resolves were ~26 s. The E2.1.Micro's 1/8-OCPU baseline is too slow
     for cinesrc's JS crypto page; exclusive delegation made the app worse, not better.
   - **Rollback applied:** Worker redeployed as **`3e14fac7-ed85-416d-a1d1-791af2fac648`** with
     `QUEUE_DAEMON="0"` in `wrangler.toml`; `ivriir-queue-worker.service` is **disabled and
     inactive** on the VM; `POST /v1/request` for Fight Club (550) now returns
     `queued:true dispatched:true delegated:false alreadyResolved:false` and `/v1/play` returned
     `hls=true candidates=1` in **8.4 s** (Browser Run restored). The micro VM was then terminated
     and its attached boot volume permanently deleted from the Oracle console on 2026-12-15
     (instance `ivriir-queue` and boot volume state `Terminated`; `141.148.10.217` no longer
     accepts TCP/22/HTTP); existing `vite-react-app` remains Running and untouched.
3. Do not re-enable `QUEUE_DAEMON="1"` unless a replacement worker (e.g. Oracle A1 if capacity
   opens, or another always-on machine) is measured faster than the ~8 s Browser Run path. A1
   capacity is still unavailable; upgrading to PAYG is a user billing decision and avoids the
   Always Free idle-reclaim caveat. The VM setup below remains reproducible for that migration.
4. If a daemon is ever enabled on a future VM, failback is `QUEUE_DAEMON="0"` + `pnpm run
   deploy` (restores Browser Run + GitHub `probe-queue.yml`), and verify `/v1/request` returns
   `delegated:false, dispatched:true`. The setup below remains reproducible for a future A1 or
   other always-on host; the Oracle trial VM itself is gone.

### Standalone worker setup (reproducible)

On Ubuntu 24.04, from the repo checkout (note: local commits may be ahead of `origin/master`;
copy/sync `tools/probe` or push first):

```bash
sudo apt-get update
sudo apt-get install -y python3-venv python3-pip git curl ca-certificates xz-utils
# Chrome 159+ .deb (x86_64; on ARM64 use google-chrome-stable_current_arm64.deb)
curl -fsSL -o /tmp/google-chrome.deb https://dl.google.com/linux/direct/google-chrome-stable_current_amd64.deb
sudo apt-get install -y /tmp/google-chrome.deb
# Node 22 (Ubuntu 24.04 apt nodejs is 18 and fails puppeteer-core 25 ESM require)
fn=$(curl -fsSL https://nodejs.org/dist/latest-v22.x/SHASUMS256.txt | awk '/linux-x64.tar.xz$/ {print $2; exit}')
curl -fsSL -o /tmp/node.tar.xz "https://nodejs.org/dist/latest-v22.x/$fn"
sudo mkdir -p /opt/node && sudo tar -xJf /tmp/node.tar.xz -C /opt/node --strip-components=1
sudo ln -sf /opt/node/bin/node /usr/local/bin/node
sudo ln -sf /opt/node/bin/npm /usr/local/bin/npm
sudo ln -sf /opt/node/bin/npx /usr/local/bin/npx
# 1 GB RAM host: add 2 GB swap
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
sudo useradd --system --create-home --shell /usr/sbin/nologin ivriir
sudo mkdir -p /opt/ivriir/tools
sudo tar -xzf /path/to/probe.tgz -C /opt/ivriir/tools --no-same-owner
sudo chmod -R u+rwX /opt/ivriir/tools/probe && sudo chown -R ivriir:ivriir /opt/ivriir
sudo python3 -m venv /opt/ivriir/venv
sudo /opt/ivriir/venv/bin/pip install --quiet curl_cffi
sudo chown -R ivriir:ivriir /opt/ivriir/venv
sudo -u ivriir HOME=/home/ivriir npm install --prefix /opt/ivriir/tools/probe --no-fund --no-audit puppeteer-core
```

Create `/etc/ivriir-queue.env` (owner `root:ivriir`, mode `0640`; never commit; pipe the vault
secret over stdin, never put it on a command line):

```dotenv
IVRIIR_INGEST_URL=https://ivriir-engine.oboseuwadiale.workers.dev/v1/ingest
IVRIIR_INGEST_TOKEN=<ingest-token>
```

Install the unit (`tools/probe/queue-worker.service`), enable it, and verify:

```bash
sudo install -m 0644 -o root -g root tools/probe/queue-worker.service /etc/systemd/system/ivriir-queue-worker.service
sudo systemctl daemon-reload
sudo systemctl enable --now ivriir-queue-worker
systemctl is-active ivriir-queue-worker
journalctl -u ivriir-queue-worker -n 30 --no-pager -o short-iso
```

Operational notes:

- No inbound ports need to be opened for the worker; it only makes outbound HTTPS calls. Port
  22 is the Oracle default SSH access for `ubuntu` (key `ivriir-oracle`). Put only the ingest
  token on the VM (no Cloudflare API token, no GitHub token, no root keys, no secrets in the
  unit file).
- `Queue-worker.service` sets `HOME=/tmp` because `ProtectHome=yes` hides the real home and
  Chrome needs a writable profile directory; Chrome runs headless with `--disable-gpu`.
- The systemd unit was installed and verified on the Oracle E2.1.Micro VM on 2026-12-15; it is
  currently **disabled/inactive** after the rollback. The offline tests cover the `--queue-loop`
  code path (`test_queue_loop_once_*`).
