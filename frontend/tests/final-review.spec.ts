import { expect, test } from '@playwright/test';

const id = '10000000-0000-0000-0000-000000000001';
const paths = ['', 'history', 'statistics', 'movies/search', 'movies/new', `movies/${id}`, `movies/${id}/rating`,
  `movies/${id}/catalog`, `viewings/new?movieId=${id}`, `viewings/${id}/edit`, `viewings/${id}/delete`,
  'recommendations', 'recommendations/rewatch', 'recommendations/feedback', 'recommendations/Q11/rating',
  'recommendations/Q11/preferences', 'recommendations/Q11/availability', 'recommendations/model',
  'recommendations/training', 'recommendations/comparison', 'catalog/search', 'catalog/Q11', 'catalog/update',
  'imports', `imports/${id}`, `imports/${id}/items/1`, 'data', 'data/restore', 'missing'];

test('every route retains recovery landmarks titles CSP and 320–1920px layout when local reads fail', async ({ page }) => {
  test.setTimeout(120_000);
  const errors: string[] = []; page.on('pageerror', e => errors.push(e.message));
  const methods: string[] = [];
  await page.route('**/api/frontend/**', route => { methods.push(route.request().method()); return route.fulfill({ status: 503, json: {} }); });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.addInitScript(() => { (window as unknown as { violations: string[] }).violations = []; document.addEventListener('securitypolicyviolation', e => (window as unknown as { violations: string[] }).violations.push(e.violatedDirective)); });
  for (const path of paths) {
    await page.goto('/app/' + path);
    await expect(page.locator('main h1')).toHaveCount(1);
    await expect(page.locator('main h1')).toBeVisible();
    await expect(page).toHaveTitle(/.+ — Streaming History$/);
    await expect(page.locator('main [aria-busy="true"]')).toHaveCount(0);
    for (const width of [320, 390, 768, 1024, 1440, 1920]) {
      await page.setViewportSize({ width, height: 1000 });
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), path + ' at ' + width).toBe(true);
    }
    expect(await page.evaluate(() => (window as unknown as { violations: string[] }).violations), path).toEqual([]);
    await page.getByRole('button', { name: 'Mais', exact: true }).click();
    await expect(page.getByRole('link', { name: /clássic/i })).toHaveCount(0);
    await page.keyboard.press('Escape');
  }
  expect(errors).toEqual([]); expect(methods.every(method => method === 'GET')).toBe(true);
});

test('screen navigation focuses the new heading and leaves query updates to the current screen', async ({ page }) => {
  await page.route('**/api/frontend/**', route => route.fulfill({ status: 503, json: {} }));
  await page.goto('/app/');
  await page.getByRole('button', { name: 'Mais', exact: true }).click();
  await page.getByRole('navigation', { name: 'Navegação complementar' }).getByRole('link', { name: 'Filmes locais', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Filmes locais', exact: true })).toBeFocused();
  await page.getByLabel('Título', { exact: true }).fill('Busca'); await page.getByRole('button', { name: 'Buscar', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Resultados locais' })).toBeFocused();
  await page.goBack(); await expect(page.getByRole('heading', { name: 'Resultados locais' })).toBeFocused();
  await page.goBack(); await expect(page.getByRole('heading', { name: 'Seu cinema, sua história.' })).toBeFocused();
});

test('mobile disclosure closes on current-page selection backdrop focus exit escape and desktop resize', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.route('**/api/frontend/**', route => route.fulfill({ status: 503, json: {} }));
  await page.goto('/app/');
  const toggle = page.getByRole('button', { name: 'Mais', exact: true });
  const nav = page.getByRole('navigation', { name: 'Navegação principal' });
  const secondary = page.getByRole('navigation', { name: 'Navegação complementar' });
  await toggle.click(); await nav.getByRole('link', { name: 'Início', exact: true }).click();
  await expect(toggle).toHaveAttribute('aria-expanded', 'false'); await expect(page.locator('main')).toBeFocused();
  await toggle.click(); await page.locator('.menu-backdrop').click({ position: { x: 5, y: 5 } });
  await expect(toggle).toBeFocused(); await expect(toggle).toHaveAttribute('aria-expanded', 'false');
  await toggle.press('Enter'); await expect(toggle).toHaveAttribute('aria-expanded', 'true'); await page.keyboard.press('Tab');
  await expect(secondary.getByRole('link', { name: 'Filmes locais', exact: true })).toBeFocused();
  await page.keyboard.press('Escape'); await expect(toggle).toBeFocused();
  await toggle.click(); await expect(secondary).toBeVisible(); await page.locator('.close-more').focus(); await page.keyboard.press('Tab');
  await expect(toggle).toHaveAttribute('aria-expanded', 'false');
  await expect(page.locator('.topbar .wordmark')).toBeFocused();
  await toggle.click(); await expect(secondary).toBeVisible(); await page.setViewportSize({ width: 1440, height: 1000 });
  await expect(toggle).toHaveAttribute('aria-expanded', 'false'); await expect(toggle).toBeFocused();
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(toggle).toHaveAttribute('aria-expanded', 'false'); await expect(nav).toBeVisible(); await expect(secondary).not.toBeVisible();
});

test('forced colors and short desktop heights keep navigation scrollable and recovery visible', async ({ page }) => {
  await page.route('**/api/frontend/**', route => route.fulfill({ status: 503, json: {} }));
  await page.emulateMedia({ forcedColors: 'active', reducedMotion: 'reduce' });
  await page.setViewportSize({ width: 1024, height: 480 }); await page.goto('/app/');
  await page.getByRole('button', { name: 'Mais', exact: true }).click();
  const close = page.locator('.close-more');
  await close.focus(); await expect(close).toBeInViewport();
  expect(await page.locator('.sidebar').evaluate(e => getComputedStyle(e).overflowY)).toBe('auto');
  await page.getByRole('link', { name: 'Pular para o conteúdo' }).focus(); await page.keyboard.press('Enter');
  await expect(page.locator('main')).toBeFocused();
  await expect(page.getByRole('heading', { name: 'O resumo não carregou.' })).toBeVisible();
});
