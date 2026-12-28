import { expect, test, Page } from '@playwright/test';

const fixture = {
  summary: { films: 3, viewings: 5, ratedFilms: 2, averageLabel: '5,00', undatedViewings: 2 },
  periods: [{ year: 2026, films: 2, viewings: 2 }, { year: 2025, films: 1, viewings: 1 }],
  genres: [
    { id: 'Q123', label: 'Mesmo gênero fictício', films: 2, viewings: 3 },
    { id: 'Q124', label: 'Mesmo gênero fictício', films: 1, viewings: 2 },
    { id: 'Q125', label: null, films: 1, viewings: 1 },
    { id: null, label: null, films: 1, viewings: 1 },
  ],
  generatedAt: '2026-12-25T12:00:00Z',
};
const empty = {
  ...fixture, summary: { films: 0, viewings: 0, ratedFilms: 0, averageLabel: 'Sem avaliações', undatedViewings: 2 },
  periods: [], genres: [],
};

async function open(page: Page, query = ''): Promise<void> {
  await page.route('**/api/frontend/statistics**', route => route.fulfill({ json: fixture }));
  await page.goto('/app/statistics' + query);
  await expect(page.getByRole('definition').first()).toHaveText('3');
}

test('statistics deep link renders exact server data and distinct identities with private CSP', async ({ page }) => {
  const errors: string[] = [];
  const requests: { method: string; url: string }[] = [];
  page.on('pageerror', error => errors.push(error.message));
  page.on('request', request => requests.push({ method: request.method(), url: request.url() }));
  await page.addInitScript(() => {
    (window as unknown as { violations: string[] }).violations = [];
    document.addEventListener('securitypolicyviolation', event => (window as unknown as { violations: string[] }).violations.push(event.violatedDirective));
  });
  await open(page);
  await expect(page).toHaveTitle('Estatísticas — Streaming History');
  await expect(page.getByRole('definition')).toHaveText(['3', '5', '2', '5,00']);
  await expect(page.locator('.statistics-period')).toHaveText('Todo o histórico');
  await expect(page.locator('.undated-note')).toContainText('2 sessão(ões) sem data em todo o histórico: incluída(s) no resumo');
  await expect(page.getByRole('table', { name: 'Consumo anual — valores exatos' }).getByRole('row')).toHaveText([
    'AnoFilmes distintosSessões', '202622', '202511',
  ]);
  const genres = page.getByRole('table', { name: 'Consumo por gênero — valores exatos' });
  await expect(genres.getByRole('row')).toHaveCount(5);
  await expect(genres.getByRole('row').nth(1)).toHaveText('Mesmo gênero fictícioQ12323');
  await expect(genres.getByRole('row').nth(2)).toHaveText('Mesmo gênero fictícioQ12412');
  await expect(genres.getByRole('row').nth(3)).toHaveText('Q12511');
  await expect(genres.getByRole('row').nth(4)).toHaveText('Sem gênero informado11');
  await expect(page.locator('.metrics-note')).toContainText('não reconstrói opiniões do passado');
  await expect(page.locator('#genres-help')).toContainText('os totais podem se sobrepor');
  await expect(page.locator('.updated-at')).toContainText('25/12/2026, 12:00:00 (UTC)');
  await expect(page.getByRole('navigation', { name: 'Navegação principal' }).getByRole('link', { name: 'Estatísticas', exact: true })).toHaveAttribute('aria-current', 'page');
  expect(requests.every(request => request.method === 'GET' && new URL(request.url).origin === 'http://127.0.0.1:4173')).toBe(true);
  expect(await page.evaluate(() => (window as unknown as { violations: string[] }).violations)).toEqual([]);
  expect(errors).toEqual([]);
  await page.screenshot({ path: 'test-results/statistics-desktop.png', fullPage: true, animations: 'disabled' });
});

test('period filters preserve URL reload back forward and history links', async ({ page }) => {
  const queries: string[] = [];
  await page.route('**/api/frontend/statistics**', route => {
    queries.push(new URL(route.request().url()).search);
    return route.fulfill({ json: fixture });
  });
  await page.goto('/app/statistics?from=2026-01-01&to=2026-01-02');
  await expect(page.locator('.statistics-period')).toHaveText('De 01/01/2026 até 02/01/2026');
  await expect(page.getByLabel('De', { exact: true })).toHaveValue('2026-01-01');
  await expect(page.getByRole('link', { name: /clássic/i })).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Consultar histórico deste período' })).toHaveAttribute('href', '/app/history?from=2026-01-01&to=2026-01-02');
  await expect(page.locator('.undated-note')).toContainText('fora dos totais deste período');
  await page.getByLabel('Até', { exact: true }).fill('');
  // Draft fields never relabel the already applied report.
  await expect(page.locator('.statistics-period')).toContainText('até 02/01/2026');
  expect(queries).toHaveLength(1);
  await page.getByRole('button', { name: 'Aplicar período' }).click();
  await expect(page.locator('.statistics-period')).toHaveText('Desde 01/01/2026');
  await expect(page.locator('#statistics-results-title')).toBeFocused();
  await page.reload();
  await expect(page.getByLabel('Até', { exact: true })).toHaveValue('');
  await page.goBack();
  await expect(page.getByLabel('Até', { exact: true })).toHaveValue('2026-01-02');
  await expect(page.locator('.statistics-period')).toContainText('até 02/01/2026');
  await page.goForward();
  await expect(page.locator('.statistics-period')).toHaveText('Desde 01/01/2026');
  await page.getByLabel('De', { exact: true }).fill('');
  await page.getByLabel('Até', { exact: true }).fill('2025-12-31');
  await page.getByRole('button', { name: 'Aplicar período' }).click();
  await expect(page.locator('.statistics-period')).toHaveText('Até 31/12/2025');
  expect(new URL(page.url()).searchParams.get('from')).toBeNull();
  await page.getByRole('link', { name: 'Limpar período', exact: true }).click();
  await expect(page).toHaveURL(/\/app\/statistics$/);
  await expect(page.getByLabel('Até', { exact: true })).toHaveValue('');
  await expect(page.locator('.statistics-period')).toHaveText('Todo o histórico');
});

test('manual refresh uses applied dates and identical submissions refresh in either query order', async ({ page }) => {
  let requests = 0;
  const queries: string[] = [];
  await page.route('**/api/frontend/statistics**', route => {
    requests++; queries.push(new URL(route.request().url()).search);
    return route.fulfill({ json: { ...fixture, summary: { ...fixture.summary, viewings: requests } } });
  });
  await page.goto('/app/statistics?to=2026-01-02&from=2026-01-01');
  await expect(page.getByRole('definition').nth(1)).toHaveText('1');
  await page.getByRole('button', { name: 'Aplicar período' }).click();
  await expect(page.getByRole('definition').nth(1)).toHaveText('2');
  await page.getByLabel('De', { exact: true }).fill('2025-01-01');
  await page.getByRole('button', { name: 'Atualizar estatísticas' }).click();
  await expect(page.getByRole('definition').nth(1)).toHaveText('3');
  await expect(page.getByLabel('De', { exact: true })).toHaveValue('2026-01-01');
  expect(queries).toEqual(Array(3).fill('?to=2026-01-02&from=2026-01-01'));
  await page.getByRole('link', { name: 'Limpar período', exact: true }).click();
  await expect(page.locator('.statistics-period')).toHaveText('Todo o histórico');
  await page.getByLabel('De', { exact: true }).fill('2025-01-01');
  await page.getByRole('link', { name: 'Limpar período', exact: true }).click();
  await expect(page.getByLabel('De', { exact: true })).toHaveValue('');
});

test('loading hides previous report and an unavailable query can be retried safely', async ({ page }) => {
  let attempts = 0;
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/api/frontend/statistics**', async route => {
    attempts++;
    if (attempts === 2) { await pending; await route.fulfill({ status: 503, json: { message: 'PRIVATE_DATABASE_DETAILS' } }); }
    else await route.fulfill({ json: fixture });
  });
  await page.goto('/app/statistics?from=2026-01-01');
  await expect(page.locator('.statistics-metrics')).toBeVisible();
  await page.getByRole('button', { name: 'Atualizar estatísticas' }).click();
  await expect(page.getByRole('status')).toHaveText('Consultando suas estatísticas locais…');
  await expect(page.locator('.data-region')).toHaveAttribute('aria-busy', 'true');
  await expect(page.locator('.statistics-metrics')).toHaveCount(0);
  await expect(page.getByRole('table')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Atualizar estatísticas' })).toBeDisabled();
  release();
  await expect(page.getByRole('alert')).toContainText('As estatísticas não carregaram.');
  await expect(page.locator('body')).not.toContainText('PRIVATE_DATABASE_DETAILS');
  await page.getByRole('button', { name: 'Tentar novamente' }).click();
  await expect(page.locator('.statistics-metrics')).toBeVisible();
  await expect(page).toHaveURL(/from=2026-01-01/);
  expect(attempts).toBe(3);
});

test('invalid dates and inverted periods can be corrected or cleared without exposing server errors', async ({ page }) => {
  await page.route('**/api/frontend/statistics**', route => {
    const from = new URL(route.request().url()).searchParams.get('from');
    return from && from !== '2026-01-01' ? route.fulfill({ status: 400, json: { message: 'PRIVATE_TRACE' } }) : route.fulfill({ json: fixture });
  });
  await page.goto('/app/statistics?from=2026-12-31&to=2026-01-01');
  await expect(page.getByRole('alert')).toContainText('Confira o período.');
  await expect(page.getByLabel('De', { exact: true })).toHaveValue('2026-12-31');
  await expect(page.locator('body')).not.toContainText('PRIVATE_TRACE');
  await page.getByLabel('De', { exact: true }).fill('2026-01-01');
  await page.getByRole('button', { name: 'Aplicar período' }).click();
  await expect(page.locator('.statistics-period')).toHaveText('De 01/01/2026 até 01/01/2026');
  await page.goto('/app/statistics?from=not-a-date');
  await expect(page.getByRole('alert')).toContainText('Confira o período.');
  await page.getByRole('alert').getByRole('link', { name: 'Limpar período' }).click();
  await expect(page.locator('.statistics-period')).toHaveText('Todo o histórico');
});

test('empty periods and empty libraries offer distinct recovery actions without inventing data', async ({ page }) => {
  await page.route('**/api/frontend/statistics**', route => route.fulfill({ json: empty }));
  await page.goto('/app/statistics?to=2025-12-31');
  await expect(page.getByRole('heading', { name: 'Nenhuma sessão neste período.' })).toBeVisible();
  await expect(page.getByRole('definition')).toHaveText(['0', '0', '0', 'Sem avaliações']);
  await expect(page.locator('.undated-note')).toContainText('2 sessão(ões) sem data');
  await expect(page.getByRole('table')).toHaveCount(0);
  await page.getByRole('link', { name: 'Consultar todo o histórico' }).click();
  await expect(page.getByRole('heading', { name: 'Sua primeira sessão começa aqui.' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Importar histórico', exact: true })).toHaveAttribute('href', '/app/imports');
  await expect(page.getByRole('link', { name: 'Cadastrar filme', exact: true }).last()).toHaveAttribute('href', '/app/movies/new');
});

test('unknown dates keep annual absence explicit and a zero mean stays distinct from no ratings', async ({ page }) => {
  let requests = 0;
  await page.route('**/api/frontend/statistics**', route => {
    requests++;
    return route.fulfill({ json: {
      ...fixture, periods: [], genres: [{ id: null, label: null, films: 1, viewings: 2 }],
      summary: { films: 1, viewings: 2, ratedFilms: requests === 1 ? 0 : 1, averageLabel: requests === 1 ? 'Sem avaliações' : '0,00', undatedViewings: 2 },
    } });
  });
  await page.goto('/app/statistics');
  await expect(page.getByRole('definition').last()).toHaveText('Sem avaliações');
  await expect(page.getByText('Nenhuma sessão com data conhecida para distribuir por ano.')).toBeVisible();
  await expect(page.getByRole('table')).toHaveCount(1);
  await expect(page.getByRole('rowheader', { name: 'Sem gênero informado' })).toBeVisible();
  await page.getByRole('button', { name: 'Atualizar estatísticas' }).click();
  await expect(page.getByRole('definition').last()).toHaveText('0,00');
  await expect(page.getByRole('definition').nth(2)).toHaveText('1');
});

test('a late previous request cannot overwrite the report for the applied period', async ({ page }) => {
  let release!: () => void;
  let completed = false;
  const pending = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/api/frontend/statistics**', async route => {
    if (new URL(route.request().url()).searchParams.get('from') === '2025-01-01') {
      await pending;
      await route.fulfill({ json: { ...fixture, summary: { ...fixture.summary, averageLabel: 'ANTIGA' } } }).catch(() => {});
      completed = true;
    } else await route.fulfill({ json: fixture });
  });
  await page.goto('/app/statistics');
  await expect(page.locator('.statistics-metrics')).toBeVisible();
  await page.getByLabel('De', { exact: true }).fill('2025-01-01');
  await page.getByRole('button', { name: 'Aplicar período' }).click();
  await expect(page.locator('.loading-state')).toBeVisible();
  await page.getByLabel('De', { exact: true }).fill('2026-01-01');
  await page.getByRole('button', { name: 'Aplicar período' }).click();
  await expect(page.locator('.statistics-period')).toHaveText('Desde 01/01/2026');
  release();
  await expect.poll(() => completed).toBe(true);
  await expect(page.getByRole('definition').last()).toHaveText('5,00');
});

test('tables expose exact text and headers while decorative bars have no accessibility or focus noise', async ({ page }) => {
  await open(page);
  for (const table of await page.getByRole('table').all()) {
    await expect(table.getByRole('columnheader')).toHaveCount(3);
    expect(await table.getAttribute('aria-describedby')).toMatch(/help.*scale/);
    const snapshot = await table.ariaSnapshot();
    expect(snapshot).toContain('rowheader'); expect(snapshot).toContain('cell');
    expect(snapshot).not.toContain('meter');
  }
  await expect(page.getByRole('meter')).toHaveCount(0);
  const yearBars = page.locator('.distribution-table').first().locator('meter');
  await expect(yearBars.first()).toHaveAttribute('min', '0');
  await expect(yearBars.first()).toHaveAttribute('max', '2');
  await expect(yearBars.first()).toHaveAttribute('value', '2');
  await expect(yearBars.last()).toHaveAttribute('value', '1');
  const genreBars = page.locator('.distribution-table').last().locator('meter');
  await expect(genreBars.first()).toHaveAttribute('max', '3');
  await expect(genreBars.nth(1)).toHaveAttribute('value', '2');
  // Optical controls use transforms; distribution bars still need no inline sizing or focus targets.
  expect(await page.locator('meter[tabindex], .distribution-table [style], app-statistics style').count()).toBe(0);
});

test('keyboard mobile navigation reduced motion and long genres work at 320–1440px', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.setViewportSize({ width: 390, height: 844 });
  await page.route('**/api/frontend/statistics**', route => route.fulfill({ json: {
    ...fixture, genres: [{ id: 'Q123', label: 'Gênero fictício com nome muito longo '.repeat(4), films: 2, viewings: 3 }, ...fixture.genres.slice(1)],
  } }));
  await page.goto('/app/statistics');
  await expect(page.locator('.statistics-metrics')).toBeVisible();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Pular para o conteúdo' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.locator('#conteudo')).toBeFocused();
  await expect(page).toHaveURL(/\/app\/statistics$/);
  await page.getByLabel('De', { exact: true }).focus();
  expect(await page.getByLabel('De', { exact: true }).evaluate(element => getComputedStyle(element).outlineStyle)).not.toBe('none');
  await page.getByRole('button', { name: 'Aplicar período' }).focus();
  await page.keyboard.press('Enter');
  await expect(page.locator('#statistics-results-title')).toBeFocused();
  await page.getByRole('button', { name: 'Mais', exact: true }).click();
  const navigation = page.getByRole('navigation', { name: 'Navegação principal' });
  await navigation.getByRole('link', { name: 'Estatísticas', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Mais', exact: true })).toHaveAttribute('aria-expanded', 'false');
  expect(await page.locator('.statistics-heading').evaluate(element => getComputedStyle(element).animationName)).toBe('none');
  await page.screenshot({ path: 'test-results/statistics-mobile.png', fullPage: true, animations: 'disabled' });
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1100 });
    await expect(page.getByRole('table').first()).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `overflow at ${width}px`).toBe(true);
  }
  await page.emulateMedia({ forcedColors: 'active' });
  await expect(page.getByRole('table').first()).toBeVisible();
  await expect(page.getByRole('definition').last()).toHaveText('5,00');
});

test('genre labels are escaped and all distributions remain present without truncation', async ({ page }) => {
  const genres = Array.from({ length: 31 }, (_, i) => ({ id: `Q${i + 1}`, label: i === 0 ? '<img src=x onerror=alert(1)>' : 'Gênero fictício', films: 1, viewings: 1 }));
  await page.route('**/api/frontend/statistics**', route => route.fulfill({ json: { ...fixture, genres } }));
  await page.goto('/app/statistics');
  const table = page.getByRole('table', { name: 'Consumo por gênero — valores exatos' });
  await expect(table.getByRole('row')).toHaveCount(32);
  await expect(table).toContainText('<img src=x onerror=alert(1)>');
  await expect(table.locator('img')).toHaveCount(0);
  await expect(table.getByRole('row').last()).toContainText('Q31');
});

test('the dashboard links to Angular statistics without reloading the application shell', async ({ page }) => {
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: { summary: fixture.summary, recent: [], generatedAt: fixture.generatedAt } }));
  await page.route('**/api/frontend/statistics**', route => route.fulfill({ json: fixture }));
  await page.goto('/app/');
  await expect(page.getByRole('link', { name: 'Explorar estatísticas' })).toHaveAttribute('href', '/app/statistics');
  await page.getByRole('link', { name: 'Explorar estatísticas' }).click();
  await expect(page.getByRole('heading', { name: 'Estatísticas', exact: true })).toBeVisible();
  await expect(page.getByRole('definition').first()).toHaveText('3');
});
