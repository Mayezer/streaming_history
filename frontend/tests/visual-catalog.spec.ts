import { expect, Page, test } from '@playwright/test';
import type { CatalogAvailability, CatalogDetail, CatalogSearch, CatalogPool } from '../src/app/catalog';

const id = 'Q986001', local = '86000000-0000-0000-0000-000000000001';
const csrf = { headerName: 'X-CSRF-TOKEN', token: 'fictional-visual-catalog' };
const metadata = { id, title: 'O arquivo das marés fictícias', sourceTitle: null, year: null, runtimeMinutes: 0,
  description: '<script>Descrição literal da obra fictícia</script>',
  genres: [{ id: 'Q986011', label: 'Gênero fictício' }, { id: 'Q986012', label: 'Gênero fictício' }],
  directors: [{ id: 'Q986013', label: null }], revision: '9007199254740993',
  fetchedAt: '2026-12-25T12:30:15Z', expiresAt: '2026-12-26T12:30:15Z', stale: true };
const detail: CatalogDetail = { id, metadata, localId: null, target: { id: local, title: 'Título pessoal fictício', year: 2026 },
  enabled: true, warning: 'A fonte falhou; dados anteriores preservados.', csrf };
const search: CatalogSearch = { title: 'Marés', year: null, number: 2, hasNext: true, consulted: true,
  items: [metadata, { ...metadata, id: 'Q986002', year: 2025 }, { ...metadata, id: 'Q986003', title: null, description: null }],
  warning: null, enabled: true, target: detail.target, csrf };
const availability: CatalogAvailability = { id, enabled: true, known: true, identityKnown: true, stale: true,
  warning: 'A última tentativa falhou; cache anterior preservado.',
  offers: [{ service: 'Serviço fictício', modality: 'Assinatura adicional', addon: 'Canal fictício', link: 'https://example.com/fictional', expiresAt: metadata.expiresAt },
    { service: 'Serviço fictício', modality: 'Aluguel', addon: null, link: null, expiresAt: null }],
  fetchedAt: metadata.fetchedAt, expiresAt: metadata.expiresAt, attemptedAt: '2026-12-27T12:30:15Z', csrf };
const pool: CatalogPool = {runs: [], coverage: null, genres: [],  total: 18, enabled: true, running: false, failed: true, stale: true,
  attemptedAt: availability.attemptedAt, succeededAt: metadata.fetchedAt, generatedAt: availability.attemptedAt!, csrf };
const paths = { search: '/catalog/search?title=Marés&page=2&movieId=' + local, detail: '/catalog/' + id + '?movieId=' + local,
  pool: '/catalog/update', availability: '/recommendations/' + id + '/availability?rewatch=true&page=2' };

async function setup(page: Page, overrides: { detail?: CatalogDetail; search?: CatalogSearch; availability?: CatalogAvailability; pool?: CatalogPool } = {}) {
  const requests: string[] = [], errors: string[] = [], external: string[] = [];
  page.on('request', req => {
    const url = new URL(req.url());
    if (url.pathname.startsWith('/api/')) requests.push(req.method() + ' ' + url.pathname);
    if (url.origin !== 'http://127.0.0.1:4173') external.push(req.url());
  });
  page.on('pageerror', e => errors.push(e.message));
  await page.addInitScript(() => {
    (window as any).violations = [];
    document.addEventListener('securitypolicyviolation', e => (window as any).violations.push(e.violatedDirective));
  });
  await page.route('**/api/frontend/**', route => {
    const path = new URL(route.request().url()).pathname;
    return route.fulfill({ json: path.endsWith('/search') ? overrides.search ?? search : path.endsWith('/update') ? overrides.pool ?? pool
      : path.endsWith('/availability') ? overrides.availability ?? availability : overrides.detail ?? detail });
  });
  return { requests, errors, external };
}

for (const mode of ['search', 'detail', 'pool', 'availability'] as const) test(`optical catalog ${mode} preserves content and geometry at six widths with local reads only`, async ({ page }) => {
  const observed = await setup(page); await page.emulateMedia({ reducedMotion: 'reduce' });
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 }); await page.goto('/app' + paths[mode]);
    await expect(page.getByRole('region', { name: 'Dados do catálogo e disponibilidade' })).toHaveAttribute('aria-busy', 'false');
    await page.evaluate(() => document.fonts.ready);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    if (width <= 600) {
      const heading = (await page.locator('.catalog-heading > div').boundingBox())!;
      const reread = (await page.getByRole('button', { name: 'Reler dados locais', exact: true }).boundingBox())!;
      expect(heading.y + heading.height).toBeLessThan(reread.y);
    }
    if (mode === 'search') {
      await expect(page.locator('.catalog-result')).toHaveCount(3);
      await expect(page.locator('.catalog-results h3')).toHaveText([metadata.title, metadata.title, 'Título desconhecido']);
      await expect(page.locator('.catalog-result').first()).toContainText('Ano: desconhecido. Wikidata: Q986001. Revisão: 9007199254740993.');
      await expect(page.locator('.catalog-result').last()).toContainText('Descrição desconhecida');
      const links = await page.locator('.catalog-results h3 a').evaluateAll(nodes => nodes.map(node => (node as HTMLAnchorElement).getAttribute('href')));
      expect(links.map(href => href!.split('?')[0])).toEqual(['/app/catalog/Q986001', '/app/catalog/Q986002', '/app/catalog/Q986003']);
      expect(links.every(href => href!.includes('movieId=' + local) && href!.includes('page=2'))).toBe(true);
      const art = (await page.locator('.catalog-cover').first().boundingBox())!;
      const text = (await page.locator('.catalog-result-copy').first().boundingBox())!;
      expect(art.x + art.width).toBeLessThan(text.x);
    } else {
      const left = (await page.locator(mode === 'detail' ? '.catalog-metadata' : mode === 'pool' ? '.catalog-pool-state' : '.catalog-availability-data').boundingBox())!;
      const lens = (await page.locator('.catalog-lens').boundingBox())!;
      if (width > 1100) expect(left.x + left.width).toBeLessThan(lens.x);
      else expect(left.y + left.height).toBeLessThanOrEqual(lens.y);
      if (mode === 'detail') {
        await expect(page.locator('.catalog-metadata')).toContainText(metadata.description);
        await expect(page.getByRole('region', { name: 'Trailer de ' + metadata.title })).toBeVisible();
        await expect(page.locator('.catalog-metadata .viewing-facts dd')).toHaveText(['Desconhecido', 'Desconhecido', '0', metadata.revision, '25/12/2026, 12:30:15', '26/12/2026, 12:30:15']);
        await expect(page.locator('.catalog-credits')).toContainText('Gênero fictício (Q986011)');
        await expect(page.locator('.catalog-credits')).toContainText('Gênero fictício (Q986012)');
        await expect(page.locator('.catalog-credits')).toContainText('Q986013');
        await expect(page.locator('.catalog-lens input[name="revision"]')).toHaveValue(metadata.revision);
        await expect(page.getByRole('img')).toHaveCount(0);
      } else if (mode === 'pool') {
        await expect(page.locator('.catalog-pool-count')).toContainText('18 filme(s)');
        await expect(page.locator('.catalog-pool-state')).toContainText('Fonte indisponível na última tentativa');
        await expect(page.locator('.catalog-pool-state')).toContainText('Última página salva: 25/12/2026, 12:30:15 (UTC)');
      } else {
        await expect(page.locator('.catalog-offers > li')).toHaveCount(2);
        await expect(page.locator('.catalog-offers')).toContainText('Assinatura adicional (Canal fictício)');
        await expect(page.locator('.catalog-offers')).toContainText('Validade informada: 26/12/2026, 12:30:15 (UTC)');
        await expect(page.locator('.catalog-offers a')).toHaveCount(1);
        await expect(page.locator('.catalog-lens')).toContainText('assinatura não confirma inclusão no seu plano');
        await expect(page.getByRole('link', { name: 'Voltar às recomendações' })).toHaveAttribute('href', '/app/recommendations/rewatch?page=2');
      }
    }
    await page.screenshot({ path: `test-results/visual-catalog/${mode}-${width}.png`, fullPage: true, animations: 'disabled' });
  }
  expect(observed.requests).toHaveLength(mode === 'detail' ? 24 : mode === 'search' ? 24 : 6); expect(observed.requests.every(r => r.startsWith('GET '))).toBe(true);
  expect(observed.errors).toEqual([]); expect(observed.external).toEqual([]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length, (window as any).violations])).toEqual([0, 0, []]);
});

test('failed cover and fonts keep literal identity and complete long metadata usable', async ({ page }) => {
  const title = 'ObraFictíciaSemEspaços'.repeat(14);
  const observed = await setup(page, { detail: { ...detail, metadata: { ...metadata, title, description: title, genres: [{ id: 'Q986011', label: title }] } } });
  await page.route('**/ui/images/clapperboard.svg', route => route.abort());
  await page.route('**/ui/fonts/*.woff2', route => route.abort());
  await page.setViewportSize({ width: 320, height: 560 }); await page.goto('/app' + paths.detail);
  await expect(page.locator('.catalog-metadata h2:visible')).toHaveText(title);
  await expect(page.locator('.catalog-cover img')).toHaveAttribute('alt', '');
  const art = (await page.locator('.catalog-cover').boundingBox())!;
  expect(art.width).toBe(80); expect(Math.abs(art.height - 120)).toBeLessThan(1);
  await expect(page.getByRole('button', { name: 'Associar à obra local', exact: true })).toBeEnabled();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: 'test-results/visual-catalog/assets-failed-long-320.png', fullPage: true });
  expect(observed.requests).toHaveLength(4); expect(observed.errors).toEqual([]);
});

test('catalog lens responds to dynamic preferences and remains opaque without the blur enhancement', async ({ page }) => {
  await setup(page); await page.goto('/app' + paths.detail);
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-transparency', value: 'reduce' }, { name: 'prefers-reduced-motion', value: 'reduce' }] });
  await expect(page.locator('.catalog-lens')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.catalog-lens')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await expect(page.locator('.catalog-lens')).toHaveCSS('box-shadow', 'none');
  await expect(page.locator('.catalog-heading')).toHaveCSS('animation-name', 'none');
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'no-preference' }] });
  await expect(page.locator('.catalog-heading')).toHaveCSS('animation-name', 'cinema-reveal');
  await page.evaluate(() => {
    for (const sheet of [...document.styleSheets]) for (let i = sheet.cssRules.length - 1; i >= 0; i--) {
      const rule = sheet.cssRules[i];
      if (rule instanceof CSSSupportsRule && rule.conditionText.includes('backdrop-filter')) sheet.deleteRule(i);
    }
  });
  await expect(page.locator('.catalog-lens')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.catalog-lens')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
});

test('identity confirmation and source actions remain keyboard reachable above the short mobile dock in forced colors', async ({ page }) => {
  const observed = await setup(page); await page.setViewportSize({ width: 320, height: 560 });
  await page.emulateMedia({ forcedColors: 'active', reducedMotion: 'reduce' }); await page.goto('/app' + paths.detail);
  const checkbox = page.getByLabel('Confirmo que esta é a obra correta.');
  await checkbox.focus(); await page.keyboard.press('Space'); await expect(checkbox).toBeChecked();
  await page.keyboard.press('Tab'); const action = page.getByRole('button', { name: 'Associar à obra local', exact: true });
  await expect(action).toBeFocused();
  await expect(action).toHaveCSS('outline-style', 'solid');
  for (const control of [action, page.getByRole('link', { name: 'Onde assistir no Brasil', exact: true }), page.getByRole('button', { name: 'Consultar metadados no Wikidata' })]) {
    await control.focus(); await page.keyboard.press('Shift+Tab'); await page.keyboard.press('Tab'); await expect(control).toBeFocused();
    const box = (await control.boundingBox())!, dock = (await page.getByRole('navigation', { name: 'Navegação principal' }).boundingBox())!;
    expect(box.y + box.height).toBeLessThanOrEqual(dock.y);
    expect(await control.evaluate(el => { const b = el.getBoundingClientRect(); return el.contains(document.elementFromPoint(b.x + b.width / 2, b.y + b.height / 2)); })).toBe(true);
  }
  await expect(page.locator('.catalog-lens')).toHaveCSS('backdrop-filter', 'none');
  await page.screenshot({ path: 'test-results/visual-catalog/forced-colors-keyboard-320.png' });
  expect(observed.requests).toHaveLength(4);
});

test('existing identity conflicts unknown catalog and zero running pool states stay explicit without polling', async ({ page }) => {
  await page.clock.install();
  const observed = await setup(page, { detail: { ...detail, localId: '86000000-0000-0000-0000-000000000002' },
    pool: { ...pool, total: 0, running: true, succeededAt: null, attemptedAt: null, failed: false, stale: false } });
  await page.goto('/app' + paths.detail);
  await expect(page.locator('.catalog-lens')).toContainText('Esta identidade pertence a outra obra local');
  await expect(page.locator('.catalog-confirmation')).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Abrir filme local', exact: true })).toHaveAttribute('href', '/app/movies/86000000-0000-0000-0000-000000000002');
  await page.goto('/app' + paths.pool); await expect(page.locator('.catalog-pool-count strong')).toHaveText('0');
  await expect(page.locator('main')).toContainText('Nenhuma atualização realizada');
  await expect(page.getByRole('button', { name: 'Atualizar candidatos no Wikidata' })).toBeDisabled();
  await page.clock.runFor(65_000); expect(observed.requests).toHaveLength(5);
  await page.route('**/api/frontend/catalog/' + id + '**', route => route.fulfill({ json: { ...detail, metadata: null, localId: null } }));
  await page.goto('/app' + paths.detail);
  await expect(page.getByRole('heading', { name: 'Metadados ainda desconhecidos' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Consultar metadados no Wikidata' })).toHaveCount(1);
  await expect(page.locator('.catalog-confirmation')).toHaveCount(0);
  expect(observed.requests.every(r => r.startsWith('GET '))).toBe(true);
});
