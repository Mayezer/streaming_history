import { expect, test, Page } from '@playwright/test';
import type { ImportIndex, ImportReport, ImportReview, ImportEvent } from '../src/app/imports';

const batchId = '78000000-0000-0000-0000-000000000001';
const itemId = '78000000-0000-0000-0000-000000000002';
const movieId = '78000000-0000-0000-0000-000000000003';
const eventId = '78000000-0000-0000-0000-000000000004';
const receiptId = '78000000-0000-0000-0000-000000000005';
const csrf = { headerName: 'X-CSRF-TOKEN', token: 'fictional-import-session' };
const base = '/api/frontend/imports';
const path = '/app/imports/' + batchId + '/items/' + itemId;
const endpoint = base + '/' + batchId + '/items/' + itemId;
const batch = {id: batchId, scope: 'ficticio', format: 'netflix-viewing-history/v1', parser: 'netflix-csv/1',
  createdAt: '2026-12-01T12:30:15Z', state: 'AWAITING_REVIEW', stateLabel: 'Aguardando revisão', lastError: null,
  total: 26, waiting: 0, rejected: 1, pending: 25, added: 0, linked: 0, duplicates: 0, ignored: 0};
const item = {id: itemId, rowNumber: 2, originalTitle: '  Homônimo <script>fictício</script>  ', searchTitle: 'Homônimo',
  originalDateText: '1/2/26', observedDate: '2026-01-02', state: 'PENDING_DUPLICATE', stateLabel: 'Possível sobreposição', reason: null};
const index: ImportIndex = {batches: {items: [batch], number: 0, total: 1, hasNext: false}, scopes: ['ficticio'],
  format: batch.format, maxBytes: 10485760, maxRecords: 50000, csrf};
const report: ImportReport = {batch, records: {items: [item], number: 0, total: 26, hasNext: true}, csrf};
const session: ImportEvent = {id: eventId, movieId, title: 'Homônimo', year: 1927, date: '2026-01-02',
  precision: 'INSTANT', completion: 'COMPLETED', origin: 'MANUAL', version: '9007199254740997', sources: 2,
  details: 'Instante conhecido · Hora: 20:15:37 · Deslocamento UTC em minutos: -180 · Fuso: America/Sao_Paulo · Concluído · Plataforma: Cinema'};
const receipt = {id: receiptId, eventId, suppressed: false, version: '9007199254740995', scope: 'ficticio'};
const actions = [
  {value: 'NEW', label: 'Confirmar nova sessão distinta', effect: 'Cria uma visualização Netflix com conclusão desconhecida. Confirme uma sessão distinta.'},
  {value: 'LINK', label: 'Vincular a uma visualização existente', effect: 'Preserva todos os dados da sessão escolhida.'},
  {value: 'DUPLICATE', label: 'Confirmar a mesma origem / duplicado', effect: 'Compartilha o recibo, sem criar consumo; suprimida mantém a exclusão.'},
  {value: 'CORRECT', label: 'Corrigir entrada para nova análise', effect: 'Preserva os campos originais e não cria consumo.'},
  {value: 'IGNORE', label: 'Ignorar explicitamente este item', effect: 'Registra o motivo sem criar consumo.'},
];
const activeActions = [
  {value: 'MOVE', label: 'Corrigir o filme da sessão inteira', effect: 'Altera a obra da sessão inteira com todas as procedências, sem transportar avaliações.'},
  {value: 'REASSIGN', label: 'Revincular somente esta procedência', effect: 'Move somente este recibo; outras procedências permanecem na sessão anterior.'},
  {value: 'FORGET', label: 'Excluir procedência', effect: 'Reimportações perderão o reconhecimento desta origem.'},
];
const review: ImportReview = {batchId, item, version: '9007199254740993', receipt: null, event: null,
  receipts: {items: [{receipt, event: session}], number: 0, total: 1, hasNext: false},
  events: {items: [session], number: 0, total: 1, hasNext: false},
  movies: {items: [{id: movieId, title: 'Homônimo', year: 1927}, {id: '78000000-0000-0000-0000-000000000006', title: 'Homônimo', year: 2026}], number: 0, total: 2, hasNext: false},
  selectedMovie: null, title: 'Homônimo', actions, csrf};

async function setup(page: Page, editor: ImportReview = review): Promise<void> {
  await page.route('**/api/frontend/imports**', route => {
    const url = new URL(route.request().url());
    const number = Number(url.searchParams.get('page') ?? 0);
    const chosen = url.searchParams.get('movieId');
    return route.fulfill({json: url.pathname.includes('/items/') ? {...editor,
      selectedMovie: chosen ? editor.movies.items.find(movie => movie.id === chosen) ?? null : editor.selectedMovie,
      movies: {...editor.movies, number}, receipts: {...editor.receipts, number: Number(url.searchParams.get('receiptPage') ?? 0)},
      events: {...editor.events, number: Number(url.searchParams.get('eventPage') ?? 0)}}
      : url.pathname === base ? {...index, batches: {...index.batches, number}}
      : {...report, records: {...report.records, number, hasNext: number === 0}}});
  });
}
const confirmation = (page: Page) => page.getByRole('checkbox', {name: 'Confirmo esta decisão após revisar a obra, as datas e as possíveis sobreposições.'});

test('local opening shows real states escaped originals and no writes under strict CSP', async ({page}) => {
  const writes: string[] = [], errors: string[] = [];
  page.on('request', request => {if (request.method() !== 'GET') writes.push(request.url());});
  page.on('pageerror', error => errors.push(error.message));
  await page.addInitScript(() => {
    (window as unknown as {violations: string[]}).violations = [];
    document.addEventListener('securitypolicyviolation', event => (window as unknown as {violations: string[]}).violations.push(event.violatedDirective));
  });
  await setup(page); await page.goto(path);
  await expect(page.getByLabel('O que deseja fazer?')).toHaveValue('');
  await expect(page.locator('.source-value').first()).toHaveText(item.originalTitle);
  await expect(page.locator('.import-context script')).toHaveCount(0);
  await expect(page.getByText('Nenhuma obra escolhida.', {exact: true})).toBeVisible();
  await page.getByText('Conferir possíveis sobreposições antes de decidir', {exact: true}).click();
  await expect(page.locator('.import-candidates')).toContainText('20:15:37');
  await expect(page.locator('.import-candidates')).toContainText('America/Sao_Paulo');
  expect(writes).toEqual([]); expect(errors).toEqual([]);
  expect(await page.evaluate(() => (window as unknown as {violations: string[]}).violations)).toEqual([]);
  expect(await page.evaluate(() => ({local: localStorage.length, session: sessionStorage.length}))).toEqual({local: 0, session: 0});
  await page.screenshot({path: 'test-results/import-review-desktop.png', fullPage: true, animations: 'disabled'});
});

test('multipart sends original file profile format and CSRF once and opens returned batch', async ({page}) => {
  await setup(page); let count = 0;
  let release!: () => void; const hold = new Promise<void>(resolve => release = resolve);
  await page.route('**/api/frontend/imports', async route => {
    if (route.request().method() === 'GET') return route.fallback();
    count++; const request = route.request();
    expect(request.headers()['x-csrf-token']).toBe(csrf.token);
    expect(request.headers()['content-type']).toContain('multipart/form-data; boundary=');
    for (const value of ['NETFLIX', index.format, 'ficticio', 'Title,Date\nA,1/2/26', 'name="confirmNewScope"']) expect(request.postData()).toContain(value);
    await hold; return route.fulfill({json: {batchId}});
  });
  await page.goto('/app/imports'); await page.getByLabel('Código local do perfil').fill('ficticio');
  await page.getByRole('checkbox', {name: 'Confirmo a criação deste código se o perfil ainda não existir.'}).check();
  await page.getByLabel('Arquivo CSV').setInputFiles({name: 'fictional.csv', mimeType: 'text/csv', buffer: Buffer.from('Title,Date\nA,1/2/26')});
  await page.getByRole('button', {name: 'Preparar lote', exact: true}).click({clickCount: 2});
  await expect(page.getByRole('button', {name: 'Preparar lote', exact: true})).toBeDisabled(); expect(count).toBe(1);
  release(); await expect(page).toHaveURL('/app/imports/' + batchId); await expect(page.locator('.import-state')).toHaveText(batch.stateLabel);
});

for (const status of [413, 415, 422]) test(`upload HTTP ${status} preserves file and profile for correction`, async ({page}) => {
  await setup(page); let calls = 0;
  await page.route('**/api/frontend/imports', route => {
    if (route.request().method() === 'GET') return route.fallback(); calls++;
    return route.fulfill({status, json: {message: 'Confira o CSV fictício.'}});
  });
  await page.goto('/app/imports'); await page.getByLabel('Código local do perfil').fill('ficticio');
  await page.getByLabel('Arquivo CSV').setInputFiles({name: 'fictional.csv', mimeType: 'text/csv', buffer: Buffer.from('Title,Date\nA,1/2/26')});
  await page.getByRole('button', {name: 'Preparar lote', exact: true}).click();
  await expect(page.locator('.form-feedback')).toContainText('Confira o CSV fictício');
  await expect(page.getByLabel('Código local do perfil')).toHaveValue('ficticio');
  expect(await page.getByLabel('Arquivo CSV').evaluate((element: HTMLInputElement) => element.files?.[0]?.name)).toBe('fictional.csv');
  await expect(page.getByRole('button', {name: 'Preparar lote', exact: true})).toBeEnabled(); expect(calls).toBe(1);
});

test('processing acknowledges request and reads local progress without polling or false completion', async ({page}) => {
  await setup(page); let gets = 0, posts = 0;
  await page.route('**/api/frontend/imports/' + batchId, route => { gets++; return route.fulfill({json: {...report, batch: {...batch, state: 'PROCESSING', stateLabel: 'Processando', waiting: 20, pending: 5}}}); });
  await page.route('**/api/frontend/imports/' + batchId + '/process', route => {
    expect(route.request().headers()['x-csrf-token']).toBe(csrf.token); posts++; return route.fulfill({status: 202, json: {accepted: true}});
  });
  await page.goto('/app/imports/' + batchId); await expect(page.locator('.import-state')).toHaveText('Processando');
  await expect(page.getByRole('button', {name: 'Processar / retomar pendências'})).toBeDisabled();
  await page.getByRole('button', {name: 'Reler dados locais'}).click(); await expect.poll(() => gets).toBe(2); expect(posts).toBe(0);
  await page.unroute('**/api/frontend/imports/' + batchId);
  await page.getByRole('button', {name: 'Reler dados locais'}).click();
  await page.getByRole('button', {name: 'Processar / retomar pendências'}).click();
  await expect(page.locator('.form-feedback')).toContainText('não confirma a conclusão'); expect(posts).toBe(1);
});

for (const action of ['NEW', 'LINK', 'DUPLICATE', 'CORRECT', 'IGNORE', 'MOVE', 'REASSIGN', 'RECREATE', 'FORGET']) {
  test(`decision ${action} sends exact applicable revisions and no invented temporal or rating fields`, async ({page}) => {
    const active = ['MOVE', 'REASSIGN', 'FORGET'].includes(action), suppressed = action === 'RECREATE';
    await setup(page, {...review, receipt: active ? receipt : suppressed ? {...receipt, suppressed: true, eventId: null} : null,
      event: active ? session : null, selectedMovie: review.movies.items[0]!,
      actions: active ? activeActions : suppressed ? [{value: 'RECREATE', label: 'Recriar visualização de origem suprimida', effect: 'Recria explicitamente a sessão.'}] : actions});
    let body: URLSearchParams | undefined; let posts = 0;
    await page.route('**' + endpoint + '**', route => {
      if (route.request().method() === 'GET') return route.fallback();
      expect(route.request().headers()['x-csrf-token']).toBe(csrf.token);
      body = new URLSearchParams(route.request().postData()!); posts++;
      return route.fulfill({status: 422, json: {message: 'Validação fictícia para conferir o envio.'}});
    });
    await page.goto(path + '?movieId=' + movieId + '&reportPage=2');
    await page.getByLabel('O que deseja fazer?').selectOption(action);
    if (action === 'LINK' || action === 'REASSIGN') await page.getByLabel('Visualização de destino').selectOption(eventId);
    if (action === 'DUPLICATE') await page.getByLabel('Procedência candidata', {exact: true}).selectOption(receiptId);
    if (action === 'IGNORE' || action === 'FORGET') await page.getByLabel('Motivo', {exact: true}).fill('Motivo fictício');
    if (action === 'REASSIGN' || action === 'FORGET') await page.getByLabel('Se a visualização anterior ficar sem evidências').selectOption('KEEP');
    if (action === 'CORRECT') await page.getByLabel('Título corrigido').fill('Corrigido fictício');
    await confirmation(page).check(); await page.getByRole('button', {name: 'Confirmar decisão', exact: true}).click();
    await expect(page.locator('.form-feedback')).toContainText('Validação fictícia');
    expect(posts).toBe(1); expect(body!.get('version')).toBe(review.version); expect(body!.get('action')).toBe(action);
    expect(body!.get('confirmed')).toBe('true');
    expect(body!.get('receiptVersion')).toBe(active || suppressed ? receipt.version : null);
    if (active || action === 'LINK') expect(body!.get('targetVersion')).toBe(session.version);
    if (action === 'DUPLICATE') { expect(body!.get('targetVersion')).toBe(receipt.version); expect(body!.get('eventVersion')).toBe(session.version); }
    for (const field of ['score', 'localTime', 'zoneId', 'completion', 'platform', 'timePrecision']) expect(body!.has(field)).toBe(false);
    await expect(page.getByRole('link', {name: 'Voltar ao relatório do lote'})).toHaveAttribute('href', '/app/imports/' + batchId + '?page=2');
  });
}

test('decision needs confirmation and switching action or target clears previous confirmation', async ({page}) => {
  await setup(page); await page.goto(path);
  await page.getByLabel('O que deseja fazer?').selectOption('NEW'); await confirmation(page).check();
  await page.getByLabel('O que deseja fazer?').selectOption('LINK'); await expect(confirmation(page)).not.toBeChecked();
  await confirmation(page).check(); await page.getByLabel('Visualização de destino').selectOption(eventId);
  await expect(confirmation(page)).not.toBeChecked();
});

for (const status of [403, 409, 503, 0]) test(`uncertain or refused decision ${status} keeps draft and blocks replay until explicit reread`, async ({page}) => {
  await setup(page); let posts = 0;
  await page.route('**' + endpoint + '**', route => {
    if (route.request().method() === 'GET') return route.fallback(); posts++;
    return status === 0 ? route.abort('failed') : route.fulfill({status, json: {message: status === 409 ? 'Dados alterados. Recarregue.' : 'secret /private/path'}});
  });
  await page.goto(path); await page.getByLabel('O que deseja fazer?').selectOption('IGNORE');
  await page.getByLabel('Motivo', {exact: true}).fill('Rascunho preservado'); await confirmation(page).check();
  await page.getByRole('button', {name: 'Confirmar decisão', exact: true}).click();
  await expect(page.locator('.form-feedback')).toBeFocused(); await expect(page.locator('.form-feedback')).not.toContainText('secret');
  await expect(page.getByLabel('Motivo', {exact: true})).toHaveValue('Rascunho preservado');
  await expect(page.getByRole('button', {name: 'Confirmar decisão', exact: true})).toBeDisabled(); expect(posts).toBe(1);
  await page.getByRole('button', {name: 'Conferir estado atual e recarregar'}).click();
  await expect(page.getByLabel('O que deseja fazer?')).toHaveValue(''); expect(posts).toBe(1);
});

test('confirmed decision rereads local state clears decision and focuses result', async ({page}) => {
  await setup(page); let saved = false, posts = 0;
  await page.route('**' + endpoint + '**', route => {
    if (route.request().method() === 'GET') return route.fulfill({json: {...review, item: {...item, stateLabel: saved ? 'Ignorado' : item.stateLabel}}});
    saved = true; posts++; return route.fulfill({json: {accepted: true}});
  });
  await page.goto(path); await page.getByLabel('O que deseja fazer?').selectOption('IGNORE');
  await page.getByLabel('Motivo', {exact: true}).fill('Episódio'); await confirmation(page).check();
  await page.getByRole('button', {name: 'Confirmar decisão', exact: true}).focus(); await page.keyboard.press('Enter');
  await expect(page.locator('.form-feedback')).toContainText('Decisão confirmada'); await expect(page.locator('.form-feedback')).toBeFocused();
  await expect(page.getByLabel('O que deseja fazer?')).toHaveValue(''); expect(posts).toBe(1);
});

test('report pagination local search selection reload and browser history retain URL context', async ({page}) => {
  await setup(page); await page.goto('/app/imports/' + batchId);
  await page.getByRole('navigation', {name: 'Paginação dos registros'}).getByRole('link', {name: 'Próxima'}).click();
  await page.getByRole('link', {name: 'Revisar registro 2'}).click(); await expect(page).toHaveURL(path + '?reportPage=1');
  await page.getByRole('link', {name: 'Escolher esta obra', exact: true}).first().click();
  await expect(page).toHaveURL(new RegExp('movieId=' + movieId));
  await expect(page.getByRole('heading', {name: 'Obra escolhida: Homônimo'})).toBeVisible();
  await page.reload(); await expect(page.getByRole('heading', {name: 'Obra escolhida: Homônimo'})).toBeVisible();
  await page.goBack(); await expect(page.getByText('Nenhuma obra escolhida.', {exact: true})).toBeVisible();
  await page.goForward(); await expect(page.getByRole('heading', {name: 'Obra escolhida: Homônimo'})).toBeVisible();
  await page.getByLabel('Título para busca local').fill('Outra busca'); await page.getByRole('button', {name: 'Buscar filmes locais'}).click();
  await expect(page).toHaveURL(/title=Outra%20busca/);
  await expect(page.getByRole('link', {name: 'Voltar ao relatório do lote'})).toHaveAttribute('href', '/app/imports/' + batchId + '?page=1');
});

test('receipt and event pagination survive reload and do not select identity', async ({page}) => {
  await setup(page, {...review, receipts: {...review.receipts, total: 26, hasNext: true}, events: {...review.events, total: 26, hasNext: true}});
  await page.goto(path + '?movieId=' + movieId + '&reportPage=3');
  await page.getByText('Conferir possíveis sobreposições antes de decidir', {exact: true}).click();
  await page.getByRole('navigation', {name: 'Paginação das procedências'}).getByRole('link', {name: 'Próxima'}).click();
  await expect(page).toHaveURL(/receiptPage=1/); await page.reload();
  await page.getByText('Conferir possíveis sobreposições antes de decidir', {exact: true}).click();
  await page.getByRole('navigation', {name: 'Paginação das visualizações'}).getByRole('link', {name: 'Próxima'}).click();
  await expect(page).toHaveURL(/eventPage=1/); await expect(page.getByLabel('O que deseja fazer?')).toHaveValue('');
  await expect(page.getByRole('link', {name: 'Voltar ao relatório do lote'})).toHaveAttribute('href', '/app/imports/' + batchId + '?page=3');
});

test('late reads and pending decisions cannot replace another screen', async ({page}) => {
  await setup(page); let release!: () => void; const hold = new Promise<void>(resolve => release = resolve);
  await page.route('**' + endpoint + '**', async route => {
    if (route.request().method() === 'GET') return route.fallback();
    await hold; try {await route.fulfill({json: {accepted: true}});} catch {}
  });
  await page.goto(path); await page.getByLabel('O que deseja fazer?').selectOption('IGNORE');
  await page.getByLabel('Motivo', {exact: true}).fill('Episódio'); await confirmation(page).check();
  await page.getByRole('button', {name: 'Confirmar decisão', exact: true}).click();
  await page.getByRole('link', {name: 'Todos os lotes', exact: true}).click(); await expect(page).toHaveURL('/app/imports');
  release(); await expect(page.getByRole('heading', {name: 'Lotes salvos', exact: true})).toBeVisible(); await expect(page.locator('.form-feedback')).toHaveCount(0);
});

test('empty missing and invalid states provide recovery without source actions', async ({page}) => {
  await setup(page); await page.route('**/api/frontend/imports', route => route.fulfill({json: {...index, batches: {...index.batches, items: [], total: 0}}}));
  await page.goto('/app/imports'); await expect(page.getByRole('heading', {name: 'Nenhuma importação preparada'})).toBeVisible();
  await page.route('**' + endpoint + '**', route => route.fulfill({status: 404, json: {}}));
  await page.goto(path); await expect(page.getByRole('heading', {name: 'Lote ou registro não encontrado'})).toBeVisible();
  await page.route('**' + endpoint + '**', route => route.fulfill({status: 400, json: {}}));
  await page.getByRole('button', {name: 'Tentar novamente'}).click();
  await expect(page.getByRole('heading', {name: 'Endereço ou página inválidos'})).toBeVisible();
});

for (const width of [320, 390, 768, 1024, 1440, 1920]) test(`import screens fit ${width}px with visible keyboard focus and reduced motion`, async ({page}) => {
  await page.setViewportSize({width, height: 1100}); await page.emulateMedia({reducedMotion: 'reduce'}); await setup(page);
  for (const url of ['/app/imports', '/app/imports/' + batchId, path]) {
    await page.goto(url); await expect(page.getByRole('button', {name: 'Reler dados locais'})).toBeEnabled();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.getByRole('button', {name: 'Reler dados locais'}).focus();
    expect(await page.getByRole('button', {name: 'Reler dados locais'}).evaluate(element => getComputedStyle(element).outlineStyle)).not.toBe('none');
    expect(await page.locator('.imports-heading').evaluate(element => getComputedStyle(element).animationName)).toBe('none');
  }
  if (width === 320) await page.screenshot({path: 'test-results/import-review-mobile.png', fullPage: true, animations: 'disabled'});
});
