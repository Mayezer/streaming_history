import { expect, test, Page } from '@playwright/test';
import type { CatalogAvailability, CatalogDetail, CatalogSearch, CatalogPool } from '../src/app/catalog';
const id = 'Q9997761', local = '76000000-0000-0000-0000-000000000001';
const csrf = {headerName: 'X-CSRF-TOKEN', token: 'fictional-catalog-session'};
const metadata = {id, title: 'O encontro fictício', sourceTitle: null, year: null, runtimeMinutes: null,
  description: '<script>descrição fictícia</script>', genres: [{id: 'Q9997763', label: null}], directors: [],
  revision: '9007199254740993', fetchedAt: '2026-12-01T12:30:15Z', expiresAt: '2026-12-02T12:30:15Z', stale: true};
const detail: CatalogDetail = {id, metadata, localId: null, target: null, enabled: true, warning: null, csrf};
const search: CatalogSearch = {title: '', year: null, number: 0, hasNext: false, consulted: false, items: [], warning: null, enabled: true, target: null, csrf};
const availability: CatalogAvailability = {id, enabled: true, stale: true, warning: 'A última consulta falhou. Dados anteriores preservados.', known: true,
  identityKnown: true, offers: [{service: 'Serviço fictício', modality: 'Assinatura adicional', addon: 'Canal fictício', link: 'https://example.com/watch', expiresAt: null}],
  fetchedAt: metadata.fetchedAt, expiresAt: metadata.expiresAt, attemptedAt: '2026-12-20T12:30:15Z', csrf};
async function setup(page: Page, d = detail, a = availability): Promise<void> {
  await page.route('**/api/frontend/**', route => {
    const url = new URL(route.request().url());
    if (url.pathname.endsWith('/catalog/search')) return route.fulfill({json: {...search, title: url.searchParams.get('title') ?? '', number: Number(url.searchParams.get('page') ?? 0)}});
    return route.fulfill({json: url.pathname.endsWith('/availability') ? a : d});
  });
}

test('local catalog opening reload and cache expiry never post or load external content under strict CSP', async ({page}) => {
  const posts: string[] = [], errors: string[] = [];
  page.on('request', r => {if (r.method() === 'POST') posts.push(r.url());}); page.on('pageerror', e => errors.push(e.message));
  await page.addInitScript(() => {
    (window as unknown as {violations: string[]}).violations = [];
    document.addEventListener('securitypolicyviolation', e => (window as unknown as {violations: string[]}).violations.push(e.violatedDirective));
  });
  await setup(page); await page.goto('/app/catalog/' + id);
  await expect(page.getByRole('heading', {name: metadata.title})).toBeVisible();
  await expect(page.locator('.catalog-metadata')).toContainText('9007199254740993');
  await expect(page.locator('.catalog-metadata')).toContainText('<script>descrição fictícia</script>');
  await expect(page.locator('.catalog-metadata')).toContainText('Metadados desatualizados');
  await expect(page.locator('.catalog-metadata')).toContainText('Desconhecido');
  await page.getByRole('button', {name: 'Reler dados locais', exact: true}).click(); await page.reload();
  await expect(page.getByRole('heading', {name: metadata.title})).toBeVisible();
  expect(posts).toEqual([]); expect(errors).toEqual([]);
  expect(await page.evaluate(() => (window as unknown as {violations: string[]}).violations)).toEqual([]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  await page.screenshot({path: 'test-results/catalog-desktop.png', fullPage: true, animations: 'disabled'});
});

test('search uses explicit POST with session CSRF and exact filters while URL reload and back only read cache', async ({page}) => {
  await setup(page); const posts: URLSearchParams[] = []; const cached = new Map<string, CatalogSearch>();
  await page.route('**/api/frontend/catalog/search**', route => {
    const request = route.request(), url = new URL(request.url());
    if (request.method() === 'POST') {
      expect(request.headers()['x-csrf-token']).toBe(csrf.token);
      const body = new URLSearchParams(request.postData()!); posts.push(body);
      const data = {...search, title: body.get('title')!, year: Number(body.get('year')), number: Number(body.get('page')), consulted: true, hasNext: body.get('page') === '0', items: [metadata, {...metadata, id: 'Q9997762'}]};
      cached.set(body.get('page')!, data); return route.fulfill({json: data});
    }
    return route.fulfill({json: cached.get(url.searchParams.get('page') ?? '0') ?? search});
  });
  await page.goto('/app/catalog/search?movieId=' + local);
  await page.getByLabel('Título', {exact: true}).fill('Encontro fictício'); await page.getByLabel('Ano (opcional)').fill('2026');
  expect(posts).toHaveLength(0); await page.getByRole('button', {name: 'Buscar no Wikidata', exact: true}).click();
  await expect(page.locator('.catalog-results > li')).toHaveCount(2); expect(posts).toHaveLength(1);
  expect(posts[0]!.get('movieId')).toBe(local); expect(posts[0]!.get('year')).toBe('2026');
  await expect(page).toHaveURL(/title=Encontro.*year=2026.*movieId=/);
  await page.getByRole('button', {name: 'Consultar próxima página'}).click(); await expect(page).toHaveURL(/page=1/);
  await expect(page.getByRole('button', {name: 'Consultar página anterior'})).toBeVisible(); expect(posts).toHaveLength(2);
  await page.reload(); await expect(page.locator('.catalog-results > li')).toHaveCount(2); expect(posts).toHaveLength(2);
  await page.goBack(); await expect(page).not.toHaveURL(/page=1/); await expect(page.locator('.catalog-results > li')).toHaveCount(2);
  await page.goForward(); await expect(page).toHaveURL(/page=1/); expect(posts).toHaveLength(2);
  await expect(page.locator('.secondary-nav a.active')).toContainText('Catálogo Wikidata');
});

test('same applied search is an explicit repeat and keyboard Enter submits once', async ({page}) => {
  await setup(page); let calls = 0;
  await page.route('**/api/frontend/catalog/search**', route => {
    if (route.request().method() === 'POST') { calls++; return route.fulfill({json: {...search, title: 'Fictício', consulted: true, items: [metadata]}}); }
    return route.fulfill({json: search});
  });
  await page.goto('/app/catalog/search'); await page.getByLabel('Título', {exact: true}).fill('Fictício');
  await page.getByLabel('Título', {exact: true}).press('Enter'); await expect(page.locator('.catalog-results > li')).toHaveCount(1);
  await page.getByRole('button', {name: 'Buscar no Wikidata', exact: true}).click();
  await expect.poll(() => calls).toBe(2); await expect(page.locator('.catalog-results > li')).toHaveCount(1);
});

test('missing search cache unknown metadata and unassociated local film have explicit recovery without fetching', async ({page}) => {
  await setup(page, {...detail, id: null, metadata: null, target: {id: local, title: 'Pessoal', year: null}});
  await page.goto('/app/catalog/search?title=Ficticio'); await expect(page.getByRole('heading', {name: 'Esta busca não está no cache local'})).toBeVisible();
  await page.goto('/app/movies/' + local + '/catalog');
  await expect(page.getByRole('link', {name: 'Buscar identidade no catálogo'})).toHaveAttribute('href', /movieId=.*title=Pessoal/);
  await setup(page, {...detail, metadata: null}); await page.goto('/app/catalog/' + id);
  await expect(page.getByRole('heading', {name: 'Metadados ainda desconhecidos'})).toBeVisible();
  await expect(page.getByRole('button', {name: 'Adicionar à biblioteca local'})).toHaveCount(0);
});

test('identity confirmation posts exact source revision and local target once then opens Angular movie', async ({page}) => {
  await setup(page, {...detail, target: {id: local, title: 'Título pessoal', year: 2025}});
  const posts: URLSearchParams[] = []; let release!: () => void; const hold = new Promise<void>(r => release = r);
  await page.route('**/api/frontend/catalog/' + id + '/select', async route => {
    expect(route.request().headers()['x-csrf-token']).toBe(csrf.token);
    posts.push(new URLSearchParams(route.request().postData()!)); await hold;
    return route.fulfill({json: {movieId: local}});
  });
  await page.route('**/api/frontend/movies/' + local, route => route.fulfill({status: 404, json: {}}));
  await page.goto('/app/catalog/' + id + '?movieId=' + local);
  await page.getByRole('button', {name: 'Associar à obra local', exact: true}).click(); expect(posts).toHaveLength(0);
  await page.getByLabel('Confirmo que esta é a obra correta.').check();
  await page.getByRole('button', {name: 'Associar à obra local', exact: true}).click({clickCount: 2});
  await expect(page.getByRole('button', {name: 'Associar à obra local', exact: true})).toBeDisabled();
  expect(posts).toHaveLength(1); expect(posts[0]!.get('revision')).toBe('9007199254740993'); expect(posts[0]!.get('movieId')).toBe(local);
  expect(posts[0]!.has('score')).toBe(false); expect(posts[0]!.has('date')).toBe(false);
  release(); await expect(page).toHaveURL('/app/movies/' + local);
});

test('metadata refresh clears prior confirmation and displays returned revision warning and exact dates', async ({page}) => {
  await setup(page); let calls = 0;
  await page.route('**/api/frontend/catalog/' + id + '/refresh', route => {
    calls++; expect(route.request().headers()['x-csrf-token']).toBe(csrf.token);
    return route.fulfill({json: {...detail, warning: 'Atualização falhou; metadados anteriores preservados.'}});
  });
  await page.goto('/app/catalog/' + id); await page.getByLabel('Confirmo que esta é a obra correta.').check();
  await page.getByRole('button', {name: 'Consultar metadados no Wikidata'}).click();
  await expect(page.getByLabel('Confirmo que esta é a obra correta.')).not.toBeChecked();
  await expect(page.locator('.cache-warning')).toContainText(['Atualização falhou', 'Metadados desatualizados']);
  await expect(page.locator('.form-feedback')).toBeFocused(); expect(calls).toBe(1);
});

for (const status of [403, 409, 503]) test(`HTTP ${status} blocks identity replay preserves confirmation and requires explicit local reread`, async ({page}) => {
  await setup(page); let calls = 0;
  await page.route('**/api/frontend/catalog/' + id + '/select', route => { calls++; return route.fulfill({status, json: {message: status === 409 ? 'Metadados mudaram. Recarregue.' : 'secret /private/path'}}); });
  await page.goto('/app/catalog/' + id); await page.getByLabel('Confirmo que esta é a obra correta.').check();
  await page.getByRole('button', {name: 'Adicionar à biblioteca local', exact: true}).click();
  await expect(page.locator('.form-feedback')).toBeFocused(); await expect(page.locator('.form-feedback')).not.toContainText('secret');
  await expect(page.getByRole('button', {name: 'Adicionar à biblioteca local', exact: true})).toBeDisabled();
  await expect(page.getByLabel('Confirmo que esta é a obra correta.')).toBeChecked();
  await page.getByRole('button', {name: 'Conferir estado atual e recarregar'}).click();
  await expect(page.getByLabel('Confirmo que esta é a obra correta.')).not.toBeChecked(); expect(calls).toBe(1);
});

test('correctable validation preserves confirmation and uncertain network result never retries', async ({page}) => {
  await setup(page); let calls = 0;
  await page.route('**/api/frontend/catalog/' + id + '/select', route => {
    calls++; return calls === 1 ? route.fulfill({status: 422, json: {message: 'Confira a obra fictícia.'}}) : route.abort('failed');
  });
  await page.goto('/app/catalog/' + id); await page.getByLabel('Confirmo que esta é a obra correta.').check();
  await page.getByRole('button', {name: 'Adicionar à biblioteca local', exact: true}).click();
  await expect(page.locator('.form-feedback')).toContainText('Confira a obra fictícia');
  await expect(page.getByRole('button', {name: 'Adicionar à biblioteca local', exact: true})).toBeEnabled();
  await page.getByRole('button', {name: 'Adicionar à biblioteca local', exact: true}).click();
  await expect(page.locator('.form-feedback')).toContainText('Não foi possível confirmar o resultado');
  await expect(page.getByRole('button', {name: 'Adicionar à biblioteca local', exact: true})).toBeDisabled(); expect(calls).toBe(2);
});

test('availability shows country modality addon attribution dates and safe source link without automatic lookup', async ({page}) => {
  await setup(page); let calls = 0;
  await page.route('**/api/frontend/recommendations/' + id + '/availability', route => {
    if (route.request().method() === 'POST') { calls++; expect(route.request().headers()['x-csrf-token']).toBe(csrf.token); }
    return route.fulfill({json: availability});
  });
  await page.goto('/app/recommendations/' + id + '/availability?rewatch=true&page=2');
  await expect(page.locator('main')).toContainText('Brasil (BR)'); await expect(page.locator('.catalog-offers')).toContainText('Assinatura adicional (Canal fictício)');
  await expect(page.locator('.catalog-attribution')).toContainText('não confirma inclusão no seu plano');
  await expect(page.getByRole('link', {name: /Conferir na fonte/})).toHaveAttribute('rel', 'noopener noreferrer');
  await expect(page.locator('main')).toContainText('Última tentativa'); expect(calls).toBe(0);
  await page.getByRole('button', {name: 'Consultar disponibilidade BR', exact: true}).click();
  await expect(page.locator('.form-feedback')).toBeFocused(); expect(calls).toBe(1);
  await expect(page.getByRole('link', {name: 'Voltar às recomendações'})).toHaveAttribute('href', '/app/recommendations/rewatch?page=2');
});

for (const state of ['unknown', 'identity', 'empty', 'disabled'] as const) test(`availability ${state} remains explicit without invented offers`, async ({page}) => {
  const a = {...availability, offers: [], warning: null, stale: false, known: state !== 'unknown', identityKnown: state !== 'identity', enabled: state !== 'disabled'};
  await setup(page, detail, a); await page.goto('/app/recommendations/' + id + '/availability');
  const text = state === 'unknown' ? 'Disponibilidade ainda desconhecida' : state === 'identity' ? 'Identidade IMDb ausente ou ambígua' : state === 'disabled' ? 'Consulta externa desativada' : 'Não há informação de oferta BR';
  await expect(page.locator('main')).toContainText(text);
  if (state === 'disabled') await expect(page.getByRole('button', {name: 'Consultar disponibilidade BR', exact: true})).toBeDisabled();
});

test('navigation cancels late local reads and callbacks from a pending external action', async ({page}) => {
  await setup(page); let release!: () => void; const hold = new Promise<void>(r => release = r);
  await page.route('**/api/frontend/catalog/' + id + '/refresh', async route => { await hold; await route.fulfill({json: {...detail, warning: 'Resposta antiga'}}).catch(() => {}); });
  await page.goto('/app/catalog/' + id); await page.getByRole('button', {name: 'Consultar metadados no Wikidata'}).click();
  await page.getByRole('link', {name: 'Voltar à busca'}).click(); release();
  await expect(page.getByRole('heading', {name: 'Catálogo Wikidata', exact: true})).toBeVisible();
  await expect(page.locator('main')).not.toContainText('Resposta antiga'); await expect(page.locator('.form-feedback')).toHaveCount(0);
});

test('catalog and availability support keyboard reduced motion and 320–1440 px without overflow', async ({page}) => {
  await setup(page); await page.emulateMedia({reducedMotion: 'reduce'});
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({width, height: 1000}); await page.goto('/app/catalog/' + id);
    await expect(page.getByRole('heading', {name: metadata.title})).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.goto('/app/recommendations/' + id + '/availability'); await expect(page.locator('.catalog-offers')).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
  await page.setViewportSize({width: 390, height: 844}); await page.screenshot({path: 'test-results/catalog-availability-mobile.png', fullPage: true, animations: 'disabled'});
  await page.goto('/app/catalog/' + id); await page.getByLabel('Confirmo que esta é a obra correta.').focus();
  await page.keyboard.press('Space'); await expect(page.getByLabel('Confirmo que esta é a obra correta.')).toBeChecked();
  await page.keyboard.press('Tab'); await expect(page.getByRole('button', {name: 'Adicionar à biblioteca local', exact: true})).toBeFocused();
});

test('a late local detail read cannot replace a newer catalog route', async ({page}) => {
  await setup(page); let release!: () => void; const hold = new Promise<void>(r => release = r);
  await page.route('**/api/frontend/catalog/' + id, async route => { await hold; await route.fulfill({json: detail}).catch(() => {}); });
  await page.goto('/app/catalog/' + id); await expect(page.getByText('Lendo dados locais…', {exact: true})).toBeVisible();
  await page.getByRole('button', {name: 'Mais', exact: true}).click();
  await page.getByRole('navigation', {name: 'Navegação complementar'}).getByRole('link', {name: 'Catálogo Wikidata', exact: true}).click(); release();
  await expect(page.getByRole('heading', {name: 'Encontre uma obra no catálogo'})).toBeVisible();
  await expect(page.getByRole('heading', {name: metadata.title})).toHaveCount(0);
});

test('pending search rejects duplicate submissions and an uncertain result requires local reread', async ({page}) => {
  await setup(page); let calls = 0; let release!: () => void; const hold = new Promise<void>(r => release = r);
  await page.route('**/api/frontend/catalog/search**', async route => {
    if (route.request().method() === 'GET') return route.fulfill({json: search});
    calls++; await hold; return route.abort('failed');
  });
  await page.goto('/app/catalog/search'); await page.getByLabel('Título', {exact: true}).fill('Fictício');
  await page.getByRole('button', {name: 'Buscar no Wikidata', exact: true}).click({clickCount: 2});
  await expect(page.getByRole('button', {name: 'Buscar no Wikidata', exact: true})).toBeDisabled(); expect(calls).toBe(1);
  release(); await expect(page.locator('.form-feedback')).toContainText('Não foi possível confirmar o resultado');
  await expect(page.getByRole('button', {name: 'Buscar no Wikidata', exact: true})).toBeDisabled();
  await page.getByRole('button', {name: 'Conferir estado atual e recarregar'}).click();
  await expect(page.getByRole('button', {name: 'Buscar no Wikidata', exact: true})).toBeEnabled(); expect(calls).toBe(1);
});

const pool: CatalogPool = {runs: [], coverage: null, genres: [], total: 18, enabled: true, running: false, attemptedAt: metadata.fetchedAt,
  succeededAt: metadata.fetchedAt, failed: false, stale: true, generatedAt: '2026-12-20T12:30:15Z', csrf};

test('pool refresh only runs on explicit POST and reports source failure while retaining old counts and dates', async ({page}) => {
  let calls = 0; await setup(page);
  await page.route('**/api/frontend/catalog/update', route => {
    if (route.request().method() === 'POST') { calls++; expect(route.request().headers()['x-csrf-token']).toBe(csrf.token); }
    return route.fulfill({json: {...pool, failed: calls > 0}});
  });
  await page.goto('/app/catalog/update'); await expect(page.locator('main')).toContainText('18 filme(s)'); expect(calls).toBe(0);
  await page.getByRole('button', {name: 'Reler dados locais', exact: true}).click(); expect(calls).toBe(0);
  await page.getByRole('button', {name: 'Atualizar candidatos no Wikidata'}).click();
  await expect(page.locator('main')).toContainText('Fonte indisponível na última tentativa');
  await expect(page.locator('main')).toContainText('18 filme(s)'); await expect(page.locator('.form-feedback')).toBeFocused(); expect(calls).toBe(1);
});

test('pool cooldown and running state keep retry explicit without polling or automatic replay', async ({page}) => {
  let calls = 0, running = false; await setup(page);
  await page.route('**/api/frontend/catalog/update', route => {
    if (route.request().method() === 'POST') { calls++; return route.fulfill({status: 429, json: {message: 'Aguarde um minuto entre tentativas.'}}); }
    return route.fulfill({json: {...pool, running}});
  });
  await page.goto('/app/catalog/update'); await page.getByRole('button', {name: 'Atualizar candidatos no Wikidata'}).click();
  await expect(page.locator('.form-feedback')).toContainText('Aguarde um minuto');
  await expect(page.getByRole('button', {name: 'Atualizar candidatos no Wikidata'})).toBeDisabled(); expect(calls).toBe(1);
  running = true; await page.getByRole('button', {name: 'Conferir estado atual e recarregar'}).click();
  await expect(page.locator('main')).toContainText('Atualização em andamento');
  await expect(page.getByRole('button', {name: 'Atualizar candidatos no Wikidata'})).toBeDisabled(); expect(calls).toBe(1);
});
