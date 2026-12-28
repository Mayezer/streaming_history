import { chromium } from '@playwright/test';
import { spawn } from 'node:child_process';
import { readFile, readdir } from 'node:fs/promises';
import { cpus, totalmem, platform, release } from 'node:os';
import { gzipSync, brotliCompressSync } from 'node:zlib';

// Fictional, headless lab only. Never connects to the personal Spring application.
const overview = {
  summary: { films: 2, viewings: 4, ratedFilms: 1, averageLabel: '0,00', undatedViewings: 1 },
  recent: [{ id: '10000000-0000-0000-0000-000000000001', title: 'Observatório fictício', year: 2026,
    viewings: 4, lastDate: '2026-12-24', ratingLabel: 'Deslike' }], generatedAt: '2026-12-25T12:00:00Z',
};
const history = { items: overview.recent, number: 0, total: 1, hasNext: false, reactions: [] };
const html = await readFile('dist/index.html', 'utf8');
const automaticFiles = new Set();
const initialFiles = [...new Set([...html.matchAll(/(?:src|href)="\/ui\/([^"]+\.(?:js|css))"/g)].map(m => m[1]))];
async function sizes(files) {
  const rows = await Promise.all(files.map(async name => {
    const bytes = await readFile('dist/' + name);
    return { name, raw: bytes.length, gzip: gzipSync(bytes).length, brotli: brotliCompressSync(bytes).length };
  }));
  return { files: rows, raw: rows.reduce((n, r) => n + r.raw, 0), gzip: rows.reduce((n, r) => n + r.gzip, 0),
    brotli: rows.reduce((n, r) => n + r.brotli, 0) };
}
const server = spawn(process.execPath, ['tests/serve.mjs'], { stdio: ['ignore', 'ignore', 'pipe', 'ipc'] });
let serverFailure = '';
server.stderr.on('data', bytes => { serverFailure += bytes.toString(); });
let browser;
try {
  // Only contact the server created by this run. An occupied port must fail, never reuse another app.
  await new Promise((resolve, reject) => {
    const deadline = setTimeout(() => reject(new Error('Fixture server did not start')), 10_000);
    server.once('message', message => {
      if (message?.ready === true) { clearTimeout(deadline); resolve(); }
      else { clearTimeout(deadline); reject(new Error('Unexpected fixture server message')); }
    });
    server.once('error', error => { clearTimeout(deadline); reject(error); });
    server.once('exit', () => { clearTimeout(deadline); reject(new Error('Fixture server failed: ' + serverFailure)); });
  });
  browser = await chromium.launch();
  const scenarios = [];
  for (const width of [390, 1440]) {
    const samples = [];
    for (let run = 0; run < 7; run++) {
      const context = await browser.newContext({ viewport: { width, height: 1000 }, reducedMotion: 'reduce' });
      const page = await context.newPage();
      const cdp = await context.newCDPSession(page);
      await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 });
      const failures = [];
      page.on('pageerror', e => failures.push(e.message));
      await page.route('**/api/frontend/**', route => {
        const path = new URL(route.request().url()).pathname;
        if (path.endsWith('/overview')) return route.fulfill({ json: overview });
        if (path.endsWith('/recommendations')) return route.fulfill({ json: { items: [], total: 0, mode: 'EMPTY' } });
        if (path.endsWith('/history')) return route.fulfill({ json: history });
        throw new Error('Unexpected API in isolated measurement: ' + path);
      });
      await page.addInitScript(() => {
        window.lab = { lcp: null, cls: 0, longTaskMs: 0, layoutShifts: [] };
        new PerformanceObserver(list => { for (const e of list.getEntries()) window.lab.lcp = e.startTime; })
          .observe({ type: 'largest-contentful-paint', buffered: true });
        new PerformanceObserver(list => { for (const e of list.getEntries()) if (!e.hadRecentInput) {
          window.lab.cls += e.value;
          window.lab.layoutShifts.push({ time: e.startTime, value: e.value, sources: e.sources.map(source => ({
            node: source.node?.nodeName, className: source.node?.className,
            previous: source.previousRect.toJSON(), current: source.currentRect.toJSON(),
          })) });
        } })
          .observe({ type: 'layout-shift', buffered: true });
        new PerformanceObserver(list => { for (const e of list.getEntries()) window.lab.longTaskMs += e.duration; })
          .observe({ type: 'longtask', buffered: true });
      });
      await page.goto('http://127.0.0.1:4173/app/');
      await page.locator('.metrics dd').first().waitFor();
      const readyMs = await page.evaluate(() => performance.now());
      // Allow buffered paint observations to be delivered; no network/real application is involved.
      await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
      const paint = await page.evaluate(() => ({ ...window.lab,
        fcp: performance.getEntriesByName('first-contentful-paint')[0]?.startTime ?? null }));
      await page.locator('.main-nav[data-liquid-navigation]').waitFor();
      for (const name of await page.evaluate(() => performance.getEntriesByType('resource').map(entry => entry.name))) {
        const url = new URL(name);
        if (url.pathname.startsWith('/ui/') && /\.(js|css)$/.test(url.pathname)) automaticFiles.add(url.pathname.slice(4));
      }
      const navigationStarted = await page.evaluate(() => performance.now());
      await page.locator('.entry-actions a').filter({ hasText: 'Meu histórico' }).click();
      await page.locator('.history-list li').first().waitFor();
      const historyReadyMs = await page.evaluate(start => performance.now() - start, navigationStarted);
      if (failures.length) throw new Error(failures.join('\n'));
      samples.push({ readyMs, historyReadyMs, ...paint });
      await context.close();
    }
    const metrics = {};
    for (const name of ['readyMs', 'historyReadyMs', 'fcp', 'lcp', 'cls', 'longTaskMs']) {
      const values = samples.map(s => s[name]).filter(v => v !== null).sort((a, b) => a - b);
      metrics[name] = { median: values[Math.floor(values.length / 2)] ?? null, max: values.at(-1) ?? null };
    }
    scenarios.push({ width, samples, metrics });
  }
  process.stdout.write(JSON.stringify({ measuredAt: new Date().toISOString(),
    protocol: 'Seven cold isolated contexts per width; production AOT; loopback fixture HTTP; CPU slowdown 4x; reduced motion; no network throttling; ready times include Playwright scheduling. LCP is the last observed candidate before navigation, not a field Core Web Vitals certification. Seven samples do not establish P95 or INP.',
    environment: { node: process.version, chromium: browser.version(), os: platform() + ' ' + release(),
      cpu: cpus()[0]?.model, logicalCpus: cpus().length, memoryBytes: totalmem() },
    initial: await sizes(initialFiles), automaticallyLoadedStartJsCss: await sizes([...automaticFiles]),
    deferredStartJsCss: await sizes([...automaticFiles].filter(name => !initialFiles.includes(name))), allAssets: await sizes((await readdir('dist')).filter(n => /\.(js|css)$/.test(n))),
    fonts: await sizes((await readdir('dist/fonts')).filter(n => n.endsWith('.woff2')).map(n => 'fonts/' + n)),
    images: await sizes((await readdir('dist/images')).filter(n => n.endsWith('.svg')).map(n => 'images/' + n)),
    payloadScope: 'Initial JS/CSS, automatically requested start-page JS/CSS (including the deferred interaction runtime), all route JS/CSS, the complete font inventory and local SVG inventory are separate static sizes. Their sum is not an observed first-visit transfer; font subsets depend on displayed text.',
    compression: 'gzip/brotli sizes are calculated locally; the fixture server sends uncompressed assets.', scenarios,
  }, null, 2) + '\n');
} finally {
  await browser?.close();
  server.kill('SIGTERM');
}
