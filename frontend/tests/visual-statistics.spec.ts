import { expect, test, Page } from '@playwright/test';
import { Statistics } from '../src/app/statistics';

const report: Statistics = {
  summary: { films: 138, viewings: 279, ratedFilms: 114, averageLabel: '7,50', undatedViewings: 7 },
  periods: [{ year: 2026, films: 92, viewings: 145 }, { year: 2022, films: 26, viewings: 101 }, { year: 2020, films: 17, viewings: 26 }],
  genres: [{ id: 'Q123', label: 'Drama fictício', films: 100, viewings: 200 },
    { id: 'Q124', label: 'Drama fictício', films: 62, viewings: 147 },
    { id: 'Q125', label: null, films: 24, viewings: 33 }, { id: null, label: null, films: 8, viewings: 11 }],
  generatedAt: '2026-12-25T12:00:00Z',
};

async function setup(page: Page, data: Statistics = report) {
  const reads: string[] = [], writes: string[] = [], external: string[] = [], errors: string[] = [];
  page.on('pageerror', e => errors.push(e.message));
  page.on('request', request => {
    const url = new URL(request.url());
    if (url.origin !== 'http://127.0.0.1:4173') external.push(request.url());
    if (url.pathname.startsWith('/api/')) (request.method() === 'GET' ? reads : writes).push(url.pathname);
  });
  await page.addInitScript(() => {
    (window as any).violations = [];
    document.addEventListener('securitypolicyviolation', event => (window as any).violations.push(event.violatedDirective));
  });
  await page.route('**/api/frontend/statistics**', route => route.fulfill({ json: data }));
  return { reads, writes, external, errors };
}

test('editorial report keeps exact text and scales in one responsive composition at six widths', async ({ page }) => {
  const observed = await setup(page); await page.emulateMedia({ reducedMotion: 'reduce' });
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 }); await page.goto('/app/statistics');
    await expect(page.getByRole('definition')).toHaveText(['138', '279', '114', '7,50']);
    await page.evaluate(() => document.fonts.ready);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `width ${width}`).toBe(true);
    const years = (await page.locator('.distribution-years').boundingBox())!;
    const genres = (await page.getByRole('region', { name: 'Por gênero', exact: true }).boundingBox())!;
    const reading = (await page.locator('.statistics-reading').boundingBox())!;
    const metrics = (await page.locator('.statistics-metrics').boundingBox())!;
    if (width > 1200) {
      expect(years.x + years.width).toBeLessThan(genres.x);
      expect(reading.x + reading.width).toBeLessThan(metrics.x);
    } else {
      expect(years.y + years.height).toBeLessThanOrEqual(genres.y);
      expect(reading.y + reading.height).toBeLessThanOrEqual(metrics.y);
    }
    for (const el of await page.locator('.statistics-filters input, .distribution-table th, .distribution-table td, .statistics-metrics dd').all()) {
      const box = (await el.boundingBox())!;
      expect(box.x).toBeGreaterThanOrEqual(0); expect(box.x + box.width).toBeLessThanOrEqual(width + 1);
      expect(await el.evaluate(node => node.scrollWidth <= node.clientWidth + 1)).toBe(true);
    }
    for (const control of await page.locator('.statistics-filters input, .statistics-filters button, .statistics-filters a').all()) {
      const box = (await control.boundingBox())!; expect(box.height).toBeGreaterThanOrEqual(44); expect(box.width).toBeGreaterThanOrEqual(44);
    }
    const annual = page.getByRole('table', { name: 'Consumo anual — valores exatos' });
    await expect(annual.getByRole('row')).toHaveText(['AnoFilmes distintosSessões', '202692145', '202226101', '20201726']);
    await expect(annual).toHaveAttribute('aria-describedby', 'years-help years-scale');
    await expect(page.locator('#years-scale')).toContainText('de zero a 145');
    await expect(page.locator('#genres-scale')).toContainText('de zero a 200');
    expect(await page.locator('meter').evaluateAll(nodes => nodes.map(node => ({ min: node.min, max: node.max, value: node.value, hidden: node.getAttribute('aria-hidden') })))).toEqual([
      ...[145, 101, 26].map(value => ({ min: 0, max: 145, value, hidden: 'true' })),
      ...[200, 147, 33, 11].map(value => ({ min: 0, max: 200, value, hidden: 'true' })),
    ]);
    await expect(page.locator('.statistics-report')).not.toContainText('%');
    await expect(page.locator('#genres-help')).toContainText('os totais podem se sobrepor');
    await page.screenshot({ path: `test-results/visual-statistics/report-${width}.png`, fullPage: true, animations: 'disabled' });
  }
  expect(observed).toEqual({ reads: Array(6).fill('/api/frontend/statistics'), writes: [], external: [], errors: [] });
  expect(await page.evaluate(() => (window as any).violations)).toEqual([]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});

test('long literal genres and large counts remain complete when fonts fail', async ({ page }) => {
  const literal = '<img src=x onerror=alert(1)> ' + 'Gênero fictício extenso '.repeat(12);
  const data = { ...report, summary: { ...report.summary, films: 123456789, viewings: 987654321, ratedFilms: 12345678, averageLabel: 'Sem avaliações' },
    genres: Array.from({ length: 31 }, (_, i) => ({ id: `Q${i + 100}`, label: i < 2 ? literal : null, films: 12345678, viewings: 987654321 })) };
  const observed = await setup(page, data); await page.route('**/*.woff2', route => route.abort());
  for (const width of [320, 768, 1440]) {
    await page.setViewportSize({ width, height: 1000 }); await page.goto('/app/statistics');
    await expect(page.getByRole('definition')).toHaveText(['123.456.789', '987.654.321', '12.345.678', 'Sem avaliações']);
    const table = page.getByRole('table', { name: 'Consumo por gênero — valores exatos' });
    await expect(table.getByRole('row')).toHaveCount(32); await expect(table.locator('tbody th').first()).toContainText(literal);
    await expect(table.locator('img')).toHaveCount(0); await expect(table.locator('tbody th').last()).toHaveText('Q130');
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    for (const el of await page.locator('.statistics-metrics dd, .distribution-table th, .distribution-table td').all())
      expect(await el.evaluate(node => node.scrollWidth <= node.clientWidth + 1)).toBe(true);
  }
  expect(observed.errors).toEqual([]); expect(observed.writes).toEqual([]); expect(observed.external).toEqual([]);
});

test('filter lens responds to live preferences and the opaque fallback preserves all text', async ({ page }) => {
  const observed = await setup(page); const cdp = await page.context().newCDPSession(page);
  const features = (value: string) => [{ name: 'prefers-reduced-motion', value }, { name: 'prefers-reduced-transparency', value }];
  await cdp.send('Emulation.setEmulatedMedia', { features: features('no-preference') }); await page.goto('/app/statistics');
  await expect(page.locator('.statistics-filters')).toHaveCSS('backdrop-filter', 'blur(12px)');
  await expect(page.locator('.statistics-heading')).toHaveCSS('animation-name', 'cinema-reveal');
  await cdp.send('Emulation.setEmulatedMedia', { features: features('reduce') });
  await expect(page.locator('.statistics-heading')).toHaveCSS('animation-name', 'none');
  await expect(page.locator('.statistics-filters')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.statistics-filters')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await expect(page.getByRole('button', { name: 'Aplicar período' })).toHaveCSS('transition-duration', '0s');
  await expect(page.locator('.statistics-metrics')).toHaveCSS('background-color', 'rgba(0, 0, 0, 0)');
  await cdp.send('Emulation.setEmulatedMedia', { features: features('no-preference') });
  await expect(page.locator('.statistics-filters')).toHaveCSS('backdrop-filter', 'blur(12px)');
  await page.evaluate(() => {
    for (const sheet of [...document.styleSheets]) for (let i = sheet.cssRules.length - 1; i >= 0; i--) {
      const rule = sheet.cssRules[i]; if (rule instanceof CSSSupportsRule && rule.conditionText.includes('backdrop-filter')) sheet.deleteRule(i);
    }
  });
  await expect(page.locator('.statistics-filters')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.statistics-filters')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await expect(page.getByRole('definition')).toHaveText(['138', '279', '114', '7,50']);
  expect(observed.reads).toHaveLength(1); expect(observed.writes).toEqual([]); expect(observed.errors).toEqual([]);
  expect(await page.evaluate(() => (window as any).violations)).toEqual([]);
});

test('keyboard reaches dates, report refresh and period history above a short forced-colors dock', async ({ page }) => {
  const observed = await setup(page); await page.setViewportSize({ width: 320, height: 560 });
  await page.emulateMedia({ reducedMotion: 'reduce', forcedColors: 'active' });
  await page.goto('/app/statistics?from=2026-01-01&to=2026-12-31');
  await expect(page.locator('.statistics-summary')).toBeVisible();
  for (const control of await page.locator('.statistics-filters input, .statistics-filters button, .statistics-filters a, .statistics-report button, .updated-at a').all()) {
    await control.focus(); await page.keyboard.press('Shift+Tab'); await page.keyboard.press('Tab'); await expect(control).toBeFocused();
    await expect(control).toHaveCSS('outline-style', 'solid');
    const box = (await control.boundingBox())!, dock = (await page.getByRole('navigation', { name: 'Navegação principal' }).boundingBox())!;
    expect(box.y + box.height).toBeLessThanOrEqual(dock.y);
    expect(await control.evaluate(el => { const b = el.getBoundingClientRect(); return el.contains(document.elementFromPoint(b.x + b.width / 2, b.y + b.height / 2)); })).toBe(true);
  }
  await expect(page.getByRole('table')).toHaveCount(2);
  await expect(page.getByRole('link', { name: 'Consultar histórico deste período' })).toHaveAttribute('href', '/app/history?from=2026-01-01&to=2026-12-31');
  await page.screenshot({ path: 'test-results/visual-statistics/keyboard-320.png', animations: 'disabled' });
  expect(observed.reads).toHaveLength(1); expect(observed.writes).toEqual([]); expect(observed.errors).toEqual([]);
});

test('editorial layout keeps missing annual and genre data explicit with a genuine zero mean', async ({ page }) => {
  await setup(page, { ...report, summary: { films: 1, viewings: 3, ratedFilms: 1, averageLabel: '0,00', undatedViewings: 3 }, periods: [], genres: [] });
  for (const width of [320, 1440]) {
    await page.setViewportSize({ width, height: 1000 }); await page.goto('/app/statistics');
    await expect(page.getByRole('definition')).toHaveText(['1', '3', '1', '0,00']);
    await expect(page.getByRole('table')).toHaveCount(0); await expect(page.locator('meter')).toHaveCount(0);
    await expect(page.locator('.distribution-years')).toContainText('Nenhuma sessão com data conhecida');
    await expect(page.getByRole('region', { name: 'Por gênero', exact: true })).toContainText('Nenhum gênero disponível');
    await expect(page.locator('.undated-note')).toContainText('incluída(s) no resumo, fora da distribuição anual');
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.screenshot({ path: `test-results/visual-statistics/unknown-${width}.png`, fullPage: true, animations: 'disabled' });
  }
});
