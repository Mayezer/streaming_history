import { expect, test, Page } from '@playwright/test';
import type { Recommendations } from '../src/app/recommendations';

const item: Recommendations['items'][number] = {
  totals: [], rawPosition: 1, id: 'Q9997781', localId: '60000000-0000-0000-0000-000000000001', title: 'O farol fictício',
  ratingLabel: 'Deslike', score: 0.6251, interested: true,
  reasons: [{ block: 'gênero', feature: { id: 'Q123', label: 'Drama fictício' },
    movieId: '60000000-0000-0000-0000-000000000002', title: 'Uma origem fictícia', ratingLabel: 'Amei',
    rated: true, viewings: 3, value: .6251 }],
  modelReasons: [],
  metadata: { sourceTitle: null, year: 2026, runtimeMinutes: null, description: 'Descrição fictícia da fonte.',
    genres: [{ id: 'Q123', label: 'Drama fictício' }, { id: 'Q124', label: 'Drama fictício' }], directors: [],
    revision: 7, fetchedAt: '2026-12-25T12:00:00Z', expiresAt: '2026-12-26T12:00:00Z', stale: false },
  availability: { enabled: true, stale: true, warning: 'A última consulta falhou. Dados anteriores preservados.', known: true,
    identityKnown: true, offers: [{ service: 'Serviço fictício', modality: 'Assinatura adicional', addon: 'Canal fictício' }],
    fetchedAt: '2026-12-24T12:00:00Z', expiresAt: '2026-12-25T12:00:00Z', attemptedAt: '2026-12-26T12:00:00Z' },
};
const fixture: Recommendations = {
  rewatch: false, mode: 'PERSONALIZED', strategy: 'content-v2',
  model: { state: 'ABSENT', message: 'Nenhum modelo ativado. A baseline content-v2 usa os dados locais atuais.',
    version: null, activatedAt: null, intercept: null, inUse: false },
  learning: { enabled: true, state: 'WAITING', message: 'Aguardando atualização automática.', updatedAt: '2026-12-26T12:00:00Z' },
  diversity: { version: 'director-2-in-10-v1', moved: 0, withheld: 0, maxPerDirector: 1, types: 0, withoutTypes: 2 },
  pool: { total: 8, minimumYear: 1985, countryExclusions: {}, yearExclusions: { BEFORE_MIN_YEAR: 2, MISSING_YEAR: 1, CONFLICTING_METADATA: 1 }, eligible: 2, unresolved: 3, stale: true, generatedAt: '2026-12-26T12:00:00Z',
    refresh: { attemptedAt: '2026-12-26T11:59:00Z', succeededAt: '2026-12-24T12:00:00Z', failed: true } },
  items: [item, { ...item, rawPosition: 2, id: 'Q9997782', localId: null, score: -.125, interested: false, title: 'O farol fictício', reasons: [],
    metadata: { ...item.metadata, year: 1985, stale: true },
    availability: { ...item.availability, known: false, enabled: false, warning: null, fetchedAt: null, expiresAt: null, attemptedAt: null, offers: [] } }],
  number: 0, total: 2, hasNext: false, interestCount: 1, catalogEnabled: false, refreshRunning: true,
};

async function open(page: Page, data = fixture, url = '/app/recommendations'): Promise<void> {
  await page.route('**/api/frontend/recommendations**', route => route.fulfill({ json: data }));
  await page.goto(url);
  await expect(page.locator('.discovery-count')).toBeVisible();
}

test('discovery preserves server order scores reasons identities states and application actions under CSP', async ({ page }) => {
  const errors: string[] = [];
  const requests: { method: string; url: string }[] = [];
  page.on('pageerror', error => errors.push(error.message));
  page.on('request', request => requests.push({ method: request.method(), url: request.url() }));
  await page.addInitScript(() => {
    (window as unknown as { violations: string[] }).violations = [];
    document.addEventListener('securitypolicyviolation', event => (window as unknown as { violations: string[] }).violations.push(event.violatedDirective));
  });
  await open(page);
  await expect(page).toHaveTitle('Descobrir filmes — Streaming History');
  await expect(page.locator('.discovery-list')).toHaveAttribute('start', '1');
  const films = page.locator('.discovery-list article');
  await expect(films).toHaveCount(2);
  await expect(films.first().getByRole('heading', { level: 3 })).toHaveText('O farol fictício');
  await expect(films.first().locator('.discovery-score strong')).toHaveText('0,6251');
  await expect(films.last().locator('.discovery-score strong')).toHaveText('-0,1250');
  await expect(films.first()).toContainText('Q9997781'); await expect(films.last()).toContainText('Q9997782');
  await expect(films.last()).toContainText('1985');
  await expect(films.first()).toContainText('Sua avaliação usada: Amei.');
  await expect(films.first()).toContainText('Visualizações: 3; contribuição: 0,6251.');
  await expect(films.last()).toContainText('não tem justificativa positiva personalizada');
  await expect(page.locator('.model-status')).toContainText('Nenhum modelo ativado');
  await expect(page.locator('.learning-status')).toContainText('Aguardando atualização automática');
  await page.locator('.ranking-explanation summary').click();
  await expect(page.locator('.ranking-explanation')).toContainText('não é nota pessoal nem probabilidade');
  await page.locator('.ranking-explanation summary').click();
  await expect(page.getByRole('link', { name: 'Uma origem fictícia' })).toHaveAttribute('href', '/app/movies/' + item.reasons[0]!.movieId);
  await expect(films.first().getByRole('link', { name: 'O farol fictício' })).toHaveAttribute('href', '/app/catalog/' + item.id);
  await expect(films.first().getByRole('link', { name: 'Já assisti — dar nota' })).toHaveAttribute('href', '/app/recommendations/' + item.id + '/rating?rewatch=false&page=0');
  await expect(films.first().getByRole('link', { name: 'Interesse e desinteresse' })).toHaveAttribute('href', '/app/recommendations/' + item.id + '/preferences?rewatch=false&page=0');
  await expect(page.getByRole('link', { name: 'Abrir filme local' })).toHaveAttribute('href', '/app/movies/' + item.localId);
  await expect(page.getByRole('navigation', { name: 'Navegação principal' }).getByRole('link', { name: 'Descobrir filmes' })).toHaveAttribute('aria-current', 'page');
  await expect(page.locator('.discovery-catalog')).toContainText('8 filme(s) no conjunto; 2 candidato(s) após exclusões.');
  await expect(page.locator('.discovery-catalog')).toContainText('Conjunto e metadados anteriores preservados');
  await expect(page.locator('.discovery-catalog')).toContainText('Catálogo externo desativado');
  await expect(page.locator('.discovery-catalog')).toContainText('Atualização em andamento');
  await expect(page.locator('.updated-at')).toContainText('26/12/2026, 12:00:00 (UTC)');
  await films.first().locator('summary').click();
  await expect(films.first()).toContainText('Serviço fictício — Assinatura adicional (Canal fictício)');
  await expect(films.first()).toContainText('sem confirmação de oferta atual');
  await expect(films.first()).toContainText('Drama fictício (Q123)');
  await expect(films.first()).toContainText('Drama fictício (Q124)');
  await expect(films.first().getByRole('link', { name: 'Abrir consulta de disponibilidade' })).toHaveAttribute('href', '/app/recommendations/' + item.id + '/availability?rewatch=false&page=0');
  expect(requests.every(request => request.method === 'GET' && new URL(request.url).origin === 'http://127.0.0.1:4173')).toBe(true);
  expect(await page.evaluate(() => (window as unknown as { violations: string[] }).violations)).toEqual([]);
  expect(errors).toEqual([]);
  await page.screenshot({ path: 'test-results/recommendations-desktop.png', fullPage: true, animations: 'disabled' });
});

test('rewatch URL pagination reload back forward and application links use the backend page', async ({ page }) => {
  const queries: string[] = [];
  await page.route('**/api/frontend/recommendations**', route => {
    const url = new URL(route.request().url()); queries.push(url.pathname + url.search);
    const number = Number(url.searchParams.get('page') ?? 0);
    return route.fulfill({ json: { ...fixture, rewatch: true, number, total: 26, hasNext: number === 0,
      items: number === 0 ? Array.from({ length: 25 }, (_, i) => ({ ...item, id: 'Q999779' + i })) : [{ ...item, ratingLabel: 'Sem avaliação' }] } });
  });
  await page.goto('/app/recommendations/rewatch');
  await expect(page).toHaveTitle('Rever filmes — Streaming History');
  await expect(page.locator('.discovery-list > li')).toHaveCount(25);
  await page.getByRole('link', { name: 'Próxima', exact: true }).click();
  await expect(page.locator('.discovery-list > li')).toHaveCount(1);
  await expect(page.locator('#discovery-results-title')).toBeFocused();
  await expect(page).toHaveURL(/rewatch\?page=1$/);
  await expect(page.locator('.discovery-list')).toHaveAttribute('start', '26');
  await expect(page.getByRole('link', { name: /clássic/i })).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Alterar minha avaliação' })).toHaveAttribute('href', '/app/recommendations/' + item.id + '/rating?rewatch=true&page=1');
  await expect(page.getByRole('link', { name: 'Interesse e desinteresse' })).toHaveAttribute('href', '/app/recommendations/' + item.id + '/preferences?rewatch=true&page=1');
  await expect(page.locator('.discovery-score')).toContainText('Minha avaliação: Sem avaliação');
  await page.reload(); await expect(page.locator('.discovery-list')).toHaveAttribute('start', '26');
  await page.goBack(); await expect(page.locator('.discovery-list > li')).toHaveCount(25);
  await page.goForward(); await expect(page.locator('.discovery-list > li')).toHaveCount(1);
  await page.getByRole('link', { name: 'Anterior', exact: true }).click();
  await expect(page.locator('.discovery-list > li')).toHaveCount(25);
  expect(queries.every(query => query.startsWith('/api/frontend/recommendations/rewatch'))).toBe(true);
});

test('switching between discovery and rewatch uses the correct endpoint and active navigation', async ({ page }) => {
  await page.route('**/api/frontend/recommendations**', route => route.fulfill({ json: {
    ...fixture, rewatch: new URL(route.request().url()).pathname.endsWith('/rewatch'),
  } }));
  await page.goto('/app/recommendations');
  const tabs = page.getByRole('navigation', { name: 'Tipos de recomendação' });
  await tabs.getByRole('link', { name: 'Rever filmes' }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Rever filmes');
  await expect(tabs.getByRole('link', { name: 'Rever filmes' })).toHaveAttribute('aria-current', 'page');
  await expect(page.getByRole('link', { name: 'Alterar minha avaliação' })).toHaveCount(2);
  await tabs.getByRole('link', { name: 'Descobrir filmes' }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Descobrir filmes');
  await expect(tabs.getByRole('link', { name: 'Descobrir filmes' })).toHaveAttribute('aria-current', 'page');
});

test('trained model shows signed learned reasons intercept and updating state without inventing positive evidence', async ({ page }) => {
  await open(page, { ...fixture, mode: 'TRAINED', strategy: 'ridge-v4-1234567890abcdef', model: {
    state: 'UPDATING', message: 'Atualizando com seus dados mais recentes.', version: 'ridge-v4-1234567890abcdef',
    activatedAt: '2026-12-25T12:00:00Z', intercept: 13.5, inUse: true,
  }, items: [{ ...item, reasons: [], score: -12.5, modelReasons: [{ block: 'gênero', feature: { id: 'Q123', label: 'Drama fictício' }, value: -26 }] },
    { ...item, rawPosition: 2, id: 'Q9997782', reasons: [], score: 13.5, modelReasons: [] }] });
  await expect(page.locator('.ranking-context')).toContainText('sem probabilidade calibrada');
  await expect(page.locator('.model-status')).toContainText('Atualizando com seus dados mais recentes.');
  await expect(page.locator('.discovery-score').first()).toContainText('Score do modelo');
  await expect(page.locator('.discovery-score strong').first()).toHaveText('-12,5000');
  await expect(page.locator('.discovery-reasons').first()).toContainText('Intercepto: 13,5000');
  await expect(page.locator('.discovery-reasons').first()).toContainText('contribuição do modelo: -26,0000');
  await expect(page.locator('.discovery-reasons').last()).toContainText('somente o intercepto contribuiu');
  await expect(page.locator('.discovery-list')).not.toContainText('justificativa positiva personalizada');
});

test('general insufficient stale and invalid states retain honest baseline explanations', async ({ page }) => {
  for (const [mode, state, text] of [
    ['GENERAL', 'ABSENT', 'Seleção geral, não personalizada'],
    ['INSUFFICIENT', 'STALE', 'Afinidade positiva insuficiente'],
    ['GENERAL', 'INVALID', 'Seleção geral, não personalizada'],
  ] as const) {
    await page.route('**/api/frontend/recommendations**', route => route.fulfill({ json: { ...fixture, mode,
      model: { ...fixture.model, state, message: state === 'STALE' ? 'Modelo desatualizado; baseline atualizada.' : state === 'INVALID' ? 'Modelo inválido; baseline atualizada.' : 'Nenhum modelo ativado.', inUse: false }, items: [{ ...item, score: 0, reasons: [] }] } }));
    await page.goto('/app/recommendations');
    await expect(page.locator('.ranking-mode')).toContainText(text);
    await expect(page.locator('.model-status')).toContainText(state === 'STALE' ? 'Modelo desatualizado' : state === 'INVALID' ? 'Modelo inválido' : 'Nenhum modelo ativado');
    await expect(page.locator('.discovery-reasons')).toContainText('não tem justificativa positiva personalizada');
    await expect(page.locator('.discovery-score')).toContainText('Afinidade');
    await page.unroute('**/api/frontend/recommendations**');
  }
});

test('weak unrated evidence remains explicit and zero rating is visible in rewatch', async ({ page }) => {
  await open(page, { ...fixture, rewatch: true, items: [{ ...item,
    reasons: [{ ...item.reasons[0]!, rated: false, ratingLabel: 'Sem avaliação', feature: { id: 'Q123', label: null } }] }] }, '/app/recommendations/rewatch');
  await expect(page.locator('.discovery-reasons')).toContainText('Consumo sem nota: sinal fraco, sem presumir que você gostou.');
  await expect(page.locator('.discovery-score')).toContainText('Minha avaliação: Deslike');
  await expect(page.locator('.discovery-reasons')).not.toContainText('Sua avaliação usada');
  await expect(page.locator('.discovery-reasons')).toContainText('Compartilha gênero: Q123 com');
  await expect(page.locator('.discovery-reasons')).not.toContainText('Q123 (Q123)');
});

test('cached metadata and availability distinguish unknown empty missing identity stale and failures', async ({ page }) => {
  const views = [
    { ...item.availability, known: false, enabled: false, warning: null, offers: [] },
    { ...item.availability, identityKnown: false, offers: [] },
    { ...item.availability, stale: false, offers: [], warning: null },
    item.availability,
  ];
  await open(page, { ...fixture, items: views.map((availability, i) => ({ ...item, id: 'Q999778' + (i + 1), availability })) });
  for (const article of await page.locator('.discovery-list article').all()) await article.locator('summary').click();
  const articles = page.locator('.discovery-list article');
  await expect(articles.nth(0)).toContainText('Disponibilidade ainda desconhecida');
  await expect(articles.nth(0)).toContainText('Consulta externa desativada');
  await expect(articles.nth(1)).toContainText('Identidade IMDb ausente ou ambígua');
  await expect(articles.nth(2)).toContainText('Não há informação de oferta BR nesta fonte');
  await expect(articles.nth(2)).toContainText('não esteja em nenhum serviço');
  await expect(articles.nth(3)).toContainText('Disponibilidade desatualizada');
  await expect(articles.nth(3)).toContainText('24/12/2026, 12:00:00 (UTC)');
  await expect(articles.nth(3)).toContainText('Última tentativa: 26/12/2026, 12:00:00 (UTC)');
  await expect(articles.nth(3)).toContainText('Cobertura parcial; assinatura não confirma inclusão no seu plano.');
});

for (const rewatch of [false, true]) test(`year and production exclusions explain the empty ${rewatch ? 'rewatch' : 'discovery'} list`, async ({ page }) => {
  await page.setViewportSize({width: 320, height: 800});
  await open(page, { ...fixture, rewatch, mode: 'EMPTY', total: 0, items: [],
    pool: { ...fixture.pool, total: 8, eligible: 0,
      countryExclusions: { EXCLUDED_PRODUCTION_COUNTRY: 2, MISSING_COUNTRY: 1, INCOMPLETE_COUNTRY: 1 } } }, rewatch ? '/app/recommendations/rewatch' : '/app/recommendations');
  const note = page.locator('.ranking-context');
  await expect(note).toContainText('lançamento original confirmado a partir de 1985');
  await expect(note).toContainText('2 filmes anteriores');
  await expect(note).toContainText('Produções e coproduções da Índia');
  await expect(note).toContainText('2 filmes excluídos por esse critério');
  await expect(note).toContainText('1 filme sem país confirmado');
  await expect(note).toContainText('1 filme com dados de país incompletos');
  await expect(note).toContainText('1 filme sem ano confirmado');
  await expect(note).toContainText('1 filme com anos diferentes no cadastro e no catálogo');
  await expect(page.locator('app-film-reel, .discovery-list')).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});

test('empty catalog rewatch and a page past the end offer distinct recovery actions', async ({ page }) => {
  await open(page, { ...fixture, mode: 'EMPTY', total: 0, items: [], pool: { ...fixture.pool, refresh: null } });
  await expect(page.getByRole('heading', { name: 'Nenhum candidato elegível agora.' })).toBeVisible();
  await expect(page.locator('.discovery-catalog')).toContainText('Nenhuma atualização realizada');
  await page.unroute('**/api/frontend/recommendations**');
  await page.route('**/api/frontend/recommendations**', route => {
    const number = Number(new URL(route.request().url()).searchParams.get('page') ?? 0);
    return route.fulfill({ json: { ...fixture, rewatch: true, items: [], total: number ? 2 : 0, number } });
  });
  await page.goto('/app/recommendations/rewatch?page=4');
  await expect(page.getByRole('heading', { name: 'Esta página ficou sem filmes.' })).toBeVisible();
  await page.getByRole('link', { name: 'Voltar à primeira página' }).click();
  await expect(page.getByRole('heading', { name: 'Ainda não há filmes para rever.' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Consultar histórico', exact: true })).toHaveAttribute('href', '/app/history');
});

test('safe failures allow retry and malformed pages allow first-page recovery', async ({ page }) => {
  let fail = true;
  await page.route('**/api/frontend/recommendations**', route => {
    if (new URL(route.request().url()).searchParams.get('page') === 'bad') return route.fulfill({ status: 400, json: { message: 'PRIVATE_STACK_PATH' } });
    return fail ? route.fulfill({ status: 503, body: 'PRIVATE_DATABASE_PASSWORD' }) : route.fulfill({ json: fixture });
  });
  await page.goto('/app/recommendations');
  await expect(page.getByRole('alert')).toContainText('As recomendações não carregaram');
  await expect(page.locator('main')).not.toContainText('PRIVATE');
  fail = false; await page.getByRole('button', { name: 'Tentar novamente' }).click();
  await expect(page.locator('.discovery-list > li')).toHaveCount(2);
  for (const path of ['/app/recommendations', '/app/recommendations/rewatch']) {
    await page.goto(path + '?page=bad');
    await expect(page.getByRole('alert')).toContainText('Esta página não é válida');
    await expect(page.locator('.discovery-list > li')).toHaveCount(0);
    await page.getByRole('link', { name: 'Voltar à primeira página' }).click();
    await expect(page).toHaveURL(path);
    await expect(page.locator('.discovery-list > li')).toHaveCount(2);
  }
});

test('manual refresh clears old results and reads only the currently applied local page', async ({ page }) => {
  let count = 0; let release: (() => void) | undefined;
  const held = new Promise<void>(resolve => { release = resolve; });
  const queries: string[] = [];
  await page.route('**/api/frontend/recommendations**', async route => {
    count++; queries.push(new URL(route.request().url()).search);
    if (count === 2) await held;
    await route.fulfill({ json: { ...fixture, rewatch: true, number: 1, items: [{ ...item, score: count }] } });
  });
  try {
    await page.goto('/app/recommendations/rewatch?page=1');
    await expect(page.locator('.discovery-score strong')).toHaveText('1,0000');
    await page.getByRole('button', { name: 'Atualizar lista local' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'Consultando recomendações' })).toBeVisible();
    await expect(page.locator('.discovery-list')).toHaveCount(0);
    await expect(page.locator('.ranking-context')).toHaveCount(0);
    await expect(page.locator('.discovery-gallery')).toHaveCount(0);
    await expect(page.locator('app-film-reel')).toHaveCount(0);
    release!();
    await expect(page.locator('.discovery-score strong')).toHaveText('2,0000');
    expect(queries).toEqual(['?page=1', '?page=1']);
  } finally { release!(); }
});

for (const rewatch of [false, true]) test(`a late ${rewatch ? 'rewatch' : 'discovery'} response cannot replace the page restored by browser back`, async ({ page }) => {
  let release: (() => void) | undefined;
  const held = new Promise<void>(resolve => { release = resolve; });
  let started = false;
  await page.route('**/api/frontend/recommendations**', async route => {
    const number = Number(new URL(route.request().url()).searchParams.get('page') ?? 0);
    if (number === 1) { started = true; await held; }
    await route.fulfill({ json: { ...fixture, rewatch, number, total: 26, hasNext: number === 0,
      items: [{ ...item, title: number ? 'Resposta antiga' : 'Resposta atual' }] } });
  });
  try {
    await page.goto(rewatch ? '/app/recommendations/rewatch' : '/app/recommendations');
    await expect(page.locator('.discovery-list').getByRole('heading', { level: 3 })).toHaveText('Resposta atual');
    await page.getByRole('link', { name: 'Próxima', exact: true }).click();
    await expect.poll(() => started).toBe(true);
    await page.goBack();
    await expect(page.locator('.discovery-list').getByRole('heading', { level: 3 })).toHaveText('Resposta atual');
    release!();
    await expect(page.locator('.discovery-list').getByRole('heading', { level: 3 })).toHaveText('Resposta atual');
    await expect(page.locator('.discovery-list')).toHaveAttribute('start', '1');
  } finally { release!(); }
});

test('external-looking titles reasons and descriptions remain plain text', async ({ page }) => {
  const unsafe = '<img src=x onerror="document.title=\'unsafe\'">';
  await open(page, { ...fixture, items: [{ ...item, title: unsafe,
    reasons: [{ ...item.reasons[0]!, title: unsafe, feature: { id: 'Q123', label: unsafe } }],
    metadata: { ...item.metadata, description: unsafe } }] });
  await page.locator('.discovery-details summary').click();
  await expect(page.locator('.discovery-list').getByRole('heading', { level: 3 })).toHaveText(unsafe);
  await expect(page.locator('.discovery-metadata')).toContainText(unsafe);
  await expect(page.locator('main img:not([src="/ui/images/clapperboard.svg"])')).toHaveCount(0);
  await expect(page.locator('#spotlight-title')).toHaveText(unsafe);
  await expect(page.locator('.film-identity img, .spotlight-identity img, .discovery-reasons img, .discovery-metadata img')).toHaveCount(0);
  await expect(page).toHaveTitle('Descobrir filmes — Streaming History');
});

test('mobile keyboard details reduced motion and long identities remain accessible at 320px', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 850 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await open(page, { ...fixture, total: 1, pool: { ...fixture.pool, eligible: 1 }, items: [{ ...item, title: 'Título fictício muito extenso '.repeat(6) }] });
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Pular para o conteúdo' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.locator('main')).toBeFocused();
  await expect(page).toHaveURL(/\/app\/recommendations$/);
  const summary = page.locator('.discovery-details summary');
  await summary.focus(); await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { name: 'Onde assistir no Brasil' })).toBeVisible();
  await expect(summary).toBeFocused();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  expect(await page.locator('.discovery-heading').evaluate(element => getComputedStyle(element).animationName)).toBe('none');
  await page.getByRole('button', { name: 'Mais', exact: true }).click();
  await expect(page.getByRole('navigation', { name: 'Navegação principal' }).getByRole('link', { name: 'Descobrir filmes' })).toHaveAttribute('aria-current', 'page');
  await page.keyboard.press('Escape');
  await expect(page.getByRole('button', { name: 'Mais', exact: true })).toBeFocused();
  await page.setViewportSize({ width: 390, height: 844 });
  await page.screenshot({ path: 'test-results/recommendations-mobile.png', fullPage: true, animations: 'disabled' });
});

test('type evidence and the original position explain diversity without changing the score', async ({ page }) => {
  await open(page, { ...fixture, diversity: { ...fixture.diversity, moved: 1, types: 1, withheld: 2 },
    items: [item, { ...item, id: 'Q9997782', rawPosition: 4,
      totals: [{ name: 'tipo', value: .3 }, { name: 'gênero', value: .35 }, { name: 'direção', value: -.0249 }],
      reasons: [{ ...item.reasons[0]!, block: 'tipo', feature: { id: 'Q2678111', label: 'Comédia de ação' } }] }] });
  await expect(page.locator('.ranking-context')).toContainText('deixou 2 filmes de fora');
  await page.locator('.ranking-explanation summary').click();
  await expect(page.locator('.ranking-explanation')).toContainText('65%');
  await expect(page.locator('.ranking-explanation')).toContainText('até 5%');
  await expect(page.locator('.discovery-list article').last()).toContainText('em 4º lugar');
  await expect(page.locator('.discovery-list article').last()).toContainText('direção -0,0249');
  await expect(page.locator('.discovery-list article').last()).toContainText('Compartilha tipo: Comédia de ação');
  await expect(page.locator('.discovery-score strong').last()).toHaveText('0,6251');
});
