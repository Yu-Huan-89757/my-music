// Click "播放" and observe the real playing state: metadata selectors, cover img,
// audio src, and whether MediaSession handlers would work.
const { chromium } = require('playwright');

const URL = 'https://hi-music-share.pages.dev/player';
const EXEC =
  process.env.CHROME_PATH ||
  'C:/Users/10256880/AppData/Local/ms-playwright/chromium-1255/chrome-win64/chrome.exe';

(async () => {
  const browser = await chromium.launch({ headless: true, executablePath: EXEC });
  const ctx = await browser.newContext({
    userAgent:
      'Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 ' +
      '(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36',
    viewport: { width: 412, height: 915 },
    isMobile: true,
    hasTouch: true,
  });
  const page = await ctx.newPage();
  const media = [];
  page.on('request', (r) => {
    const u = r.url();
    if (r.resourceType() === 'media' || /\.(mp3|m4a|flac|aac|ogg|m3u8)(\?|$)/i.test(u)) {
      media.push(u.slice(0, 260));
    }
  });

  await page.goto(URL, { waitUntil: 'domcontentloaded', timeout: 45000 });
  await page.waitForTimeout(3000);

  // Try to start playback. Click the "播放" toggle, then a list row if present.
  const clicked = await page.evaluate(() => {
    const out = [];
    const byText = (t) =>
      [...document.querySelectorAll('button')].find(
        (b) => (b.innerText || '').trim() === t
      );
    const play = byText('播放');
    if (play) {
      play.click();
      out.push('clicked 播放');
    }
    return out;
  });
  await page.waitForTimeout(2500);

  // If nothing is playing yet, click the first result/list item.
  const afterFirst = await page.evaluate(() => {
    const a = document.querySelector('audio');
    return a ? { src: a.currentSrc || a.src, paused: a.paused } : null;
  });

  if (!afterFirst || !afterFirst.src) {
    await page.evaluate(() => {
      const rows = [
        ...document.querySelectorAll(
          '.pl-list-item, .pl-row, [class*="list-item"], [class*="song-item"], li'
        ),
      ];
      const row = rows.find((r) => (r.innerText || '').trim().length > 2);
      if (row) row.click();
    });
    await page.waitForTimeout(3500);
  }

  const state = await page.evaluate(() => {
    const a = document.querySelector('audio');
    const info = {
      audio: a
        ? {
            src: (a.currentSrc || a.src || '').slice(0, 250),
            paused: a.paused,
            duration: a.duration,
            currentTime: a.currentTime,
          }
        : null,
      title: document.title,
      // The element we believe holds "song - artist"
      nameRow: (() => {
        const el = document.querySelector('.pl-name-row');
        if (!el) return null;
        return {
          text: (el.innerText || '').trim().slice(0, 120),
          html: el.innerHTML.slice(0, 400),
          children: [...el.children].map((c) => ({
            tag: c.tagName.toLowerCase(),
            cls: typeof c.className === 'string' ? c.className : '',
            text: (c.innerText || '').trim().slice(0, 80),
          })),
        };
      })(),
      images: [...document.querySelectorAll('img')].slice(0, 10).map((i) => ({
        src: (i.currentSrc || i.src || '').slice(0, 200),
        cls: (typeof i.className === 'string' ? i.className : '').slice(0, 60),
        w: i.naturalWidth,
      })),
      // Any element whose class hints cover/artwork
      coverCandidates: [...document.querySelectorAll('[class*="cover"],[class*="art"],[class*="pic"],[class*="thumb"]')]
        .slice(0, 12)
        .map((e) => ({
          tag: e.tagName.toLowerCase(),
          cls: (typeof e.className === 'string' ? e.className : '').slice(0, 70),
          bg: getComputedStyle(e).backgroundImage.slice(0, 160),
        })),
      // Exact button labels available now (for next/prev handlers)
      buttons: [...document.querySelectorAll('button')].map((b) => ({
        label: (b.getAttribute('aria-label') || b.innerText || '').trim().slice(0, 40),
        cls: (typeof b.className === 'string' ? b.className : '').slice(0, 60),
      })),
    };
    return info;
  });

  console.log('===== PLAYING STATE =====');
  console.log(JSON.stringify(state, null, 2));
  console.log('\n===== MEDIA REQUESTS =====');
  console.log(media.length ? media.join('\n') : '(none)');

  await page.screenshot({ path: 'probe-playing.png' });
  console.log('\nScreenshot: probe-playing.png');

  await browser.close();
})().catch((e) => {
  console.error('FAILED:', e.message);
  process.exit(1);
});
