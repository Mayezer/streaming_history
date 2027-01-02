import { expect, Page, test } from '@playwright/test';
import type { Recommendations } from '../src/app/recommendations';

const localId = '85000000-0000-0000-0000-000000000001';
const film: Recommendations['items'][number] = {
  totals: [], rawPosition: 1, id: 'Q985001', localId, title: 'A cinemateca fictícia', ratingLabel: 'Deslike', score: 0, interested: false,
  reasons: [{ block: 'gênero', feature: { id: 'Q11', label: 'Drama fictício' }, movieId: localId,
    title: 'Origem fictícia', ratingLabel: 'Sem avaliação', rated: false, viewings: 1, value: -.25 }], modelReasons: [],
  metadata: { sourceTitle: null, year: 1985, runtimeMinutes: 0, description: null, genres: [], directors: [],
    revision: 2, fetchedAt: '2026-12-25T12:00:00Z', expiresAt: '2026-12-26T12:00:00Z', stale: true },
  availability: { enabled: true, stale: true, warning: 'Última tentativa indisponível.', known: true, identityKnown: true,
    offers: [{ service: 'Serviço fictício', modality: 'Aluguel', addon: null }], fetchedAt: '2026-12-25T12:00:00Z',
    expiresAt: '2026-12-26T12:00:00Z', attemptedAt: '2026-12-27T12:00:00Z' },
};
const report: Recommendations = {
  rewatch: false, mode: 'INSUFFICIENT', strategy: 'content-v2', model: null,
  learning: { enabled: false, state: 'DISABLED', message: '', updatedAt: null },
  diversity: { version: 'director-2-in-10-v1', moved: 0, withheld: 0, maxPerDirector: 1, types: 0, withoutTypes: 2 },
  pool: { total: 3, minimumYear: 1985, countryExclusions: {}, yearExclusions: {}, eligible: 3, unresolved: 0, stale: true, generatedAt: '2026-12-27T12:00:00Z', refresh: null },
  items: [film, { ...film, rawPosition: 2, id: 'Q985002', localId: null, title: 'A cinemateca fictícia', ratingLabel: 'Sem avaliação',
    score: -2.5, reasons: [], availability: { ...film.availability, known: false, offers: [], enabled: false } },
    { ...film, rawPosition: 3, id: 'Q985003', title: null, interested: true }],
  number: 0, total: 3, hasNext: false, interestCount: 1, catalogEnabled: false, refreshRunning: false,
};
const gallery = (page: Page) => page.getByRole('region', { name: 'Galeria de recomendações' });
const reel = (page: Page) => gallery(page).locator('app-film-reel');
const selected = (page: Page) => reel(page).locator('.reel-card.is-selected');

async function open(page: Page, data = report, rewatch = false) {
  await page.route('**/api/frontend/recommendations**', route => route.fulfill({ json: { ...data, rewatch } }));
  await page.goto('/app/recommendations' + (rewatch ? '/rewatch' : ''));
  await expect(page.locator('.discovery-count')).toBeVisible();
}
async function releaseInteraction(page: Page) {
  await gallery(page).dispatchEvent('pointerenter');
  await page.clock.runFor(20);
  await page.locator('.topbar .wordmark').evaluate(el => (el as HTMLElement).focus({ preventScroll: true }));
  await page.mouse.move(0, 0);
  await gallery(page).dispatchEvent('pointerleave');
  await reel(page).locator('.film-reel').dispatchEvent('pointerleave');
  await page.clock.runFor(50);
}

for (const rewatch of [false, true]) test(`${rewatch ? 'rewatch' : 'discovery'} gallery follows the five-second reel without reordering or provider requests`, async ({ page }) => {
  const requests: string[] = [], errors: string[] = [], external: string[] = [];
  page.on('request', req => {
    if (req.url().includes('/api/') && !req.url().includes('/synopses/') && !req.url().includes('/trailers/')) requests.push(req.method() + ' ' + new URL(req.url()).pathname);
    if (new URL(req.url()).origin !== 'http://127.0.0.1:4173') external.push(req.url());
  });
  page.on('pageerror', e => errors.push(e.message));
  await page.addInitScript(() => {
    (window as any).violations = [];
    document.addEventListener('securitypolicyviolation', e => (window as any).violations.push(e.violatedDirective));
  });
  await page.clock.install(); await page.emulateMedia({ reducedMotion: 'no-preference' });
  await open(page, report, rewatch); await page.clock.pauseAt(new Date(Date.now() + 1000));
  await reel(page).scrollIntoViewIfNeeded(); await releaseInteraction(page);
  await page.clock.runFor(4900); await expect(gallery(page).locator('.film-frame-content:not(.film-frame-ghost) .spotlight-position')).toContainText('Q985001');
  await page.clock.runFor(100); await expect(gallery(page).locator('.film-frame-content:not(.film-frame-ghost) .spotlight-position')).toContainText('Q985002');
  await expect(selected(page)).toContainText('Q985002');
  await page.clock.runFor(20_000);
  await expect(page.locator('.discovery-list .discovery-id')).toHaveText(report.items.map(f => f.id));
  await expect(reel(page).locator('.film-sessions')).toHaveText(report.items.map(f => f.id));
  expect(requests).toEqual(['GET /api/frontend/recommendations' + (rewatch ? '/rewatch' : ''), ...report.items.map(film => 'GET /api/frontend/posters/' + film.id)]);
  expect(external).toEqual([]); expect(errors).toEqual([]);
  expect(await page.evaluate(() => ({ local: localStorage.length, session: sessionStorage.length, csp: (window as any).violations }))).toEqual({ local: 0, session: 0, csp: [] });
  await expect(gallery(page)).toHaveAttribute('aria-live', 'off');
});

test('reading and focusing the spotlight suspend rotation and preserve action destinations', async ({ page }) => {
  await page.setViewportSize({ width: 1920, height: 1400 });
  await page.clock.install(); await page.emulateMedia({ reducedMotion: 'no-preference' });
  await open(page, report, true); await page.clock.pauseAt(new Date(Date.now() + 1000));
  await expect(reel(page)).toBeInViewport(); await releaseInteraction(page);
  await gallery(page).dispatchEvent('pointerenter'); await page.clock.runFor(15_000);
  await expect(gallery(page).locator('.film-frame-content:not(.film-frame-ghost) .spotlight-position')).toContainText(film.id);
  const action = gallery(page).getByRole('link', { name: 'Registrar nova sessão' });
  await action.focus(); await gallery(page).dispatchEvent('pointerleave'); await page.clock.runFor(15_000);
  await expect(action).toBeFocused(); await expect(action).toHaveAttribute('href', '/app/viewings/new?movieId=' + localId);
  await expect(gallery(page).locator('.film-frame-content:not(.film-frame-ghost) .spotlight-position')).toContainText(film.id);
  await releaseInteraction(page); await page.clock.runFor(5000);
  await expect(gallery(page).locator('.film-frame-content:not(.film-frame-ghost) .spotlight-position')).toContainText('Q985002');
  await expect(gallery(page).getByRole('link', { name: 'Registrar nova sessão' })).toHaveCount(0);
  await expect(gallery(page).getByRole('link', { name: 'Avaliar este filme' })).toHaveAttribute('href', '/app/recommendations/Q985002/rating?rewatch=true&page=0');
});

test('spotlight reasons and cached offers retain zero weak evidence dates source and unknown states', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' }); await open(page);
  await expect(gallery(page)).toContainText('0 min'); await expect(gallery(page)).toContainText('1985');
  await expect(gallery(page).locator('.spotlight-score strong')).toHaveText('0,0000');
  await expect(gallery(page)).toContainText('sinal fraco, sem presumir que você gostou');
  await expect(gallery(page)).toContainText('Afinidade positiva insuficiente');
  await gallery(page).getByText('Ver todas as razões do destaque', { exact: true }).click();
  await expect(gallery(page)).toContainText('Visualizações: 1; contribuição: -0,2500.');
  await gallery(page).getByText('Ofertas, fonte e datas do destaque', { exact: true }).click();
  await expect(gallery(page)).toContainText('Serviço fictício — Aluguel');
  await expect(gallery(page)).toContainText('sem confirmação de oferta atual');
  await expect(gallery(page)).toContainText('25/12/2026, 12:00:00 (UTC)');
  await expect(gallery(page)).toContainText('Streaming Availability API by Movie of the Night');
  await reel(page).getByRole('button', { name: 'Próximo filme' }).click();
  await expect(gallery(page)).toContainText('Disponibilidade ainda desconhecida');
  await expect(gallery(page)).toContainText('Consulta externa desativada');
  await expect(gallery(page)).toContainText('Sem justificativa positiva personalizada disponível');
});

test('model spotlight preserves signed contributions and separates score from personal reaction', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await open(page, { ...report, mode: 'TRAINED', model: { state: 'ACTIVE', message: 'Modelo local ativo.', version: 'fixture-v1',
    activatedAt: '2026-12-25T12:00:00Z', intercept: 12, inUse: true }, items: [{ ...film, score: -4,
    modelReasons: [{ block: 'gênero', feature: { id: 'Q11', label: null }, value: -16 }] }] }, true);
  await expect(gallery(page).locator('.spotlight-score')).toContainText('Score do modelo');
  await expect(gallery(page).locator('.spotlight-score strong')).toHaveText('-4,0000');
  await expect(gallery(page)).toContainText('Minha avaliação: Deslike');
  await expect(gallery(page)).toContainText('Contribuição do modelo: -16,0000');
  await gallery(page).getByText('Ver todas as razões do destaque', { exact: true }).click();
  await expect(gallery(page)).toContainText('Intercepto: 12,0000');
});

test('manual selection keeps focus and dynamic reduced motion disables the gallery clock', async ({ page }) => {
  await page.clock.install(); await page.emulateMedia({ reducedMotion: 'no-preference' });
  await open(page); await page.clock.pauseAt(new Date(Date.now() + 1000));
  const next = reel(page).getByRole('button', { name: 'Próximo filme' });
  await next.focus(); await next.press('Enter'); await page.clock.runFor(20);
  await expect(next).toBeFocused(); await expect(gallery(page).locator('.film-frame-content:not(.film-frame-ghost) .spotlight-position')).toContainText('Q985002');
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await expect(reel(page).locator('.reel-toggle')).toHaveCount(0);
  await releaseInteraction(page); await page.clock.runFor(20_000);
  await expect(gallery(page).locator('.film-frame-content:not(.film-frame-ghost) .spotlight-position')).toContainText('Q985002');
  await reel(page).getByRole('button', { name: 'Destacar Título desconhecido, filme 3' }).click();
  await page.clock.runFor(20);
  await expect(page.locator('#spotlight-title')).toHaveText('Título desconhecido');
  await expect(gallery(page).getByRole('link', { name: 'Detalhes do destaque' })).toHaveAttribute('href', '/app/catalog/Q985003');
});

test('empty and single-item results have no fabricated gallery items or autoplay', async ({ page }) => {
  await page.clock.install(); await page.emulateMedia({ reducedMotion: 'no-preference' });
  await open(page, { ...report, items: [], total: 0 });
  await expect(gallery(page)).toHaveCount(0); await expect(page.locator('app-film-reel')).toHaveCount(0);
  await page.route('**/api/frontend/recommendations**', route => route.fulfill({ json: { ...report, items: [film], total: 1 } }));
  await page.getByRole('button', { name: 'Atualizar lista local' }).click();
  await expect(reel(page).locator('.reel-card')).toHaveCount(1);
  await expect(reel(page).locator('.reel-controls')).toHaveCount(0);
  await page.clock.runFor(20_000); await expect(page.locator('#spotlight-title')).toHaveText(film.title!);
});

test('six widths keep gallery content readable and controls clear of artwork and dock', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await open(page);
  await page.evaluate(() => document.fonts.ready);
  for (const rewatch of [false, true]) {
    if (rewatch) await page.getByRole('navigation', { name: 'Tipos de recomendação' }).getByRole('link', { name: 'Rever filmes' }).click();
    for (const width of [320, 390, 768, 1024, 1440, 1920]) {
      await page.setViewportSize({ width, height: 1000 });
      await expect(gallery(page).locator('.spotlight-art')).toHaveCSS('pointer-events', 'none');
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      for (const selector of ['.spotlight-work', '.spotlight-lens', '.spotlight-actions']) {
        const box = (await gallery(page).locator(selector).boundingBox())!;
        expect(box.x).toBeGreaterThanOrEqual(0); expect(box.x + box.width).toBeLessThanOrEqual(width + 1);
      }
      const action = gallery(page).getByRole('link', { name: 'Detalhes do destaque' });
      await action.focus(); await action.press('Tab'); await page.keyboard.press('Shift+Tab');
      await expect(action).toBeFocused();
      expect(await action.evaluate(e => { const r = e.getBoundingClientRect(); return document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2) === e; })).toBe(true);
      await page.evaluate(() => window.scrollTo(0, 0));
      await page.screenshot({ path: `test-results/visual-discovery/${rewatch ? 'rewatch' : 'discovery'}-${width}.png`, fullPage: true, animations: 'disabled' });
    }
  }
});

test('opaque fallback preferences forced colors and failed artwork preserve literal identity and actions', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 560 });
  const unsafe = '<img src=x onerror=alert(1)>';
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.route('**/ui/images/clapperboard.svg', route => route.abort());
  await open(page, { ...report, items: [{ ...film, title: unsafe }] });
  await expect(page.locator('#spotlight-title')).toHaveText(unsafe);
  await expect(page.locator('.spotlight-identity img')).toHaveCount(0);
  // Remove only optical enhancement rules to exercise the opaque CSS base.
  await page.evaluate(() => { for (const sheet of Array.from(document.styleSheets)) for (let i = sheet.cssRules.length - 1; i >= 0; i--) if (sheet.cssRules[i] instanceof CSSSupportsRule) sheet.deleteRule(i); });
  await expect(gallery(page).locator('.spotlight-lens')).toHaveCSS('backdrop-filter', 'none');
  await expect(gallery(page).locator('.spotlight-lens')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-transparency', value: 'reduce' }, { name: 'prefers-reduced-motion', value: 'reduce' }] });
  await expect(gallery(page).locator('.spotlight-lens')).toHaveCSS('box-shadow', 'none');
  await page.emulateMedia({ forcedColors: 'active', reducedMotion: 'reduce' });
  await expect(gallery(page).locator('.spotlight-art')).toHaveCSS('display', 'none');
  const action = gallery(page).getByRole('link', { name: 'Detalhes do destaque' });
  await action.focus(); await action.press('Tab'); await page.keyboard.press('Shift+Tab');
  await expect(action).toBeFocused(); await expect(action).toHaveCSS('outline-style', 'solid');
  await page.screenshot({ path: 'test-results/visual-discovery/forced-colors-keyboard-320.png', fullPage: true });
});


test('film changes transport two physical frames through a clipped gate without a fade', async ({ page }) => {
  await open(page);
  await reel(page).getByRole('button', { name: 'Próximo filme' }).click();
  const frame = page.locator('app-film-frame');
  await expect(frame).toHaveAttribute('data-transporting', 'forward');
  await expect(frame.locator('.film-frame-ghost')).toHaveAttribute('aria-hidden', 'true');
  await expect(frame.locator('.film-frame-ghost [id]')).toHaveCount(0);
  const states = await frame.evaluate(e => {
    for (const animation of e.getAnimations({ subtree: true })) { animation.pause(); animation.currentTime = 240; }
    return [...e.children].map(node => ({ opacity: getComputedStyle(node).opacity, y: new DOMMatrix(getComputedStyle(node).transform).m42 }));
  });
  expect(states.every(state => state.opacity === '1')).toBe(true);
  expect(states.some(state => state.y < 0)).toBe(true); expect(states.some(state => state.y > 0)).toBe(true);
  await expect(frame).toHaveCSS('overflow', 'hidden');
  await page.emulateMedia({ reducedMotion: 'reduce' }); await expect(frame).not.toHaveAttribute('data-transporting');
  await expect(frame.locator('.film-frame-ghost')).toHaveCount(0);
});

test('ranked recommendations keep prominent titles bounded entries and compact aligned actions', async ({page})=>{
  await page.emulateMedia({reducedMotion:'reduce'});
  for (const rewatch of [false,true]) {
    await open(page,report,rewatch);
    for (const width of [390,1440,3440]) {
      await page.setViewportSize({width,height:1100});
      const entry=page.locator('.discovery-list > li').first();
      expect(await entry.locator('h3').evaluate(e=>parseFloat(getComputedStyle(e).fontSize))).toBeGreaterThanOrEqual(26);
      expect(await entry.evaluate(e=>parseFloat(getComputedStyle(e).borderLeftWidth))).toBeGreaterThanOrEqual(1);
      const actions=entry.locator('.discovery-actions');
      const style=await actions.evaluate(e=>({gap:parseFloat(getComputedStyle(e).columnGap),direction:getComputedStyle(e).flexDirection}));
      expect(style.gap).toBeLessThanOrEqual(14); expect(style.direction).toBe('row');
      for (const action of await actions.locator('a').all()) expect((await action.boundingBox())!.height).toBeGreaterThanOrEqual(44);
      expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
    }
  }
});

async function pagedDiscovery(page: Page, count: number) {
  const items = Array.from({ length: count }, (_, i) => ({ ...film, id: 'Q' + (990000 - i), title: 'Sessão ' + (i + 1) }));
  await page.route(/\/api\/frontend\/recommendations(?:\?.*)?$/, route => {
    const number = Number(new URL(route.request().url()).searchParams.get('page') ?? 0);
    const start = number * 25;
    return route.fulfill({ json: { ...report, items: items.slice(start, start + 25), total: count,
      number, hasNext: start + 25 < count } });
  });
  return items;
}

test('large rankings keep reel focus bounded and page through all films in server order', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  const items = await pagedDiscovery(page, 200);
  await page.goto('/app/recommendations');
  const cards = reel(page).locator('.reel-card'), links = page.locator('.discovery-list h3 a');
  await expect(cards).toHaveCount(6);
  await expect(links).toHaveCount(25);
  const next = reel(page).getByRole('button', { name: 'Próximo filme' });
  const previous = reel(page).getByRole('button', { name: 'Filme anterior' });
  await previous.press('Enter');
  await expect(selected(page)).toHaveAttribute('aria-posinset', '200');
  await expect(selected(page)).toHaveAttribute('aria-setsize', '200');
  await expect(previous).toBeFocused();
  await next.press('Enter');
  await expect(selected(page)).toHaveAttribute('aria-posinset', '1');
  await cards.last().getByRole('button').press('Enter');
  await next.press('Enter');
  await expect(next).toBeFocused();
  await expect(page.locator('#spotlight-title')).toHaveText('Sessão 7');
  await previous.press('Shift+Tab');
  const shortcut = page.getByRole('button', { name: 'Ir para a lista de filmes' });
  await expect(shortcut).toBeFocused();
  await expect(shortcut).toBeInViewport();
  await shortcut.press('Enter');
  await expect(links.first()).toBeFocused();
  const more = page.getByRole('link', { name: 'Próxima', exact: true });
  const seen = await links.allTextContents();
  for (let start = 25; start < items.length; start += 25) {
    await more.press('Enter');
    await expect(links.first()).toHaveText(items[start]!.title);
    await expect(links.first()).toBeFocused();
    await expect(links.first()).toBeInViewport();
    await expect(links).toHaveCount(25);
    await expect(cards).toHaveCount(6);
    await expect(page.locator('.discovery-list')).toHaveAttribute('start', String(start + 1));
    await expect(page.locator('.discovery-list > li').last()).toHaveAttribute('aria-posinset', String(start + 25));
    await expect(selected(page)).toHaveAttribute('aria-posinset', String(start + 1));
    seen.push(...await links.allTextContents());
  }
  await expect(more).toHaveCount(0);
  expect(seen).toEqual(items.map(item => item.title));
  await expect(page.locator('.discovery-detail-grid')).toHaveCount(0);
  await page.getByRole('link', { name: 'Anterior', exact: true }).click();
  await expect(links.first()).toHaveText('Sessão 151');
  await page.goBack();
  await expect(links.first()).toHaveText('Sessão 176');
  await page.reload();
  await expect(links.first()).toHaveText('Sessão 176');
});

test('manual reel controls cross a single-film last page and wrap at 320px', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 720 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await pagedDiscovery(page, 26);
  await page.goto('/app/recommendations?page=1');
  const prev = reel(page).getByRole('button', { name: 'Filme anterior' });
  const next = reel(page).getByRole('button', { name: 'Próximo filme' });
  await expect(selected(page)).toHaveAttribute('aria-posinset', '26');
  await expect(reel(page).locator('.reel-position')).toHaveText('26 / 26');
  await prev.press('Enter');
  await expect(selected(page)).toHaveAttribute('aria-posinset', '25');
  await expect(prev).toBeFocused();
  await expect(prev).toBeInViewport();
  await next.press('Enter');
  await expect(page.locator('#spotlight-title')).toHaveText('Sessão 26');
  await expect(next).toBeFocused();
  await next.press('Enter');
  await expect(page.locator('#spotlight-title')).toHaveText('Sessão 1');
  await expect(page.locator('.discovery-list')).toHaveAttribute('start', '1');
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
});

test('returning from a film restores the discovery page and focuses its title', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await pagedDiscovery(page, 29);
  await page.route('**/api/frontend/catalog/*', route => route.fulfill({ status: 404 }));
  await page.route('**/api/frontend/recommendations/*/rating', route => route.fulfill({ status: 404 }));
  await page.goto('/app/recommendations?page=1');
  const row = page.locator('.discovery-list article').nth(2);
  const title = row.locator('h3 a');
  await title.click();
  await expect(page).toHaveURL(/catalog\/Q989973$/);
  await page.goBack();
  await expect(title).toBeFocused();
  await row.getByRole('link', { name: 'Já assisti — dar nota' }).click();
  const back = page.getByRole('link', { name: 'Voltar às recomendações', exact: true });
  await expect(back).toHaveAttribute('href', '/app/recommendations?page=1');
  await back.click();
  await expect(title).toBeFocused();
  await expect(page.locator('#spotlight-title')).toHaveText('Sessão 28');
});

test('a shorter discovery ranking offers a route back from a page that no longer exists', async ({ page }) => {
  await pagedDiscovery(page, 25);
  await page.goto('/app/recommendations?page=1');
  await expect(page.getByRole('heading', { name: 'Esta página ficou sem filmes.' })).toBeVisible();
  await expect(reel(page)).toHaveCount(0);
  await page.getByRole('link', { name: 'Voltar à primeira página' }).click();
  await expect(page).toHaveURL('/app/recommendations');
  await expect(page.locator('.discovery-list h3 a').first()).toBeFocused();
});

test('optical tokens update the projector, lens and controls without changing focus or selection', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await open(page);
  const lens = page.locator('.nav-lens');
  await expect(lens).toBeVisible();
  const button = page.locator('.spotlight-actions .primary');
  await button.focus();
  await page.evaluate(() => {
    const style = document.documentElement.style;
    style.setProperty('--glass-light-rgb', '9 88 231');
    style.setProperty('--projector-beam', 'linear-gradient(red, blue)');
    style.setProperty('--camera-metal-light', 'rgb(11, 12, 13)');
  });
  await expect(lens).toHaveCSS('box-shadow', /9, 88, 231/);
  await expect(button).toHaveCSS('box-shadow', /9, 88, 231/);
  expect(await button.evaluate(el => getComputedStyle(el, '::after').boxShadow)).toContain('9, 88, 231');
  expect(await page.locator('app-cinema-camera').evaluate(el => getComputedStyle(el, '::before').backgroundImage)).toContain('255, 0, 0');
  await expect(page.locator('#camera-metal stop').first()).toHaveCSS('stop-color', 'rgb(11, 12, 13)');
  await expect(lens).toHaveCSS('border-top-color', 'rgb(124, 212, 253)');
  await expect(button).toHaveCSS('outline-color', 'rgb(255, 225, 188)');
});

test('two open homonyms retain headings without duplicate metadata landmarks', async ({ page }) => {
  await open(page);
  const details = page.locator('.discovery-details');
  for (const i of [0, 1]) await details.nth(i).locator('summary').click();
  await expect(details.getByRole('heading', { name: 'Sobre o filme' })).toHaveCount(2);
  await expect(details.getByRole('heading', { name: 'Onde assistir no Brasil' })).toHaveCount(2);
  await expect(details.getByRole('region')).toHaveCount(0);
  await details.first().locator('summary').click();
  await expect(page.locator('.discovery-detail-grid')).toHaveCount(1);
});

test('long titles stay within the frame clear of the camera at narrow widths and 200% zoom', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  const title = 'A extraordinária viagem dos amigos do observatório até a última estação de inverno';
  await open(page, { ...report, items: [{ ...film, title }] }, true);
  for (const width of [320, 390, 768, 1101, 1440, 1280]) {
    await page.setViewportSize({ width, height: 900 });
    if (width === 1280) await page.evaluate(() => document.documentElement.style.zoom = '2');
    const frame = (await page.locator('app-film-frame').boundingBox())!;
    const camera = (await page.locator('.spotlight-work app-cinema-camera').boundingBox())!;
    const heading = (await page.locator('#spotlight-title').boundingBox())!;
    const position = (await page.locator('.spotlight-position').boundingBox())!;
    expect(position.y).toBeGreaterThanOrEqual(frame.y);
    expect(heading.y + heading.height).toBeLessThanOrEqual(frame.y + frame.height);
    expect(heading.width).toBeGreaterThan(200);
    expect(camera.y + camera.height <= position.y || camera.x + camera.width <= heading.x).toBeTruthy();
  }
});
