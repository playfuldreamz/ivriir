// Headless-browser resolver for "hard" backends whose stream URL only exists after their
// player JS runs (cinesrc's RSA/AES handshake, vidfast, vidlink, vidsrc...).
//
// Loads a player page, waits for the first media manifest/playlist response, and prints
// JSON: { "url": ..., "referer": ..., "contentType": ... }
//
// Usage (Node 18+, puppeteer-core + a local Chrome/Chromium):
//   node browser_resolve.js --url "https://cinesrc.st/embed/movie/603?..." [--timeout 45000]
//
// The Chrome binary is auto-detected (CHROME_PATH, then common install paths, then `which`).

const puppeteer = require('puppeteer-core');
const fs = require('fs');

function findChrome() {
  const candidates = [
    process.env.CHROME_PATH,
    process.env.PUPPETEER_EXECUTABLE_PATH,
    'C:/Program Files/Google/Chrome/Application/chrome.exe',
    'C:/Program Files (x86)/Google/Chrome/Application/chrome.exe',
    (process.env.LOCALAPPDATA || '') + '/Google/Chrome/Application/chrome.exe',
    '/usr/bin/google-chrome',
    '/usr/bin/google-chrome-stable',
    '/usr/bin/chromium',
    '/usr/bin/chromium-browser',
    '/opt/google/chrome/chrome',
  ].filter(Boolean);
  for (const c of candidates) {
    try { if (fs.existsSync(c)) return c; } catch (_) {}
  }
  return null;
}

function arg(name, fallback) {
  const i = process.argv.indexOf('--' + name);
  return i !== -1 && process.argv[i + 1] ? process.argv[i + 1] : fallback;
}

// Only real playlists/segments count. Deliberately excludes the proprietary .vfm/.vfs blobs
// some players load first (vidfast: /_protection/v3/.../manifest.vfm) - those are the player's
// internal protection layer, not media a client can play.
const MEDIA_RE = /\.m3u8(\?|$)|\.mpd(\?|$)|master\.m3u8|\.mp4(\?|$)/i;
const NOT_MEDIA_RE = /\.vfm(\?|$)|\.vfs(\?|$)|\/_protection\//i;

(async () => {
  const url = arg('url');
  const timeout = parseInt(arg('timeout', '45000'), 10);
  if (!url) { console.error('missing --url'); process.exit(2); }

  const executablePath = findChrome();
  if (!executablePath) { console.error('no chrome binary found'); process.exit(3); }

  const browser = await puppeteer.launch({
    executablePath,
    headless: 'new',
    // --disable-gpu: headless Chrome otherwise initialises SwiftShader software GL on CPU-only
    // hosts (Oracle E2.1.Micro measured cinesrc 70s -> 24s; GitHub runners get the same saving).
    args: ['--no-sandbox', '--disable-dev-shm-usage', '--disable-gpu', '--mute-audio', '--autoplay-policy=no-user-gesture-required'],
  });

  let result = null;
  try {
    const page = await browser.newPage();
    await page.setUserAgent(
      'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36'
    );
    page.on('response', async (res) => {
      if (result) return;
      try {
        const u = res.url();
        const ct = (res.headers()['content-type'] || '').toLowerCase();
        if (NOT_MEDIA_RE.test(u)) return;
        if (MEDIA_RE.test(u) || ct.includes('mpegurl')) {
          result = { url: u, referer: url, contentType: ct || null, status: res.status() };
        }
      } catch (_) {}
    });

    await page.goto(url, { waitUntil: 'domcontentloaded', timeout });
    // Give the player its gesture. Many of these sites put the player in an IFRAME, so clicking
    // only the top document does nothing - walk every frame (repeatedly, since frames appear
    // late) and click a few plausible spots plus any play-button-looking element.
    for (let round = 0; round < 3; round++) {
      await new Promise((r) => setTimeout(r, 1200));
      const frames = page.frames();
      for (const f of frames) {
        try {
          const box = await (await f.frameElement())?.boundingBox?.() ?? null;
          const dims = await f.evaluate(() => ({ w: window.innerWidth, h: window.innerHeight })).catch(() => null);
          if (dims) {
            await f.evaluate(({ w, h }) => {
              const fire = (el) => {
                for (const type of ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click']) {
                  el.dispatchEvent(new MouseEvent(type, { bubbles: true, cancelable: true, clientX: w / 2, clientY: h / 2 }));
                }
              };
              const v = document.querySelector('video');
              if (v) { try { v.muted = true; v.play(); } catch (_) {} }
              const sel = ['button', '[class*=play]', '[id*=play]', '.vjs-big-play-button', 'video'];
              for (const s of sel) {
                const el = document.querySelector(s);
                if (el) { try { el.click(); fire(el); } catch (_) {} }
              }
            }, dims).catch(() => {});
          }
          if (box) {
            try { await page.mouse.click(box.x + box.width / 2, box.y + box.height / 2); } catch (_) {}
          }
        } catch (_) {}
      }
      for (const [x, y] of [[480, 320], [640, 360]]) {
        try { await page.mouse.click(x, y); } catch (_) {}
      }
    }
    const deadline = Date.now() + timeout;
    while (!result && Date.now() < deadline) {
      await new Promise((r) => setTimeout(r, 500));
    }
  } finally {
    await browser.close();
  }

  if (!result) { console.error('no media response within timeout'); process.exit(4); }
  process.stdout.write(JSON.stringify(result));
})().catch((e) => {
  console.error(String(e && e.message ? e.message : e));
  process.exit(1);
});
