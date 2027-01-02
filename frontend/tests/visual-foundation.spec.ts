import { expect, test } from '@playwright/test';

test.beforeEach(async ({ page }) => {
  await page.route('**/api/frontend/recommendations', route => route.fulfill({ json: { items: [], total: 0, mode: 'EMPTY' } }));
});

const overview = {
  summary: { films: 2, viewings: 4, ratedFilms: 1, averageLabel: '0,00', undatedViewings: 1 },
  recent: [
    { id: '10000000-0000-0000-0000-000000000001', title: 'Observatório fictício: uma sessão com título extenso', year: 2026, viewings: 3, lastDate: '2026-12-24', ratingLabel: 'Deslike' },
    { id: '10000000-0000-0000-0000-000000000002', title: 'Travessia fictícia', year: null, viewings: 1, lastDate: null, ratingLabel: 'Sem avaliação' },
  ],
  generatedAt: '2026-12-25T16:35:00Z',
};

test('local fonts and decorative artwork load with correct MIME and strict CSP', async ({ page, request }) => {
  const failures: string[] = [], external: string[] = [];
  page.on('pageerror', error => failures.push(error.message));
  page.on('console', message => { if (message.type() === 'error') failures.push(message.text()); });
  page.on('request', req => { if (new URL(req.url()).origin !== 'http://127.0.0.1:4173') external.push(req.url()); });
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: overview }));
  await page.addInitScript(() => {
    document.addEventListener('securitypolicyviolation', event => console.error('CSP: ' + event.violatedDirective));
  });
  await page.goto('/app/');
  const manifest = await (await request.get('/ui/fonts/sources.json')).json();
  expect(manifest.fonts).toHaveLength(12);
  for (const font of manifest.fonts) {
    const response = await request.get('/ui/fonts/' + font.file);
    expect(response.status()).toBe(200);
    expect(response.headers()['content-type']).toBe('font/woff2');
    expect(response.headers()['x-content-type-options']).toBe('nosniff');
    const bytes = await response.body();
    expect(bytes.subarray(0, 4).toString()).toBe('wOF2');
    expect(bytes.length).toBe(font.bytes);
  }
  expect(await page.evaluate(async () => {
    for (const family of ['Space Grotesk', 'Space Mono', 'Ubuntu']) {
      for (const weight of [400, 500, 600, 700]) await document.fonts.load(`${weight} 16px "${family}"`, 'Ação, sessão, Ā');
    }
    return [...document.fonts].map(face => ({ family: face.family, status: face.status }));
  })).toEqual(expect.arrayContaining([
    expect.objectContaining({ family: 'Space Grotesk', status: 'loaded' }),
    expect.objectContaining({ family: 'Ubuntu', status: 'loaded' }),
    expect.objectContaining({ family: 'Space Mono', status: 'loaded' }),
  ]));
  await expect(page.locator('main h1')).toHaveCSS('font-family', /Space Grotesk/);
  await expect(page.locator('body')).toHaveCSS('font-family', /Ubuntu/);
  await expect(page.locator('.private-tag')).toHaveCSS('font-family', /Space Mono/);
  const image = await request.get('/ui/images/clapperboard.svg');
  expect(image.headers()['content-type']).toBe('image/svg+xml');
  expect(image.headers()['content-security-policy']).not.toContain('unsafe-');
  for (const license of ['space-grotesk-OFL.txt', 'space-mono-OFL.txt', 'ubuntu-UFL.txt']) {
    const response = await request.get('/ui/fonts/' + license);
    expect(response.status()).toBe(200);
    expect((await response.text()).toLowerCase()).toContain('licen');
  }
  expect(failures).toEqual([]); expect(external).toEqual([]);
});

test('cover slots reserve size and keep movie identity outside decorative artwork, even on image failure', async ({ page }) => {
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: overview }));
  await page.goto('/app/');
  await expect(page.locator('.film-token')).toHaveCount(2);
  await page.evaluate(() => document.fonts.ready);
  const loaded = await page.locator('.film-token img').evaluateAll(nodes => nodes.map(node => node.getBoundingClientRect().toJSON()));
  await page.route('**/ui/images/clapperboard.svg', route => route.abort());
  await page.reload();
  await expect(page.locator('.film-token')).toHaveCount(2);
  for (const [index, image] of (await page.locator('.film-token img').all()).entries()) {
    await expect(image).toHaveAttribute('alt', '');
    await expect(image).toHaveAttribute('aria-hidden', 'true');
    const box = (await image.boundingBox())!;
    expect(box.width).toBeGreaterThan(100); expect(box.height).toBeGreaterThanOrEqual(144); expect(box.height).toBeLessThanOrEqual(280);
    expect(box.width).toBeCloseTo(loaded[index].width, 0); expect(box.height).toBeCloseTo(loaded[index].height, 0);
    await expect(image).toHaveAttribute('width', '640'); await expect(image).toHaveAttribute('height', '960');
  }
  await expect(page.getByRole('img')).toHaveCount(0);
  await expect(page.getByRole('link', { name: overview.recent[0].title })).toBeVisible();
  await expect(page.locator('.film-rating').last()).toContainText('Sem avaliação');
  await page.setViewportSize({ width: 320, height: 1000 });
  const mobile = (await page.locator('.film-token').first().boundingBox())!;
  expect(mobile.width).toBeGreaterThan(100); expect(mobile.height).toBeGreaterThanOrEqual(144); expect(mobile.height).toBeLessThanOrEqual(280);
});

test('loaded overview retains real values and readable layout across the six design widths', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  const calls: string[] = [];
  await page.route('**/api/frontend/**', route => {
    const path = new URL(route.request().url()).pathname;
    calls.push(route.request().method() + ' ' + path);
    return route.fulfill({ json: path.endsWith('/overview') ? overview : { items: [], total: 0, mode: 'EMPTY' } });
  });
  await page.goto('/app/');
  await expect(page.locator('.metrics dd')).toHaveText(['2', '4', '1', '0,00']);
  await page.evaluate(() => document.fonts.ready);
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), 'width ' + width).toBe(true);
    await expect(page.getByRole('link', { name: overview.recent[0].title })).toBeVisible();
    expect(await page.locator('.film-token img').evaluateAll(images => images.every(image => (image as HTMLImageElement).naturalWidth === 240))).toBe(true);
    await page.screenshot({ path: `test-results/visual-foundation/overview-${width}.png`, fullPage: true });
  }
  expect(calls.sort()).toEqual(['GET /api/frontend/overview', ...overview.recent.map(film => 'GET /api/frontend/posters/' + film.id), 'GET /api/frontend/recommendations', 'GET /api/frontend/synopses/' + overview.recent[0].id, 'GET /api/frontend/trailers/' + overview.recent[0].id]);
  expect(await page.evaluate(() => ({ local: localStorage.length, session: sessionStorage.length }))).toEqual({ local: 0, session: 0 });
});

test('pending controls stay disabled and retain distinct readable feedback', async ({ page }) => {
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/api/frontend/overview', async route => { await pending; await route.fulfill({ json: overview }); });
  await page.goto('/app/');
  try {
    const reload = page.getByRole('button', { name: 'Atualizar resumo' });
    await expect(page.getByRole('status')).toContainText('Consultando seu histórico local');
    await expect(reload).toBeDisabled();
    await expect(reload).toHaveCSS('color', 'rgb(190, 200, 206)');
    await expect(reload).toHaveCSS('background-color', 'rgb(38, 43, 45)');
    await reload.hover();
    await expect(reload).toHaveCSS('color', 'rgb(190, 200, 206)');
    await expect(page.locator('.next-step')).toHaveCount(0);
  } finally { release(); }
  await expect(page.locator('.metrics')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Atualizar resumo' })).toBeEnabled();
});

test('keyboard filters, opaque controls, errors and focus retain text and boundary contrast', async ({ page }) => {
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-transparency', value: 'reduce' }] });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.route('**/api/frontend/**', route => route.fulfill({ status: 503, json: {} }));
  await page.goto('/app/history');
  const disclosure = page.locator('.advanced-filters summary');
  await disclosure.focus(); await page.keyboard.press('Enter');
  await expect(page.getByLabel('Gênero (ID Wikidata)')).toBeVisible();
  await page.keyboard.press('Tab'); await expect(page.getByLabel('Gênero (ID Wikidata)')).toBeFocused();
  const contrasts = await page.evaluate(() => {
    function luminance(color: string) {
      return color.match(/[\d.]+/g)!.slice(0, 3).map(Number).map(n => n / 255).map(n => n <= .04045 ? n / 12.92 : ((n + .055) / 1.055) ** 2.4)
        .reduce((sum, value, i) => sum + value * [.2126, .7152, .0722][i], 0);
    }
    const contrast = (a: string, b: string) => (Math.max(luminance(a), luminance(b)) + .05) / (Math.min(luminance(a), luminance(b)) + .05);
    const input = getComputedStyle(document.querySelector<HTMLInputElement>('input[name="genre"]')!);
    const button = getComputedStyle(document.querySelector('.button.primary')!);
    const error = getComputedStyle(document.querySelector('.error-state')!);
    const message = getComputedStyle(document.querySelector('.error-state p')!);
    return { text: contrast(input.color, input.backgroundColor), border: contrast(input.borderColor, input.backgroundColor),
      focus: contrast(input.outlineColor, input.backgroundColor), button: contrast(button.color, button.backgroundColor),
      error: contrast(message.color, error.backgroundColor) };
  });
  expect(contrasts.text).toBeGreaterThanOrEqual(4.5); expect(contrasts.button).toBeGreaterThanOrEqual(4.5);
  expect(contrasts.error).toBeGreaterThanOrEqual(4.5); expect(contrasts.border).toBeGreaterThanOrEqual(3); expect(contrasts.focus).toBeGreaterThanOrEqual(3);
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.screenshot({ path: `test-results/visual-foundation/history-${width}.png`, fullPage: true });
  }
});

test('reduced transparency and dynamic reduced motion remove optical effects', async ({ page }) => {
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-transparency', value: 'reduce' }, { name: 'prefers-reduced-motion', value: 'reduce' }] });
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: overview }));
  await page.goto('/app/');
  expect(await page.evaluate(() => matchMedia('(prefers-reduced-transparency: reduce)').matches)).toBe(true);
  for (const selector of ['.sidebar', '.button.glass:visible']) {
    await expect(page.locator(selector)).toHaveCSS('backdrop-filter', 'none');
    await expect(page.locator(selector)).toHaveCSS('background-color', 'rgb(28, 32, 35)');
    await expect(page.locator(selector)).toHaveCSS('box-shadow', 'none');
  }
  await expect(page.locator('.cinema-entry')).toHaveCSS('animation-name', 'none');
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'no-preference' }] });
  await expect(page.locator('.cinema-entry')).toHaveCSS('animation-name', 'cinema-reveal');
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await expect(page.locator('.cinema-entry')).toHaveCSS('animation-name', 'none');
  await expect(page.locator('.button.glass:visible')).toHaveCSS('transition-duration', '0s');
});

test('opaque fallback remains usable when backdrop enhancement is unavailable', async ({ page }) => {
  await page.addInitScript(() => {
    const original = HTMLCanvasElement.prototype.getContext;
    HTMLCanvasElement.prototype.getContext = function(type: string, ...args: unknown[]) {
      return type === 'webgl2' ? null : original.apply(this, [type, ...args] as any);
    } as typeof original;
  });
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: overview }));
  await page.goto('/app/');
  // Both optical renderers are unavailable; all native controls keep their opaque fallback.
  await page.evaluate(() => {
    for (const sheet of [...document.styleSheets]) {
      for (let i = sheet.cssRules.length - 1; i >= 0; i--) {
        const rule = sheet.cssRules[i];
        if (rule instanceof CSSSupportsRule && rule.conditionText.includes('backdrop-filter')) sheet.deleteRule(i);
      }
    }
  });
  await expect(page.locator('.sidebar')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.button.glass:visible')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await page.getByRole('link', { name: 'Pular para o conteúdo' }).focus(); await page.keyboard.press('Enter');
  await expect(page.locator('main')).toBeFocused();
  await expect(page.locator('.metrics')).toContainText('0,00');
});

test('fixture server keeps malformed, escaping and absent asset paths as 404 without crashing', async ({ request }) => {
  for (const path of ['/ui/%ZZ', '/ui/%2F..%2F..%2Fpackage.json', '/ui/fonts/missing.woff2', '/ui/images/missing.svg']) {
    const response = await request.get(path);
    expect(response.status()).toBe(404);
    expect(response.headers()['x-content-type-options']).toBe('nosniff');
  }
  expect((await request.get('/app/')).status()).toBe(200);
});
