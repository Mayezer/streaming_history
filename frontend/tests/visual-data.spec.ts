import { expect, test, type Page } from '@playwright/test';
import type { DataForm } from '../src/app/controls';

const csrf = { headerName: 'X-CSRF-TOKEN', token: 'fictional-visual-data' };
const collections = [
  ['movie', 'Filmes', 2], ['platform', 'Plataformas', 0], ['catalog_metadata', 'Metadados associados', 2],
  ['movie_external_identity', 'Identidades externas', 2], ['viewing_command', 'Comandos de visualização', 7],
  ['viewing_event', 'Visualizações', 7], ['personal_rating', 'Avaliações pessoais', 1],
  ['recommendation_feedback', 'Desinteresses', 0], ['import_scope', 'Perfis de importação', 1],
  ['import_batch', 'Lotes de importação', 2], ['source_record', 'Recibos de procedência', 3],
  ['import_item', 'Registros de importação', 100000], ['recommendation_interest', 'Interesses', 0],
] as const;
const scope = { partial: true, retained: 2, excluded: 3, pending: 1 } as const;
const preview: NonNullable<DataForm['preview']> = {
  scope, token: 'opaque-fictional-token-not-for-display', exportedAt: '2026-12-20T23:59:15Z', expiresAt: '2026-12-21T00:09:15Z',
  collections: collections.map(([name, , count]) => ({ name, count })),
};
const widths = [320, 390, 768, 1024, 1440, 1920];
async function setup(page: Page, current: DataForm['preview'] = preview) {
  const observed = { reads: [] as string[], writes: [] as string[], external: [] as string[], errors: [] as string[] };
  page.on('pageerror', e => observed.errors.push(e.message));
  page.on('request', r => {
    const url = new URL(r.url());
    if (url.origin !== 'http://127.0.0.1:4173') observed.external.push(r.url());
    if (r.method() !== 'GET') observed.writes.push(url.pathname);
    else if (url.pathname.startsWith('/api/frontend/')) observed.reads.push(url.pathname);
  });
  await page.addInitScript(() => {
    (window as any).violations = [];
    document.addEventListener('securitypolicyviolation', e => (window as any).violations.push(e.violatedDirective));
  });
  await page.route('**/api/frontend/data', route => route.fulfill({ json: { preview: current, scope, csrf } }));
  return observed;
}
async function passive(page: Page, observed: Awaited<ReturnType<typeof setup>>, reads: number) {
  expect(observed.reads).toEqual(Array(reads).fill('/api/frontend/data'));
  expect(observed.writes).toEqual([]); expect(observed.external).toEqual([]); expect(observed.errors).toEqual([]);
  expect(await page.evaluate(() => (window as any).violations)).toEqual([]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
}
async function fits(page: Page) {
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  for (const selector of ['app-data .button', 'app-data input[type=file]', 'app-data .editor-check', 'app-data .control-resume a']) {
    for (const target of await page.locator(selector).all()) {
      const box = (await target.boundingBox())!;
      expect(Math.round(box.height * 1000) / 1000, selector).toBeGreaterThanOrEqual(44);
      expect(box.x, selector).toBeGreaterThanOrEqual(0);
      expect(box.x + box.width, selector).toBeLessThanOrEqual((await page.viewportSize())!.width);
    }
  }
}
async function capture(page: Page, name: string) {
  await page.evaluate(() => scrollTo(0, 0));
  await page.screenshot({ path: `test-results/visual-data/${name}.png`, fullPage: true, animations: 'disabled' });
}

for (const mode of ['export', 'preview']) test(`data ${mode} has readable content and deliberate actions at six widths`, async ({ page }) => {
  const observed = await setup(page); await page.emulateMedia({ reducedMotion: 'reduce' });
  for (const width of widths) {
    await page.setViewportSize({ width, height: 1000 }); await page.goto(mode === 'export' ? '/app/data' : '/app/data/restore');
    await expect(page.getByRole('button', { name: 'Reler dados locais', exact: true })).toBeEnabled();
    await page.evaluate(() => document.fonts.ready); await fits(page);
    if (mode === 'export') {
      await expect(page.getByRole('group', { name: 'Sua cópia privada' })).toContainText('JSON UTF-8 v2');
      await expect(page.locator('.data-file-facts dd')).toHaveText(['JSON UTF-8 v2', '50 MB', '100 mil registros']);
      await expect(page.locator('.data-export')).toContainText('arquivos originais');
      await expect(page.locator('.data-backup')).toContainText('Um volume Docker não é backup.');
      await expect(page.getByLabel('Exportação JSON pessoal')).toHaveAttribute('aria-describedby', 'restore-file-help');
      await expect(page.getByRole('button', { name: 'Confirmar restauração', exact: true })).toHaveCount(0);
    } else {
      await expect(page.locator('.restore-counts tbody th')).toHaveText(collections.map(([, label]) => label));
      await expect(page.locator('.restore-counts tbody td')).toHaveText(collections.map(([, , count]) => String(count)));
      await expect(page.getByLabel('Confirmo a restauração')).not.toBeChecked();
      await expect(page.locator('.data-preview-state')).toContainText('não confirma que a instalação esteja vazia');
      await expect(page.locator('.data-preview-state')).toContainText('Exportação parcial v2');
      await expect(page.locator('.data-preview-state')).toContainText('País de produção pendente · 1');
      await expect(page.locator('.data-confirmation')).toContainText('recibos vinculados');
      await expect(page.locator('app-data')).not.toContainText(preview.token);
    }
    if (width >= 1440) {
      const left = (await page.locator(mode === 'export' ? '.data-action-copy' : '.data-preview-state').first().boundingBox())!;
      const right = (await page.locator('.data-lens').boundingBox())!;
      expect(Math.abs(left.y - right.y)).toBeLessThan(2); expect(right.x).toBeGreaterThan(left.x + left.width);
    }
    await capture(page, `${mode}-${width}`);
  }
  await passive(page, observed, 6);
});

test('preview preserves literal unknown collection names zero counts order and UTC dates', async ({ page }) => {
  const literal = '<img src=x onerror=alert(1)> coleção ' + 'muitoextensa'.repeat(20);
  const current = { ...preview, collections: [{ name: literal, count: 0 }, ...preview.collections].reverse() };
  const observed = await setup(page, current); await page.setViewportSize({ width: 320, height: 700 });
  await page.goto('/app/data/restore');
  await expect(page.locator('.restore-counts tbody tr').last().locator('th')).toHaveText(literal);
  await expect(page.locator('.restore-counts tbody tr').last().locator('td')).toHaveText('0');
  await expect(page.locator('.restore-counts img')).toHaveCount(0);
  await expect(page.locator('.data-file-facts time')).toHaveText(['20/12/2026 23:59:15', '21/12/2026 00:09:15']);
  await expect(page.locator('.data-file-facts time').last()).toHaveAttribute('datetime', preview.expiresAt);
  await expect(page.locator('.restore-counts caption')).toContainText('recibos não são contagens de sessões');
  await fits(page); await passive(page, observed, 1);
});

test('data glass and header respond to dynamic preferences and opaque fallback', async ({ page }) => {
  const observed = await setup(page); const cdp = await page.context().newCDPSession(page);
  await page.goto('/app/data'); const lens = page.locator('.data-lens');
  await expect(lens).toHaveCSS('backdrop-filter', 'blur(12px)');
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-transparency', value: 'reduce' }, { name: 'prefers-reduced-motion', value: 'reduce' }] });
  await expect(lens).toHaveCSS('backdrop-filter', 'none'); await expect(lens).toHaveCSS('box-shadow', 'none');
  await expect(lens).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await expect(page.locator('.controls-heading')).toHaveCSS('animation-name', 'none');
  await cdp.send('Emulation.setEmulatedMedia', { features: [] });
  await expect(lens).toHaveCSS('backdrop-filter', 'blur(12px)');
  await page.evaluate(() => {
    for (const sheet of Array.from(document.styleSheets)) {
      for (let i = sheet.cssRules.length - 1; i >= 0; i--) {
        const rule = sheet.cssRules[i];
        if (rule instanceof CSSSupportsRule && rule.conditionText.includes('backdrop-filter')) sheet.deleteRule(i);
      }
    }
  });
  await expect(lens).toHaveCSS('backdrop-filter', 'none'); await expect(lens).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await passive(page, observed, 1);
});

test('data keyboard reaches file preview link and confirmation above the short mobile dock', async ({ page }) => {
  const observed = await setup(page); await page.setViewportSize({ width: 320, height: 560 });
  await page.emulateMedia({ reducedMotion: 'reduce', forcedColors: 'active' });
  await page.goto('/app/data'); const file = page.getByLabel('Exportação JSON pessoal'); await file.focus();
  await page.keyboard.press('Tab'); await expect(page.getByRole('button', { name: 'Validar e ver prévia' })).toBeFocused();
  await page.keyboard.press('Tab'); const reopen = page.getByRole('link', { name: 'Reabrir prévia atual da sessão' }); await expect(reopen).toBeFocused();
  await capture(page, 'keyboard-export-320'); await page.keyboard.press('Enter');
  const checkbox = page.getByLabel('Confirmo a restauração'); await checkbox.focus(); await page.keyboard.press('Space'); await expect(checkbox).toBeChecked();
  await page.keyboard.press('Tab'); const confirm = page.getByRole('button', { name: 'Confirmar restauração', exact: true }); await expect(confirm).toBeFocused();
  const geometry = await confirm.evaluate(el => {
    const box = el.getBoundingClientRect(), dock = document.querySelector('.main-nav')!.getBoundingClientRect();
    return { bottom: box.bottom, dockTop: dock.top, hit: el.contains(document.elementFromPoint(box.x + box.width / 2, box.y + box.height / 2)), outline: getComputedStyle(el).outlineStyle };
  });
  expect(geometry.bottom).toBeLessThan(geometry.dockTop); expect(geometry.hit).toBe(true); expect(geometry.outline).toBe('solid');
  await expect(page.locator('.data-lens')).toHaveCSS('backdrop-filter', 'none');
  await page.screenshot({ path: 'test-results/visual-data/keyboard-preview-320.png', animations: 'disabled' });
  await passive(page, observed, 2);
});

test('data remains usable without local fonts and with missing or failed preview reads', async ({ page }) => {
  const observed = await setup(page, null); await page.route('**/ui/fonts/**', route => route.abort('failed'));
  await page.setViewportSize({ width: 320, height: 700 });
  await page.goto('/app/data'); await expect(page.getByRole('button', { name: 'Baixar exportação pessoal' })).toBeVisible(); await fits(page);
  await page.goto('/app/data/restore'); await expect(page.getByRole('heading', { name: 'Não há prévia válida nesta sessão' })).toBeVisible();
  await page.getByRole('link', { name: 'Selecionar exportação pessoal' }).click();
  await expect(page.getByRole('button', { name: 'Baixar exportação pessoal' })).toBeEnabled();
  let release!: () => void; const hold = new Promise<void>(r => release = r);
  await page.route('**/api/frontend/data', async route => { await hold; await route.fulfill({ status: 503, json: {} }); });
  await page.getByRole('button', { name: 'Reler dados locais', exact: true }).click();
  await expect(page.getByRole('status')).toHaveText('Lendo dados locais…'); release();
  await expect(page.getByRole('alert')).toContainText('Não foi possível ler o controle de dados');
  await page.route('**/api/frontend/data', route => route.fulfill({ json: { preview: null, csrf } }));
  await page.getByRole('button', { name: 'Tentar novamente', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Baixar exportação pessoal' })).toBeEnabled();
  await fits(page); await passive(page, observed, 5);
});

test('data pending validation keeps context and file with no automatic confirmation after a correctable error', async ({ page }) => {
  const observed = await setup(page); let release!: () => void; const hold = new Promise<void>(r => release = r);
  await page.route('**/api/frontend/data/restore/validate', async route => {
    expect(route.request().headers()['x-csrf-token']).toBe(csrf.token);
    await hold; await route.fulfill({ status: 422, json: { message: 'Exportação incompatível. Selecione um arquivo v1.' } });
  });
  await page.setViewportSize({ width: 390, height: 700 }); await page.goto('/app/data');
  const file = page.getByLabel('Exportação JSON pessoal');
  await file.setInputFiles({ name: 'copia-pessoal.json', mimeType: 'application/json', buffer: Buffer.from('{"fixture":true}') });
  const validate = page.getByRole('button', { name: 'Validar e ver prévia' }); await validate.click();
  await expect(validate).toBeDisabled(); await expect(page.getByRole('button', { name: 'Baixar exportação pessoal' })).toBeDisabled();
  await expect(page.getByRole('status')).toHaveText('Solicitação em andamento… Aguarde o resultado antes de repetir a ação.'); release();
  await expect(page.locator('.form-feedback')).toBeFocused(); await expect(page.locator('.form-feedback')).toContainText('Exportação incompatível');
  await expect(file).toHaveValue(/copia-pessoal.json/); await expect(validate).toBeEnabled();
  expect(observed.writes).toEqual(['/api/frontend/data/restore/validate']);
  expect(observed.errors).toEqual([]); expect(observed.external).toEqual([]);
  expect(await page.evaluate(() => (window as any).violations)).toEqual([]);
  await fits(page);
});
