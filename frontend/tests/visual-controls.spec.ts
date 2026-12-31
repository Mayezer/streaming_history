import { expect, test, type Page } from '@playwright/test';
import type { Comparison, ModelForm, TrainingForm } from '../src/app/controls';

const csrf = { headerName: 'X-CSRF-TOKEN', token: 'fictional-visual-controls' };
const generatedAt = '2026-12-20T13:00:00Z';
const model: ModelForm = {
  preferences: {profile: {version: 'declared-genres-v1', genres: ['Q157443', 'Q172980', 'Q188473', 'Q200092', 'Q369747', 'Q471839']}, revision: 0, options: [{id: 'Q157443', label: 'Comédia'}, {id: 'Q172980', label: 'Velho Oeste'}, {id: 'Q188473', label: 'Ação'}, {id: 'Q200092', label: 'Terror'}, {id: 'Q369747', label: 'Guerra'}, {id: 'Q471839', label: 'Ficção científica'}]},
  model: { state: 'ACTIVE', message: 'Modelo fictício ativo. Pesos fixos.', version: 'ridge-v5-fictional', activatedAt: generatedAt,
    trainingCount: 6, validation: { count: 2, mae: 0, meanMae: 1.5 }, test: { count: 2, mae: 2.25, meanMae: 2.5 }, inUse: true },
  learning: { enabled: false, state: 'DISABLED', message: 'Aprendizado automático desativado.', version: null, updatedAt: null }, generatedAt, csrf,
};
const training: TrainingForm = {retainedFilms: 24, excludedCountries: 3, pendingCountries: 2,
  coverage: { personalMovies: 14, rated: 10, zeroRatings: 1, unratedViewed: 4, ratedWithoutIdentity: 1,
    ratedWithoutMetadata: 1, ratedWithoutFeatures: 1, missingGenres: 2, missingTypes: 12, missingDirectors: 3, staleMetadata: 2,
    eligibleLabels: 7, poolMovies: 12, eligibleCandidates: 3, ratingDistribution: { '100': 1, '0': 1, '90': 5, '50': 3 } },
  unresolvedImports: 2, trainCount: 5, validationCount: 1, testCount: 1, blockers: ['Notas insuficientes para um recorte representativo.'],
  protocol: 'film-split-v1', limitations: ['Somente notas atuais; sem avaliação temporal retrospectiva.'], generatedAt, csrf,
};
const items = [
  { id: 'Q12', rawPosition: 2, title: 'O encontro fictício', year: 2026, score: 0, revision: '9007199254740993', fetchedAt: generatedAt, expiresAt: generatedAt, stale: false },
  { id: 'Q11', rawPosition: 1, title: 'O encontro fictício', year: 1985, score: 2.5, revision: '9007199254740997', fetchedAt: generatedAt, expiresAt: generatedAt, stale: true },
];
const comparison: Comparison = {
  activeStrategy: model.model.version!, model: model.model,
  pool: { total: 12, minimumYear: 1985, countryExclusions: {}, yearExclusions: {}, eligible: 2, unresolved: 2, refresh: { attemptedAt: generatedAt, succeededAt: generatedAt, failed: true }, stale: true, generatedAt },
  strategies: ['Modelo em uso', 'Afinidade por conteúdo', 'Seleção geral por identificador'].map((label, i) => ({
    label, version: [model.model.version!, 'content-v3', 'general-id-v1'][i]!, mode: i === 0 ? 'TRAINED' : 'GENERAL',
    diversity: { version: 'director-2-in-10-v1', moved: 0, withheld: 0, maxPerDirector: 1, types: 0, withoutTypes: 2 }, sharedWithContent: 2, genres: 2, directors: 1, withoutGenres: 0, withoutDirectors: 1, items: i === 0 ? items : [...items].reverse(),
  })),
};
const widths = [320, 390, 768, 1024, 1440, 1920];
async function setup(page: Page, options: { model?: ModelForm; training?: TrainingForm; comparison?: Comparison } = {}) {
  const observed = { reads: [] as string[], writes: [] as string[], external: [] as string[], errors: [] as string[] };
  page.on('pageerror', e => observed.errors.push(e.message));
  page.on('request', r => {
    const url = new URL(r.url());
    if (url.origin !== 'http://127.0.0.1:4173') observed.external.push(r.url());
    if (r.method() !== 'GET') observed.writes.push(r.url());
    else if (url.pathname.startsWith('/api/frontend/')) observed.reads.push(url.pathname);
  });
  await page.addInitScript(() => {
    (window as any).violations = [];
    document.addEventListener('securitypolicyviolation', e => (window as any).violations.push(e.violatedDirective));
  });
  await page.route('**/api/frontend/recommendations/**', route => {
    const mode = new URL(route.request().url()).pathname.split('/').pop();
    return route.fulfill({ json: mode === 'model' ? options.model ?? model : mode === 'training' ? options.training ?? training : options.comparison ?? comparison });
  });
  return observed;
}
async function passive(page: Page, observed: Awaited<ReturnType<typeof setup>>, reads: number) {
  expect(observed.reads).toHaveLength(reads); expect(observed.writes).toEqual([]);
  expect(observed.errors).toEqual([]); expect(observed.external).toEqual([]);
  expect(await page.evaluate(() => (window as any).violations)).toEqual([]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
}

for (const mode of ['model', 'training', 'comparison']) test(`${mode} keeps labeled data and usable optical composition at six widths`, async ({ page }) => {
  const observed = await setup(page); await page.emulateMedia({ reducedMotion: 'reduce' });
  for (const width of widths) {
    await page.setViewportSize({ width, height: 1000 }); await page.goto('/app/recommendations/' + mode);
    await expect(page.getByRole('button', { name: 'Reler dados locais' })).toBeEnabled();
    await page.evaluate(() => document.fonts.ready);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `${mode} ${width}`).toBe(true);
    await expect(page.locator('.control-nav [aria-current=page]')).toHaveAttribute('href', '/app/recommendations/' + mode);
    if (mode === 'model') {
      await expect(page.locator('.control-state-name')).toContainText('ACTIVE');
      await expect(page.locator('.model-facts dd').first()).toHaveText(model.model.version!);
      await expect(page.getByRole('table', { name: 'Erro absoluto médio (MAE) no mesmo recorte de notas' })).toContainText('0,0000');
      const state = (await page.locator('.model-overview > section').boundingBox())!, lens = (await page.locator('.model-lens').boundingBox())!;
      if (width > 1200) expect(state.x + state.width).toBeLessThan(lens.x);
      else expect(state.y + state.height).toBeLessThanOrEqual(lens.y);
      await expect(page.getByRole('checkbox', { name: 'Confirmo o uso das minhas notas', exact: false })).not.toBeChecked();
    } else if (mode === 'training') {
      await expect(page.locator('.training-facts dd')).toHaveText(['14', '10', '1', '4', '1', '1', '1', '7', '2 / 12 / 3', '2', '12 / 3', '2']);
      await expect(page.locator('.training-split dd')).toHaveText(['5', '1', '1']);
      await page.getByText('Distribuição das notas atuais', { exact: true }).click();
      await expect(page.locator('.control-details tbody th')).toHaveText(['0,0', '5,0', '9,0', '10,0']);
      await expect(page.getByRole('region', { name: 'Limites do experimento' })).toContainText(training.blockers[0]);
      await expect(page.getByRole('button', { name: 'Baixar snapshot privado' })).toHaveAttribute('aria-describedby', 'snapshot-help');
    } else {
      const strategies = page.locator('.comparison-strategy');
      await expect(strategies.first().locator('li h3')).toHaveText(['O encontro fictício (2026)', 'O encontro fictício (1985)']);
      await expect(strategies.nth(1).locator('li h3')).toHaveText(['O encontro fictício (1985)', 'O encontro fictício (2026)']);
      await expect(strategies.first()).toContainText('9007199254740993');
      await expect(strategies.first()).toContainText('Score desta estratégia: 0,0000');
      await expect(strategies.last()).not.toContainText('Score desta estratégia');
      const first = (await strategies.nth(0).boundingBox())!, second = (await strategies.nth(1).boundingBox())!;
      if (width >= 1400) {
        expect(first.x + first.width).toBeLessThan(second.x);
        const firstItem = (await strategies.nth(0).locator('li').first().boundingBox())!;
        const secondItem = (await strategies.nth(1).locator('li').first().boundingBox())!;
        expect(Math.abs(firstItem.y - secondItem.y)).toBeLessThan(1);
      }
      else expect(first.y + first.height).toBeLessThanOrEqual(second.y);
      for (const img of await page.locator('.comparison-cover img').all()) {
        await img.scrollIntoViewIfNeeded();
        await expect.poll(() => img.evaluate((el: HTMLImageElement) => el.complete && el.naturalWidth > 0)).toBe(true);
      }
      await expect(page.locator('.comparison-guide')).toContainText('sem subtrair scores');
    }
    for (const control of await page.locator('app-controls .button, app-controls input[type=file], app-controls .editor-check, .control-nav a').all()) {
      const b = (await control.boundingBox())!;
      expect(b.x).toBeGreaterThanOrEqual(0); expect(b.x + b.width).toBeLessThanOrEqual(width + 1); expect(b.height).toBeGreaterThanOrEqual(44);
    }
    await page.evaluate(() => scrollTo(0, 0));
    await page.screenshot({ path: `test-results/visual-controls/${mode}-${width}.png`, fullPage: true, animations: 'disabled' });
  }
  await passive(page, observed, mode === 'comparison' ? widths.length * 7 : widths.length);
});

test('long literal titles and versions preserve identities with unavailable fonts and covers', async ({ page }) => {
  const literal = '<script>Obra fictícia</script> ' + 'título extenso '.repeat(18);
  const version = 'ridge-v5-' + 'a'.repeat(220);
  const c = { ...comparison, activeStrategy: version, strategies: comparison.strategies.map(s => ({ ...s, items: [{ ...items[0], title: literal, year: null }] })) };
  const observed = await setup(page, { model: { ...model, model: { ...model.model, version } }, comparison: c });
  await page.route('**/*.woff2', route => route.abort()); await page.route('**/images/clapperboard.svg', route => route.abort());
  for (const width of [320, 768, 1440]) {
    await page.setViewportSize({ width, height: 1000 });
    await page.goto('/app/recommendations/model'); await expect(page.locator('.model-facts dd').first()).toHaveText(version);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.goto('/app/recommendations/comparison');
    await expect(page.locator('.comparison-strategy').first().locator('h3')).toHaveText(literal);
    await expect(page.locator('.comparison-identity script')).toHaveCount(0);
    await expect(page.locator('.control-state-name')).toHaveText(version);
    for (const el of await page.locator('.comparison-identity h3, .control-state-name').all())
      expect(await el.evaluate(e => e.scrollWidth <= e.clientWidth + 1)).toBe(true);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
  await passive(page, observed, 15);
});

test('no labels and blocked partitions remain zero while absent model has no invented evaluation', async ({ page }) => {
  const zero = { ...training, coverage: { ...training.coverage, rated: 0, zeroRatings: 0, eligibleLabels: 0, ratingDistribution: {} }, trainCount: 0, validationCount: 0, testCount: 0 };
  const absent = { ...model, model: { ...model.model, state: 'ABSENT', version: null, validation: null, test: null, inUse: false } };
  const observed = await setup(page, { model: absent, training: zero }); await page.setViewportSize({ width: 320, height: 900 });
  await page.goto('/app/recommendations/training'); await page.getByText('Distribuição das notas atuais', { exact: true }).click();
  await expect(page.locator('.control-details').first()).toContainText('Nenhuma nota explícita disponível.');
  await expect(page.locator('.training-split dd')).toHaveText(['0', '0', '0']);
  await expect(page.getByRole('button', { name: 'Baixar snapshot privado' })).toBeEnabled();
  await page.goto('/app/recommendations/model'); await expect(page.locator('.model-lens')).toContainText('Sem artefato válido');
  await expect(page.locator('app-model-evaluation table')).toHaveCount(0);
  await expect(page.locator('app-model-evaluation')).toContainText('Não há métricas de um artefato válido');
  await expect(page.getByRole('button', { name: 'Desativar e usar baseline' })).toHaveCount(0);
  await passive(page, observed, 2);
});

test('model lens follows live preferences and opaque fallback without background work', async ({ page }) => {
  const observed = await setup(page); const cdp = await page.context().newCDPSession(page);
  const features = (value: string) => [{ name: 'prefers-reduced-motion', value }, { name: 'prefers-reduced-transparency', value }];
  await cdp.send('Emulation.setEmulatedMedia', { features: features('no-preference') }); await page.goto('/app/recommendations/model');
  await expect(page.locator('.model-lens')).toHaveCSS('backdrop-filter', 'blur(12px)');
  await expect(page.locator('.controls-heading')).toHaveCSS('animation-name', 'cinema-reveal');
  await cdp.send('Emulation.setEmulatedMedia', { features: features('reduce') });
  await expect(page.locator('.model-lens')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await expect(page.locator('.model-lens')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.controls-heading')).toHaveCSS('animation-name', 'none');
  await expect(page.getByRole('button', { name: 'Ativar aprendizado automático', exact: true })).toHaveCSS('transition-duration', '0s');
  await cdp.send('Emulation.setEmulatedMedia', { features: features('no-preference') });
  await expect(page.locator('.model-lens')).toHaveCSS('backdrop-filter', 'blur(12px)');
  await page.evaluate(() => {
    for (const sheet of [...document.styleSheets]) for (let i = sheet.cssRules.length - 1; i >= 0; i--) {
      const rule = sheet.cssRules[i]; if (rule instanceof CSSSupportsRule && rule.conditionText.includes('backdrop-filter')) sheet.deleteRule(i);
    }
  });
  await expect(page.locator('.model-lens')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.model-lens')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await page.clock.install(); await page.clock.fastForward(10_000);
  await page.getByRole('button', { name: 'Ativar aprendizado automático', exact: true }).hover();
  await passive(page, observed, 1);
});

test('keyboard reaches separate confirmations and scrolls metrics above the forced-colors dock', async ({ page }) => {
  const observed = await setup(page); await page.setViewportSize({ width: 320, height: 560 });
  await page.emulateMedia({ reducedMotion: 'reduce', forcedColors: 'active' }); await page.goto('/app/recommendations/model');
  await expect(page.getByRole('button', { name: 'Salvar preferências' })).toBeEnabled();
  for (const control of await page.locator('app-controls input:not([type=hidden]), app-controls button, app-controls .control-table, .control-nav a').all()) {
    await control.focus(); await page.keyboard.press('Shift+Tab'); await page.keyboard.press('Tab'); await expect(control).toBeFocused();
    await expect(control).toHaveCSS('outline-style', 'solid');
    const b = (await control.boundingBox())!, dock = (await page.getByRole('navigation', { name: 'Navegação principal' }).boundingBox())!;
    expect(b.y + b.height).toBeLessThanOrEqual(dock.y);
    expect(await control.evaluate(el => { const b = el.getBoundingClientRect(); return el.contains(document.elementFromPoint(b.x + b.width / 2, b.y + b.height / 2)); })).toBe(true);
  }
  const automatic = page.getByRole('checkbox', { name: 'Confirmo o uso das minhas notas', exact: false });
  await automatic.focus(); await page.keyboard.press('Space'); await expect(automatic).toBeChecked();
  await expect(page.getByRole('checkbox', { name: 'Confirmo a desativação', exact: false })).not.toBeChecked();
  await expect(page.getByRole('checkbox', { name: 'Revisei os dados pessoais', exact: false })).not.toBeChecked();
  await expect(page.getByRole('button', { name: 'Validar e ativar modelo' })).toHaveAttribute('aria-describedby', 'activation-effect');
  await page.goto('/app/recommendations/comparison'); const table = page.getByRole('region', { name: 'Composição das listas', exact: true });
  await table.focus(); await page.keyboard.press('ArrowRight');
  await expect.poll(() => table.evaluate(el => el.scrollLeft)).toBeGreaterThan(0);
  await page.screenshot({ path: 'test-results/visual-controls/keyboard-320.png', animations: 'disabled' });
  await passive(page, observed, 8);
});

test('loading and failure retain manual recovery on the narrow comparison screen', async ({ page }) => {
  const observed = await setup(page); await page.setViewportSize({ width: 320, height: 560 });
  let release!: () => void; const hold = new Promise<void>(r => release = r);
  await page.route('**/api/frontend/recommendations/comparison', async route => { await hold; await route.fulfill({ status: 503, json: {} }); });
  await page.goto('/app/recommendations/comparison'); await expect(page.getByRole('status')).toHaveText('Lendo dados locais…');
  await expect(page.getByRole('button', { name: 'Reler dados locais' })).toBeDisabled(); release();
  await expect(page.getByRole('heading', { name: 'Não foi possível ler os controles' })).toBeVisible();
  await page.unroute('**/api/frontend/recommendations/comparison');
  await page.getByRole('button', { name: 'Tentar novamente', exact: true }).click();
  await expect(page.locator('.comparison-strategy')).toHaveCount(3);
  await passive(page, observed, 8);
});
