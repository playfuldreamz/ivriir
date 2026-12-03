// Headful browser capture (diagnostic): some backends sit behind an interactive Cloudflare
// challenge and/or need a parent-site grant handshake, so headless gets a challenge page while
// a real Chrome window can (sometimes) proceed. Prints the first media URL plus the
// vidrift-ish responses that preceded it.
//
// Usage: node capture.js --url <player page> [--timeout 60000]

// Headful capture: vidrift sits behind a Cloudflare JS challenge and its embed needs a grant
// handshake from the parent site, so a real Chrome window has a much better chance than headless.
// Prints the first media URL it sees, plus whether the player ever started.
const puppeteer = require('puppeteer-core');

const arg = (n, d) => {
  const i = process.argv.indexOf('--' + n);
  return i !== -1 && process.argv[i + 1] ? process.argv[i + 1] : d;
};

const MEDIA = /\.m3u8(\?|$)|master\.m3u8|\/playlist\/(\d+|\w+\.m3u8)/i;

(async () => {
  const url = arg('url');
  const timeout = parseInt(arg('timeout', '45000'), 10);
  const browser = await puppeteer.launch({
    executablePath: 'C:/Program Files/Google/Chrome/Application/chrome.exe',
    headless: false, // real window: challenge + grant both need a live browser
    args: ['--no-sandbox', '--disable-blink-features=AutomationControlled', '--mute-audio',
           '--autoplay-policy=no-user-gesture-required', '--window-size=1280,800'],
  });
  const page = await browser.newPage();
  await page.setUserAgent(
    'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36'
  );
  let found = null;
  const seen = [];
  page.on('response', (res) => {
    try {
      const u = res.url();
      if (u.startsWith('data:')) return;
      if (/vidrift|m3u8|playlist|orion|\.ts(\?|$)/i.test(u) && seen.length < 40) {
        seen.push(`${res.status()} ${u.slice(0, 160)}`);
      }
      if (!found && MEDIA.test(u) && !/\.vfm|\.vfs|_protection/.test(u)) {
        found = { url: u, referer: url, status: res.status() };
      }
    } catch (_) {}
  });

  await page.goto(url, { waitUntil: 'domcontentloaded', timeout });
  // Click through the page (and any frames) for a while; challenges and grants take seconds.
  const deadline = Date.now() + timeout;
  while (!found && Date.now() < deadline) {
    for (const f of page.frames()) {
      try {
        await f.evaluate(() => {
          const v = document.querySelector('video');
          if (v) { try { v.muted = true; v.play(); } catch (_) {} }
          for (const s of ['button', '[class*=play]', '[id*=play]', '.vjs-big-play-button', 'video']) {
            const el = document.querySelector(s);
            if (el) { try { el.click(); } catch (_) {} }
          }
        });
      } catch (_) {}
    }
    try { await page.mouse.click(640, 400); } catch (_) {}
    await new Promise((r) => setTimeout(r, 1500));
  }

  const frames = page.frames().map((f) => f.url());
  console.log(JSON.stringify({ url, frames, found, seen }, null, 1));
  await browser.close();
})().catch((e) => { console.error(String(e && e.message ? e.message : e)); process.exit(1); });
