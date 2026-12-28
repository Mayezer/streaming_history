import { expect, test, Page } from '@playwright/test';
import type { MovieDetail, ViewingEditor } from '../src/app/movie';

const movieId = '70000000-0000-0000-0000-000000000001';
const eventId = '70000000-0000-0000-0000-000000000002';
const commandId = '70000000-0000-0000-0000-000000000003';
const csrf = { headerName: 'X-CSRF-TOKEN', token: 'fictional-session-token' };
const movie = { id: movieId, title: 'O registro fictício', year: null };
const editor: ViewingEditor = {
  movie, eventId: null, csrf,
  form: { movieId, commandId, version: '0', observedDate: null, localTime: null, utcOffsetMinutes: null,
    zoneId: null, timePrecision: 'DATE', platform: null, completion: 'UNKNOWN', confirmRepeat: false },
  precisions: [{ value: 'DATE', label: 'Somente data' }, { value: 'LOCAL_TIME', label: 'Data e hora local' },
    { value: 'INSTANT', label: 'Data, hora e deslocamento UTC' }, { value: 'UNKNOWN', label: 'Não lembro a data' }],
  completions: [{ value: 'UNKNOWN', label: 'Conclusão desconhecida' }, { value: 'COMPLETED', label: 'Concluído' }, { value: 'INCOMPLETE', label: 'Não concluído' }],
};
const detail: MovieDetail = {
  movie, total: 2, lastDate: '2026-12-01', ratingLabel: 'Deslike', ratingScore: '0,0', number: 0, hasNext: false,
  items: [{ id: eventId, observedDate: '2026-12-01', localTime: '23:30:12', utcOffsetMinutes: -180,
    zoneId: 'America/Sao_Paulo', occurredAt: '2026-12-02T02:30:12Z', precisionLabel: 'Data, hora e deslocamento UTC',
    platform: 'Plataforma fictícia', completionLabel: 'Não concluído', originLabel: 'Atividade importada e confirmada' },
  { id: commandId, observedDate: null, localTime: null, utcOffsetMinutes: null, zoneId: null, occurredAt: null,
    precisionLabel: 'Não lembro a data', platform: null, completionLabel: 'Conclusão desconhecida', originLabel: 'Registro manual' }],
};
async function setup(page: Page, edit = editor): Promise<void> {
  await page.route('**/api/frontend/**', route => {
    const url = new URL(route.request().url());
    if (url.pathname === '/api/frontend/movies/new') return route.fulfill({ json: { commandId, csrf } });
    if (url.pathname === '/api/frontend/movies/' + movieId) return route.fulfill({ json: detail });
    return route.fulfill({ json: edit });
  });
}
async function add(page: Page): Promise<void> {
  await page.goto('/app/viewings/new?movieId=' + movieId);
  await expect(page.getByLabel('Precisão conhecida', { exact: true })).toHaveValue('DATE');
}

test('detail preserves identity precision unknowns ratings and Angular session links under strict CSP', async ({ page }) => {
  const errors: string[] = [], mutations: string[] = [];
  page.on('pageerror', error => errors.push(error.message));
  page.on('request', request => { if (request.method() !== 'GET') mutations.push(request.url()); });
  await page.addInitScript(() => {
    (window as unknown as { violations: string[] }).violations = [];
    document.addEventListener('securitypolicyviolation', event => (window as unknown as { violations: string[] }).violations.push(event.violatedDirective));
  });
  await setup(page); await page.goto('/app/movies/' + movieId);
  await expect(page.locator('.movie-summary')).toContainText('Deslike');
  await expect(page.locator('.viewing-list > li')).toHaveCount(2);
  await expect(page.locator('.viewing-list > li').first()).toContainText('01/12/2026');
  await expect(page.locator('.viewing-list > li').first()).toContainText('23:30:12');
  await expect(page.locator('.viewing-list > li').first()).toContainText('2026-12-02T02:30:12Z');
  await expect(page.locator('.viewing-list > li').last()).toContainText('Data desconhecida');
  await expect(page.locator('.viewing-list > li').last()).toContainText('Conclusão desconhecida');
  await expect(page.getByRole('link', { name: 'Editar visualização', exact: true }).first()).toHaveAttribute('href', '/app/viewings/' + eventId + '/edit');
  await expect(page.getByRole('link', { name: 'Avaliar filme', exact: true })).toHaveAttribute('href', '/app/movies/' + movieId + '/rating');
  await expect(page.getByRole('link', { name: 'Identidade e metadados' })).toHaveAttribute('href', '/app/movies/' + movieId + '/catalog');
  expect(await page.evaluate(() => ({ local: localStorage.length, session: sessionStorage.length }))).toEqual({ local: 0, session: 0 });
  expect(await page.evaluate(() => (window as unknown as { violations: string[] }).violations)).toEqual([]);
  expect(errors).toEqual([]); expect(mutations).toEqual([]);
  await page.screenshot({ path: 'test-results/movie-desktop.png', fullPage: true, animations: 'disabled' });
});

test('movie registration sends session CSRF and a stable command and prevents duplicate submits', async ({ page }) => {
  await setup(page);
  const posts: {body: string; token: string | undefined}[] = [];
  let release!: () => void;
  const hold = new Promise<void>(resolve => release = resolve);
  await page.route('**/api/frontend/movies', async route => {
    posts.push({ body: route.request().postData()!, token: route.request().headers()['x-csrf-token'] });
    await hold; await route.fulfill({ json: { movieId } });
  });
  await page.goto('/app/movies/new');
  await page.getByLabel('Título', { exact: true }).fill('Mesmo título & fictício');
  await page.locator('form').getByRole('button', { name: 'Cadastrar filme', exact: true }).click({ clickCount: 2 });
  await expect(page.getByLabel('Título', { exact: true })).toBeDisabled();
  expect(posts).toHaveLength(1); expect(posts[0]!.token).toBe(csrf.token);
  const body = new URLSearchParams(posts[0]!.body);
  expect(body.get('commandId')).toBe(commandId); expect(body.get('title')).toBe('Mesmo título & fictício'); expect(body.has('year')).toBe(false);
  expect(page.url()).not.toContain(csrf.token);
  release(); await expect(page).toHaveURL('/app/movies/' + movieId);
  await page.reload(); await expect(page.locator('.movie-summary')).toBeVisible(); expect(posts).toHaveLength(1);
});

test('unknown dates remain empty and repeat confirmation follows Java validation without losing the draft', async ({ page }) => {
  await setup(page); const posts: URLSearchParams[] = [];
  await page.route('**/api/frontend/viewings', route => {
    posts.push(new URLSearchParams(route.request().postData()!));
    return posts.length === 1 ? route.fulfill({ status: 422, json: { message: 'Data: já existe uma visualização neste dia. Confirme que esta é uma sessão distinta.', reference: 'fictional-ref' } })
      : route.fulfill({ json: { movieId } });
  });
  await add(page); await page.getByLabel('Precisão conhecida', { exact: true }).selectOption('UNKNOWN');
  await page.getByLabel('Plataforma (opcional)').fill('Minha plataforma fictícia');
  await page.getByRole('button', { name: 'Salvar visualização' }).click();
  await expect(page.locator('.form-feedback')).toBeFocused();
  await expect(page.getByLabel('Plataforma (opcional)')).toHaveValue('Minha plataforma fictícia');
  await page.getByRole('checkbox', { name: /Confirmo que esta sessão/ }).check();
  await page.getByRole('button', { name: 'Salvar visualização' }).click();
  await expect(page).toHaveURL('/app/movies/' + movieId);
  expect(posts).toHaveLength(2);
  for (const post of posts) {
    expect(post.get('commandId')).toBe(commandId); expect(post.get('timePrecision')).toBe('UNKNOWN');
    for (const key of ['observedDate', 'localTime', 'utcOffsetMinutes', 'zoneId']) expect(post.has(key)).toBe(false);
    expect(post.get('completion')).toBe('UNKNOWN');
  }
  expect(posts[0]!.has('confirmRepeat')).toBe(false); expect(posts[1]!.get('confirmRepeat')).toBe('true');
});

test('editing retains seconds offset zone completion and exact versions beyond JavaScript integers', async ({ page }) => {
  await setup(page, { ...editor, eventId, form: { ...editor.form, version: '9007199254740993', timePrecision: 'INSTANT',
    observedDate: '2026-12-01', localTime: '23:30:12', utcOffsetMinutes: -180, zoneId: 'America/Sao_Paulo', completion: 'INCOMPLETE' } });
  let payload = new URLSearchParams();
  await page.route('**/api/frontend/viewings/' + eventId + '/edit', route => {
    if (route.request().method() === 'GET') return route.fallback();
    payload = new URLSearchParams(route.request().postData()!); return route.fulfill({ json: { movieId } });
  });
  await page.goto('/app/viewings/' + eventId + '/edit');
  await expect(page.getByLabel('Hora local (se conhecida)')).toHaveValue('23:30:12');
  await page.getByLabel('Plataforma (opcional)').fill('Nova plataforma');
  await page.getByRole('button', { name: 'Salvar visualização' }).click();
  await expect(page).toHaveURL('/app/movies/' + movieId);
  expect(payload.get('version')).toBe('9007199254740993'); expect(payload.get('localTime')).toBe('23:30:12');
  expect(payload.get('utcOffsetMinutes')).toBe('-180'); expect(payload.get('zoneId')).toBe('America/Sao_Paulo');
  expect(payload.get('timePrecision')).toBe('INSTANT'); expect(payload.get('completion')).toBe('INCOMPLETE'); expect(payload.has('score')).toBe(false);
});

for (const status of [409, 403]) test(`HTTP ${status} preserves drafts and blocks resubmission until explicit reload`, async ({ page }) => {
  await setup(page, { ...editor, eventId }); let calls = 0;
  await page.route('**/api/frontend/viewings/' + eventId + '/edit', route => {
    if (route.request().method() === 'GET') return route.fallback();
    calls++; return route.fulfill({ status, json: { message: 'A visualização foi alterada. Recarregue antes de tentar novamente.' } });
  });
  await page.goto('/app/viewings/' + eventId + '/edit');
  await page.getByLabel('Precisão conhecida', { exact: true }).selectOption('UNKNOWN');
  await page.getByLabel('Plataforma (opcional)').fill('Rascunho preservado');
  await page.getByRole('button', { name: 'Salvar visualização' }).click();
  await expect(page.locator('.form-feedback')).toBeFocused();
  await expect(page.getByLabel('Plataforma (opcional)')).toHaveValue('Rascunho preservado');
  await expect(page.getByRole('button', { name: 'Salvar visualização' })).toBeDisabled(); expect(calls).toBe(1);
  await page.getByRole('button', { name: 'Descartar rascunho e recarregar formulário' }).click();
  await expect(page.getByLabel('Plataforma (opcional)')).toHaveValue('');
  await expect(page.getByRole('button', { name: 'Salvar visualização' })).toBeEnabled(); expect(calls).toBe(1);
});

test('uncertain network failures retry the same command only after an explicit user submission', async ({ page }) => {
  await setup(page); const posts: string[] = [];
  await page.route('**/api/frontend/viewings', route => {
    posts.push(route.request().postData()!);
    return posts.length === 1 ? route.abort('failed') : route.fulfill({ json: { movieId } });
  });
  await add(page); await page.getByLabel('Precisão conhecida', { exact: true }).selectOption('UNKNOWN');
  await page.getByRole('button', { name: 'Salvar visualização' }).click();
  await expect(page.locator('.form-feedback')).toContainText('Não foi possível confirmar o resultado');
  expect(posts).toHaveLength(1);
  await page.getByRole('button', { name: 'Salvar visualização' }).click();
  await expect(page).toHaveURL('/app/movies/' + movieId); expect(posts).toHaveLength(2); expect(posts[0]).toBe(posts[1]);
});

test('deletion requires confirmation and sends the displayed version without rating or other session data', async ({ page }) => {
  await setup(page, { ...editor, eventId, form: { ...editor.form, version: '9' } }); let payload: URLSearchParams | null = null;
  await page.route('**/api/frontend/viewings/' + eventId + '/delete', route => {
    if (route.request().method() === 'GET') return route.fallback();
    payload = new URLSearchParams(route.request().postData()!); return route.fulfill({ json: { movieId } });
  });
  await page.goto('/app/viewings/' + eventId + '/delete');
  await expect(page.locator('.delete-warning')).toContainText('a avaliação e as outras sessões serão preservados');
  await expect(page.locator('.delete-warning')).toContainText('suprimidas');
  await page.getByRole('button', { name: 'Excluir visualização', exact: true }).click(); expect(payload).toBeNull();
  await page.getByRole('checkbox', { name: 'Confirmo a exclusão desta visualização.' }).check();
  await page.getByRole('button', { name: 'Excluir visualização', exact: true }).click();
  await expect(page).toHaveURL('/app/movies/' + movieId);
  expect([...(payload as unknown as URLSearchParams).entries()]).toEqual([['version', '9'], ['confirmed', 'true']]);
  await expect(page.locator('.movie-summary')).toContainText('Deslike');
});

test('detail pagination survives reload back and forward and removes old sessions during refresh', async ({ page }) => {
  const seen: string[] = [];
  await page.route('**/api/frontend/movies/' + movieId + '**', route => {
    const pageNumber = Number(new URL(route.request().url()).searchParams.get('page'));
    seen.push(String(pageNumber));
    return route.fulfill({ json: { ...detail, number: pageNumber, hasNext: pageNumber === 0, total: 27, items: pageNumber === 0 ? detail.items : [detail.items[1]] } });
  });
  await page.goto('/app/movies/' + movieId);
  await page.getByRole('link', { name: 'Próxima', exact: true }).click();
  await expect(page).toHaveURL(new RegExp('page=1$')); await expect(page.locator('.viewing-list > li')).toHaveCount(1);
  await expect(page.locator('#movie-results-title')).toBeFocused();
  await page.reload(); await expect(page.locator('.viewing-list > li')).toHaveCount(1);
  await page.goBack(); await expect(page.locator('.viewing-list > li')).toHaveCount(2);
  await page.goForward(); await expect(page.locator('.viewing-list > li')).toHaveCount(1);
  expect(seen).toContain('0'); expect(seen).toContain('1');
  await expect(page.getByRole('link', { name: /clássic/i })).toHaveCount(0);
});

test('empty missing invalid and safe recoverable errors have distinct recovery actions', async ({ page }) => {
  await setup(page); await page.route('**/api/frontend/movies/' + movieId + '**', route => route.fulfill({ json: { ...detail, total: 0, items: [] } }));
  await page.goto('/app/movies/' + movieId); await expect(page.getByRole('heading', { name: 'Nenhuma visualização registrada' })).toBeVisible();
  for (const [status, text] of [[404, 'Filme não encontrado'], [400, 'Endereço ou página inválidos'], [503, 'Não foi possível carregar o filme']] as const) {
    await page.route('**/api/frontend/movies/' + movieId + '**', route => route.fulfill({ status, json: { message: 'PRIVATE_SQL_PASSWORD' } }));
    await page.reload(); await expect(page.getByRole('heading', { name: text })).toBeVisible(); await expect(page.locator('main')).not.toContainText('PRIVATE_SQL_PASSWORD');
  }
  await page.route('**/api/frontend/movies/' + movieId + '**', route => route.fulfill({ json: detail }));
  await page.getByRole('button', { name: 'Tentar novamente' }).click(); await expect(page.locator('.viewing-list > li')).toHaveCount(2);
  await page.route('**/api/frontend/movies/new', route => route.fulfill({ status: 503, json: { message: 'PRIVATE_SQL_PASSWORD' } }));
  await page.goto('/app/movies/new'); await expect(page.getByRole('heading', { name: 'Não foi possível carregar o formulário' })).toBeVisible();
});

test('late detail responses cannot overwrite the current URL and refresh clears previous sessions', async ({ page }) => {
  await setup(page); await page.goto('/app/movies/' + movieId); await expect(page.locator('.viewing-list > li')).toHaveCount(2);
  let release!: () => void; const hold = new Promise<void>(resolve => release = resolve);
  await page.route('**/api/frontend/movies/' + movieId + '**', async route => { await hold; await route.fulfill({ json: { ...detail, movie: { ...movie, title: 'Resposta antiga' } } }).catch(() => {}); });
  await page.getByRole('button', { name: 'Atualizar dados locais' }).click();
  await expect(page.getByRole('status')).toContainText('Carregando'); await expect(page.locator('.viewing-list > li')).toHaveCount(0);
  await page.getByRole('link', { name: 'Cadastrar filme', exact: true }).click();
  await expect(page.getByLabel('Título', { exact: true })).toBeVisible(); release();
  await expect(page.locator('main')).not.toContainText('Resposta antiga');
});

test('keyboard mobile reduced motion and untrusted titles keep forms usable without horizontal overflow', async ({ page }) => {
  await setup(page, { ...editor, movie: { ...movie, title: '<img src=x onerror=alert(1)> Filme fictício ' + 'longo '.repeat(20) } });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  for (const width of [320, 375, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 }); await add(page);
    await expect(page.locator('.editor-movie h2')).toHaveText('<img src=x onerror=alert(1)> Filme fictício ' + 'longo '.repeat(20));
    await expect(page.locator('.editor-movie h2 img')).toHaveCount(0);
    await expect(page.locator('main img')).toHaveCount(1);
    await expect(page.locator('main img')).toHaveAttribute('src', '/ui/images/clapperboard.svg');
    await expect(page.locator('main img')).toHaveAttribute('alt', '');
    await page.keyboard.press('Tab'); await page.keyboard.press('Enter'); await expect(page.locator('main')).toBeFocused();
    await expect(page).toHaveURL('/app/viewings/new?movieId=' + movieId);
    await expect(page.locator('.movie-heading')).toHaveCSS('animation-name', 'none');
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
  await page.setViewportSize({ width: 375, height: 900 });
  await page.screenshot({ path: 'test-results/viewing-form-mobile.png', fullPage: true, animations: 'disabled' });
});
