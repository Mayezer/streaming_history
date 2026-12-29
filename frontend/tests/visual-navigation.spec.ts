import { expect, test } from '@playwright/test';

const primaryNames = ['Início', 'Descobrir filmes', 'Meu histórico', 'Rever filmes', 'Estatísticas'];
const secondaryLinks = [
  ['Filmes locais', '/app/movies/search'], ['Cadastrar filme', '/app/movies/new'],
  ['Catálogo Wikidata', '/app/catalog/search'], ['Importações', '/app/imports'],
  ['Estado e ativação do modelo', '/app/recommendations/model'],
  ['Comparar estratégias', '/app/recommendations/comparison'], ['Preparar treino', '/app/recommendations/training'],
  ['Filmes sem interesse', '/app/recommendations/feedback'], ['Controle de dados', '/app/data'],
];

test.beforeEach(async ({ page }) => {
  await page.route('**/api/frontend/**', route => route.fulfill({ status: 503, json: {} }));
});

test('Mais exposes every secondary destination without reads mutations storage or external requests', async ({ page }) => {
  const requests: string[] = [], errors: string[] = [];
  page.on('request', req => requests.push(req.method() + ' ' + req.url()));
  page.on('pageerror', error => errors.push(error.message));
  await page.addInitScript(() => {
    document.addEventListener('securitypolicyviolation', e => console.error('CSP: ' + e.violatedDirective));
  });
  page.on('console', message => { if (message.type() === 'error' && !message.text().includes('503')) errors.push(message.text()); });
  await page.goto('/app/');
  await expect(page.getByRole('heading', { name: 'O resumo não carregou.' })).toBeVisible();
  await page.evaluate(() => document.fonts.ready);
  const before = requests.filter(req => req.includes('/api/'));
  const toggle = page.getByRole('button', { name: 'Mais', exact: true });
  await expect(toggle).toHaveAttribute('aria-controls', 'mais-navegacao');
  await expect(page.getByRole('navigation', { name: 'Navegação complementar' })).not.toBeVisible();
  await toggle.click();
  const nav = page.getByRole('navigation', { name: 'Navegação complementar' });
  await expect(nav.getByRole('link')).toHaveCount(secondaryLinks.length);
  for (const [name, href] of secondaryLinks) await expect(nav.getByRole('link', { name, exact: true })).toHaveAttribute('href', href!);
  await expect(page.getByRole('link', { name: /clássic/i })).toHaveCount(0);
  await expect(page.getByRole('menu')).toHaveCount(0);
  await page.locator('.close-more').click(); await expect(toggle).toBeFocused();
  await toggle.press('Space'); await expect(toggle).toHaveAttribute('aria-expanded', 'true');
  await toggle.press('Space'); await expect(toggle).toHaveAttribute('aria-expanded', 'false');
  expect(requests.filter(req => req.includes('/api/'))).toEqual(before);
  expect(requests.every(req => req.startsWith('GET http://127.0.0.1:4173/'))).toBe(true);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  expect(errors).toEqual([]);
});

test('primary selection is unique for discovery rewatch queries reload and browser history', async ({ page }) => {
  const nav = page.getByRole('navigation', { name: 'Navegação principal' });
  const cases = [
    ['', 'Início'], ['recommendations?page=2', 'Descobrir filmes'],
    ['recommendations/rewatch?page=1', 'Rever filmes'], ['history?title=Fictício', 'Meu histórico'], ['statistics?from=2026-01-01', 'Estatísticas'],
  ];
  for (const [path, name] of cases) {
    await page.goto('/app/' + path);
    await expect(nav.locator('[aria-current="page"]')).toHaveCount(1);
    await expect(nav.getByRole('link', { name, exact: true })).toHaveAttribute('aria-current', 'page');
    await expect(page.getByRole('button', { name: 'Mais', exact: true })).not.toHaveClass(/active/);
  }
  await nav.getByRole('link', { name: 'Rever filmes', exact: true }).click();
  await expect(nav.getByRole('link', { name: 'Rever filmes', exact: true })).toHaveAttribute('aria-current', 'page');
  await page.reload(); await expect(nav.locator('[aria-current="page"]')).toHaveCount(1);
  await page.getByRole('button', { name: 'Mais', exact: true }).click();
  await page.goBack();
  await expect(page.getByRole('button', { name: 'Mais', exact: true })).toHaveAttribute('aria-expanded', 'false');
  await expect(nav.getByRole('link', { name: 'Estatísticas', exact: true })).toHaveAttribute('aria-current', 'page');
  await page.goForward();
  await expect(nav.getByRole('link', { name: 'Rever filmes', exact: true })).toHaveAttribute('aria-current', 'page');
});

test('secondary routes mark Mais and expose their current link without marking discovery', async ({ page }) => {
  for (const [name, href] of secondaryLinks) {
    await page.goto(href!);
    const toggle = page.getByRole('button', { name: 'Mais', exact: true });
    await expect(toggle).toHaveClass(/active/);
    await expect(toggle).toHaveAccessibleDescription('A página atual está em Mais opções.');
    await expect(page.locator('.main-nav [aria-current]')).toHaveCount(0);
    await toggle.click();
    await expect(page.getByRole('navigation', { name: 'Navegação complementar' }).getByRole('link', { name, exact: true })).toHaveAttribute('aria-current', 'page');
    await page.keyboard.press('Escape');
  }
  await page.goto('/app/data/restore');
  await expect(page.getByRole('button', { name: 'Mais', exact: true })).toHaveClass(/active/);
});

for (const width of [390, 1440]) test(`keyboard order disclosure and skip link remain usable at ${width}px`, async ({ page }) => {
  await page.setViewportSize({ width, height: 1000 });
  await page.goto('/app/');
  await page.keyboard.press('Tab'); await expect(page.getByRole('link', { name: 'Pular para o conteúdo' })).toBeFocused();
  const nav = page.getByRole('navigation', { name: 'Navegação principal' });
  for (const name of primaryNames) {
    await page.keyboard.press('Tab'); await expect(nav.getByRole('link', { name, exact: true })).toBeFocused();
    expect(await nav.getByRole('link', { name, exact: true }).evaluate(e => getComputedStyle(e).outlineStyle)).toBe('solid');
  }
  await page.keyboard.press('Tab');
  const toggle = page.getByRole('button', { name: 'Mais', exact: true }); await expect(toggle).toBeFocused();
  await page.keyboard.press('Enter'); await expect(toggle).toHaveAttribute('aria-expanded', 'true');
  await page.keyboard.press('Tab');
  const first = page.getByRole('navigation', { name: 'Navegação complementar' }).getByRole('link', { name: 'Filmes locais', exact: true });
  await expect(first).toBeFocused(); await page.keyboard.press('Shift+Tab'); await expect(toggle).toBeFocused();
  await page.keyboard.press('Tab'); await page.keyboard.press('Escape'); await expect(toggle).toBeFocused();
  await expect(toggle).toHaveAttribute('aria-expanded', 'false');
  await expect(page.getByRole('navigation', { name: 'Navegação complementar' })).not.toBeVisible();
  await page.keyboard.press('Tab'); await expect(page.locator('.topbar .wordmark')).toBeFocused();
  await toggle.click(); await first.click();
  await expect(page.getByRole('heading', { name: 'Filmes locais', exact: true })).toBeFocused();
  await expect(toggle).toHaveAttribute('aria-expanded', 'false');
  await toggle.click(); await first.click(); await expect(page.locator('main')).toBeFocused();
  await toggle.click(); await page.getByRole('link', { name: 'Pular para o conteúdo' }).focus(); await page.keyboard.press('Enter');
  await expect(page.locator('main')).toBeFocused(); await expect(toggle).toHaveAttribute('aria-expanded', 'false');
});

test('Statistics uses its full visible name for keyboard and voice navigation', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.goto('/app/');
  const statistics = page.getByRole('navigation', { name: 'Navegação principal' })
    .getByRole('link', { name: 'Estatísticas', exact: true });
  await expect(statistics).toHaveText('Estatísticas', { useInnerText: true });
  await page.evaluate(() => document.fonts.ready);
  await statistics.press('Enter');
  await expect(statistics).toHaveAttribute('aria-current', 'page');
  for (const width of [320, 360, 375, 376, 390, 768, 901, 1440]) {
    await page.setViewportSize({ width, height: 844 });
    await expect(statistics).toBeInViewport();
    const wrapped = await page.locator('.main-nav a > span, .more-toggle > span').evaluateAll(labels =>
      labels.filter(el => el.clientHeight > parseFloat(getComputedStyle(el).lineHeight) + 1 ||
        el.scrollWidth > el.clientWidth).map(el => el.textContent));
    expect(wrapped, `Wrapped or clipped label at ${width}px`).toEqual([]);
  }
});

test('rail dock and Mais fit all six widths and short viewports with reachable 44px controls', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.goto('/app/'); await page.evaluate(() => document.fonts.ready);
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 });
    const nav = page.getByRole('navigation', { name: 'Navegação principal' });
    for (const control of await nav.locator('a, button').all()) {
      await expect(control).toBeInViewport();
      const box = (await control.boundingBox())!; expect(box.width).toBeGreaterThanOrEqual(44); expect(box.height).toBeGreaterThanOrEqual(44);
      const label = control.locator('span');
      const labelBox = (await label.boundingBox())!;
      expect(labelBox.height).toBeLessThanOrEqual(await label.evaluate(e => 2 * parseFloat(getComputedStyle(e).lineHeight) + 1));
      expect(labelBox.x).toBeGreaterThanOrEqual(box.x);
      expect(labelBox.x + labelBox.width).toBeLessThanOrEqual(box.x + box.width);
      expect(labelBox.y + labelBox.height).toBeLessThanOrEqual(box.y + box.height);
    }
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.screenshot({ path: `test-results/visual-navigation/shell-${width}.png`, fullPage: true });
    const toggle = page.getByRole('button', { name: 'Mais', exact: true }); await toggle.click();
    const panel = page.locator('.more-panel'); await expect(panel).toBeVisible();
    await expect(panel).toBeInViewport();
    const box = (await panel.boundingBox())!; expect(box.x).toBeGreaterThanOrEqual(0); expect(box.x + box.width).toBeLessThanOrEqual(width);
    if (width <= 900) expect(box.y + box.height).toBeLessThan((await nav.boundingBox())!.y);
    expect(await panel.evaluate(e => { const r = e.getBoundingClientRect(); return e.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2)); })).toBe(true);
    await page.screenshot({ path: `test-results/visual-navigation/more-${width}.png` });
    await expect(toggle).toHaveAttribute('aria-expanded', 'true');
    await page.keyboard.press('Escape');
  }
  for (const [width, height] of [[1024, 240], [390, 320], [844, 390]]) {
    await page.setViewportSize({ width, height });
    const toggle = page.getByRole('button', { name: 'Mais', exact: true }); await toggle.focus(); await toggle.press('Enter');
    await expect(toggle).toHaveAttribute('aria-expanded', 'true');
    await expect(page.locator('.more-panel')).toBeVisible();
    const close = page.locator('.close-more'); await close.focus(); await expect(close).toBeFocused(); await expect(close).toBeInViewport();
    const box = (await close.boundingBox())!; expect(box.y).toBeGreaterThanOrEqual(0); expect(box.y + box.height).toBeLessThanOrEqual(height);
    expect(await close.evaluate(e => { const r = e.getBoundingClientRect(); return e.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2)); })).toBe(true);
    await page.keyboard.press('Escape');
  }
});

test('mobile footer and focused filters stay above the dock including a simulated safe area', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 640 });
  await page.goto('/app/history');
  // Simulate the nonzero safe-area values that desktop Chromium otherwise reports as zero.
  await page.evaluate(() => {
    const sheet = [...document.styleSheets].find(s => s.href?.includes('styles-'))!;
    sheet.insertRule('@media (max-width: 900px) { :root { --dock-clearance: 136px; } .sidebar { bottom: 50px; } }', sheet.cssRules.length);
  });
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
  const dock = (await page.locator('.main-nav').boundingBox())!;
  const footer = (await page.locator('.page-footer').boundingBox())!;
  expect(footer.y + footer.height).toBeLessThanOrEqual(dock.y - 15.5);
  const filter = page.getByLabel('Título', { exact: true });
  await filter.focus(); await expect(filter).toBeFocused();
  const box = (await filter.boundingBox())!; expect(box.y).toBeGreaterThanOrEqual(0); expect(box.y + box.height).toBeLessThan(dock.y);
  await page.getByRole('button', { name: 'Mais', exact: true }).click();
  await expect(page.locator('.more-panel')).toHaveAttribute('data-morphing', '');
  await expect(page.locator('.more-panel')).not.toHaveAttribute('data-morphing');
  const panel = (await page.locator('.more-panel').boundingBox())!;
  expect(panel.y).toBeGreaterThanOrEqual(0); expect(panel.y + panel.height).toBeLessThan(dock.y);
});

test('Mais respects dynamic motion transparency preferences forced colors and opaque fallback', async ({ page }) => {
  await page.goto('/app/');
  const toggle = page.getByRole('button', { name: 'Mais', exact: true }); await toggle.click();
  const panel = page.locator('.more-panel');
  await expect(panel).toHaveCSS('overflow-y', 'hidden');
  await expect(panel).toHaveAttribute('data-morphing', '');
  await page.emulateMedia({ reducedMotion: 'reduce' }); await expect(panel).toHaveCSS('animation-name', 'none');
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-transparency', value: 'reduce' }, { name: 'prefers-reduced-motion', value: 'reduce' }] });
  for (const surface of [panel, page.locator('.main-nav')]) {
    await expect(surface).toHaveCSS('backdrop-filter', 'none'); await expect(surface).toHaveCSS('background-color', 'rgb(28, 32, 35)'); await expect(surface).toHaveCSS('box-shadow', 'none');
  }
  await page.emulateMedia({ forcedColors: 'active', reducedMotion: 'reduce' });
  await expect(panel).toHaveCSS('backdrop-filter', 'none');
  await toggle.press('Tab'); await page.keyboard.press('Shift+Tab'); await expect(toggle).toBeFocused();
  expect(await toggle.evaluate(e => getComputedStyle(e).outlineStyle)).toBe('solid');
  await page.emulateMedia({ forcedColors: 'none' });
  await page.evaluate(() => {
    for (const sheet of [...document.styleSheets]) for (let i = sheet.cssRules.length - 1; i >= 0; i--) {
      const rule = sheet.cssRules[i]; if (rule instanceof CSSSupportsRule && rule.conditionText.includes('backdrop-filter')) sheet.deleteRule(i);
    }
  });
  await expect(panel).toHaveCSS('backdrop-filter', 'none'); await expect(panel).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await page.keyboard.press('Escape'); await expect(toggle).toBeFocused();
});
