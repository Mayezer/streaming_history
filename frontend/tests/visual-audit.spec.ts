import { expect, test } from '@playwright/test';

const film = { id: '10000000-0000-0000-0000-000000000001', title: 'Observatório fictício', year: 2026,
  viewings: 3, lastDate: '2026-12-24', ratingLabel: 'Deslike' };
const overview = { summary: { films: 2, viewings: 3, ratedFilms: 1, averageLabel: '0,00', undatedViewings: 0 },
  recent: [film], generatedAt: '2026-12-25T12:00:00Z' };

test.beforeEach(async ({ page }) => {
  await page.route('**/api/frontend/**', route => {
    const path = new URL(route.request().url()).pathname;
    if (path.endsWith('/overview')) return route.fulfill({ json: overview });
    if (path.endsWith('/recommendations')) return route.fulfill({ json: { items: [], total: 0, mode: 'EMPTY' } });
    return route.fulfill({ status: 503, json: {} });
  });
});

test('navigation labels fit with expanded text spacing at every design width', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.goto('/app/');
  await expect(page.locator('.metrics')).toBeVisible();
  // WCAG text-spacing values; CSSOM keeps the production CSP unchanged.
  await page.evaluate(() => {
    const sheet = document.styleSheets[0];
    sheet.insertRule('* { line-height: 1.5 !important; letter-spacing: .12em !important; word-spacing: .16em !important; }', sheet.cssRules.length);
    sheet.insertRule('p { margin-bottom: 2em !important; }', sheet.cssRules.length);
  });
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `page ${width}`).toBe(true);
    for (const label of await page.locator('.main-nav a > span, .more-toggle > span').all()) {
      expect(await label.evaluate(el => {
        const parent = el.parentElement!.getBoundingClientRect(), box = el.getBoundingClientRect();
        return box.left >= parent.left && box.right <= parent.right && box.top >= parent.top && box.bottom <= parent.bottom;
      }), `${await label.textContent()} at ${width}`).toBe(true);
    }
    await page.screenshot({ path: `test-results/visual-audit/text-spacing-${width}.png`, fullPage: true });
  }
});

test('200 percent CSS magnification retains main content menu and keyboard recovery', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.setViewportSize({ width: 1280, height: 1000 });
  await page.goto('/app/');
  await page.evaluate(() => { document.documentElement.style.zoom = '2'; });
  await expect(page.getByRole('heading', { name: 'Seu cinema, sua história.' })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= document.documentElement.clientWidth)).toBe(true);
  const toggle = page.getByRole('button', { name: 'Mais', exact: true });
  await toggle.click();
  const close = page.locator('.close-more');
  await expect(close).toBeInViewport({ ratio: 1 });
  await page.getByRole('checkbox', { name: 'Avançar filmes automaticamente' }).focus();
  await expect(page.locator('.autoplay-setting')).toBeInViewport({ ratio: 1 });
  await expect(close).toBeInViewport({ ratio: 1 });
  await page.keyboard.press('Tab');
  await expect(close).toBeFocused();
  await expect(close).toBeInViewport({ ratio: 1 });
  await page.keyboard.press('Escape'); await expect(toggle).toBeFocused();
  await toggle.click(); await close.click(); await expect(toggle).toBeFocused();
  await page.getByRole('link', { name: 'Pular para o conteúdo' }).focus(); await page.keyboard.press('Enter');
  await expect(page.locator('main')).toBeFocused();
  await page.screenshot({ path: 'test-results/visual-audit/magnified-200.png', fullPage: true });
});

test('route transitions leave a unique main heading and no broken accessible references', async ({ page }) => {
  for (const path of ['', 'history', 'statistics', 'recommendations', 'recommendations/rewatch', 'movies/new',
    'catalog/search', 'imports', 'recommendations/model', 'recommendations/comparison', 'recommendations/training', 'data', 'data/restore']) {
    await page.goto('/app/' + path);
    await expect(page.locator('main h1')).toHaveCount(1);
    await expect(page.locator('main h1')).toBeVisible();
    expect(await page.locator('html').getAttribute('lang')).toBe('pt-BR');
    expect(await page.evaluate(() => {
      const visible = (el: Element) => el.getClientRects().length > 0;
      return [...document.querySelectorAll('[aria-labelledby], [aria-describedby], [aria-controls]')].filter(visible).flatMap(el =>
        ['aria-labelledby', 'aria-describedby', 'aria-controls'].flatMap(name => (el.getAttribute(name)?.split(/\s+/) ?? [])
          .filter(id => !document.getElementById(id)).map(id => name + '=' + id)));
    }), path).toEqual([]);
  }
});

test('JavaScript disabled explains how to enable it without offering a retired interface', async ({ browser }) => {
  const context = await browser.newContext({ javaScriptEnabled: false });
  try {
    const page = await context.newPage();
    await page.goto('http://127.0.0.1:4173/app/history');
    await expect(page.locator('noscript p')).toContainText('Ative o JavaScript');
    await expect(page.locator('noscript a')).toHaveCount(0);
    await expect(page.locator('noscript p')).toContainText('recarregue a página');
  } finally { await context.close(); }
});

for (const width of [390, 1440]) test(`slow independent reads keep the scene anchor and page shell stable at ${width}px`, async ({ page }) => {
  await page.setViewportSize({ width, height: 1000 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  let releaseOverview!: () => void, releaseSuggestions!: () => void;
  const pendingOverview = new Promise<void>(resolve => { releaseOverview = resolve; });
  const pendingSuggestions = new Promise<void>(resolve => { releaseSuggestions = resolve; });
  await page.route('**/api/frontend/**', async route => {
    if (new URL(route.request().url()).pathname.endsWith('/overview')) {
      await pendingOverview; return route.fulfill({ json: overview });
    }
    await pendingSuggestions; return route.fulfill({ json: { items: [], total: 0, mode: 'EMPTY' } });
  });
  await page.goto('/app/');
  try {
    await expect(page.getByText('Consultando sugestões locais…')).toBeVisible();
    await page.evaluate(() => document.fonts.ready);
    expect(await page.locator('body').evaluate(el => el.getBoundingClientRect().top)).toBe(0);
    const before = (await page.locator('.entry-copy').boundingBox())!;
    await expect(page.locator('.page-footer')).not.toBeInViewport();
    releaseSuggestions();
    await expect(page.getByRole('heading', { name: 'Nenhuma sugestão por enquanto.' })).toBeVisible();
    const after = (await page.locator('.entry-copy').boundingBox())!;
    expect(after.y).toBeCloseTo(before.y, 0);
    const regionBefore = (await page.locator('.data-region').boundingBox())!;
    releaseOverview(); await expect(page.locator('.metrics')).toBeVisible();
    const regionAfter = (await page.locator('.data-region').boundingBox())!;
    expect(regionAfter.y).toBeCloseTo(regionBefore.y, 0);
  } finally { releaseOverview(); releaseSuggestions(); }
});

test('history controls reflow at 200% CSS zoom without clipping the platform field', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 1040 });
  await page.goto('/app/history');
  await expect(page.locator('.date-reel-trigger')).toHaveCount(2);
  await page.evaluate(() => document.documentElement.style.zoom = '2');
  const bounds = (await page.locator('.history-filters').boundingBox())!;
  const fields = page.locator('.filter-grid input, .filter-grid button');
  await expect(page.locator('input[name=platform]')).toBeVisible();
  for (const field of await fields.all()) {
    const rect = (await field.boundingBox())!;
    expect(rect.x).toBeGreaterThanOrEqual(bounds.x);
    expect(rect.x + rect.width).toBeLessThanOrEqual(Math.min(1280, bounds.x + bounds.width));
  }
});

test('a missing main bundle has a working retry preserving the path and filters under CSP', async ({ page }) => {
  const path = '/app/history?from=2026-08-16&page=2';
  await page.route('**/ui/main-*.js', route => route.abort(), { times: 1 });
  await page.goto(path);
  await page.getByRole('button', { name: 'Recarregar página' }).click();
  await expect(page.locator('main h1')).toBeVisible();
  await expect(page).toHaveURL(path);
  await expect(page.locator('.boot-message')).toHaveCount(0);
});

test('the navigation lens marks an owned route and disappears on unowned detail pages', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.goto('/app/catalog/Q9997761');
  const lens = page.locator('.nav-lens');
  await expect(lens).toHaveCount(1);
  await expect(lens).toBeHidden();
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole('link', { name: 'Meu histórico' }).click();
  await expect(lens).toBeVisible();
  await expect(lens).toHaveCSS('border-top-width', '2px');
  await expect(lens).toHaveCSS('border-top-color', 'rgb(124, 212, 253)');
  await page.goBack();
  await expect(lens).toBeHidden();
  await page.goForward();
  await expect(lens).toBeVisible();
});
