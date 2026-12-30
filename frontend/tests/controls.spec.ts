import { test, expect, Page } from '@playwright/test';
import { Comparison, ModelForm, TrainingForm } from '../src/app/controls';
import { readFile } from 'node:fs/promises';
const csrf = {headerName: 'X-CSRF-TOKEN', token: 'fictional-controls-token'};
const model: ModelForm = {
  preferences: {profile: {version: 'declared-genres-v1', genres: ['Q157443', 'Q172980', 'Q188473', 'Q200092', 'Q369747', 'Q471839']}, revision: 0, options: [{id: 'Q157443', label: 'Comédia'}, {id: 'Q172980', label: 'Velho Oeste'}, {id: 'Q188473', label: 'Ação'}, {id: 'Q200092', label: 'Terror'}, {id: 'Q369747', label: 'Guerra'}, {id: 'Q471839', label: 'Ficção científica'}]},model: {state: 'ACTIVE', message: 'Modelo treinado ativo. Pesos fixos.', version: 'ridge-v5-0123456789abcdef', activatedAt: '2026-12-20T12:30:15Z', trainingCount: 6,
  validation: {count: 2, mae: 1.25, meanMae: 1.5}, test: {count: 2, mae: 2.25, meanMae: 2.5}, inUse: true},
  learning: {enabled: false, state: 'DISABLED', message: 'Aprendizado automático desativado.', version: null, updatedAt: null}, generatedAt: '2026-12-20T13:00:00Z', csrf};
const training: TrainingForm = {retainedFilms: 24, excludedCountries: 3, pendingCountries: 2,
  coverage: {personalMovies: 14, rated: 10, zeroRatings: 1, unratedViewed: 4, ratedWithoutIdentity: 1, ratedWithoutMetadata: 1, ratedWithoutFeatures: 1, missingGenres: 2, missingTypes: 12, missingDirectors: 3, staleMetadata: 2, eligibleLabels: 7, poolMovies: 12, eligibleCandidates: 3, ratingDistribution: {'0': 1, '50': 3, '90': 5, '100': 1}},
  unresolvedImports: 2, trainCount: 5, validationCount: 1, testCount: 1, blockers: [], protocol: 'film-split-v1', limitations: ['Somente nota atual, sem avaliação temporal retrospectiva.'], generatedAt: model.generatedAt, csrf};
const items = [{id: 'Q11', rawPosition: 1, title: '<script>Encontro fictício</script>', year: 1985, score: 2.5, revision: '9007199254740993', fetchedAt: model.generatedAt, expiresAt: '2026-12-21T13:00:00Z', stale: true}, {id: 'Q12', rawPosition: 2, title: 'Encontro fictício', year: 2026, score: 0, revision: '7', fetchedAt: model.generatedAt, expiresAt: '2026-12-21T13:00:00Z', stale: false}];
const comparison: Comparison = {activeStrategy: model.model.version!, model: model.model, pool: {total: 12, minimumYear: 1985, countryExclusions: { EXCLUDED_PRODUCTION_COUNTRY: 2 }, yearExclusions: { BEFORE_MIN_YEAR: 2, MISSING_YEAR: 1, CONFLICTING_METADATA: 1 }, eligible: 2, unresolved: 2, refresh: {attemptedAt: model.generatedAt, succeededAt: model.generatedAt, failed: true}, stale: true, generatedAt: model.generatedAt},
  strategies: ['Modelo em uso', 'Afinidade por conteúdo', 'Seleção geral por identificador'].map((label, i) => ({label, version: [model.model.version!, 'content-v3', 'general-id-v1'][i]!, mode: i === 0 ? 'TRAINED' : 'GENERAL', items: i === 0 ? [...items].reverse() : items, diversity: { version: 'director-2-in-10-v1', moved: 0, withheld: 0, maxPerDirector: 1, types: 0, withoutTypes: 2 }, sharedWithContent: 2, genres: 2, directors: 1, withoutGenres: 0, withoutDirectors: 1}))};
async function setup(page: Page, m = model, t = training, c = comparison): Promise<void> {
  await page.route('**/api/frontend/recommendations/**', route => {
    const path = new URL(route.request().url()).pathname;
    return route.fulfill({json: path.endsWith('/model') ? m : path.endsWith('/training') ? t : c});
  });
}
const artifact = {name: 'model.json', mimeType: 'application/json', buffer: Buffer.from('{"fixture":true}')};
async function files(page: Page): Promise<void> {
  await page.getByLabel('Modelo privado').setInputFiles(artifact);
  await page.getByLabel('Checksum').setInputFiles({name: 'model.json.sha256', mimeType: 'text/plain', buffer: Buffer.from('a'.repeat(64) + '  model.json\n')});
  await page.getByLabel('Revisei os dados pessoais').check();
}

test('model reads only local state under strict CSP and reveals honest offline metrics without mutations', async ({page}) => {
  const posts: string[] = [], errors: string[] = []; page.on('request', r => {if (r.method() === 'POST') posts.push(r.url());}); page.on('pageerror', e => errors.push(e.message));
  await page.addInitScript(() => { (window as unknown as {violations: string[]}).violations = []; document.addEventListener('securitypolicyviolation', e => (window as unknown as {violations: string[]}).violations.push(e.violatedDirective)); });
  await setup(page); await page.goto('/app/recommendations/model');
  await expect(page.locator('.control-state')).toContainText('ACTIVE'); await expect(page.locator('app-model-evaluation table')).toContainText('1,2500');
  await expect(page.locator('main')).toContainText('sem comprovar melhor descoberta');
  await expect(page.locator('app-model-evaluation')).toContainText('dos gêneros declarados');
  await page.getByRole('button', {name: 'Reler dados locais', exact: true}).click(); await page.reload();
  await expect(page.getByRole('heading', {name: 'Modelo de recomendações', exact: true})).toBeVisible();
  expect(posts).toEqual([]); expect(errors).toEqual([]); expect(await page.evaluate(() => (window as unknown as {violations: string[]}).violations)).toEqual([]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  await page.screenshot({path: 'test-results/controls-model-desktop.png', fullPage: true, animations: 'disabled'});
});

for (const state of ['ABSENT', 'STALE', 'INVALID', 'UPDATING']) test(`model state ${state} preserves explicit use and available controls`, async ({page}) => {
  const m = {...model, model: {...model.model, state, inUse: state === 'UPDATING', version: state === 'ABSENT' || state === 'INVALID' ? null : model.model.version}, learning: {...model.learning, enabled: state === 'UPDATING', state: state === 'UPDATING' ? 'TRAINING' : 'DISABLED'}};
  await setup(page, m); await page.goto('/app/recommendations/model'); await expect(page.locator('.control-state')).toContainText(state);
  await expect(page.getByRole('button', {name: 'Desativar e usar baseline'})).toHaveCount(state === 'ABSENT' ? 0 : 1);
  await expect(page.getByRole('button', {name: 'Validar e ativar modelo'})).toHaveCount(state === 'UPDATING' ? 0 : 1);
});

test('automatic model reports all labels and no independent quality metric', async ({page}) => {
  await setup(page, {...model, model: {...model.model, validation: null, test: null}, learning: {...model.learning, enabled: true, state: 'READY', message: 'Atualizado automaticamente.'}});
  await page.goto('/app/recommendations/model'); await expect(page.locator('main')).toContainText('não possui avaliação independente');
  await expect(page.locator('app-model-evaluation table')).toHaveCount(0); await expect(page.getByRole('button', {name: 'Ativar aprendizado automático', exact: true})).toHaveCount(0);
});

test('automatic consent and deactivation require their own confirmation and post once with session CSRF', async ({page}) => {
  await setup(page); const posts: string[] = [];
  await page.route('**/api/frontend/recommendations/model/*', route => {
    expect(route.request().headers()['x-csrf-token']).toBe(csrf.token); expect(new URLSearchParams(route.request().postData()!).get('confirmed')).toBe('true'); posts.push(route.request().url());
    return route.fulfill({json: {saved: true}});
  });
  await page.goto('/app/recommendations/model'); await page.getByRole('button', {name: 'Ativar aprendizado automático', exact: true}).click(); expect(posts).toHaveLength(0);
  await page.getByLabel('Confirmo o uso das minhas notas').check(); await page.getByRole('button', {name: 'Ativar aprendizado automático', exact: true}).click();
  await expect(page.locator('.form-feedback')).toContainText('Aprendizado automático ativado');
  await expect(page.getByLabel('Confirmo o uso das minhas notas')).not.toBeChecked();
  await page.getByRole('button', {name: 'Desativar e usar baseline'}).click(); expect(posts).toHaveLength(1);
  await page.getByLabel('Confirmo a desativação').check(); await page.getByRole('button', {name: 'Desativar e usar baseline'}).click();
  await expect(page.locator('.form-feedback')).toContainText('desativados'); expect(posts).toHaveLength(2);
});

test('artifact upload keeps exact files and review with one multipart post while pending', async ({page}) => {
  await setup(page); let calls = 0; let release!: () => void; const hold = new Promise<void>(r => release = r);
  await page.route('**/api/frontend/recommendations/model/activate', async route => {
    calls++; expect(route.request().headers()['x-csrf-token']).toBe(csrf.token); const body = route.request().postData()!;
    expect(body).toContain('filename="model.json"'); expect(body).toContain('name="reviewed"'); expect(body).toContain('{"fixture":true}'); await hold;
    return route.fulfill({json: {saved: true}});
  });
  await page.goto('/app/recommendations/model'); await files(page); await page.getByRole('button', {name: 'Validar e ativar modelo'}).click({clickCount: 2});
  await expect(page.getByRole('button', {name: 'Validar e ativar modelo'})).toBeDisabled(); await expect(page.getByText('Solicitação em andamento… Aguarde o resultado antes de repetir a ação.', {exact: true})).toBeVisible(); expect(calls).toBe(1); release();
  await expect(page.locator('.form-feedback')).toContainText('validado e ativado'); await expect(page.getByLabel('Modelo privado')).toHaveValue('');
});

for (const status of [403, 409, 503]) test(`activation HTTP ${status} never replays and requires explicit state reread`, async ({page}) => {
  await setup(page); let calls = 0;
  await page.route('**/api/frontend/recommendations/model/activate', route => {calls++; return route.fulfill({status, json: {message: status === 409 ? 'Dados mudaram; modelo anterior preservado.' : 'secret /private/path'}});});
  await page.goto('/app/recommendations/model'); await files(page); await page.getByRole('button', {name: 'Validar e ativar modelo'}).click();
  await expect(page.locator('.form-feedback')).toBeFocused(); await expect(page.locator('.form-feedback')).not.toContainText('secret');
  await expect(page.getByLabel('Modelo privado')).toHaveValue(/model.json/); await expect(page.getByRole('button', {name: 'Validar e ativar modelo'})).toBeDisabled();
  await page.getByRole('button', {name: 'Conferir estado atual e recarregar'}).click();
  await expect(page.getByLabel('Modelo privado')).toHaveValue(''); await expect(page.getByLabel('Revisei os dados pessoais')).not.toBeChecked(); expect(calls).toBe(1);
});

test('correctable activation errors preserve files and review while network uncertainty blocks replay', async ({page}) => {
  await setup(page); let calls = 0;
  await page.route('**/api/frontend/recommendations/model/activate', route => ++calls === 1 ? route.fulfill({status: 422, json: {message: 'Checksum inválido.'}}) : route.abort('failed'));
  await page.goto('/app/recommendations/model'); await files(page); await page.getByRole('button', {name: 'Validar e ativar modelo'}).click();
  await expect(page.locator('.form-feedback')).toContainText('Checksum inválido'); await expect(page.getByLabel('Revisei os dados pessoais')).toBeChecked();
  await expect(page.getByLabel('Modelo privado')).toHaveValue(/model.json/); await page.getByRole('button', {name: 'Validar e ativar modelo'}).click();
  await expect(page.locator('.form-feedback')).toContainText('Não foi possível confirmar o resultado'); await expect(page.getByRole('button', {name: 'Validar e ativar modelo'})).toBeDisabled(); expect(calls).toBe(2);
});

test('coverage distinguishes zero missing labels blockers and downloads a fresh private snapshot explicitly', async ({page}) => {
  await setup(page, model, {...training, blockers: ['Notas insuficientes para separar as obras.']}); let calls = 0;
  await page.route('**/api/frontend/recommendations/training/snapshot', route => {
    calls++; expect(route.request().headers()['x-csrf-token']).toBe(csrf.token);
    return route.fulfill({json: {format: 'recommender-dataset/v4', fixture: 'fresh-private'}, headers: {'Content-Disposition': 'attachment; filename="recommender-dataset-' + 'a'.repeat(64) + '.json"'}});
  });
  await page.goto('/app/recommendations/training'); await expect(page.locator('main')).toContainText('Treino pessoal bloqueado');
  await expect(page.locator('.training-coverage')).toContainText('Excluídos por participação da Índia · 3');
  await page.getByText('Distribuição das notas atuais', {exact: true}).click(); await expect(page.locator('.control-details tbody th')).toHaveText(['0,0', '5,0', '9,0', '10,0']);
  await page.screenshot({path: 'test-results/controls-training-desktop.png', fullPage: true, animations: 'disabled'});
  expect(calls).toBe(0); const pending = page.waitForEvent('download'); await page.getByRole('button', {name: 'Baixar snapshot privado'}).click();
  const downloaded = await pending; expect(downloaded.suggestedFilename()).toBe('recommender-dataset-' + 'a'.repeat(64) + '.json');
  expect(JSON.parse(await readFile((await downloaded.path())!, 'utf8')).fixture).toBe('fresh-private'); expect(calls).toBe(1);
});

test('comparison preserves Java order identities exact revisions and descriptive metrics without actions', async ({page}) => {
  await setup(page); await page.goto('/app/recommendations/comparison');
  await expect(page.locator('.control-state')).toContainText('lançamento original confirmado a partir de 1985');
  await expect(page.locator('.control-state')).toContainText('1 filme sem ano confirmado');
  await expect(page.locator('.control-state')).toContainText('2 filmes excluídos por esse critério');
  await expect(page.locator('.comparison-strategy').first().locator('li h3')).toHaveText(['Encontro fictício (2026)', '<script>Encontro fictício</script> (1985)']);
  await expect(page.locator('.comparison-strategy').first()).toContainText('9007199254740993');
  await expect(page.locator('.comparison-strategy').last()).not.toContainText('Score desta estratégia');
  await expect(page.locator('.control-state')).toContainText('conjunto anterior foi preservado'); await expect(page.locator('main')).toContainText('sem subtrair scores');
  await expect(page.getByRole('table', {name: 'Composição das listas sobre os mesmos candidatos'})).toBeVisible();
  await page.screenshot({path: 'test-results/controls-comparison-desktop.png', fullPage: true, animations: 'disabled'});
});

test('comparison empty state and absent artifact never invent quality measures', async ({page}) => {
  await setup(page, model, training, {...comparison, model: null, pool: {...comparison.pool, eligible: 0, refresh: null}, strategies: []});
  await page.goto('/app/recommendations/comparison'); await expect(page.getByRole('heading', {name: 'Não há candidatos elegíveis para comparar'})).toBeVisible();
  await expect(page.locator('main')).toContainText('Não há métricas de um artefato válido'); await expect(page.locator('table')).toHaveCount(0);
});

test('controls preserve URLs reload back forward and cancel obsolete reads and mutations', async ({page}) => {
  await setup(page); let release!: () => void; const hold = new Promise<void>(r => release = r);
  await page.route('**/api/frontend/recommendations/model/automatic', async route => {await hold; await route.fulfill({json: {saved: true}}).catch(() => {});});
  await page.goto('/app/recommendations/model'); await page.getByLabel('Confirmo o uso das minhas notas').check(); await page.getByRole('button', {name: 'Ativar aprendizado automático', exact: true}).click();
  await page.getByRole('link', {name: 'Dados para treino', exact: true}).click(); release();
  await expect(page).toHaveURL('/app/recommendations/training'); await expect(page.locator('.form-feedback')).toHaveCount(0);
  await page.goBack(); await expect(page.getByRole('heading', {name: 'Modelo de recomendações', exact: true})).toBeVisible();
  await page.goForward(); await page.reload(); await expect(page.getByRole('heading', {name: 'Dados para treino', exact: true})).toBeVisible();
});

test('controls read failure can recover and a late read cannot replace a newer route', async ({page}) => {
  await setup(page); await page.route('**/api/frontend/recommendations/model', route => route.fulfill({status: 503, json: {}}));
  await page.goto('/app/recommendations/model'); await expect(page.getByRole('heading', {name: 'Não foi possível ler os controles'})).toBeVisible();
  await page.unroute('**/api/frontend/recommendations/model'); await page.getByRole('button', {name: 'Tentar novamente', exact: true}).click();
  await expect(page.getByLabel('Confirmo o uso das minhas notas')).toBeVisible();
  let release!: () => void; const hold = new Promise<void>(r => release = r);
  await page.route('**/api/frontend/recommendations/model', async route => {await hold; await route.fulfill({json: model}).catch(() => {});});
  await page.reload(); await page.getByRole('link', {name: 'Dados para treino', exact: true}).click(); release();
  await expect(page.getByRole('heading', {name: 'Cobertura dos dados'})).toBeVisible(); await expect(page.getByLabel('Modelo privado')).toHaveCount(0);
});

test('all controls support 320–1440 px reduced motion keyboard and scrollable textual tables', async ({page}) => {
  await setup(page); await page.emulateMedia({reducedMotion: 'reduce'});
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({width, height: 1000});
    for (const path of ['model', 'training', 'comparison']) {
      await page.goto('/app/recommendations/' + path); await expect(page.locator('.control-section').first()).toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      expect(await page.locator('.controls-heading').evaluate(e => getComputedStyle(e).animationName)).toBe('none');
    }
  }
  await page.setViewportSize({width: 390, height: 844}); await page.screenshot({path: 'test-results/controls-comparison-mobile.png', fullPage: true, animations: 'disabled'});
  await page.goto('/app/recommendations/model'); await page.getByLabel('Confirmo o uso das minhas notas').focus(); await page.keyboard.press('Space');
  await expect(page.getByLabel('Confirmo o uso das minhas notas')).toBeChecked(); await page.keyboard.press('Tab'); await expect(page.getByRole('button', {name: 'Ativar aprendizado automático', exact: true})).toBeFocused();
});

test('declared genres save all checked values with CSRF and a revision, including an empty selection', async ({page}) => {
  const current = structuredClone(model);
  await setup(page, current);
  const selected: string[][] = [];
  await page.route('**/api/frontend/recommendations/model/preferences', async route => {
    expect(route.request().headers()['x-csrf-token']).toBe(csrf.token);
    const fields = new URLSearchParams(route.request().postData()!);
    expect(fields.get('revision')).toBe(String(current.preferences.revision));
    const genres = fields.getAll('genres'); selected.push(genres);
    current.preferences.profile.genres = genres; current.preferences.revision++;
    return route.fulfill({json: {saved: true}});
  });
  await page.goto('/app/recommendations/model');
  const group = page.getByRole('group', {name: 'Gêneros para suas sugestões'});
  await expect(group.getByRole('checkbox', {checked: true})).toHaveCount(6);
  await group.getByLabel('Ação', {exact: true}).uncheck();
  await group.getByRole('button', {name: 'Salvar preferências'}).click();
  await expect(page.locator('.form-feedback')).toContainText('Preferências salvas');
  expect(selected[0]).toEqual(['Q157443', 'Q172980', 'Q200092', 'Q369747', 'Q471839']);
  await expect(group.getByLabel('Ação', {exact: true})).not.toBeChecked();
  for (const box of await group.getByRole('checkbox').all()) await box.uncheck();
  await group.getByRole('button', {name: 'Salvar preferências'}).click();
  await expect(group.getByRole('checkbox', {checked: true})).toHaveCount(0);
  expect(selected[1]).toEqual([]);
  await expect(page.getByLabel('Confirmo o uso das minhas notas')).not.toBeChecked();
});

test('a preference conflict preserves the choices and requires a fresh read before resubmission', async ({page}) => {
  await setup(page);
  let posts = 0;
  await page.route('**/api/frontend/recommendations/model/preferences', route => {
    posts++; return route.fulfill({status: 409, json: {message: 'As preferências mudaram em outra aba. Releia os dados antes de salvar.'}});
  });
  await page.goto('/app/recommendations/model');
  await page.getByLabel('Comédia', {exact: true}).uncheck();
  await page.getByRole('button', {name: 'Salvar preferências'}).click();
  await expect(page.locator('.form-feedback')).toContainText('outra aba');
  await expect(page.getByRole('button', {name: 'Salvar preferências'})).toBeDisabled();
  await expect(page.getByLabel('Comédia', {exact: true})).not.toBeChecked();
  expect(posts).toBe(1);
  await page.getByRole('button', {name: 'Conferir estado atual e recarregar'}).click();
  await expect(page.getByLabel('Comédia', {exact: true})).toBeChecked();
  await expect(page.getByRole('button', {name: 'Salvar preferências'})).toBeEnabled();
});
