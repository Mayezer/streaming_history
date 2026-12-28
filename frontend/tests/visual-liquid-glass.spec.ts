import { expect, test } from '@playwright/test';

test('page chrome and content fill the available monitor width through 3440px', async ({ page }) => {
  await page.route('**/api/frontend/**', route => route.fulfill({ status: 503, json: {} }));
  await page.emulateMedia({ reducedMotion: 'reduce' });
  for (const width of [1440, 1920, 2560, 3440]) {
    await page.setViewportSize({ width, height: 1200 });
    await page.goto('/app/');
    await expect(page.locator('main h1')).toBeVisible();
    const available = await page.locator('.workspace').evaluate(node => {
      const style = getComputedStyle(node);
      return node.getBoundingClientRect().width - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight);
    });
    for (const selector of ['.topbar', 'main', '.page-footer']) {
      expect((await page.locator(selector).boundingBox())!.width, `${selector} at ${width}`).toBeGreaterThanOrEqual(available * .98);
    }
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
});

for (const width of [390, 1440]) test(`one movable lens follows routes and drag selection at ${width}px`, async ({ page }) => {
  await page.setViewportSize({ width, height: 1000 });
  await page.route('**/api/frontend/**', route => route.fulfill({ status: 503, json: {} }));
  await page.goto('/app/');
  const nav = page.locator('.main-nav'), lens = nav.locator('.nav-lens');
  await expect(lens).toHaveCount(1);
  const history = nav.getByRole('link', { name: 'Meu histórico', exact: true });
  await history.click();
  await expect(history).toHaveAttribute('aria-current', 'page');
  await expect.poll(async () => {
    const a = (await lens.boundingBox())!, b = (await history.boundingBox())!;
    return Math.abs((width > 900 ? a.y + a.height / 2 : a.x + a.width / 2) - (width > 900 ? b.y + b.height / 2 : b.x + b.width / 2));
  }).toBeLessThan(2);
  const from = (await history.boundingBox())!, target = (await nav.getByRole('link', { name: 'Estatísticas', exact: true }).boundingBox())!;
  await page.mouse.move(from.x + from.width / 2, from.y + from.height / 2);
  await page.mouse.down();
  await expect(lens).toHaveAttribute('data-lift', 'raised');
  await page.mouse.move(target.x + target.width / 2, target.y + target.height / 2, { steps: 10 });
  await page.mouse.up();
  await expect(page).toHaveURL(/\/app\/statistics$/);
  await expect(lens).toHaveAttribute('data-lift', 'rest');
  await expect(nav.locator('[aria-current="page"]')).toHaveCount(1);
});

test('More moves one clipped surface and reverses without API calls or persistent state', async ({ page }) => {
  const requests: string[] = [], errors: string[] = [];
  await page.route('**/api/frontend/**', route => { requests.push(route.request().url()); return route.fulfill({ status: 503, json: {} }); });
  page.on('pageerror', error => errors.push(error.message));
  await page.goto('/app/'); await expect(page.locator('.nav-lens')).toHaveCount(1);
  const toggle = page.locator('.more-toggle'), panel = page.locator('.more-panel');
  const before = [...requests];
  await toggle.press('Enter'); await expect(panel).toHaveAttribute('data-morphing', '');
  await expect(panel).toHaveCSS('overflow-y', 'hidden');
  await expect(panel).not.toHaveAttribute('data-morphing', '', { timeout: 4000 });
  await page.keyboard.press('Escape'); await expect(toggle).toBeFocused();
  await expect(panel).toHaveAttribute('aria-hidden', 'true');
  await toggle.press('Enter'); await expect(toggle).toHaveAttribute('aria-expanded', 'true');
  await expect(panel).not.toHaveAttribute('data-morphing', '', { timeout: 4000 });
  await page.keyboard.press('Escape');
  await page.evaluate(() => {
    Object.defineProperty(document, 'hidden', { configurable: true, get: () => true });
    document.dispatchEvent(new Event('visibilitychange'));
  });
  await expect(panel).toBeHidden();
  await page.evaluate(() => { delete (document as any).hidden; document.dispatchEvent(new Event('visibilitychange')); });
  expect(requests).toEqual(before);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  expect(errors).toEqual([]);
});

test('native controls remain usable without WebGL and remove motion dynamically', async ({ page }) => {
  await page.addInitScript(() => {
    const getContext = HTMLCanvasElement.prototype.getContext;
    HTMLCanvasElement.prototype.getContext = function(type: string, ...args: unknown[]) {
      return type === 'webgl2' ? null : getContext.apply(this, [type, ...args] as any);
    } as typeof getContext;
  });
  await page.route('**/api/frontend/**', route => route.fulfill({ status: 503, json: {} }));
  await page.goto('/app/');
  const nav = page.locator('.main-nav');
  await expect(nav.locator('.nav-lens')).toHaveCount(1);
  await expect(nav).not.toHaveAttribute('data-glass-ready');
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await nav.getByRole('link', { name: 'Rever filmes', exact: true }).press('Enter');
  await expect(page).toHaveURL(/\/app\/recommendations\/rewatch$/);
  await page.locator('.more-toggle').press('Space');
  await expect(page.locator('.more-panel')).toBeVisible();
  await expect(page.locator('.menu-glass-bridge')).toBeHidden();
  await page.emulateMedia({ forcedColors: 'active' });
  await expect(nav.locator('.nav-lens')).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(page.locator('.more-toggle')).toBeFocused();
});

test('button spring preserves native submission and releases outside without an accidental action', async ({ page }) => {
  let reads = 0;
  await page.route('**/api/frontend/overview', route => { reads++; return route.fulfill({ status: 503, json: {} }); });
  await page.route('**/api/frontend/recommendations', route => route.fulfill({ status: 503, json: {} }));
  await page.goto('/app/');
  const button = page.locator('.data-region .error-state button');
  await expect(button).toHaveAttribute('data-glass-motion', '');
  const rect = (await button.boundingBox())!;
  await page.mouse.move(rect.x + rect.width / 2, rect.y + rect.height / 2); await page.mouse.down();
  await expect.poll(() => button.evaluate(e => parseFloat(getComputedStyle(e).scale))).toBeGreaterThan(1.05);
  await page.mouse.move(rect.x + rect.width + 60, rect.y + rect.height / 2, { steps: 6 }); await page.mouse.up();
  await expect.poll(() => button.evaluate(e => Math.abs(parseFloat(getComputedStyle(e).scale) - 1))).toBeLessThan(.001);
  expect(reads).toBe(1);
  await button.press('Enter'); await expect.poll(() => reads).toBe(2);
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await expect.poll(() => button.evaluate(e => getComputedStyle(e).scale)).toBe('none');
});

test('CSS glass keeps source motion without shaders, canvas snapshots or CSP violations', async ({ page }) => {
  const errors: string[] = [];
  page.on('pageerror', error => errors.push(error.message));
  await page.addInitScript(() => {
    (window as any).violations = [];
    document.addEventListener('securitypolicyviolation', event => (window as any).violations.push(event.violatedDirective));
  });
  await page.route('**/api/frontend/**', route => route.fulfill({ status: 503, json: {} }));
  await page.goto('/app/'); await expect(page.locator('.nav-lens')).toHaveCount(1);
  await expect(page.locator('.liquid-canvas')).toHaveCount(0);
  for (const width of [320, 390, 768, 866, 1024, 1440, 3440]) {
    await page.setViewportSize({ width, height: 1000 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
  }
  await page.emulateMedia({ forcedColors: 'active' });
  await expect(page.locator('.nav-lens')).toHaveCount(0);
  expect(await page.evaluate(() => (window as any).violations)).toEqual([]); expect(errors).toEqual([]);
});
