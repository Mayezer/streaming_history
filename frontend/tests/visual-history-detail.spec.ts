import { expect, test, Page } from '@playwright/test';
import type { MovieDetail } from '../src/app/movie';
import type { HistoryPage } from '../src/app/history';

const id = '84000000-0000-0000-0000-000000000001';
const secondId = '84000000-0000-0000-0000-000000000002';
const thirdId = '84000000-0000-0000-0000-000000000003';
const history: HistoryPage = {
  number: 0, total: 3, hasNext: false,
  reactions: [{ label: 'Deslike', minimumScore: '0,0', score: '2,5' }, { label: 'Uma vez só', minimumScore: '2,6', score: '5,0' },
    { label: 'Like', minimumScore: '5,1', score: '7,5' }, { label: 'Amei', minimumScore: '7,6', score: '10,0' }],
  items: [{ id, title: 'O observatório fictício', year: 2026, viewings: 3, lastDate: '2026-12-25', ratingLabel: 'Deslike' },
    { id: secondId, title: 'O observatório fictício', year: 1982, viewings: 1, lastDate: '2025-01-02', ratingLabel: 'Amei' },
    { id: thirdId, title: null, year: null, viewings: 1, lastDate: null, ratingLabel: 'Sem avaliação' }],
};
const detail: MovieDetail = {
  movie: { id, title: 'O observatório fictício', year: 2026 }, total: 3, lastDate: '2026-12-25',
  ratingLabel: 'Deslike', ratingScore: '0,0', number: 0, hasNext: false,
  items: [{ id, observedDate: '2026-12-25', localTime: '23:30:12', utcOffsetMinutes: -180, zoneId: 'America/Sao_Paulo',
    occurredAt: '2026-12-26T02:30:12Z', precisionLabel: 'Data, hora e deslocamento UTC', platform: 'Plataforma fictícia',
    completionLabel: 'Não concluído', originLabel: 'Atividade importada e confirmada' },
  { id: secondId, observedDate: '2026-12-25', localTime: null, utcOffsetMinutes: null, zoneId: null, occurredAt: null,
    precisionLabel: 'Somente data', platform: null, completionLabel: 'Conclusão desconhecida', originLabel: 'Registro manual' },
  { id: thirdId, observedDate: null, localTime: null, utcOffsetMinutes: null, zoneId: null, occurredAt: null,
    precisionLabel: 'Não lembro a data', platform: null, completionLabel: 'Conclusão desconhecida', originLabel: 'Registro manual' }],
};
async function setup(page: Page, movie = detail): Promise<void> {
  await page.route('**/api/frontend/history**', route => route.fulfill({ json: history }));
  await page.route('**/api/frontend/movies/' + id + '**', route => route.fulfill({ json: movie }));
}
async function fits(page: Page, selectors: string): Promise<void> {
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  const boxes = await page.locator(selectors).evaluateAll(elements => elements.map(element => {
    const box = element.getBoundingClientRect();
    return { text: element.textContent, x: box.left, right: box.right, width: box.width, height: box.height };
  }));
  const width = page.viewportSize()!.width;
  for (const box of boxes) {
    expect(box.x, box.text ?? '').toBeGreaterThanOrEqual(0);
    expect(box.right, box.text ?? '').toBeLessThanOrEqual(width + 1);
    expect(box.width).toBeGreaterThan(0);
    expect(box.height).toBeGreaterThan(0);
  }
}

test('history and optical detail retain complete readable content at all six design widths', async ({ page }) => {
  const errors: string[] = [], requests: string[] = [];
  page.on('pageerror', e => errors.push(e.message));
  page.on('request', req => { if (req.url().includes('/api/')) requests.push(req.method() + ' ' + new URL(req.url()).pathname); });
  await page.addInitScript(() => document.addEventListener('securitypolicyviolation', e => console.error('CSP: ' + e.violatedDirective)));
  page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await setup(page);
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 });
    await page.goto('/app/history');
    await expect(page.locator('.history-list > li')).toHaveCount(3);
    await page.evaluate(() => document.fonts.ready);
    await fits(page, '.history-filters, .history-list > li, .history-facts dd, .history-detail');
    if (width === 320) {
      for (const date of await page.locator('.history-filters input[type="date"]').all()) {
        expect((await date.boundingBox())!.width).toBeGreaterThanOrEqual(140);
      }
    }
    for (const row of await page.locator('.history-list > li').all()) {
      const image = await row.locator('img').boundingBox();
      const title = await row.locator('h3').boundingBox();
      expect(title!.x).toBeGreaterThanOrEqual(image!.x + image!.width);
      const target = await row.locator('.history-detail').boundingBox();
      expect(target!.height).toBeGreaterThanOrEqual(44);
    }
    if (width <= 1200) await expect(page.locator('.history-facts dt').first()).toBeVisible();
    await page.screenshot({ path: `test-results/visual-history-detail/history-${width}.png`, fullPage: true });
    await page.goto('/app/movies/' + id);
    await expect(page.locator('.viewing-list > li')).toHaveCount(3);
    await page.evaluate(() => document.fonts.ready);
    await fits(page, '.movie-identity, .movie-lens, .movie-introduction, .viewing-facts dd, .viewing-list .entry-actions a');
    const intro = (await page.locator('.movie-introduction').boundingBox())!;
    const lens = (await page.locator('.movie-lens').boundingBox())!;
    if (width > 1200) expect(lens.x).toBeGreaterThan(intro.x + intro.width);
    else expect(lens.y).toBeGreaterThanOrEqual(intro.y + intro.height);
    await expect(page.locator('.viewing-heading h4')).toHaveText(['25/12/2026', '25/12/2026', 'Data desconhecida']);
    await expect(page.locator('.viewing-list > li').nth(1)).not.toContainText('23:30');
    await page.screenshot({ path: `test-results/visual-history-detail/movie-${width}.png`, fullPage: true });
  }
  expect(errors).toEqual([]);
  expect(requests.filter(r => r.startsWith('GET '))).toHaveLength(48);
  expect(requests.every(r => r.startsWith('GET '))).toBe(true);
});

test('long literal titles and metadata do not overlap or hide identity and actions', async ({ page }) => {
  const title = '<img src=x onerror=alert(1)> ' + 'Obra fictícia muito extensa '.repeat(12);
  await setup(page, { ...detail, movie: { id, title, year: null }, items: detail.items.map(event => ({ ...event,
    platform: 'Plataforma'.repeat(35), zoneId: 'Zona/'.repeat(50) })) });
  for (const width of [320, 768, 1440]) {
    await page.setViewportSize({ width, height: 900 });
    await page.goto('/app/movies/' + id);
    await expect(page.locator('.movie-introduction h3')).toHaveText(title);
    await expect(page.locator('.movie-introduction h3 img, .viewing-list img')).toHaveCount(0);
    await expect(page.locator('.movie-year')).toHaveText('Ano: desconhecido');
    await fits(page, '.movie-introduction h3, .movie-lens, .viewing-facts dd');
    const titleBox = (await page.locator('.movie-introduction h3').boundingBox())!;
    const linkBox = (await page.getByRole('link', { name: 'Identidade e metadados' }).boundingBox())!;
    expect(linkBox.y).toBeGreaterThanOrEqual(titleBox.y + titleBox.height);
  }
});

test('artwork and font failures preserve layout, filtered return and distinct movie destinations', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await setup(page);
  await page.route('**/ui/images/clapperboard.svg', route => route.abort());
  await page.route('**/ui/fonts/*.woff2', route => route.abort());
  await page.setViewportSize({ width: 320, height: 800 });
  await page.goto('/app/history?title=observatório&sort=count');
  const titles = page.locator('.history-identity h3 a');
  await expect(titles.nth(0)).toHaveAttribute('href', '/app/movies/' + id);
  await expect(titles.nth(1)).toHaveAttribute('href', '/app/movies/' + secondId);
  const image = (await page.locator('.history-identity img').first().boundingBox())!;
  expect(image.height).toBeGreaterThan(image.width);
  await titles.first().click();
  await expect(page.locator('.movie-introduction h3')).toHaveText(detail.movie.title!);
  await expect(page.getByRole('img')).toHaveCount(0);
  await fits(page, '.movie-identity, .movie-lens, .viewing-list');
  await page.getByRole('link', { name: 'Registrar visualização', exact: true }).scrollIntoViewIfNeeded();
  const hit = await page.getByRole('link', { name: 'Registrar visualização', exact: true }).evaluate(element => {
    const r = element.getBoundingClientRect(); return element.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2));
  });
  expect(hit).toBe(true);
  await page.goBack();
  await expect(page.getByLabel('Título', { exact: true })).toHaveValue('observatório');
  await expect(page.getByLabel('Ordenar por')).toHaveValue('count');
});

test('dynamic accessibility preferences keep the lens and chronology readable and operable', async ({ page }) => {
  await setup(page);
  await page.goto('/app/movies/' + id);
  await expect(page.locator('.movie-lens')).toBeVisible();
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-transparency', value: 'reduce' }, { name: 'prefers-reduced-motion', value: 'reduce' }] });
  await expect(page.locator('.movie-lens')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.movie-lens')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await expect(page.locator('.movie-lens')).toHaveCSS('box-shadow', 'none');
  await expect(page.locator('.movie-art')).toBeHidden();
  await expect(page.locator('.movie-heading')).toHaveCSS('animation-name', 'none');
  const edit = page.getByRole('link', { name: 'Editar visualização', exact: true }).first();
  await edit.focus(); await page.keyboard.press('Tab'); await page.keyboard.press('Shift+Tab');
  await expect(edit).toBeFocused(); await expect(edit).toHaveCSS('outline-style', 'solid');
  await page.emulateMedia({ forcedColors: 'active', reducedMotion: 'reduce' });
  await expect(page.locator('.movie-lens')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.movie-art')).toBeHidden();
  await expect(page.locator('.viewing-list > li').first()).toHaveCSS('border-left-style', 'solid');
  await expect(edit).toBeFocused();
  await page.screenshot({ path: 'test-results/visual-history-detail/movie-forced-colors.png', fullPage: true });
});

test('opaque fallback without backdrop support retains contrast and keyboard focus', async ({ page }) => {
  await setup(page); await page.goto('/app/movies/' + id);
  await expect(page.locator('.movie-lens')).toBeVisible();
  await page.evaluate(() => {
    for (const sheet of document.styleSheets) for (let i = sheet.cssRules.length - 1; i >= 0; i--) {
      const rule = sheet.cssRules[i];
      if (rule instanceof CSSSupportsRule && rule.conditionText.includes('backdrop-filter')) sheet.deleteRule(i);
    }
  });
  await expect(page.locator('.movie-lens')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.movie-lens')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  const contrast = await page.locator('.movie-reaction dd').evaluate(element => {
    const luminance = (css: string) => {
      const values = css.match(/[\d.]+/g)!.slice(0, 3).map(v => Number(v) / 255).map(v => v <= .04045 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4);
      return values[0] * .2126 + values[1] * .7152 + values[2] * .0722;
    };
    const a = luminance(getComputedStyle(element).color);
    const b = luminance(getComputedStyle(element.closest('.movie-lens')!).backgroundColor);
    return (Math.max(a, b) + .05) / (Math.min(a, b) + .05);
  });
  expect(contrast).toBeGreaterThanOrEqual(4.5);
  await page.getByRole('link', { name: 'Avaliar filme', exact: true }).focus();
  await page.keyboard.press('Tab'); await page.keyboard.press('Shift+Tab');
  await expect(page.getByRole('link', { name: 'Avaliar filme', exact: true })).toBeFocused();
});

for (const rating of [{ ratingLabel: 'Deslike', ratingScore: '0,0' }, { ratingLabel: 'Sem avaliação', ratingScore: null }]) {
  test(`the optical panel preserves ${rating.ratingLabel} without invented metrics or effects`, async ({ page }) => {
    const requests: string[] = [];
    page.on('request', r => requests.push(r.method() + ' ' + new URL(r.url()).origin + new URL(r.url()).pathname));
    await page.clock.install();
    await setup(page, { ...detail, ...rating, movie: { id, title: null, year: null }, total: 0, lastDate: null, items: [] });
    await page.goto('/app/movies/' + id);
    await expect(page.locator('.movie-reaction dd')).toHaveText(rating.ratingLabel);
    await expect(page.locator('.movie-introduction h3')).toHaveText('Título desconhecido');
    await expect(page.locator('.movie-summary')).toContainText('Nenhuma');
    await expect(page.getByRole('heading', { name: 'Nenhuma visualização registrada' })).toBeVisible();
    await expect(page.locator('main')).not.toContainText('Disponibilidade confirmada');
    const count = requests.length;
    await page.getByRole('link', { name: 'Avaliar filme', exact: true }).hover();
    await page.clock.runFor(10_000);
    expect(requests).toHaveLength(count);
    expect(requests.every(r => r.startsWith('GET http://127.0.0.1:4173/'))).toBe(true);
    expect(requests.filter(r => r.includes('/api/'))).toEqual(['GET http://127.0.0.1:4173/api/frontend/movies/' + id, 'GET http://127.0.0.1:4173/api/frontend/posters/' + id, 'GET http://127.0.0.1:4173/api/frontend/synopses/' + id, 'GET http://127.0.0.1:4173/api/frontend/trailers/' + id]);
    expect(await page.evaluate(() => ({ local: localStorage.length, session: sessionStorage.length }))).toEqual({ local: 0, session: 0 });
  });
}

test('keyboard navigation keeps the final chronology actions clear of the mobile dock', async ({ page }) => {
  await setup(page); await page.setViewportSize({ width: 320, height: 560 });
  await page.goto('/app/movies/' + id);
  const last = page.getByRole('link', { name: 'Consultar procedência', exact: true }).last();
  await last.focus(); await page.keyboard.press('Shift+Tab'); await page.keyboard.press('Tab');
  await expect(last).toBeFocused();
  const box = (await last.boundingBox())!;
  const dock = (await page.getByRole('navigation', { name: 'Navegação principal' }).boundingBox())!;
  expect(box.y + box.height).toBeLessThanOrEqual(dock.y);
  expect(await last.evaluate(element => { const b = element.getBoundingClientRect(); return element.contains(document.elementFromPoint(b.x + b.width / 2, b.y + b.height / 2)); })).toBe(true);
  await page.screenshot({ path: 'test-results/visual-history-detail/movie-keyboard-short.png' });
});
