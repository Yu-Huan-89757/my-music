// Reproduce what the WebView bridge does when playback starts, and capture any
// JS exception that would bubble into the @JavascriptInterface call.
const { chromium } = require('playwright');
const EXEC = 'C:/Users/10256880/AppData/Local/ms-playwright/chromium-1255/chrome-win64/chrome.exe';
const URL = 'https://hi-music-share.pages.dev/player';

(async () => {
  const browser = await chromium.launch({ headless: true, executablePath: EXEC });
  const ctx = await browser.newContext({
    userAgent: 'Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36',
    viewport: { width: 412, height: 915 }, isMobile: true, hasTouch: true,
  });
  const page = await ctx.newPage();
  const errs = [];
  page.on('pageerror', e => errs.push('PAGEERROR: ' + e.message));
  page.on('console', m => { if (m.type() === 'error') errs.push('CONSOLE: ' + m.text()); });

  // Install a fake HiMusic bridge so we see exactly what the app would receive.
  await page.addInitScript(() => {
    window.__calls = [];
    window.HiMusic = {
      onPlaybackState: (v) => { window.__calls.push(['onPlaybackState', v, typeof v]); }
    };
  });

  await page.goto(URL, { waitUntil: 'domcontentloaded', timeout: 45000 });
  await page.waitForTimeout(3000);

  // Inject the app's real bridge JS (extracted from the APK source).
  const fs = require('fs');
  let bridge = fs.readFileSync('bridge_check.js', 'utf8');
  try {
    await page.evaluate(bridge);
    console.log('bridge injected OK');
  } catch (e) {
    console.log('BRIDGE INJECT FAILED:', e.message);
  }

  await page.waitForTimeout(1500);
  console.log('mediaSession available:', await page.evaluate(() => 'mediaSession' in navigator));

  // Now simulate a play() on the audio element, which is what triggers report().
  const r = await page.evaluate(() => {
    const a = document.querySelector('audio');
    if (!a) return 'no audio element';
    const out = { before: window.__calls.length };
    try { a.play(); } catch (e) { out.playErr = e.message; }
    return out;
  });
  await page.waitForTimeout(1500);

  const calls = await page.evaluate(() => window.__calls);
  console.log('bridge calls:', JSON.stringify(calls));
  console.log('errors:', errs.length ? errs.join('\n') : '(none)');

  await browser.close();
})().catch(e => { console.error('FAILED:', e.message); process.exit(1); });
