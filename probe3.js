// Search a song, start playback, then dump the exact playing-state selectors.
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
      media.push(u.slice(0, 300));
    }
  });

  await page.goto(URL, { waitUntil: 'domcontentloaded', timeout: 45000 });
  await page.waitForTimeout(2500);

  // Type into the search box and submit.
  const searched = await page.evaluate(() => {
    const inp = document.querySelector(
      'input[type="search"], input[type="text"], input.pl-search, input'
    );
    if (!inp) return 'no input';
    inp.focus();
    inp.value = '林俊杰';
    inp.dispatchEvent(new Event('input', { bubbles: true }));
    inp.dispatchEvent(new Event('change', { bubbles: true }));
    return 'typed';
  });
  await page.waitForTimeout(600);

  await page.evaluate(() => {
    const btn = [...document.querySelectorAll('button')].find(
      (b) => (b.innerText || '').trim() === '搜索'
    );
    if (btn) btn.click();
  });

  // Wait for results to arrive.
  await page.waitForTimeout(6000);

  const resultDom = await page.evaluate(() => {
    const rows = [
      ...document.querySelectorAll(
        '[class*="list-item"],[class*="song"],[class*="row"],li,tr'
      ),
    ].filter((r) => (r.innerText || '').trim().length > 3);
    return {
      rowCount: rows.length,
      sampleRows: rows.slice(0, 5).map((r) => ({
        tag: r.tagName.toLowerCase(),
        cls: (typeof r.className === 'string' ? r.className : '').slice(0, 90),
        text: (r.innerText || '').trim().slice(0, 80).replace(/\n/g, ' | '),
      })),
    };
  });
  console.log('===== RESULT DOM =====');
  console.log(JSON.stringify(resultDom, null, 2));

  // Click the first result row.
  await page.evaluate(() => {
    const rows = [
      ...document.querySelectorAll(
        '[class*="list-item"],[class*="song"],[class*="row"],li,tr'
      ),
    ].filter((r) => (r.innerText || '').trim().length > 3);
    if (rows[0]) rows[0].click();
  });
  await page.waitForTimeout(7000);

  const state = await page.evaluate(() => {
    const a = document.querySelector('audio');
    const nameRow = document.querySelector('.pl-name-row');
    const art = document.querySelector('.pl-art');
    return {
      audio: a
        ? {
            src: (a.currentSrc || a.src || '').slice(0, 300),
            paused: a.paused,
            duration: a.duration,
            currentTime: a.currentTime,
          }
        : null,
      docTitle: document.title,
      nameRowHTML: nameRow ? nameRow.innerHTML.slice(0, 500) : null,
      nameRowText: nameRow ? (nameRow.innerText || '').trim().slice(0, 120) : null,
      artClass: art ? art.className : null,
      artBg: art ? getComputedStyle(art).backgroundImage.slice(0, 250) : null,
      // Find the transport buttons by structure
      transport: (() => {
        const play = document.querySelector('.pl-play');
        if (!play) return null;
        const bar = play.parentElement;
        return {
          barCls: bar ? (typeof bar.className === 'string' ? bar.className : '') : null,
          buttons: bar
            ? [...bar.querySelectorAll('button')].map((b, i) => ({
                idx: i,
                cls: (typeof b.className === 'string' ? b.className : '').slice(0, 50),
                label: (b.getAttribute('aria-label') || b.innerText || '').trim().slice(0, 30),
                title: b.getAttribute('title') || '',
                svgPath: b.querySelector('svg path')
                  ? (b.querySelector('svg path').getAttribute('d') || '').slice(0, 40)
                  : '',
              }))
            : [],
        };
      })(),
      progressBar: (() => {
        const p = document.querySelector('input[type="range"], [class*="progress"], [class*="seek"]');
        return p
          ? { tag: p.tagName.toLowerCase(), cls: (typeof p.className === 'string' ? p.className : '').slice(0, 60) }
          : null;
      })(),
    };
  });

  console.log('\n===== PLAYING STATE =====');
  console.log(JSON.stringify(state, null, 2));
  console.log('\n===== MEDIA REQUESTS =====');
  console.log(media.length ? media.join('\n') : '(none)');

  await page.screenshot({ path: 'probe-playing2.png' });
  console.log('\nScreenshot: probe-playing2.png');

  await browser.close();
})().catch((e) => {
  console.error('FAILED:', e.message);
  process.exit(1);
});
