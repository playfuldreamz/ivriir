# Ivriir probe runner and queue worker

`probe.py` resolves what the Cloudflare Worker cannot: the Worker has no browser TLS
fingerprint or headless Chrome, so the request queue and the 30-minute catalogue warm run here.
`backends.py` holds the portable resolver registry; `browser_resolve.js` is the headless-Chrome
fallback for `cinesrc`/`vidlink`.

## Modes

| Mode | Command | Where it runs |
|---|---|---|
| Full probe (canaries, backend health, home-row warm, ladder backfill) | `python probe.py` | GitHub-hosted Actions `probe.yml`, dispatched by the Worker cron (`*/30`) |
| On-demand queue drain | `python probe.py --queue-only` | GitHub-hosted Actions `probe-queue.yml`, dispatched by `POST /v1/request` when Browser Run misses |
| Standalone queue loop | `python probe.py --queue-loop --poll-seconds 5` | An always-on Linux VM (below) |

Queue-loop details:

- Polls `GET /v1/queue?limit=10`; when a batch exists, resolves it with the same portable
  backend registry and 120 s batch budget as `--queue-only`, then `POST /v1/ingest` with
  `"runner": "queue-worker"`.
- `--once` with `--queue-loop` polls one batch and exits (smoke test / one-shot cron).
- `IVRIIR_QUEUE_POLL` sets the default poll interval (seconds, default 5).
- Needs `IVRIIR_INGEST_URL=https://<worker>/v1/ingest` and `IVRIIR_INGEST_TOKEN` (the shared
  ingest secret; never commit it). Optional: `CHROME_PATH`, `NODE_BIN`.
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
| **Oracle Cloud Always Free** (top pick for headroom) | `VM.Standard.A1.Flex`: 2 OCPUs total + 12 GB RAM (1,500 OCPU-hours / 9,000 GB-hours per month; reduced from 4/24 in June 2026), 200 GB block storage; or up to two `VM.Standard.E2.1.Micro` AMD VMs. Home region only. | Best CPU/RAM for Chrome. Risks: "out of host capacity" is common for free A1; Oracle may reclaim an Always Free VM it deems idle over 7 days (p95 CPU < 20%, network < 20% AND A1 memory < 20%); accounts idle 30 days may be suspended. ARM64 is supported by current Chrome for Linux ARM64 and `curl_cffi` wheels, but this workspace has not provisioned an OCI VM, so treat ARM64 Chrome as verify-first. |
| **Google Cloud Always Free** (simplest x86 fallback) | 1 non-preemptible `e2-micro` VM per month (billing account required) in `us-west1`, `us-central1` or `us-east1`; 30 GB-months standard persistent disk; 1 GB outbound data transfer/month from North America (excluding China/Australia). Limit is by time (hours equal to the month), not by instance. | No idle-reclaim rule, but 1 GB RAM is tight for Python + headless Chrome: add swap and keep one worker/single browser; the 1 GB monthly egress excludes video playback (browser resolver fetches pages/manifests, not the stream) — measure first. |
| **Cloudflare Browser Run** (already wired in the Worker) | Workers Free: 10 browser-minutes/day, 3 concurrent browsers, one new browser per 20 s, 60 s browser timeout. Workers Paid ($5/mo) includes 10 browser-hours/month, then $0.09/hour. | Great as the first on-demand resolver and costs $0 on free minutes, but 10 min/day cannot drain an arbitrary queue. Cloudflare Browser Run only resolves `cinesrc`; browser backends like `vidlink` and HTTP backends still need the runner. Not a general queue replacement. |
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

## Recommendation

1. **Keep GitHub-hosted Actions for `probe.yml` and the existing fallback `probe-queue.yml`.**
   The repo is public, so those minutes are free and unlimited; moving the 30-minute warm to a
   small VM would only add maintenance.
2. **If the 1–3 minute queue fill time still matters, run the standalone queue loop on one free
   VM** — Oracle Always Free A1 (2 OCPU/12 GB) first, Google Cloud Always Free e2-micro as the
   x86 fallback if Oracle capacity is unavailable. Do not register it as a GitHub self-hosted
   runner on this public repo.
3. **Optional paid shortcut:** if you want zero VM maintenance and accept ~$5/month, Cloudflare
   Workers Paid gives 10 browser-hours/month of Browser Run and can handle more on-demand
   resolves directly in the Worker. It is not free and does not replace the HTTP/browser runner
   for every backend.

### Standalone worker setup (after a VM exists)

On Ubuntu 24.04, from the repo checkout (note: local commits may be ahead of `origin/master`;
copy/sync `tools/probe` or push first):

```bash
sudo apt-get update
sudo apt-get install -y python3-venv python3-pip git curl unzip nodejs npm \
  ca-certificates fonts-liberation libnss3 libatk-bridge2.0-0 libgtk-3-0 libgbm1 libasound2t64
# x86_64 Chrome; on ARM64 use google-chrome-stable_current_arm64.deb
wget https://dl.google.com/linux/direct/google-chrome-stable_current_amd64.deb
sudo apt-get install -y ./google-chrome-stable_current_amd64.deb
sudo useradd --system --create-home --shell /usr/sbin/nologin ivriir
sudo mkdir -p /opt/ivriir
# copy the repo (or at least tools/probe) to /opt/ivriir
sudo cp -r tools/probe /opt/ivriir/tools/
sudo python3 -m venv /opt/ivriir/venv
sudo /opt/ivriir/venv/bin/pip install --quiet curl_cffi
sudo npm install --prefix /opt/ivriir/tools/probe --silent --no-fund --no-audit puppeteer-core
sudo chown -R ivriir:ivriir /opt/ivriir
```

Create `/etc/ivriir-queue.env` (owner `root:ivriir`, mode `0640`; never commit):

```dotenv
IVRIIR_INGEST_URL=https://ivriir-engine.oboseuwadiale.workers.dev/v1/ingest
IVRIIR_INGEST_TOKEN=<ingest-token>
```

Smoke test, then install the unit (`tools/probe/queue-worker.service`):

```bash
sudo -u ivriir env IVRIIR_INGEST_URL=... IVRIIR_INGEST_TOKEN=... \
  /opt/ivriir/venv/bin/python /opt/ivriir/tools/probe/probe.py --queue-loop --once
sudo cp /opt/ivriir/tools/probe/queue-worker.service /etc/systemd/system/ivriir-queue-worker.service
sudo systemctl daemon-reload
sudo systemctl enable --now ivriir-queue-worker
journalctl -u ivriir-queue-worker -f
```

Operational notes:

- No inbound ports need to be opened; the worker only makes outbound HTTPS calls. Put only the
  ingest token on the VM (no Cloudflare API token, no GitHub token, no root login keys).
- Until the Worker is switched to prefer the daemon (a small Worker env flag/deploy after the
  VM is live), `POST /v1/request` still tries Browser Run and calls `kickRunner`, so the daemon
  and the GitHub queue workflow can drain the same rows. Both are idempotent, but run only one
  queue consumer long-term and add that Worker switch when provisioning.
- The systemd unit is a template; it has not been executed in this Windows workspace. The
  `--queue-loop` code path is covered by the offline tests (`test_queue_loop_once_*`).
