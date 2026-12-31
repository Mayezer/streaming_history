import { expect, test } from '@playwright/test';

const movies = [
  { id: '10000000-0000-0000-0000-000000000001', title: 'Mesmo título fictício', year: 2026 },
  { id: '10000000-0000-0000-0000-000000000002', title: 'Mesmo título fictício', year: null },
];
const fixture = { items: movies, number: 0, total: 26, hasNext: true };

test('local search preserves homonyms identity unknown year links and read-only navigation', async ({ page }) => {
  const requests: string[] = [];
  await page.route('**/api/frontend/**', route => {
    expect(route.request().method()).toBe('GET'); requests.push(new URL(route.request().url()).pathname);
    return route.fulfill({ json: fixture });
  });
  await page.goto('/app/movies/search');
  await expect(page).toHaveTitle('Filmes locais — Streaming History');
  await expect(page.locator('.local-movies-list h3')).toHaveText(movies.map(m => m.title));
  for (const movie of movies) {
    const row = page.locator('.local-movies-list li').filter({ hasText: movie.id });
    await expect(row.locator('h3 > a')).toHaveAttribute('href', '/app/movies/' + movie.id);
    await expect(row.getByRole('link', { name: /Registrar visualização/ })).toHaveAttribute('href', '/app/viewings/new?movieId=' + movie.id);
  }
  await expect(page.locator('.local-movies-list li').last()).toContainText('Ano: desconhecido');
  await page.getByRole('button', { name: 'Mais', exact: true }).click();
  await expect(page.getByRole('navigation', { name: 'Navegação complementar' }).getByRole('link', { name: 'Filmes locais', exact: true })).toHaveAttribute('aria-current', 'page');
  await page.keyboard.press('Escape');
  expect(requests).toEqual(['/api/frontend/movies/search', ...movies.map(movie => '/api/frontend/posters/' + movie.id)]);
});

test('applied filters pagination reload and back forward follow the URL while drafts stay separate', async ({ page }) => {
  const queries: string[] = [];
  await page.route('**/api/frontend/movies/search**', route => {
    const url = new URL(route.request().url()); queries.push(url.search);
    return route.fulfill({ json: { ...fixture, number: Number(url.searchParams.get('page') ?? 0) } });
  });
  await page.goto('/app/movies/search?title=Mesmo&year=2026');
  await expect(page.getByLabel('Título', { exact: true })).toHaveValue('Mesmo');
  await page.getByRole('link', { name: 'Próxima', exact: true }).click();
  await expect(page).toHaveURL(/title=Mesmo&year=2026&page=1$/);
  await page.getByLabel('Título', { exact: true }).fill('Rascunho');
  await expect(page.getByRole('link', { name: /clássic/i })).toHaveCount(0);
  await page.getByRole('button', { name: 'Buscar', exact: true }).click();
  await expect(page).toHaveURL(/title=Rascunho&year=2026$/);
  await expect(page.getByRole('heading', { name: 'Resultados locais' })).toBeFocused();
  await page.goBack(); await page.reload();
  await expect(page.getByLabel('Título', { exact: true })).toHaveValue('Mesmo');
  await page.goForward(); await expect(page.getByLabel('Título', { exact: true })).toHaveValue('Rascunho');
  const count = queries.length;
  await page.getByRole('button', { name: 'Buscar', exact: true }).click();
  await expect.poll(() => queries.length).toBe(count + 1);
});

test('invalid filters empty pages and database failure have explicit recovery without private errors', async ({ page }) => {
  let status = 400;
  await page.route('**/api/frontend/movies/search**', route => route.fulfill({ status, json: status === 200
    ? { items: [], number: 5, total: 0, hasNext: false } : { message: 'PRIVATE_DATABASE_PATH' } }));
  await page.goto('/app/movies/search?year=invalid&page=-1');
  await expect(page.getByRole('alert')).toContainText('Confira os filtros');
  await expect(page.getByRole('alert')).not.toContainText('PRIVATE');
  status = 503; await page.getByRole('button', { name: 'Tentar novamente' }).click();
  await expect(page.getByRole('alert')).toContainText('Não foi possível ler');
  status = 200; await page.getByRole('button', { name: 'Tentar novamente' }).click();
  await expect(page.getByRole('heading', { name: 'Nenhum filme nesta consulta' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Voltar à primeira página', exact: true })).toHaveAttribute('href', '/app/movies/search?year=invalid&page=0');
});

test('obsolete reads are cancelled and loading never reuses previous counts', async ({ page }) => {
  let release!: () => void; const hold = new Promise<void>(r => { release = r; });
  await page.route('**/api/frontend/movies/search**', async route => {
    if (new URL(route.request().url()).searchParams.get('title') === 'Lento') await hold;
    await route.fulfill({ json: fixture }).catch(() => {});
  });
  await page.goto('/app/movies/search?title=Lento');
  await expect(page.getByRole('status')).toContainText('Consultando filmes locais');
  await expect(page.locator('.local-movies-list')).toHaveCount(0);
  await page.getByLabel('Título', { exact: true }).fill('Atual');
  await page.getByRole('button', { name: 'Buscar', exact: true }).click();
  await expect(page.locator('.local-movies-list li')).toHaveCount(2); release();
  await expect(page).toHaveURL(/title=Atual$/);
  await expect(page.getByLabel('Título', { exact: true })).toHaveValue('Atual');
});

test('text rendering strict CSP reduced motion and 320–1920px layouts preserve long identities', async ({ page }) => {
  const errors: string[] = []; page.on('pageerror', e => errors.push(e.message));
  await page.addInitScript(() => { (window as unknown as { violations: string[] }).violations = []; document.addEventListener('securitypolicyviolation', e => (window as unknown as { violations: string[] }).violations.push(e.violatedDirective)); });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  const unsafeTitle = '<img src=x onerror=alert(1)>' + 'Obra sem espaço'.repeat(20);
  await page.route('**/api/frontend/movies/search**', route => route.fulfill({ json: { ...fixture, items: [{ ...movies[0], title: unsafeTitle }] } }));
  await page.goto('/app/movies/search');
  await expect(page.locator('.local-movies-list h3')).toHaveText(unsafeTitle);
  await expect(page.locator('.local-movies-list img:not(app-poster img)')).toHaveCount(0);
  await expect(page.locator('.local-movies-list app-poster img')).toHaveCount(1);
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
  expect(await page.locator('.page-heading').evaluate(e => getComputedStyle(e).animationName)).toBe('none');
  await page.getByLabel('Título', { exact: true }).focus();
  expect(await page.getByLabel('Título', { exact: true }).evaluate(e => getComputedStyle(e).outlineStyle)).not.toBe('none');
  expect(errors).toEqual([]);
  expect(await page.evaluate(() => (window as unknown as { violations: string[] }).violations)).toEqual([]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  await page.screenshot({ path: 'test-results/local-movies-desktop.png', fullPage: true, animations: 'disabled' });
  await page.setViewportSize({ width: 390, height: 844 });
  await page.screenshot({ path: 'test-results/local-movies-mobile.png', fullPage: true, animations: 'disabled' });
});
