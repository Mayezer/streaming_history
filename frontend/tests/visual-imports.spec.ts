import { expect, test, type Page } from '@playwright/test';
import type { ImportIndex, ImportReport, ImportReview } from '../src/app/imports';

const batchId = '79000000-0000-0000-0000-000000000001';
const itemId = '79000000-0000-0000-0000-000000000002';
const movieId = '79000000-0000-0000-0000-000000000003';
const otherMovieId = '79000000-0000-0000-0000-000000000004';
const eventId = '79000000-0000-0000-0000-000000000005';
const csrf = { headerName: 'X-CSRF-TOKEN', token: 'fictional-visual-import' };
const base = '/api/frontend/imports';
const reportPath = '/app/imports/' + batchId;
const reviewPath = reportPath + '/items/' + itemId;
const batch = { id: batchId, scope: 'perfil_ficticio', format: 'netflix-viewing-history/v1', parser: 'netflix-csv/1',
  createdAt: '2026-12-01T12:30:15Z', state: 'AWAITING_REVIEW', stateLabel: 'Aguardando revisão', lastError: null,
  total: 26, waiting: 2, rejected: 1, pending: 15, added: 3, linked: 2, duplicates: 2, ignored: 1 };
const item = { id: itemId, rowNumber: 2, originalTitle: '  O encontro — título fictício  ', searchTitle: 'O encontro',
  originalDateText: '1/2/26', observedDate: '2026-01-02', state: 'PENDING_DUPLICATE', stateLabel: 'Possível sobreposição', reason: null };
const movie = { id: movieId, title: 'O encontro', year: 1927 };
const session = { id: eventId, movieId, title: movie.title, year: movie.year, date: item.observedDate,
  precision: 'INSTANT', completion: 'COMPLETED', origin: 'MANUAL', version: '9007199254740997', sources: 2,
  details: 'Instante conhecido · Hora: 20:15:37 · Deslocamento UTC em minutos: -180 · Fuso: America/Sao_Paulo · Concluído · Plataforma: Cinema' };
const receipt = { id: '79000000-0000-0000-0000-000000000006', eventId, suppressed: false, version: '9007199254740995', scope: batch.scope };
const index: ImportIndex = { batches: { items: [batch], number: 0, total: 1, hasNext: false }, scopes: [batch.scope],
  format: batch.format, maxBytes: 10485760, maxRecords: 50000, csrf };
const report: ImportReport = { batch, records: { items: [item], number: 0, total: 26, hasNext: true }, csrf };
const review: ImportReview = { batchId, item, version: '9007199254740993', receipt: null, event: null,
  receipts: { items: [{ receipt, event: session }], number: 0, total: 1, hasNext: false },
  events: { items: [session], number: 0, total: 1, hasNext: false },
  movies: { items: [movie, { id: otherMovieId, title: movie.title, year: 2026 }], number: 0, total: 2, hasNext: false },
  selectedMovie: null, title: item.searchTitle, actions: [
    { value: 'NEW', label: 'Confirmar nova sessão distinta', effect: 'Cria uma visualização Netflix com conclusão desconhecida.' },
    { value: 'LINK', label: 'Vincular a uma visualização existente', effect: 'Preserva todos os dados da sessão escolhida.' },
    { value: 'CORRECT', label: 'Corrigir entrada para nova análise', effect: 'Preserva os campos originais e não cria consumo.' },
  ], csrf };

async function setup(page: Page, options: { index?: ImportIndex; report?: ImportReport; review?: ImportReview } = {}) {
  const observed = { reads: [] as string[], writes: [] as string[], external: [] as string[], errors: [] as string[] };
  page.on('pageerror', error => observed.errors.push(error.message));
  page.on('request', request => {
    const url = new URL(request.url());
    if (url.origin !== 'http://127.0.0.1:4173') observed.external.push(request.url());
    if (request.method() !== 'GET') observed.writes.push(request.url());
    else if (url.pathname.startsWith(base)) observed.reads.push(url.pathname);
  });
  await page.addInitScript(() => {
    (window as any).violations = [];
    document.addEventListener('securitypolicyviolation', event => (window as any).violations.push(event.violatedDirective));
  });
  await page.route('**/api/frontend/imports**', route => {
    const url = new URL(route.request().url());
    const editor = options.review ?? review;
    return route.fulfill({ json: url.pathname.includes('/items/') ? {
      ...editor, selectedMovie: url.searchParams.get('movieId') === movieId ? editor.movies.items[0] : editor.selectedMovie,
    } : url.pathname === base ? options.index ?? index : options.report ?? report });
  });
  return observed;
}
async function passive(page: Page, observed: Awaited<ReturnType<typeof setup>>, reads: number) {
  expect(observed.reads).toHaveLength(reads); expect(observed.writes).toEqual([]);
  expect(observed.errors).toEqual([]); expect(observed.external).toEqual([]);
  expect(await page.evaluate(() => (window as any).violations)).toEqual([]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
}

for (const [stage, url] of [['upload', '/app/imports'], ['report', reportPath], ['review', reviewPath]]) {
  test(`${stage} retains source context and reachable controls in six responsive widths`, async ({ page }) => {
    const observed = await setup(page); await page.emulateMedia({ reducedMotion: 'reduce' });
    for (const width of [320, 390, 768, 1024, 1440, 1920]) {
      await page.setViewportSize({ width, height: 1000 }); await page.goto(url);
      await expect(page.getByRole('button', { name: 'Reler dados locais' })).toBeEnabled();
      await page.evaluate(() => document.fonts.ready);
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `${stage} ${width}`).toBe(true);
      const container = stage === 'upload' ? '.import-intake' : stage === 'report' ? '.import-report-heading' : '.import-decision';
      const children = page.locator(container).locator(':scope > *');
      const first = (await children.nth(0).boundingBox())!, second = (await children.nth(1).boundingBox())!;
      if (width > 1200) expect(first.x + first.width).toBeLessThan(second.x);
      else expect(first.y + first.height).toBeLessThanOrEqual(second.y);
      if (stage === 'report') {
        await expect(page.locator('.import-state')).toHaveCSS('color', 'rgb(198, 235, 255)');
        await expect(page.locator('.import-counts dd')).toHaveText(['26', '2', '15', '1', '3', '2', '2', '1']);
        await expect(page.locator('.import-summary')).toContainText('não a quantidade de sessões ainda existentes');
        await expect(page.locator('.source-value').first()).toHaveText(item.originalTitle);
      } else if (stage === 'review') {
        await expect(page.getByRole('heading', { name: 'O encontro (1927)', exact: true })).toBeVisible();
        await expect(page.getByRole('heading', { name: 'O encontro (2026)', exact: true })).toBeVisible();
        await expect(page.getByText('Nenhuma obra escolhida.', { exact: true })).toBeVisible();
        await expect(page.getByLabel('O que deseja fazer?')).toHaveValue('');
        for (const illustration of await page.locator('.import-movie img').all()) {
          await illustration.scrollIntoViewIfNeeded();
          await expect.poll(() => illustration.evaluate((el: HTMLImageElement) => el.complete && el.naturalWidth > 0)).toBe(true);
        }
        await page.evaluate(() => scrollTo(0, 0));
        await page.getByLabel('O que deseja fazer?').selectOption('CORRECT');
        await expect(page.getByLabel('Data corrigida', { exact: true })).toHaveValue('2026-01-02');
      } else {
        await expect(page.getByLabel('Etapas da importação')).toContainText('Confirmar cada decisão');
        await expect(page.getByLabel('Arquivo CSV')).toHaveAttribute('aria-describedby', 'file-help');
        await expect(page.locator('#file-help')).toContainText('Guarde seu CSV original');
      }
      for (const control of await page.locator('app-imports .button, app-imports input:not([type=hidden]):not([type=checkbox]), app-imports select, app-imports .editor-check').all()) {
        const b = (await control.boundingBox())!;
        expect(b.x).toBeGreaterThanOrEqual(0); expect(b.x + b.width).toBeLessThanOrEqual(width + 1);
        expect(b.height).toBeGreaterThanOrEqual(44); expect(b.width).toBeGreaterThanOrEqual(44);
      }
      await page.screenshot({ path: `test-results/visual-imports/${stage}-${width}.png`, fullPage: true, animations: 'disabled' });
    }
    await passive(page, observed, 6);
  });
}

test('long literal originals, absent dates and large counts remain complete with unavailable assets', async ({ page }) => {
  const literal = '  <img src=x onerror=alert(1)>\n' + 'Título fictício extenso '.repeat(18) + '  ';
  const raw = { ...item, originalTitle: literal, searchTitle: literal.trim(), originalDateText: '', observedDate: null };
  const largeBatch = { ...batch, scope: 'p'.repeat(100), total: 987654321, waiting: 987654300, pending: 12, rejected: 1 };
  const observed = await setup(page, { report: { ...report, batch: largeBatch, records: { ...report.records, items: [raw] } },
    review: { ...review, item: raw, movies: { ...review.movies, items: [{ ...movie, title: literal, year: null }] } } });
  await page.route('**/*.woff2', route => route.abort()); await page.route('**/images/clapperboard.svg', route => route.abort());
  for (const width of [320, 768, 1440]) {
    await page.setViewportSize({ width, height: 1000 });
    for (const url of [reportPath, reviewPath]) {
      await page.goto(url); await expect(page.locator('.source-value').first()).toHaveText(literal);
      expect(await page.locator('.source-value').first().textContent()).toBe(literal);
      await expect(page.locator('.source-value').nth(1)).toHaveText('Ausente');
      await expect(page.locator('.import-original')).toContainText('Não interpretada');
      await expect(page.locator('.import-original img, .import-original script')).toHaveCount(0);
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      for (const element of await page.locator('.source-value, .import-counts dd, .import-movie h3').all())
        expect(await element.evaluate(el => el.scrollWidth <= el.clientWidth + 1)).toBe(true);
      if (url === reportPath) await expect(page.locator('.import-counts dd').first()).toHaveText('987654321');
      else await expect(page.locator('.import-movie')).toContainText('ano desconhecido');
    }
  }
  await passive(page, observed, 6);
});

for (const suppressed of [false, true]) test(`${suppressed ? 'suppressed' : 'active'} receipt stays distinct from the raw record and candidate identity`, async ({ page }) => {
  const observed = await setup(page, { review: { ...review, receipt: { ...receipt, suppressed, eventId: suppressed ? null : eventId }, event: suppressed ? null : session } });
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 }); await page.goto(reviewPath);
    await expect(page.locator('.import-receipt')).toContainText(suppressed ? 'Reimportar ou confirmar um duplicado não recria a sessão.' : session.details);
    await expect(page.locator('.source-value').first()).toHaveText(item.originalTitle);
    await expect(page.getByLabel('O que deseja fazer?')).toHaveValue('');
    const original = (await page.getByRole('region', { name: 'Registro CSV 2', exact: true }).boundingBox())!;
    const current = (await page.getByRole('region', { name: 'Procedência atual', exact: true }).boundingBox())!;
    if (width > 1200) expect(original.x + original.width).toBeLessThan(current.x);
    else expect(original.y + original.height).toBeLessThanOrEqual(current.y);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.screenshot({ path: `test-results/visual-imports/${suppressed ? 'suppressed' : 'active'}-${width}.png`, fullPage: true, animations: 'disabled' });
  }
  await passive(page, observed, 6);
});

test('resume lens honors live preferences and opaque fallback with no background processing', async ({ page }) => {
  const observed = await setup(page); const cdp = await page.context().newCDPSession(page);
  const features = (value: string) => [{ name: 'prefers-reduced-motion', value }, { name: 'prefers-reduced-transparency', value }];
  await cdp.send('Emulation.setEmulatedMedia', { features: features('no-preference') }); await page.goto(reportPath);
  await expect(page.locator('.import-resume')).toHaveCSS('backdrop-filter', 'blur(12px)');
  await expect(page.locator('.imports-heading')).toHaveCSS('animation-name', 'cinema-reveal');
  await cdp.send('Emulation.setEmulatedMedia', { features: features('reduce') });
  await expect(page.locator('.imports-heading')).toHaveCSS('animation-name', 'none');
  await expect(page.locator('.import-resume')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.import-resume')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await expect(page.getByRole('button', { name: 'Processar / retomar pendências' })).toHaveCSS('transition-duration', '0s');
  await cdp.send('Emulation.setEmulatedMedia', { features: features('no-preference') });
  await expect(page.locator('.import-resume')).toHaveCSS('backdrop-filter', 'blur(12px)');
  await page.evaluate(() => {
    for (const sheet of [...document.styleSheets]) for (let i = sheet.cssRules.length - 1; i >= 0; i--) {
      const rule = sheet.cssRules[i]; if (rule instanceof CSSSupportsRule && rule.conditionText.includes('backdrop-filter')) sheet.deleteRule(i);
    }
  });
  await expect(page.locator('.import-resume')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.import-resume')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await page.getByRole('button', { name: 'Processar / retomar pendências' }).hover();
  await passive(page, observed, 1);
});

test('keyboard reaches corrected dates and fresh confirmation above a short forced-colors dock', async ({ page }) => {
  const observed = await setup(page); await page.setViewportSize({ width: 320, height: 560 });
  await page.emulateMedia({ reducedMotion: 'reduce', forcedColors: 'active' }); await page.goto(reviewPath);
  const disclosure = page.locator('.import-candidates > summary'); await disclosure.focus(); await page.keyboard.press('Enter');
  await expect(page.locator('.import-candidates')).toHaveAttribute('open', '');
  await expect(page.locator('.import-candidates')).toContainText(session.details);
  await page.getByLabel('O que deseja fazer?').selectOption('CORRECT');
  for (const control of await page.locator('app-imports input:not([type=hidden]), app-imports select, app-imports button, app-imports .text-action, .import-candidates > summary').all()) {
    await control.focus(); await page.keyboard.press('Shift+Tab'); await page.keyboard.press('Tab'); await expect(control).toBeFocused();
    await expect(control).toHaveCSS('outline-style', 'solid');
    const b = (await control.boundingBox())!, dock = (await page.getByRole('navigation', { name: 'Navegação principal' }).boundingBox())!;
    expect(b.y + b.height).toBeLessThanOrEqual(dock.y);
    expect(await control.evaluate(el => { const b = el.getBoundingClientRect(); return el.contains(document.elementFromPoint(b.x + b.width / 2, b.y + b.height / 2)); })).toBe(true);
  }
  const confirmation = page.getByRole('checkbox', { name: 'Confirmo esta decisão após revisar a obra, as datas e as possíveis sobreposições.' });
  await confirmation.focus(); await page.keyboard.press('Space'); await expect(confirmation).toBeChecked();
  await page.getByLabel('O que deseja fazer?').selectOption('LINK'); await expect(confirmation).not.toBeChecked();
  await expect(page.getByRole('button', { name: 'Confirmar decisão', exact: true })).toHaveAttribute('aria-describedby', 'decision-effect');
  await expect(page.locator('#decision-effect')).toHaveText('Preserva todos os dados da sessão escolhida.');
  await page.screenshot({ path: 'test-results/visual-imports/keyboard-320.png', animations: 'disabled' });
  await passive(page, observed, 1);
});

test('processing and empty states keep explicit recovery without claiming completed sessions', async ({ page }) => {
  const observed = await setup(page, { index: { ...index, batches: { ...index.batches, items: [], total: 0 } },
    report: { ...report, batch: { ...batch, state: 'PROCESSING', stateLabel: 'Processando', lastError: 'Interrupção fictícia: releia os dados locais.' }, records: { ...report.records, items: [] } },
    review: { ...review, movies: { ...review.movies, items: [], total: 0 }, events: { ...review.events, items: [], total: 0 }, receipts: { ...review.receipts, items: [], total: 0 } } });
  await page.setViewportSize({ width: 320, height: 1000 }); await page.goto('/app/imports');
  await expect(page.getByRole('heading', { name: 'Nenhuma importação preparada' })).toBeVisible();
  await page.goto(reportPath); await expect(page.getByRole('button', { name: 'Processar / retomar pendências' })).toBeDisabled();
  await expect(page.getByRole('alert')).toContainText('Interrupção fictícia');
  await expect(page.getByRole('heading', { name: 'Nenhum registro nesta página' })).toBeVisible();
  await page.goto(reviewPath); await page.locator('.import-candidates > summary').click();
  await expect(page.locator('.import-candidates')).toContainText('Nenhuma sessão nesta página. Isso não comprova uma sessão inédita.');
  await expect(page.locator('.import-movies')).toContainText('Nenhum filme nesta página. Ajuste a busca ou cadastre a obra.');
  await expect(page.getByLabel('O que deseja fazer?')).toHaveValue('');
  await passive(page, observed, 3);
});
