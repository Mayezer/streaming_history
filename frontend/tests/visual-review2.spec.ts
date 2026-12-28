import { expect, test } from '@playwright/test';

test.beforeEach(async ({ page }) => {
  await page.route('**/api/frontend/**', route => route.fulfill({ status: 503, json: {} }));
});

test('entering and reloading never initialize WebGL or synchronous shader rendering', async ({ page }) => {
  await page.addInitScript(() => {
    (window as any).webglStarts = 0;
    const context = HTMLCanvasElement.prototype.getContext;
    HTMLCanvasElement.prototype.getContext = function(type: string, ...args: unknown[]) {
      if (type === 'webgl2') (window as any).webglStarts++;
      return context.apply(this, [type, ...args] as any);
    } as typeof context;
  });
  await page.goto('/app/');
  await expect(page.locator('.nav-lens')).toHaveCount(1);
  expect(await page.evaluate(() => (window as any).webglStarts)).toBe(0);
  await page.reload();
  await expect(page.locator('.nav-lens')).toHaveCount(1);
  expect(await page.evaluate(() => (window as any).webglStarts)).toBe(0);
});

test('action labels have room inside their surface and hover does not underline actions', async ({ page }) => {
  await page.goto('/app/');
  const action = page.locator('.topbar .text-action');
  expect(await action.evaluate(e => parseFloat(getComputedStyle(e).paddingInlineStart))).toBeGreaterThanOrEqual(12);
  await action.hover(); await expect(action).toHaveCSS('text-decoration-line', 'none');
  for (const control of await page.locator('button.text-action:enabled, a.text-action, a.button').all()) {
    if (await control.isVisible()) { await control.hover(); await expect(control).toHaveCSS('text-decoration-line', 'none'); }
  }
});

test('More clips its contents to its actual moving surface through rapid reversal', async ({ page }) => {
  await page.clock.install(); await page.goto('/app/');
  await expect(page.locator('.nav-lens')).toHaveCount(1);
  const toggle = page.locator('.more-toggle'), panel = page.locator('.more-panel');
  await toggle.press('Enter'); await page.clock.runFor(110);
  await expect(panel).toHaveAttribute('data-morphing', '');
  await expect(panel).toHaveCSS('overflow-y', 'hidden');
  await page.keyboard.press('Escape'); await page.clock.runFor(80);
  await toggle.press('Enter'); await page.clock.runFor(1600);
  await expect(toggle).toHaveAttribute('aria-expanded', 'true');
  await expect(panel).not.toHaveAttribute('data-morphing');
  await expect(panel.getByRole('link', { name: 'Controle de dados' })).toBeVisible();
});
