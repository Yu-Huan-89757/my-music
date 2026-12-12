// Probe https://hi-music-share.pages.dev/player to learn its real DOM structure.
// Run: node probe.js
const { chromium } = require('playwright');

const URL = 'https://hi-music-share.pages.dev/player';

(async () => {
  const browser = await chromium.launch({
    headless: true,
    executablePath:
      process.env.CHROME_PATH ||
      'C:/Users/10256880/AppData/Local/ms-playwright/chromium-1255/chrome-win64/chrome.exe',
  });
  const ctx = await browser.newContext({
    // Mimic an Android Chrome so the site serves the mobile build.
    userAgent:
      'Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 ' +
      '(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36',
    viewport: { width: 412, height: 915 },
    deviceScaleFactor: 2,
    isMobile: true,
    hasTouch: true,
  });

  const page = await ctx.newPage();
  const logs = [];
  page.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`));
  page.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`));
  const mediaReqs = [];
  page.on('request', (r) => {
    const u = r.url();
    if (/\.(mp3|m4a|flac|aac|ogg|wav|m3u8|ts)(\?|$)/i.test(u) || r.resourceType() === 'media') {
      mediaReqs.push(u.slice(0, 200));
    }
  });

  const resp = await page.goto(URL, { waitUntil: 'domcontentloaded', timeout: 45000 });
  console.log('HTTP status:', resp && resp.status());
  console.log('Final URL  :', page.url());

  await page.waitForTimeout(6000);

  const info = await page.evaluate(() => {
    const out = {};

    out.title = document.title;

    // 1. Is there a real <audio>/<video> element?
    const audios = [...document.querySelectorAll('audio')];
    const videos = [...document.querySelectorAll('video')];
    out.audioCount = audios.length;
    out.videoCount = videos.length;
    out.audioInfo = audios.map((a) => ({
      src: (a.currentSrc || a.src || '').slice(0, 200),
      paused: a.paused,
      duration: a.duration,
      readyState: a.readyState,
      hasSrcAttr: a.hasAttribute('src'),
      childSources: [...a.querySelectorAll('source')].map((s) => s.src),
    }));

    // 2. Web Audio API usage?
    out.hasAudioContext = !!(window.AudioContext || window.webkitAudioContext);

    // 3. Framework hints
    out.react = !!document.querySelector('#root, [data-reactroot]');
    out.vue = !!document.querySelector('[data-v-app], #app');
    out.bodyClasses = document.body.className;

    // 4. Dump the visible text skeleton (helps identify player controls)
    const visibleText = (el) => {
      if (!el) return '';
      const s = (el.innerText || el.textContent || '').trim();
      return s.length < 160 ? s : '';
    };
    out.bodyTextSample = visibleText(document.body).slice(0, 500);

    // 5. Collect all buttons / clickable with their labels — these are the
    //    real "next/prev/play" controls our MediaSession handlers must click.
    const clickables = [];
    document
      .querySelectorAll('button, [role="button"], a[href], [onclick], svg')
      .forEach((el) => {
        if (clickables.length > 60) return;
        const label =
          el.getAttribute('aria-label') ||
          el.getAttribute('title') ||
          el.getAttribute('data-testid') ||
          (el.innerText || '').trim().slice(0, 40);
        if (!label) return;
        const cls = typeof el.className === 'string' ? el.className : '';
        clickables.push({
          tag: el.tagName.toLowerCase(),
          label: label.slice(0, 60),
          cls: cls.slice(0, 80),
        });
      });
    out.clickables = clickables;

    // 6. Candidate title/artist elements (text nodes that look like song info)
    const candidates = [];
    document.querySelectorAll('div, span, p, h1, h2, h3').forEach((el) => {
      if (candidates.length > 80) return;
      const t = (el.innerText || '').trim();
      if (!t || t.length > 60 || t.includes('\n')) return;
      const cls = typeof el.className === 'string' ? el.className : '';
      // keep only elements whose class hints at media
      if (/title|song|track|artist|singer|name|music|album|author/i.test(cls)) {
        candidates.push({ cls: cls.slice(0, 80), text: t.slice(0, 60), tag: el.tagName.toLowerCase() });
      }
    });
    out.metaCandidates = candidates;

    // 7. images that could be album art
    out.images = [...document.querySelectorAll('img')]
      .slice(0, 15)
      .map((i) => ({
        src: (i.currentSrc || i.src || '').slice(0, 160),
        cls: (typeof i.className === 'string' ? i.className : '').slice(0, 60),
        alt: i.alt,
        w: i.naturalWidth,
      }));

    return out;
  });

  console.log('\n===== PAGE INFO =====');
  console.log(JSON.stringify(info, null, 2));

  console.log('\n===== MEDIA REQUESTS =====');
  console.log(mediaReqs.length ? mediaReqs.join('\n') : '(none observed)');

  console.log('\n===== CONSOLE (last 25) =====');
  console.log(logs.slice(-25).join('\n') || '(none)');

  await page.screenshot({ path: 'probe-shot.png', fullPage: false });
  console.log('\nScreenshot saved: probe-shot.png');

  await browser.close();
})().catch((e) => {
  console.error('FAILED:', e.message);
  process.exit(1);
});
