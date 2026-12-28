import { expect, test } from '@playwright/test';

const fixture = {
  summary: { films: 2, viewings: 4, ratedFilms: 1, averageLabel: '0,00', undatedViewings: 1 },
  recent: [
    { id: '10000000-0000-0000-0000-000000000001', title: 'O observatório fictício', year: 2026, viewings: 3, lastDate: '2026-12-24', ratingLabel: 'Deslike' },
    { id: '10000000-0000-0000-0000-000000000002', title: 'Travessia fictícia', year: null, viewings: 1, lastDate: null, ratingLabel: 'Sem avaliação' },
  ],
  generatedAt: '2026-12-25T16:35:00Z',
};

test('shows actual counts, valid zero, unknown dates and links under strict CSP', async ({ page }) => {
  const failures: string[] = [];
  page.on('pageerror', error => failures.push(error.message));
  await page.addInitScript(() => {
    (window as unknown as { cspViolations: string[] }).cspViolations = [];
    document.addEventListener('securitypolicyviolation', event => {
      (window as unknown as { cspViolations: string[] }).cspViolations.push(event.violatedDirective);
    });
  });
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: fixture }));
  const response = await page.goto('/app/');
  expect(response?.headers()['content-security-policy']).not.toContain('unsafe-');
  await expect(page.getByRole('heading', { name: 'Seu cinema, sua história.' })).toBeVisible();
  await expect(page.locator('.metrics')).toContainText('0,00');
  await expect(page.locator('.metrics dd')).toHaveText(['2', '4', '1', '0,00']);
  await expect(page.getByRole('link', { name: 'O observatório fictício' })).toHaveAttribute('href', '/app/movies/10000000-0000-0000-0000-000000000001');
  await expect(page.locator('time').first()).toHaveText('24/12/2026');
  await expect(page.locator('time').last()).toHaveText('Data desconhecida');
  await expect(page.locator('.film-rating').last()).toContainText('Sem avaliação');
  await expect(page.locator('.updated-at')).toContainText('25/12/2026, 16:35:00 (UTC)');
  await expect(page.getByRole('navigation', { name: 'Navegação principal' }).getByRole('link', { name: 'Início', exact: true })).toHaveAttribute('aria-current', 'page');
  expect(await page.evaluate(() => (window as unknown as { cspViolations: string[] }).cspViolations)).toEqual([]);
  expect(failures).toEqual([]);
  await page.screenshot({ path: 'test-results/overview-desktop.png', fullPage: true, animations: 'disabled' });
});

test('empty library guides registration and never invents a rating', async ({ page }) => {
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: {
    summary: { films: 0, viewings: 0, ratedFilms: 0, averageLabel: 'Sem avaliações', undatedViewings: 0 }, recent: [], generatedAt: fixture.generatedAt,
  } }));
  await page.goto('/app/');
  await expect(page.getByRole('heading', { name: 'Sua primeira sessão começa aqui.' })).toBeVisible();
  await expect(page.locator('.metrics dd')).toHaveText(['0', '0', '0', 'Sem avaliações']);
  await expect(page.locator('.empty-state').getByRole('link', { name: 'Cadastrar filme' })).toHaveAttribute('href', '/app/movies/new');
  await expect(page.getByRole('link', { name: 'Importar histórico', exact: true })).toHaveAttribute('href', '/app/imports');
  await expect(page.locator('.recent-list')).toHaveCount(0);
});

test('loading announces progress without placeholder counts', async ({ page }) => {
  let release!: () => void;
  const wait = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/api/frontend/overview', async route => { await wait; await route.fulfill({ json: fixture }); });
  await page.goto('/app/');
  await expect(page.locator('.data-region').getByRole('status')).toContainText('Consultando seu histórico local');
  await expect(page.locator('.data-region')).toHaveAttribute('aria-busy', 'true');
  await expect(page.locator('.metrics')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Atualizar resumo' })).toBeDisabled();
  release();
  await expect(page.locator('.data-region')).toHaveAttribute('aria-busy', 'false');
});

test('error keeps navigation usable and retry recovers without polling', async ({ page }) => {
  let requests = 0;
  await page.route('**/api/frontend/overview', route => {
    requests++;
    return requests === 1 ? route.fulfill({ status: 503, json: { message: 'FICTIONAL_PRIVATE_FAILURE' } }) : route.fulfill({ json: fixture });
  });
  await page.goto('/app/');
  await expect(page.getByRole('alert')).toContainText('O resumo não carregou.');
  await expect(page.locator('body')).not.toContainText('FICTIONAL_PRIVATE_FAILURE');
  await page.getByRole('button', { name: 'Mais', exact: true }).click();
  await expect(page.getByRole('navigation', { name: 'Navegação complementar' }).getByRole('link', { name: 'Controle de dados' })).toHaveAttribute('href', '/app/data');
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: 'Tentar novamente' }).click();
  await expect(page.locator('.metrics')).toBeVisible();
  expect(requests).toBe(2);
});

test('mobile navigation supports keyboard and small screens without overflow', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: fixture }));
  await page.goto('/app/');
  const toggle = page.getByRole('button', { name: 'Mais', exact: true });
  await expect(page.getByRole('navigation', { name: 'Navegação principal' })).toBeVisible();
  await toggle.focus();
  await page.keyboard.press('Enter');
  await expect(toggle).toHaveAttribute('aria-expanded', 'true');
  await expect(page.getByRole('link', { name: 'Controle de dados' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(toggle).toBeFocused();
  await expect(toggle).toHaveAttribute('aria-expanded', 'false');
  await page.screenshot({ path: 'test-results/overview-mobile.png', fullPage: true, animations: 'disabled' });
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  }
});

test('skip link and reduced motion work without an animation dependency', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: fixture }));
  await page.goto('/app/');
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Pular para o conteúdo' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.locator('#conteudo')).toBeFocused();
  expect(await page.locator('.cinema-entry').evaluate(element => getComputedStyle(element).animationName)).toBe('none');
});

test('personal titles render as text and not executable markup', async ({ page }) => {
  const unsafeTitle = '<img src=x onerror="document.title=\'unsafe\'">';
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: { ...fixture, recent: [{ ...fixture.recent[0], title: unsafeTitle }] } }));
  await page.goto('/app/');
  await expect(page.locator('.film-identity h3')).toHaveText(unsafeTitle);
  await expect(page.locator('.film-identity img')).toHaveCount(0);
  await expect(page).toHaveTitle('Início — Streaming History');
});

test('deep links render a recovery screen and missing scripts stay 404', async ({ page, request }) => {
  await page.goto('/app/caminho-inexistente');
  await expect(page.getByRole('heading', { name: 'Página não encontrada' })).toBeVisible();
  await page.getByRole('link', { name: 'Voltar ao início' }).click();
  await expect(page).toHaveURL(/\/app\/$/);
  expect((await request.get('/ui/missing-script.js')).status()).toBe(404);
});

test('without JavaScript the application explains how to enable it', async ({ browser }) => {
  const context = await browser.newContext({ javaScriptEnabled: false });
  const page = await context.newPage();
  await page.goto('/app/');
  await expect(page.locator('noscript p')).toBeVisible();
  await expect(page.locator('noscript p')).toContainText('Ative o JavaScript e recarregue a página');
  await expect(page.locator('noscript a')).toHaveCount(0);
  await expect(page.getByRole('link', { name: /clássic/i })).toHaveCount(0);
  await context.close();
});
