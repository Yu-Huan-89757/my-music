// Confirm cover image + name row selectors during playback by injecting a
// fake audio src so the player's own UI state machine runs.
const { chromium } = require('playwright');
const URL = 'https://hi-music-share.pages.dev/player';
const EXEC = 'C:/Users/10256880/AppData/Local/ms-playwright/chromium-1255/chrome-win64/chrome.exe';

(async () => {
  const browser = await chromium.launch({ headless: true, executablePath: EXEC });
  const ctx = await browser.newContext({
    userAgent: 'Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36',
    viewport: { width: 412, height: 915 }, isMobile: true, hasTouch: true,
  });
  const page = await ctx.newPage();
  await page.goto(URL, { waitUntil: 'domcontentloaded', timeout: 45000 });
  await page.waitForTimeout(2500);

  // Dump the FULL structure of .pl-controls and .pl-name-row so we can see
  // siblings and how the app nests things.
  const dom = await page.evaluate(() => {
    const c = document.querySelector('.pl-controls');
    const n = document.querySelector('.pl-name-row');
    const art = document.querySelector('.pl-art');
    const dump = (el, depth = 0) => {
      if (!el || depth > 3) return null;
      return {
        tag: el.tagName.toLowerCase(),
        cls: typeof el.className === 'string' ? el.className : '',
        id: el.id || '',
        title: el.getAttribute('title') || '',
        aria: el.getAttribute('aria-label') || '',
        text: (el.innerText || '').trim().slice(0, 40),
        kids: [...el.children].map((k) => dump(k, depth + 1)),
      };
    };
    return {
      controls: dump(c),
      nameRow: dump(n),
      artParent: art ? dump(art.parentElement) : null,
      // Where does .pl-art live, and is there an img/sibling that holds cover?
      artHTML: art ? art.outerHTML.slice(0, 400) : null,
    };
  });
  console.log(JSON.stringify(dom, null, 2));
  await browser.close();
})().catch(e => { console.error('FAILED:', e.message); process.exit(1); });
