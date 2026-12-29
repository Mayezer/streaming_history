import { expect, test } from '@playwright/test';

test.beforeEach(async ({ page }) => {
  await page.route('**/api/frontend/**', route => route.fulfill({ status: 503, json: {} }));
  await page.goto('/app/statistics');
  await expect(page.getByLabel('De', { exact: true })).toHaveAttribute('data-date-reel', '');
});

test('opening and cancelling retains an unknown date and native field identity', async ({ page }) => {
  const field = page.getByLabel('De', { exact: true });
  await expect(field).toHaveValue(''); await field.press('Alt+ArrowDown');
  const popup = page.getByRole('dialog', { name: 'Escolher data — De' }); await expect(popup).toBeVisible();
  await expect(popup.getByRole('spinbutton')).toHaveCount(3);
  await expect(field).toHaveValue('');
  await popup.getByRole('button', { name: 'Fechar', exact: true }).click();
  await expect(field).toHaveValue(''); await expect(field).toBeFocused();
  expect(await field.evaluate((node: HTMLInputElement) => node.type + ':' + node.name)).toBe('date:from');
});

test('typed drum segments preserve leap days and submit only ISO dates through the existing form', async ({ page }) => {
  const field = page.getByLabel('De', { exact: true }); await field.click();
  const popup = page.getByRole('dialog');
  for (const [name, value] of [['Ano', '2024'], ['Mês', '2'], ['Dia', '29']]) {
    const segment = popup.getByRole('spinbutton', { name, exact: true }); await segment.fill(value!); await segment.press('Tab');
  }
  await popup.getByRole('button', { name: 'Usar data', exact: true }).click(); await expect(field).toHaveValue('2024-02-29');
  const request = page.waitForRequest(request => request.url().includes('/api/frontend/statistics?'));
  await page.getByRole('button', { name: 'Aplicar período' }).click();
  expect(new URL((await request).url()).searchParams.get('from')).toBe('2024-02-29');
  await expect(page).toHaveURL(/from=2024-02-29/);
});

test('wheel, keyboard and drag use bounded date segments without writing before confirmation', async ({ page }) => {
  const field = page.getByLabel('De', { exact: true }); await field.fill('2024-02-29'); await field.press('Alt+ArrowDown');
  const popup = page.getByRole('dialog'), month = popup.getByRole('spinbutton', { name: 'Mês', exact: true });
  await month.hover(); await page.mouse.wheel(0, 60); await expect(month).toHaveAttribute('aria-valuenow', '3');
  await expect(field).toHaveValue('2024-02-29');
  const year = popup.getByRole('spinbutton', { name: 'Ano', exact: true });
  await year.press('ArrowUp'); await expect(year).toHaveAttribute('aria-valuenow', '2025');
  const column = popup.locator('.date-reel-column').last(), box = (await column.boundingBox())!;
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2); await page.mouse.down();
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2 - 84, { steps: 10 }); await page.mouse.up();
  await expect.poll(async () => Number(await year.getAttribute('aria-valuenow'))).toBeGreaterThan(2025);
  await page.keyboard.press('Escape'); await expect(field).toHaveValue('2024-02-29');
});

test('native minimum maximum clearing and required validity remain intact', async ({ page }) => {
  const field = page.getByLabel('De', { exact: true });
  await field.evaluate((input: HTMLInputElement) => { input.min = '2024-02-01'; input.max = '2024-02-29'; input.required = true; input.value = '2024-02-29'; });
  await field.press('Alt+ArrowDown'); const popup = page.getByRole('dialog');
  const month = popup.getByRole('spinbutton', { name: 'Mês', exact: true }); await month.fill('3'); await month.press('Tab');
  await expect(popup.getByRole('button', { name: 'Usar data', exact: true })).toBeDisabled();
  await expect(field).toHaveValue('2024-02-29');
  await popup.getByRole('button', { name: 'Limpar', exact: true }).click(); await expect(field).toHaveValue('');
  expect(await field.evaluate((input: HTMLInputElement) => input.validity.valueMissing)).toBe(true);
});

test('picker stays inside mobile viewports, follows preferences and is removed on navigation', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  for (const width of [320, 390, 768, 1440, 3440]) {
    await page.setViewportSize({ width, height: 640 });
    await page.getByLabel('De', { exact: true }).press('Alt+ArrowDown');
    const popup = page.getByRole('dialog'); const box = (await popup.boundingBox())!;
    expect(box.x).toBeGreaterThanOrEqual(0); expect(box.x + box.width).toBeLessThanOrEqual(width);
    expect(box.y).toBeGreaterThanOrEqual(0); expect(box.y + box.height).toBeLessThanOrEqual(640);
    await popup.getByRole('spinbutton', { name: 'Dia', exact: true }).press('ArrowDown');
    await page.screenshot({ path: `test-results/visual-date-reel/picker-${width}.png` });
    await page.keyboard.press('Escape');
  }
  await page.getByLabel('De', { exact: true }).press('Alt+ArrowDown');
  await page.locator('.main-nav').getByRole('link', { name: 'Início', exact: true }).click();
  await expect(page.locator('.date-reel-popup')).toHaveCount(0);
});

test('confirmation lands a moving wheel and rejects invalid typed year digits', async ({ page }) => {
  const field = page.getByLabel('De', { exact: true }); await field.fill('2024-02-29'); await field.press('Alt+ArrowDown');
  const popup = page.getByRole('dialog'); await popup.getByRole('spinbutton', { name: 'Mês', exact: true }).hover();
  await page.mouse.wheel(0, 60);
  await popup.getByRole('button', { name: 'Usar data', exact: true }).click();
  await expect(field).toHaveValue('2024-03-29');
  await field.press('Alt+ArrowDown');
  const year = popup.getByRole('spinbutton', { name: 'Ano', exact: true }); await year.fill('10000'); await year.press('Tab');
  await expect(popup.getByRole('button', { name: 'Usar data', exact: true })).toBeDisabled();
  await expect(field).toHaveValue('2024-03-29');
});

test('empty or ambiguous months never change the date and the calendar button owns the dialog state', async ({ page }) => {
  const input = page.getByLabel('De', { exact: true });
  const trigger = page.getByRole('button', { name: 'Escolher data — De', exact: true });
  await input.fill('2026-08-16');
  await expect(input).not.toHaveAttribute('aria-expanded');
  await expect(trigger).toHaveAttribute('aria-expanded', 'false');
  await trigger.press('Enter');
  const popup = page.getByRole('dialog'), month = popup.getByRole('spinbutton', { name: 'Mês' });
  const apply = popup.getByRole('button', { name: 'Usar data' });
  await expect(trigger).toHaveAttribute('aria-expanded', 'true');
  await expect(trigger).toHaveAttribute('aria-controls', (await popup.getAttribute('id'))!);
  for (const token of ['', 'j', 'ma', '0', '13', '1e1']) {
    await month.fill(token);
    await month.press(token === '' ? 'Tab' : 'Enter');
    await expect(month).toHaveValue(token);
    await expect(month).toHaveAttribute('aria-invalid', 'true');
    await expect(apply).toBeDisabled();
    await expect(input).toHaveValue('2026-08-16');
  }
  await month.fill('Março');
  await apply.click();
  await expect(input).toHaveValue('2026-03-16');
  await expect(trigger).toBeFocused();
  await expect(trigger).toHaveAttribute('aria-expanded', 'false');
});
