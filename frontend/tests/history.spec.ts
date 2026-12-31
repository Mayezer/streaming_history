import { expect, test, Page } from '@playwright/test';

const reactions = [
  { label: 'Deslike', minimumScore: '0,0', score: '2,5' },
  { label: 'Uma vez só', minimumScore: '2,6', score: '5,0' },
  { label: 'Like', minimumScore: '5,1', score: '7,5' },
  { label: 'Amei', minimumScore: '7,6', score: '10,0' },
];
const items = ['Deslike', 'Uma vez só', 'Like', 'Amei', 'Sem avaliação'].map((ratingLabel, index) => ({
  id: `20000000-0000-0000-0000-${String(index + 1).padStart(12, '0')}`,
  title: index < 2 ? 'Mesmo título fictício' : `Filme fictício ${index + 1}`,
  year: index === 4 ? null : 2026,
  viewings: index === 0 ? 3 : 1,
  lastDate: index === 4 ? null : '2026-12-25', ratingLabel,
}));
const fixture = { items, number: 0, total: 5, hasNext: false, reactions };

async function open(page: Page, url = '/app/history'): Promise<void> {
  await page.route('**/api/frontend/history**', route => route.fulfill({ json: fixture }));
  await page.goto(url);
  await expect(page.locator('.history-count')).toContainText('5 filme(s) encontrado(s)');
}

test('history deep link shows server counts, all reactions and unknowns with safe links and CSP', async ({ page }) => {
  const errors: string[] = [];
  const requests: { method: string; url: string }[] = [];
  page.on('pageerror', error => errors.push(error.message));
  page.on('request', request => requests.push({ method: request.method(), url: request.url() }));
  await page.addInitScript(() => {
    (window as unknown as { violations: string[] }).violations = [];
    document.addEventListener('securitypolicyviolation', event => (window as unknown as { violations: string[] }).violations.push(event.violatedDirective));
  });
  await open(page);
  await expect(page).toHaveTitle('Meu histórico — Streaming History');
  await expect(page.getByRole('heading', { name: 'Meu histórico', exact: true })).toBeVisible();
  await expect(page.locator('.history-list > li')).toHaveCount(5);
  await expect(page.locator('.history-facts').first()).toContainText('3');
  for (const label of ['Deslike', 'Uma vez só', 'Like', 'Amei', 'Sem avaliação']) {
    await expect(page.locator('.history-facts')).toContainText([label]);
  }
  await expect(page.locator('.history-list > li').last()).toContainText('Ano desconhecido');
  await expect(page.locator('.history-list > li').last()).toContainText('Data desconhecida');
  await expect(page.locator('time').first()).toHaveText('25/12/2026');
  await expect(page.locator('.history-list h3 a').first()).toHaveAttribute('href', '/app/movies/' + items[0]!.id);
  await expect(page.getByRole('link', { name: 'Ver sessões e editar: Mesmo título fictício' }).last()).toHaveAttribute('href', '/app/movies/' + items[1]!.id);
  await expect(page.getByRole('navigation', { name: 'Navegação principal' }).getByRole('link', { name: 'Meu histórico' })).toHaveAttribute('aria-current', 'page');
  await expect(page.getByRole('link', { name: 'Próxima', exact: true })).toHaveCount(0);
  expect(requests.every(request => request.method === 'GET' && new URL(request.url).origin === 'http://127.0.0.1:4173')).toBe(true);
  expect(await page.evaluate(() => (window as unknown as { violations: string[] }).violations)).toEqual([]);
  expect(errors).toEqual([]);
  await page.screenshot({ path: 'test-results/history-desktop.png', fullPage: true, animations: 'disabled' });
});

test('all filters survive pagination, reload and browser back and forward', async ({ page }) => {
  const seen: URL[] = [];
  await page.route('**/api/frontend/history**', route => {
    const url = new URL(route.request().url()); seen.push(url);
    const number = Number(url.searchParams.get('page') ?? 0);
    return route.fulfill({ json: { ...fixture, items: number === 0 ? Array.from({ length: 25 }, (_, i) => ({ ...items[0], id: `30000000-0000-0000-0000-${String(i + 1).padStart(12, '0')}` })) : [items[4]], total: 26, number, hasNext: number === 0 } });
  });
  const params = new URLSearchParams({ title: 'Ficção & história', from: '2026-01-01', to: '2026-12-25', platform: 'Plataforma fictícia', genre: 'Q123', director: 'Q456', minCount: '1', maxCount: '9', minRating: '0,0', maxRating: '10,0', unrated: 'false', sort: 'count' });
  await page.goto('/app/history?' + params);
  await expect(page.locator('.history-list > li')).toHaveCount(25);
  await page.getByRole('link', { name: 'Próxima', exact: true }).click();
  await expect(page.locator('.history-list > li')).toHaveCount(1);
  await expect(page.locator('#history-results-title')).toBeFocused();
  for (const [key, value] of params) expect(new URL(page.url()).searchParams.get(key)).toBe(value);
  expect(new URL(page.url()).searchParams.get('page')).toBe('1');
  await page.reload();
  await expect(page.getByLabel('Título', { exact: true })).toHaveValue(params.get('title')!);
  await expect(page.getByLabel('De', { exact: true })).toHaveValue('2026-01-01');
  await expect(page.getByLabel('Avaliação mínima', { exact: true })).toHaveValue('0,0');
  await expect(page.getByLabel('Somente filmes sem avaliação')).not.toBeChecked();
  await expect(page.getByLabel('Gênero (ID Wikidata)')).toHaveValue('Q123');
  await expect(page.getByLabel('Ordenar por')).toHaveValue('count');
  await page.goBack();
  await expect(page.locator('.history-list > li')).toHaveCount(25);
  await page.goForward();
  await expect(page.locator('.history-list > li')).toHaveCount(1);
  await page.getByRole('link', { name: 'Anterior', exact: true }).click();
  await expect(page.locator('.history-list > li')).toHaveCount(25);
  expect(seen.length).toBeGreaterThanOrEqual(5);
  for (const url of seen) for (const [key, value] of params) expect(url.searchParams.get(key)).toBe(value);
  expect(new URL(page.url()).searchParams.get('genre')).toBe('Q123');
  await expect(page.getByRole('link', { name: /clássic/i })).toHaveCount(0);
});

test('applying filters resets the page, uses Java reaction bounds and restores form values on back', async ({ page }) => {
  await open(page, '/app/history?page=4&title=Anterior&sort=title');
  await page.getByLabel('Título', { exact: true }).fill('Novo & filme');
  await page.locator('summary').click();
  await page.getByLabel('Avaliação mínima', { exact: true }).selectOption({ label: 'Like' });
  await page.getByLabel('Avaliação máxima', { exact: true }).selectOption({ label: 'Amei' });
  await page.getByLabel('Mínimo de visualizações').fill('2');
  await page.getByRole('button', { name: 'Filtrar', exact: true }).click();
  await expect(page).not.toHaveURL(/page=4/);
  const search = new URL(page.url()).searchParams;
  expect(search.get('page')).toBeNull(); expect(search.get('title')).toBe('Novo & filme');
  expect(search.get('minRating')).toBe('5,1'); expect(search.get('maxRating')).toBe('10,0');
  expect(search.get('minCount')).toBe('2'); expect(search.get('sort')).toBe('title');
  await page.goBack();
  await expect(page.getByLabel('Título', { exact: true })).toHaveValue('Anterior');
  await expect(page.getByLabel('Avaliação mínima', { exact: true })).toHaveValue('');
  await expect(page.getByLabel('Mínimo de visualizações')).toHaveValue('');
});

test('an exact legacy rating from the URL is kept without rounding to a reaction', async ({ page }) => {
  await open(page, '/app/history?minRating=7.4&maxRating=9,3');
  await expect(page.getByLabel('Avaliação mínima', { exact: true })).toHaveValue('7.4');
  await expect(page.getByLabel('Avaliação máxima', { exact: true })).toHaveValue('9,3');
  await page.getByRole('button', { name: 'Filtrar', exact: true }).click();
  await expect(page.locator('.history-count')).toBeVisible();
  expect(new URL(page.url()).searchParams.get('minRating')).toBe('7.4');
  expect(new URL(page.url()).searchParams.get('maxRating')).toBe('9,3');
});

test('no results and pages beyond the end offer recovery without changing the filters silently', async ({ page }) => {
  await page.route('**/api/frontend/history**', route => {
    const url = new URL(route.request().url());
    return route.fulfill({ json: { ...fixture, items: [], total: url.searchParams.has('page') ? 5 : 0, number: Number(url.searchParams.get('page') ?? 0) } });
  });
  await page.goto('/app/history?title=Inexistente');
  await expect(page.getByRole('heading', { name: 'Nenhum filme para estes filtros.' })).toBeVisible();
  await expect(page.getByLabel('Título', { exact: true })).toHaveValue('Inexistente');
  await page.goto('/app/history?title=Filme&page=9');
  await expect(page.getByRole('heading', { name: 'Esta página ficou sem filmes.' })).toBeVisible();
  await page.getByRole('link', { name: 'Voltar à primeira página' }).click();
  expect(new URL(page.url()).searchParams.get('title')).toBe('Filme');
  expect(new URL(page.url()).searchParams.get('page')).toBe('0');
  await page.getByRole('link', { name: 'Limpar filtros', exact: true }).first().click();
  await expect(page).toHaveURL(/\/app\/history$/);
  await expect(page.getByRole('heading', { name: 'Sua primeira sessão começa aqui.' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Importar histórico', exact: true })).toHaveAttribute('href', '/app/imports');
});

test('loading hides stale counts and a failed request can be retried with the same query', async ({ page }) => {
  let attempts = 0;
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/api/frontend/history**', async route => {
    attempts++;
    if (attempts === 1) { await pending; await route.fulfill({ status: 503, json: { message: 'PRIVATE_DATABASE_DETAILS' } }); }
    else await route.fulfill({ json: fixture });
  });
  await page.goto('/app/history?title=Consulta');
  await expect(page.getByRole('status')).toContainText('Consultando seu histórico local');
  await expect(page.locator('.data-region')).toHaveAttribute('aria-busy', 'true');
  await expect(page.locator('.history-count')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Atualizar histórico' })).toBeDisabled();
  release();
  await expect(page.getByRole('alert')).toContainText('O histórico não carregou.');
  await expect(page.locator('body')).not.toContainText('PRIVATE_DATABASE_DETAILS');
  await page.getByRole('button', { name: 'Tentar novamente' }).click();
  await expect(page.locator('.history-count')).toBeVisible();
  expect(attempts).toBe(2); expect(new URL(page.url()).searchParams.get('title')).toBe('Consulta');
});

test('invalid URL filters keep Java options available so the form can be corrected', async ({ page }) => {
  await page.route('**/api/frontend/history**', route => new URL(route.request().url()).searchParams.has('unrated')
    ? route.fulfill({ status: 400, json: { message: 'PRIVATE_DEBUG_DETAILS', reactions } }) : route.fulfill({ json: fixture }));
  await page.goto('/app/history?unrated=true&minRating=5,1');
  await expect(page.getByRole('alert')).toContainText('Confira os filtros do histórico.');
  await expect(page.locator('body')).not.toContainText('PRIVATE_DEBUG_DETAILS');
  await expect(page.getByLabel('Somente filmes sem avaliação')).toBeChecked();
  await expect(page.getByLabel('Avaliação mínima', { exact: true })).toHaveValue('5,1');
  await page.getByLabel('Somente filmes sem avaliação').uncheck();
  await page.getByRole('button', { name: 'Filtrar', exact: true }).click();
  await expect(page.locator('.history-count')).toBeVisible();
  expect(new URL(page.url()).searchParams.get('minRating')).toBe('5,1');
});

test('a late previous request never replaces results for the current URL', async ({ page }) => {
  let release!: () => void;
  let completed = false;
  const pending = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/api/frontend/history**', async route => {
    const title = new URL(route.request().url()).searchParams.get('title');
    if (title === 'Lenta') {
      await pending;
      await route.fulfill({ json: { ...fixture, items: [{ ...items[0], title: 'RESULTADO ANTIGO' }] } }).catch(() => {});
      completed = true;
    } else await route.fulfill({ json: fixture });
  });
  await page.goto('/app/history');
  await expect(page.locator('.history-count')).toBeVisible();
  await page.getByLabel('Título', { exact: true }).fill('Lenta');
  await page.getByRole('button', { name: 'Filtrar', exact: true }).click();
  await expect(page.locator('.loading-state')).toBeVisible();
  await page.getByLabel('Título', { exact: true }).fill('Atual');
  await page.getByRole('button', { name: 'Filtrar', exact: true }).click();
  await expect(page.locator('.history-count')).toBeVisible();
  release();
  await expect.poll(() => completed).toBe(true);
  await expect(page.locator('.history-list')).not.toContainText('RESULTADO ANTIGO');
  expect(new URL(page.url()).searchParams.get('title')).toBe('Atual');
});

test('clear discards unapplied edits and manual refresh uses applied URL filters', async ({ page }) => {
  const titles: (string | null)[] = [];
  await page.route('**/api/frontend/history**', route => {
    titles.push(new URL(route.request().url()).searchParams.get('title'));
    return route.fulfill({ json: fixture });
  });
  await page.goto('/app/history');
  await expect(page.locator('.history-count')).toBeVisible();
  await page.getByLabel('Título', { exact: true }).fill('Não aplicado');
  await page.getByRole('link', { name: 'Limpar filtros', exact: true }).click();
  await expect(page.getByLabel('Título', { exact: true })).toHaveValue('');
  await page.getByLabel('Título', { exact: true }).fill('Outro rascunho');
  await page.getByRole('button', { name: 'Atualizar histórico' }).click();
  await expect(page.getByLabel('Título', { exact: true })).toHaveValue('');
  expect(titles).toEqual([null, null]);
});

test('resubmitting unchanged filters refreshes even when URL parameters have another order', async ({ page }) => {
  let requests = 0;
  await page.route('**/api/frontend/history**', route => {
    requests++;
    return route.fulfill({ json: { ...fixture, total: requests } });
  });
  await page.goto('/app/history?sort=last&title=Mesmo');
  await expect(page.locator('.history-count')).toContainText('1 filme(s)');
  await page.getByRole('button', { name: 'Filtrar', exact: true }).click();
  await expect(page.locator('.history-count')).toContainText('2 filme(s)');
  expect(requests).toBe(2);
  await page.goto('/app/history?unrated=TRUE');
  await expect(page.getByLabel('Somente filmes sem avaliação')).toBeChecked();
});

test('keyboard, reduced motion and mobile layout keep the history usable at 320–1440px', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.setViewportSize({ width: 390, height: 844 });
  await open(page);
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Pular para o conteúdo' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.locator('#conteudo')).toBeFocused();
  await expect(page).toHaveURL(/\/app\/history$/);
  await page.locator('summary').focus();
  await page.keyboard.press('Enter');
  await expect(page.getByLabel('Gênero (ID Wikidata)')).toBeVisible();
  expect(await page.locator('.history-heading').evaluate(element => getComputedStyle(element).animationName)).toBe('none');
  await page.screenshot({ path: 'test-results/history-mobile.png', fullPage: true, animations: 'disabled' });
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  }
});

test('unsafe titles remain text and a missing title does not become an invented movie', async ({ page }) => {
  const title = '<img src=x onerror="alert(1)">';
  await page.route('**/api/frontend/history**', route => route.fulfill({ json: { ...fixture, items: [{ ...items[0], title }, { ...items[1], title: null }] } }));
  await page.goto('/app/history');
  await expect(page.locator('.history-identity h3').first()).toHaveText(title);
  await expect(page.locator('.history-identity h3').last()).toHaveText('Título desconhecido');
  await expect(page.locator('.history-identity h3 img')).toHaveCount(0);
  await expect(page.locator('.history-list img:not(.film-token img)')).toHaveCount(0);
  await expect(page.locator('.history-list .film-token')).toHaveCount(2);
  for (const illustration of await page.locator('.history-list img').all()) {
    await expect(illustration).toHaveAttribute('src', '/ui/images/clapperboard.svg');
    await expect(illustration).toHaveAttribute('alt', '');
  }
});

test('start page and sidebar open history through the Angular router', async ({ page }) => {
  await page.route('**/api/frontend/overview', route => route.fulfill({ json: { summary: { films: 0, viewings: 0, ratedFilms: 0, averageLabel: 'Sem avaliações', undatedViewings: 0 }, recent: [], generatedAt: '2026-12-25T00:00:00Z' } }));
  await page.route('**/api/frontend/history**', route => route.fulfill({ json: fixture }));
  await page.goto('/app/');
  await page.locator('.cinema-entry').getByRole('link', { name: 'Meu histórico', exact: true }).click();
  await expect(page).toHaveURL(/\/app\/history$/);
  await expect(page.locator('.history-count')).toBeVisible();
  await page.getByRole('navigation', { name: 'Navegação principal' }).getByRole('link', { name: 'Início', exact: true }).click();
  await page.getByRole('link', { name: 'Ver histórico completo' }).click();
  await expect(page.locator('.history-count')).toBeVisible();
});
