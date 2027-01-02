import { expect, Page, test } from '@playwright/test';

const recent = Array.from({ length: 6 }, (_, i) => ({
  id: `10000000-0000-0000-0000-${String(i + 1).padStart(12, '0')}`,
  title: `Memória fictícia ${i + 1}`, year: i ? null : 2026, viewings: i + 1,
  lastDate: i ? null : '2026-12-24', ratingLabel: i ? 'Sem avaliação' : 'Deslike',
}));
const overview = { summary: { films: 6, viewings: 21, ratedFilms: 1, averageLabel: '0,00', undatedViewings: 20 }, recent, generatedAt: '2026-12-27T12:00:00Z' };
const suggestions = { mode: 'GENERAL', total: 1, items: [{ id: 'Q999001', title: 'A sessão fictícia', metadata: { year: 2026, runtimeMinutes: 0, stale: true } }] };
const region = (page: Page) => page.getByRole('region', { name: 'Memórias em foco recente' });
const selected = (page: Page) => region(page).locator('.reel-card.is-selected');

async function open(page: Page, films = recent) {
  await page.clock.install();
  await page.emulateMedia({ reducedMotion: 'no-preference' });
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: { ...overview, recent: films } }));
  await page.route('**/api/frontend/recommendations', route => route.fulfill({ json: suggestions }));
  await page.goto('/app/');
  await expect(page.locator('.metrics')).toBeVisible();
  if (films.length) { await region(page).scrollIntoViewIfNeeded(); await page.mouse.move(0, 0); }
}

async function freeze(page: Page) {
  await page.clock.pauseAt(new Date(Date.now() + 1000));
}

test('five-second cycle changes only the highlight with local synopsis reads and no storage or reordered links', async ({ page }) => {
  const api: string[] = [], errors: string[] = [], external: string[] = [];
  page.on('request', req => {
    if (req.url().includes('/api/')) api.push(req.method() + ' ' + new URL(req.url()).pathname);
    if (new URL(req.url()).origin !== 'http://127.0.0.1:4173') external.push(req.url());
  });
  page.on('pageerror', e => errors.push(e.message));
  await page.addInitScript(() => {
    (window as any).violations = [];
    document.addEventListener('securitypolicyviolation', e => (window as any).violations.push(e.violatedDirective));
  });
  await open(page); await freeze(page);
  // Pointer entry cancels the old cycle, exit starts a fresh five-second cycle.
  await region(page).dispatchEvent('pointerenter'); await page.clock.runFor(20);
  await region(page).dispatchEvent('pointerleave'); await page.clock.runFor(20);
  const before = await selected(page).locator('h3').textContent();
  await page.clock.runFor(4900); await expect(selected(page).locator('h3')).toHaveText(before!);
  await page.clock.runFor(100); await expect(selected(page).locator('h3')).not.toHaveText(before!);
  await page.clock.runFor(25_000);
  await expect(region(page).locator('.film-identity h3')).toHaveText(recent.map(f => f.title));
  await expect(region(page).locator('.reel-card')).toHaveCount(6);
  expect(api.filter(path => !path.includes('/synopses/') && !path.includes('/trailers/')).sort()).toEqual(['GET /api/frontend/overview', ...recent.map(film => 'GET /api/frontend/posters/' + film.id), 'GET /api/frontend/recommendations']);
  const allowedSynopsisReads = [suggestions.items[0].id, ...recent.map(film => film.id)].map(id => 'GET /api/frontend/synopses/' + id);
  expect(api.filter(path => path.includes('/synopses/')).every(path => allowedSynopsisReads.includes(path))).toBe(true);
  expect(api.filter(path => path.includes('/trailers/')).every(path => allowedSynopsisReads.map(read => read.replace('/synopses/', '/trailers/')).includes(path))).toBe(true);
  expect(await page.evaluate(() => ({ local: localStorage.length, session: sessionStorage.length, csp: (window as any).violations }))).toEqual({ local: 0, session: 0, csp: [] });
  expect(errors).toEqual([]); expect(external).toEqual([]);
  await expect(region(page).locator('[aria-live]')).toHaveAttribute('aria-live', 'off');
  await expect(page.locator('.cinema-entry')).toContainText('Seleção geral');
  await expect(page.locator('.cinema-entry')).toContainText('0 min');
  await expect(page.locator('.cinema-entry')).toContainText('Metadados desatualizados');
  await expect(page.getByRole('link', { name: 'Conhecer o filme' })).toHaveAttribute('href', '/app/catalog/Q999001');
});

test('manual controls keep focus without a Pause button or visible reel explanation', async ({ page }) => {
  await open(page); await freeze(page);
  await expect(region(page).locator('.reel-toggle, .reel-help')).toHaveCount(0);
  const next = region(page).getByRole('button', { name: 'Próximo filme' });
  await next.focus(); await next.press('Enter'); await page.clock.runFor(20);
  await expect(selected(page)).toContainText(recent[1].title); await expect(next).toBeFocused();
  await region(page).getByRole('button', { name: 'Filme anterior' }).click(); await page.clock.runFor(20);
  await expect(selected(page)).toContainText(recent[0].title);
  await region(page).getByRole('button', { name: 'Filme anterior' }).click(); await page.clock.runFor(20);
  await expect(selected(page)).toContainText(recent[5].title);
  const direct = region(page).getByRole('button', { name: 'Destacar Memória fictícia 3, filme 3' });
  await direct.focus(); await direct.press('Space'); await page.clock.runFor(20);
  await expect(selected(page)).toContainText(recent[2].title); await expect(direct).toBeFocused();
  await page.locator('.topbar .wordmark').focus(); await page.mouse.move(0, 0); await page.clock.runFor(5100);
  await expect(selected(page)).toContainText(recent[3].title);
});

test('hover and focus pause separately and release starts a full cycle without catchup', async ({ page }) => {
  await open(page); await freeze(page);
  await region(page).dispatchEvent('pointerenter'); await page.clock.runFor(15_000);
  await expect(selected(page)).toContainText(recent[0].title);
  const link = region(page).getByRole('link', { name: recent[0].title }); await link.focus();
  await region(page).dispatchEvent('pointerleave'); await page.clock.runFor(15_000);
  await expect(link).toBeFocused(); await expect(selected(page)).toContainText(recent[0].title);
  await page.locator('.topbar .wordmark').focus(); await page.clock.runFor(20);
  await page.clock.runFor(4900); await expect(selected(page)).toContainText(recent[0].title);
  await page.clock.runFor(100); await expect(selected(page)).toContainText(recent[1].title);
});

test('dynamic reduced motion disables autoplay and film retraction while manual navigation remains', async ({ page }) => {
  await open(page); await freeze(page);
  await page.emulateMedia({ reducedMotion: 'reduce' }); await page.clock.runFor(20);
  await expect(region(page).locator('.reel-film')).toHaveCSS('animation-name', 'none');
  await expect(region(page).locator('.reel-toggle')).toHaveCount(0);
  await page.clock.runFor(20_000); await expect(selected(page)).toContainText(recent[0].title);
  await region(page).getByRole('button', { name: 'Próximo filme' }).click(); await page.clock.runFor(20);
  await expect(selected(page)).toContainText(recent[1].title);
  await page.locator('.topbar .wordmark').focus(); await page.mouse.move(0, 0);
  await page.emulateMedia({ reducedMotion: 'no-preference' });
  await expect.poll(async () => { await page.clock.runFor(50); return region(page).locator('.reel-film').getAttribute('class'); }).toContain('is-running');
  await page.clock.runFor(5100);
  await expect(selected(page)).toContainText(recent[2].title);
});

test('offscreen reel stops and returns without skipping unseen cycles', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 500 });
  await open(page); await freeze(page);
  await page.evaluate(() => window.scrollTo(0, 0)); await page.clock.runFor(100);
  await expect(region(page)).not.toBeInViewport();
  const before = await selected(page).locator('h3').textContent(); await page.clock.runFor(30_000);
  await expect(selected(page).locator('h3')).toHaveText(before!);
  await region(page).scrollIntoViewIfNeeded(); await page.mouse.move(0, 0);
  await expect.poll(async () => { await page.clock.runFor(50); return region(page).locator('.reel-film').getAttribute('class'); }).toContain('is-running');
  await page.clock.runFor(5100); await expect(selected(page).locator('h3')).not.toHaveText(before!);
});

test('hidden document suspends the clock and leaving the route removes listeners and pending cycles', async ({ page }) => {
  await open(page); await freeze(page);
  await page.evaluate(() => { Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' }); document.dispatchEvent(new Event('visibilitychange')); });
  await page.clock.runFor(30_000); await expect(selected(page)).toContainText(recent[0].title);
  await page.evaluate(() => { Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'visible' }); document.dispatchEvent(new Event('visibilitychange')); });
  await page.clock.runFor(5100); await expect(selected(page)).toContainText(recent[1].title);
  await page.getByRole('navigation', { name: 'Navegação principal' }).getByRole('link', { name: 'Estatísticas' }).click();
  await page.clock.runFor(30_000); await expect(page.locator('app-film-reel')).toHaveCount(0);
  await page.getByRole('navigation', { name: 'Navegação principal' }).getByRole('link', { name: 'Início', exact: true }).click();
  await page.clock.runFor(100); await region(page).scrollIntoViewIfNeeded();
  await expect(selected(page)).toContainText(recent[0].title);
});

for (const count of [0, 1, 2]) test(`${count} recent films stay honest without duplicates or a clock for zero or one`, async ({ page }) => {
  await open(page, recent.slice(0, count)); await freeze(page);
  await expect(page.locator('.reel-card')).toHaveCount(count);
  await expect(page.locator('.reel-controls')).toHaveCount(count > 1 ? 1 : 0);
  await expect(page.getByRole('group', { name: 'Controles do rolo' })).toHaveCount(count > 1 ? 1 : 0);
  if (count === 0) await expect(page.getByRole('heading', { name: 'Sua primeira sessão começa aqui.' })).toBeVisible();
  if (count === 1) {
    await page.clock.runFor(30_000); await expect(selected(page)).toContainText(recent[0].title);
    await expect(region(page).locator('.reel-film')).not.toHaveClass(/is-running/);
  }
});

test('suggestion loading and retry are independent of overview and never poll', async ({ page }) => {
  let release!: () => void; const pending = new Promise<void>(resolve => release = resolve);
  let requests = 0;
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: overview }));
  await page.route('**/api/frontend/recommendations', async route => { requests++; if (requests === 1) { await pending; return route.fulfill({ status: 503, json: { message: 'PRIVATE_FIXTURE_ERROR' } }); } return route.fulfill({ json: suggestions }); });
  await page.goto('/app/'); await expect(page.locator('.metrics')).toBeVisible();
  await expect(page.locator('.cinema-entry')).toHaveAttribute('aria-busy', 'true');
  release(); await expect(page.getByRole('heading', { name: 'A sugestão não carregou.' })).toBeVisible();
  await expect(page.locator('body')).not.toContainText('PRIVATE_FIXTURE_ERROR');
  await page.getByRole('button', { name: 'Tentar sugestões novamente' }).click();
  await expect(page.getByRole('heading', { name: 'A sessão fictícia' })).toBeVisible();
  await page.getByRole('button', { name: 'Atualizar resumo' }).click(); await expect(page.locator('.metrics')).toBeVisible();
  expect(requests).toBe(2);
});

test('suggestion timeout leaves the summary available and empty suggestions keep useful destinations', async ({ page }) => {
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: overview }));
  await page.clock.install();
  await page.route('**/api/frontend/recommendations', () => {});
  await page.goto('/app/'); await expect(page.locator('.metrics')).toBeVisible(); await freeze(page);
  await page.clock.runFor(15_100); await expect(page.getByRole('heading', { name: 'A sugestão não carregou.' })).toBeVisible();
  await page.route('**/api/frontend/recommendations', route => route.fulfill({ json: { items: [], total: 0, mode: 'EMPTY' } }));
  await page.getByRole('button', { name: 'Tentar sugestões novamente' }).click(); await page.clock.runFor(100);
  await expect.poll(async () => { await page.clock.runFor(50); return page.locator('#entry-title').textContent(); }).toBe('Nenhuma sugestão por enquanto.');
  await expect(page.getByRole('heading', { name: 'Nenhuma sugestão por enquanto.' })).toBeVisible();
  await expect(page.locator('.cinema-entry').getByRole('link', { name: 'Descobrir filmes' })).toHaveAttribute('href', '/app/recommendations');
});

test('suggestions remain usable when overview fails and hostile or missing titles remain text', async ({ page }) => {
  const title = '<img src=x onerror=alert(1)>';
  await page.route('**/api/frontend/overview', route => route.fulfill({ status: 503, json: {} }));
  await page.route('**/api/frontend/recommendations', route => route.fulfill({ json: { ...suggestions, mode: 'INSUFFICIENT', items: [{ ...suggestions.items[0], title, metadata: { year: null, runtimeMinutes: null, stale: false } }] } }));
  await page.goto('/app/'); await expect(page.getByRole('heading', { name: 'O resumo não carregou.' })).toBeVisible();
  await expect(page.locator('#entry-title')).toHaveText(title);
  await expect(page.locator('#entry-title img')).toHaveCount(0);
  await expect(page.locator('.cinema-entry')).toContainText('Ano desconhecido');
  await expect(page.locator('.cinema-entry')).toContainText('Sinais de afinidade positiva insuficientes');
  await page.route('**/api/frontend/recommendations', route => route.fulfill({ json: { ...suggestions, mode: 'TRAINED', items: [{ ...suggestions.items[0], title: null }] } }));
  await page.reload(); await expect(page.locator('#entry-title')).toHaveText('Título desconhecido');
  await expect(page.locator('.cinema-entry')).toContainText('Seleção pelo modelo local');
});

test('six widths keep layered art decorative controls reachable and selected cards visible', async ({ page }) => {
  await open(page); await page.emulateMedia({ reducedMotion: 'reduce' }); await page.evaluate(() => document.fonts.ready);
  for (const [i, width] of [320, 390, 768, 1024, 1440, 1920].entries()) {
    await page.setViewportSize({ width, height: 1000 });
    const next = region(page).getByRole('button', { name: 'Próximo filme' });
    await next.click();
    const target = (i + 1) % recent.length;
    await region(page).getByRole('button', { name: `Destacar ${recent[target].title}, filme ${target + 1}` }).click();
    await page.clock.runFor(100);
    await expect(selected(page)).toContainText(recent[(i + 1) % recent.length].title);
    await expect(selected(page)).toBeInViewport();
    for (const button of await region(page).locator('.reel-controls button').all()) {
      const box = (await button.boundingBox())!; expect(box.width).toBeGreaterThanOrEqual(44); expect(box.height).toBeGreaterThanOrEqual(44);
    }
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await expect(region(page).locator('.reel-film')).toHaveCSS('pointer-events', 'none');
    await expect(page.locator('.scene-poster')).toHaveAttribute('aria-hidden', 'true');
    await region(page).locator('.reel-stage').scrollIntoViewIfNeeded();
    const position = await region(page).locator('.reel-list').evaluate(e => e.scrollLeft);
    await page.screenshot({ path: `test-results/visual-reel/reel-${width}.png` });
    expect(await region(page).locator('.reel-list').evaluate(e => e.scrollLeft)).toBe(position);
    await expect(selected(page)).toBeInViewport();
    await region(page).getByRole('button', { name: 'Destacar Memória fictícia 1, filme 1' }).click();
    await page.clock.runFor(100); await expect(selected(page)).toContainText(recent[0].title);
    await page.evaluate(() => window.scrollTo(0, 0)); await page.clock.runFor(100);
    await page.screenshot({ path: `test-results/visual-reel/home-${width}.png`, fullPage: true });
  }
  await page.route('**/ui/images/clapperboard.svg', route => route.abort()); await page.reload();
  await expect(page.locator('#entry-title')).toHaveText(suggestions.items[0].title);
  await expect(region(page).getByRole('link', { name: recent[0].title })).toBeVisible();
});

test('initial reduced motion opaque glass and forced colors retain keyboard navigation', async ({ page }) => {
  await page.clock.install();
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: { ...overview, recent: recent.slice(0, 2) } }));
  await page.route('**/api/frontend/recommendations', route => route.fulfill({ json: suggestions }));
  await page.goto('/app/'); await expect(region(page).locator('.reel-toggle')).toHaveCount(0); await freeze(page);
  await page.clock.runFor(30_000); await expect(selected(page)).toContainText(recent[0].title);
  const next = region(page).getByRole('button', { name: 'Próximo filme' });
  await next.focus(); await next.press('Tab'); await page.keyboard.press('Shift+Tab'); await page.clock.runFor(20);
  await expect(next).toBeFocused(); expect(await next.evaluate(e => getComputedStyle(e).outlineStyle)).toBe('solid');
  await next.press('Enter'); await page.clock.runFor(20); await expect(selected(page)).toContainText(recent[1].title);
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-transparency', value: 'reduce' }, { name: 'prefers-reduced-motion', value: 'reduce' }] });
  for (const surface of [page.locator('.entry-copy'), region(page).locator('.reel-control').first()]) {
    await expect(surface).toHaveCSS('backdrop-filter', 'none'); await expect(surface).toHaveCSS('box-shadow', 'none');
  }
  await page.emulateMedia({ forcedColors: 'active', reducedMotion: 'reduce' });
  await expect(region(page).locator('.reel-film')).toHaveCSS('display', 'none');
  await next.press('Enter'); await page.clock.runFor(20); await expect(selected(page)).toContainText(recent[0].title);
});

test('leaving the start page cancels both pending reads without a late screen update', async ({ page }) => {
  let release!: () => void; const pending = new Promise<void>(resolve => release = resolve);
  const failures: string[] = [];
  page.on('pageerror', e => failures.push(e.message));
  await page.route('**/api/frontend/overview', async route => { await pending; await route.fulfill({ json: overview }).catch(() => {}); });
  await page.route('**/api/frontend/recommendations', async route => { await pending; await route.fulfill({ json: suggestions }).catch(() => {}); });
  await page.goto('/app/'); await expect(page.locator('.cinema-entry')).toHaveAttribute('aria-busy', 'true');
  await page.getByRole('navigation', { name: 'Navegação principal' }).getByRole('link', { name: 'Estatísticas' }).click();
  await expect(page.getByRole('heading', { name: 'Estatísticas', exact: true })).toBeVisible();
  release(); await expect(page.locator('app-dashboard')).toHaveCount(0);
  await expect(page.locator('main')).not.toContainText(suggestions.items[0].title); expect(failures).toEqual([]);
});

test('Mais remembers disabled autoplay across reloads while manual changes remain available', async ({ page }) => {
  await open(page);
  const menu = page.getByRole('button', { name: 'Mais', exact: true });
  const preference = page.getByRole('checkbox', { name: 'Avançar filmes automaticamente' });
  await menu.click();
  await expect(preference).toBeChecked();
  await preference.uncheck();
  await page.reload();
  await menu.click();
  await expect(preference).not.toBeChecked();
  await page.keyboard.press('Escape');
  await region(page).scrollIntoViewIfNeeded();
  await page.mouse.move(0, 0);
  await freeze(page);
  await page.clock.runFor(11_000);
  await expect(selected(page)).toContainText('Memória fictícia 1');
  await expect(page.locator('.is-projecting, .is-running')).toHaveCount(0);
  await region(page).getByRole('button', { name: 'Próximo filme' }).press('Enter');
  await page.clock.runFor(32);
  await expect(selected(page)).toContainText('Memória fictícia 2');
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await menu.press('Enter');
  await page.clock.runFor(32);
  await preference.press('Space');
  await page.keyboard.press('Escape');
  await page.clock.runFor(11_000);
  await expect(selected(page)).toContainText('Memória fictícia 2');
  expect(await page.evaluate(() => localStorage.length)).toBe(0);
});
