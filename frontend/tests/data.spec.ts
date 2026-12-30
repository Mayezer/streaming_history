import { test, expect, Page } from '@playwright/test';
import { DataForm } from '../src/app/controls';
import { readFile } from 'node:fs/promises';
const csrf = {headerName: 'X-CSRF-TOKEN', token: 'fictional-data-token'};
const scope = {partial: true, retained: 2, excluded: 1, pending: 3} as const;
const preview: NonNullable<DataForm['preview']> = {scope, token: 'current-preview-fictional-uuid', exportedAt: '2026-12-20T12:30:15Z', expiresAt: '2026-12-20T12:40:15Z', collections: [{name: 'movie', count: 2}, {name: 'viewing_event', count: 7}, {name: 'personal_rating', count: 1}, {name: 'source_record', count: 3}]};
const upload = {name: 'private.json', mimeType: 'application/json', buffer: Buffer.from('{"fictional":"private-export"}')};
async function setup(page: Page, current: DataForm['preview'] = null): Promise<void> {
  await page.route('**/api/frontend/data', route => route.fulfill({json: {preview: current, scope, csrf}}));
}

test('data opening reload and preview only read local session without mutations and respect CSP', async ({page}) => {
  const posts: string[] = [], errors: string[] = []; page.on('request', r => {if (r.method() === 'POST') posts.push(r.url());}); page.on('pageerror', e => errors.push(e.message));
  await page.addInitScript(() => { (window as unknown as {violations: string[]}).violations = []; document.addEventListener('securitypolicyviolation', e => (window as unknown as {violations: string[]}).violations.push(e.violatedDirective)); });
  await setup(page, preview); await page.goto('/app/data'); await expect(page.locator('.secondary-nav a.active')).toContainText('Controle de dados');
  await page.getByRole('link', {name: 'Reabrir prévia atual da sessão'}).click(); await expect(page).toHaveURL('/app/data/restore');
  await expect(page.getByRole('heading', {name: 'Nenhum registro foi gravado'})).toBeVisible(); await page.reload();
  await page.getByRole('button', {name: 'Reler dados locais', exact: true}).click();
  await expect(page.getByRole('row', {name: 'Visualizações 7', exact: true})).toBeVisible();
  await expect(page.getByRole('row', {name: 'Recibos de procedência 3', exact: true})).toBeVisible();
  expect(posts).toEqual([]); expect(errors).toEqual([]); expect(await page.evaluate(() => (window as unknown as {violations: string[]}).violations)).toEqual([]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  await page.screenshot({path: 'test-results/data-preview-desktop.png', fullPage: true, animations: 'disabled'});
});

test('legacy restoration distinguishes unfiltered files from the current download', async ({page}) => {
  await setup(page, {...preview, scope: null}); await page.goto('/app/data/restore');
  await expect(page.locator('.data-preview-state')).toContainText('Arquivo v1 anterior ao filtro por país');
  await expect(page.locator('.data-confirmation')).toContainText('retomada explícita');
});

test('personal export downloads exact private bytes only after explicit action', async ({page}) => {
  await setup(page); let calls = 0;
  await page.route('**/api/frontend/data/export', route => {calls++; return route.fulfill({json: {format: 'streaming-history-export/v2', fictional: 'zero-and-precisions'}});});
  await page.goto('/app/data'); expect(calls).toBe(0);
  await expect(page.locator('.data-export')).toContainText('Esta cópia é parcial.');
  await expect(page.locator('.data-export')).toContainText('Filmes incluídos · 2');
  await expect(page.locator('.data-export')).toContainText('Excluídos por participação da Índia · 1');
  await expect(page.locator('.data-export')).toContainText('País de produção pendente · 3');
  const pending = page.waitForEvent('download'); await page.getByRole('button', {name: 'Baixar exportação pessoal'}).click();
  const downloaded = await pending; expect(downloaded.suggestedFilename()).toBe('streaming-history-export-v2.json');
  expect(JSON.parse(await readFile((await downloaded.path())!, 'utf8')).fictional).toBe('zero-and-precisions'); expect(calls).toBe(1);
  await expect(page.locator('.form-feedback')).toContainText('Download solicitado');
});

test('multipart validation uses session CSRF and opens current preview without restoring', async ({page}) => {
  let current: DataForm['preview'] = null, calls = 0; await setup(page);
  await page.route('**/api/frontend/data', route => route.fulfill({json: {preview: current, scope, csrf}}));
  await page.route('**/api/frontend/data/restore/validate', route => {
    calls++; expect(route.request().headers()['x-csrf-token']).toBe(csrf.token); expect(route.request().url()).not.toContain('csrf'); expect(route.request().postData()).toContain('private-export');
    current = preview; return route.fulfill({json: {preview, csrf}});
  });
  await page.goto('/app/data'); await page.getByLabel('Exportação JSON pessoal').setInputFiles(upload);
  await page.getByRole('button', {name: 'Validar e ver prévia'}).click(); await expect(page).toHaveURL('/app/data/restore');
  await expect(page.getByRole('heading', {name: 'Nenhum registro foi gravado'})).toBeVisible(); await expect(page.getByLabel('Confirmo a restauração')).not.toBeChecked(); expect(calls).toBe(1);
  await page.goBack(); await expect(page.getByLabel('Exportação JSON pessoal')).toHaveValue(''); await page.goForward();
  await expect(page.getByRole('heading', {name: 'Prévia da restauração', exact: true})).toBeVisible();
});

test('current preview confirmation posts exact opaque token once with explicit consent and shows only confirmed success', async ({page}) => {
  await setup(page, preview); let calls = 0; let release!: () => void; const hold = new Promise<void>(r => release = r);
  await page.route('**/api/frontend/data/restore/confirm', async route => {
    calls++; const body = new URLSearchParams(route.request().postData()!); expect(body.get('previewToken')).toBe(preview.token); expect(body.get('confirmed')).toBe('true'); expect(body.has('file')).toBe(false);
    expect(route.request().headers()['x-csrf-token']).toBe(csrf.token); await hold; return route.fulfill({json: {saved: true}});
  });
  await page.goto('/app/data/restore'); await page.getByRole('button', {name: 'Confirmar restauração', exact: true}).click(); expect(calls).toBe(0);
  await page.getByLabel('Confirmo a restauração').check(); await page.getByRole('button', {name: 'Confirmar restauração', exact: true}).click({clickCount: 2});
  await expect(page.getByRole('button', {name: 'Confirmar restauração', exact: true})).toBeDisabled(); await expect(page.getByText('Solicitação em andamento… Aguarde o resultado antes de repetir a ação.', {exact: true})).toBeVisible(); expect(calls).toBe(1); release();
  await expect(page.locator('.form-feedback')).toContainText('Restauração concluída'); await expect(page.getByRole('button', {name: 'Confirmar restauração', exact: true})).toHaveCount(0);
});

for (const status of [403, 409, 503]) test(`restore HTTP ${status} blocks replay preserves confirmation and requires local reread`, async ({page}) => {
  await setup(page, preview); let calls = 0;
  await page.route('**/api/frontend/data/restore/confirm', route => {calls++; return route.fulfill({status, json: {message: status === 409 ? 'O destino não está vazio.' : 'secret /private/path'}});});
  await page.goto('/app/data/restore'); await page.getByLabel('Confirmo a restauração').check(); await page.getByRole('button', {name: 'Confirmar restauração', exact: true}).click();
  await expect(page.locator('.form-feedback')).toBeFocused(); await expect(page.locator('.form-feedback')).not.toContainText('secret');
  await expect(page.getByLabel('Confirmo a restauração')).toBeChecked(); await expect(page.getByRole('button', {name: 'Confirmar restauração', exact: true})).toBeDisabled();
  await setup(page, null); await page.getByRole('button', {name: 'Conferir estado atual e recarregar'}).click(); await expect(page.getByRole('heading', {name: 'Não há prévia válida nesta sessão'})).toBeVisible(); expect(calls).toBe(1);
});

for (const status of [422, 413]) test(`invalid upload HTTP ${status} preserves selected file and permits correction without submitting a stale preview`, async ({page}) => {
  await setup(page); let calls = 0;
  await page.route('**/api/frontend/data/restore/validate', route => {calls++; return route.fulfill({status, json: {message: 'Exportação inválida ou incompatível.'}});});
  await page.goto('/app/data'); await page.getByLabel('Exportação JSON pessoal').setInputFiles(upload); await page.getByRole('button', {name: 'Validar e ver prévia'}).click();
  await expect(page.locator('.form-feedback')).toContainText('Exportação inválida'); await expect(page.getByLabel('Exportação JSON pessoal')).toHaveValue(/private.json/);
  await expect(page.getByRole('button', {name: 'Validar e ver prévia'})).toBeEnabled(); await expect(page.getByRole('button', {name: 'Confirmar restauração', exact: true})).toHaveCount(0); expect(calls).toBe(1);
});

test('upload pending rejects duplicate sends and cancels late validation when leaving the screen', async ({page}) => {
  await setup(page, null); let calls = 0; let release!: () => void; const hold = new Promise<void>(r => release = r);
  await page.route('**/api/frontend/data/restore/validate', async route => {calls++; await hold; await route.fulfill({json: {preview, csrf}}).catch(() => {});});
  await page.goto('/app/data'); await page.getByLabel('Exportação JSON pessoal').setInputFiles(upload); await page.getByRole('button', {name: 'Validar e ver prévia'}).click({clickCount: 2});
  await expect(page.getByRole('button', {name: 'Validar e ver prévia'})).toBeDisabled(); expect(calls).toBe(1);
  await page.getByRole('link', {name: 'Início', exact: true}).click(); release(); await expect(page).toHaveURL('/app/');
  await expect(page.getByRole('heading', {name: 'Prévia da restauração', exact: true})).toHaveCount(0);
});

test('uncertain restore never claims completion or retries automatically', async ({page}) => {
  await setup(page, preview); let calls = 0;
  await page.route('**/api/frontend/data/restore/confirm', route => {calls++; return route.abort('failed');});
  await page.goto('/app/data/restore'); await page.getByLabel('Confirmo a restauração').check(); await page.getByRole('button', {name: 'Confirmar restauração', exact: true}).click();
  await expect(page.locator('.form-feedback')).toContainText('Não foi possível confirmar o resultado'); await expect(page.locator('main')).not.toContainText('Restauração concluída');
  await expect(page.getByRole('button', {name: 'Confirmar restauração', exact: true})).toBeDisabled(); expect(calls).toBe(1);
});

test('download validation error parses Blob error safely and remains correctable', async ({page}) => {
  await setup(page); await page.route('**/api/frontend/data/export', route => route.fulfill({status: 422, json: {message: 'A exportação excede o limite portátil.'}}));
  await page.goto('/app/data'); await page.getByRole('button', {name: 'Baixar exportação pessoal'}).click(); await expect(page.locator('.form-feedback')).toContainText('excede o limite portátil');
  await expect(page.getByRole('button', {name: 'Baixar exportação pessoal'})).toBeEnabled();
});

test('missing preview and read failure provide explicit recovery', async ({page}) => {
  await setup(page); await page.goto('/app/data/restore'); await expect(page.getByRole('heading', {name: 'Não há prévia válida nesta sessão'})).toBeVisible();
  await page.getByRole('link', {name: 'Selecionar exportação pessoal'}).click(); await expect(page).toHaveURL('/app/data');
  await page.route('**/api/frontend/data', route => route.fulfill({status: 503, json: {}})); await page.reload(); await expect(page.getByRole('heading', {name: 'Não foi possível ler o controle de dados'})).toBeVisible();
  await page.unroute('**/api/frontend/data'); await setup(page); await page.getByRole('button', {name: 'Tentar novamente', exact: true}).click(); await expect(page.getByLabel('Exportação JSON pessoal')).toBeVisible();
});

test('data controls fit 320–1440 px and support reduced motion and keyboard confirmation', async ({page}) => {
  await setup(page, preview); await page.emulateMedia({reducedMotion: 'reduce'});
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({width, height: 1000});
    for (const path of ['/app/data', '/app/data/restore']) {
      await page.goto(path); await expect(page.locator('.control-section').first()).toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    }
  }
  await page.setViewportSize({width: 390, height: 844}); await page.screenshot({path: 'test-results/data-preview-mobile.png', fullPage: true, animations: 'disabled'});
  await page.getByLabel('Confirmo a restauração').focus(); await page.keyboard.press('Space'); await expect(page.getByLabel('Confirmo a restauração')).toBeChecked();
  await page.keyboard.press('Tab'); await expect(page.getByRole('button', {name: 'Confirmar restauração', exact: true})).toBeFocused();
});
