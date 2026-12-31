import { expect, test, Page } from '@playwright/test';
import type { RatingEditor, PreferenceEditor, FeedbackPage } from '../src/app/assessment';

const movieId = '75000000-0000-0000-0000-000000000001';
const interestId = '75000000-0000-0000-0000-000000000002';
const csrf = { headerName: 'X-CSRF-TOKEN', token: 'fictional-assessment-session' };
const local = '/api/frontend/movies/' + movieId + '/rating';
const rec = '/api/frontend/recommendations/Q9998871';
const rating: RatingEditor = {
  movieId, externalId: null, title: 'O reencontro fictício', year: null, viewings: 2,
  version: '9007199254740993', ratingScore: '0,0', ratingLabel: 'Deslike', reaction: 'DISLIKE', csrf,
  choices: [{name: 'DISLIKE', label: 'Deslike', icon: '👎', score: '2,5'}, {name: 'ONCE', label: 'Uma vez só', icon: '🎬', score: '5,0'},
    {name: 'LIKE', label: 'Like', icon: '👍', score: '7,5'}, {name: 'LOVE', label: 'Amei', icon: '👍👍', score: '10,0'}],
};
const preference: PreferenceEditor = { externalId: 'Q9998871', title: 'O reencontro fictício', year: null,
  version: '9007199254740993', strategy: 'content-v1', rewatch: false, interestId: null, interestedAt: null, csrf };
const feedback: FeedbackPage = { number: 0, total: 1, hasNext: false, csrf,
  items: [{movieId, title: 'O reencontro fictício', year: null, version: '9007199254740993', updatedAt: '2026-12-01T12:30:15Z'}] };

async function setup(page: Page, initial = rating): Promise<void> {
  await page.route('**/api/frontend/**', route => {
    const path = new URL(route.request().url()).pathname;
    return route.fulfill({ json: path.endsWith('/preferences') ? preference : path.endsWith('/feedback') ? feedback : initial });
  });
}

test('local reactions preserve zero versus absence and Java choices without writes on opening under strict CSP', async ({ page }) => {
  const errors: string[] = [], posts: string[] = [];
  page.on('pageerror', error => errors.push(error.message));
  page.on('request', request => { if (request.method() !== 'GET') posts.push(request.url()); });
  await page.addInitScript(() => {
    (window as unknown as { violations: string[] }).violations = [];
    document.addEventListener('securitypolicyviolation', event => (window as unknown as { violations: string[] }).violations.push(event.violatedDirective));
  });
  await setup(page); await page.goto('/app/movies/' + movieId + '/rating');
  await expect(page.locator('.assessment-current')).toContainText('Deslike');
  await expect(page.getByRole('button', { name: 'Deslike', exact: true })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.locator('.reaction-button')).toHaveCount(4);
  await expect(page.locator('#assessment-effect')).toContainText('não registra consumo');
  await expect(page.getByLabel('Data em que assisti (opcional)', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Remover avaliação', exact: true })).toBeVisible();
  expect(posts).toEqual([]); expect(errors).toEqual([]);
  expect(await page.evaluate(() => (window as unknown as { violations: string[] }).violations)).toEqual([]);
  expect(await page.evaluate(() => ({ local: localStorage.length, session: sessionStorage.length }))).toEqual({local: 0, session: 0});
  await page.screenshot({ path: 'test-results/assessment-desktop.png', fullPage: true, animations: 'disabled' });
});

test('local rating sends the selected Java score exact version and CSRF once and rereads after confirmation', async ({ page }) => {
  await setup(page); const posts: URLSearchParams[] = []; let saved = false;
  let release!: () => void; const hold = new Promise<void>(resolve => release = resolve);
  await page.route('**' + local, async route => {
    if (route.request().method() === 'GET') return route.fulfill({json: saved ? {...rating, reaction: 'LOVE', ratingLabel: 'Amei', ratingScore: '10,0', version: '9007199254740994'} : rating});
    expect(route.request().headers()['x-csrf-token']).toBe(csrf.token);
    posts.push(new URLSearchParams(route.request().postData()!)); await hold; saved = true; return route.fulfill({ json: {saved: true} });
  });
  await page.goto('/app/movies/' + movieId + '/rating');
  await page.getByRole('button', { name: 'Amei', exact: true }).click({ clickCount: 2 });
  await expect(page.getByRole('button', { name: 'Amei', exact: true })).toBeDisabled();
  expect(posts).toHaveLength(1); expect([...posts[0]!.entries()]).toEqual([['version','9007199254740993'], ['score','10,0']]);
  release(); await expect(page.locator('.assessment-current')).toContainText('Amei');
  await expect(page.locator('.form-feedback')).toContainText('Avaliação salva.');
  await expect(page.locator('.form-feedback')).toBeFocused(); expect(posts).toHaveLength(1);
});

test('removal leaves absence with no selected reaction and never posts viewing data', async ({ page }) => {
  let removed = false; let body = '';
  await setup(page);
  await page.route('**' + local, route => route.fulfill({json: removed ? {...rating, ratingScore: null, ratingLabel: 'Sem avaliação', reaction: null} : rating}));
  await page.route('**' + local + '/delete', route => { body = route.request().postData()!; removed = true; return route.fulfill({json: {saved: true}}); });
  await page.goto('/app/movies/' + movieId + '/rating'); await page.getByRole('button', {name: 'Remover avaliação', exact: true}).click();
  await expect(page.locator('.assessment-current')).toContainText('Sem avaliação');
  await expect(page.locator('.reaction-button[aria-pressed="true"]')).toHaveCount(0);
  await expect(page.getByRole('button', {name: 'Remover avaliação', exact: true})).toHaveCount(0);
  expect([...new URLSearchParams(body).entries()]).toEqual([['version','9007199254740993']]);
});

test('discovery explicitly describes first viewing unknown date and preserves rewatch return page', async ({ page }) => {
  await setup(page, {...rating, movieId: null, externalId: 'Q9998871', viewings: 0, ratingScore: null, ratingLabel: 'Sem avaliação', reaction: null, version: '0'});
  const posts: URLSearchParams[] = [];
  await page.route('**' + rec + '/rating', route => {
    if (route.request().method() === 'GET') return route.fallback();
    posts.push(new URLSearchParams(route.request().postData()!)); return route.fulfill({status: 422, json: {message: 'Validação fictícia.'}});
  });
  await page.goto('/app/recommendations/Q9998871/rating?rewatch=true&page=2');
  await expect(page.locator('#assessment-effect')).toContainText('primeira visualização');
  await expect(page.getByLabel('Data em que assisti (opcional)', { exact: true })).toHaveValue(''); expect(posts).toHaveLength(0);
  await page.getByRole('button', {name: 'Uma vez só', exact: true}).click();
  await expect(page.locator('.form-feedback')).toContainText('Validação fictícia'); expect(posts[0]!.has('date')).toBe(false);
  await page.getByLabel('Data em que assisti (opcional)', { exact: true }).fill('2026-12-01');
  await page.getByRole('button', {name: 'Like', exact: true}).click();
  await expect.poll(() => posts.length).toBe(2); expect(posts[1]!.get('date')).toBe('2026-12-01');
  await expect(page.getByRole('link', {name: 'Voltar às recomendações', exact: true})).toHaveAttribute('href', '/app/recommendations/rewatch?page=2');
});

test('recommendation with existing sessions explains preservation and hides optional date', async ({ page }) => {
  await setup(page); await page.goto('/app/recommendations/Q9998871/rating?rewatch=true');
  await expect(page.locator('#assessment-effect')).toContainText('Nenhuma nova sessão será criada');
  await expect(page.getByLabel('Data em que assisti (opcional)', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('link', {name: 'Avaliar ou remover sem registrar consumo'})).toHaveAttribute('href', '/app/movies/' + movieId + '/rating');
});

for (const status of [403, 409, 503]) test(`HTTP ${status} blocks assessment replay and preserves date until explicit reload`, async ({ page }) => {
  await setup(page, {...rating, viewings: 0}); let calls = 0;
  await page.route('**' + rec + '/rating', route => {
    if (route.request().method() === 'GET') return route.fallback();
    calls++; return route.fulfill({status, json: {message: status === 409 ? 'A avaliação mudou. Recarregue.' : 'secret /private/path'}});
  });
  await page.goto('/app/recommendations/Q9998871/rating'); await page.getByLabel('Data em que assisti (opcional)', { exact: true }).fill('2026-12-02');
  await page.getByRole('button', {name: 'Amei', exact: true}).click();
  await expect(page.locator('.form-feedback')).toBeFocused(); await expect(page.locator('.form-feedback')).not.toContainText('secret');
  await expect(page.getByLabel('Data em que assisti (opcional)', { exact: true })).toHaveValue('2026-12-02');
  await expect(page.getByRole('button', {name: 'Amei', exact: true})).toBeDisabled(); expect(calls).toBe(1);
  await page.getByRole('button', {name: 'Conferir estado atual e recarregar'}).click();
  await expect(page.getByLabel('Data em que assisti (opcional)', { exact: true })).toHaveValue(''); expect(calls).toBe(1);
});

test('uncertain network result blocks resubmission without optimistic success or automatic replay', async ({ page }) => {
  await setup(page); let calls = 0;
  await page.route('**' + local, route => {
    if (route.request().method() === 'GET') return route.fallback();
    calls++; return route.abort('failed');
  });
  await page.goto('/app/movies/' + movieId + '/rating'); await page.getByRole('button', {name: 'Amei', exact: true}).click();
  await expect(page.locator('.form-feedback')).toContainText('Não foi possível confirmar o resultado');
  await expect(page.getByRole('button', {name: 'Amei', exact: true})).toBeDisabled(); expect(calls).toBe(1);
});

test('interest mark and undo send the original strategy and exact interest identity without viewing fields', async ({ page }) => {
  await setup(page); let interested = false; const posts: {path: string; body: URLSearchParams}[] = [];
  await page.route('**' + rec + '/preferences**', route => route.fulfill({json: {...preference, rewatch: true, interestId: interested ? interestId : null, interestedAt: interested ? '2026-12-01T12:30:15Z' : null}}));
  await page.route('**' + rec + '/interest**', route => {
    expect(route.request().headers()['x-csrf-token']).toBe(csrf.token);
    const path = new URL(route.request().url()).pathname; posts.push({path, body: new URLSearchParams(route.request().postData()!)});
    interested = !path.endsWith('/delete'); return route.fulfill({json: {saved: true}});
  });
  await page.goto('/app/recommendations/Q9998871/preferences?rewatch=true&page=3');
  await page.getByRole('button', {name: 'Tenho interesse', exact: true}).click();
  await expect(page.getByRole('button', {name: 'Desfazer interesse', exact: true})).toBeVisible();
  await page.getByRole('button', {name: 'Desfazer interesse', exact: true}).click();
  await expect(page.getByRole('button', {name: 'Tenho interesse', exact: true})).toBeVisible();
  expect(posts).toHaveLength(2); expect(posts[0]!.body.get('strategy')).toBe('content-v1'); expect(posts[0]!.body.get('rewatch')).toBe('true');
  expect(posts[1]!.body.get('interestId')).toBe(interestId);
  for (const post of posts) for (const field of ['score','date','observedDate','movieId']) expect(post.body.has(field)).toBe(false);
});

test('dismiss keeps a confirmed receipt and navigates to the Angular undo list without reapplying', async ({ page }) => {
  await setup(page); const posts: URLSearchParams[] = [];
  await page.route('**' + rec + '/feedback', route => {posts.push(new URLSearchParams(route.request().postData()!)); return route.fulfill({json: {saved: true}});});
  await page.goto('/app/recommendations/Q9998871/preferences'); await page.getByRole('button', {name: 'Sem interesse', exact: true}).click();
  await expect(page.locator('.form-feedback')).toContainText('Desinteresse registrado');
  await expect(page.getByRole('button', {name: 'Sem interesse', exact: true})).toBeDisabled();
  await page.getByRole('link', {name: 'Conferir desinteresse e desfazer'}).click();
  await expect(page).toHaveURL('/app/recommendations/feedback'); await expect(page.locator('.feedback-list > li')).toHaveCount(1);
  expect(posts).toHaveLength(1); expect([...posts[0]!.entries()]).toEqual([['version','9007199254740993']]);
});

test('undo dismiss sends that movie version and preserves homonyms independently', async ({ page }) => {
  await setup(page); let undone = false; let body = '';
  await page.route('**/api/frontend/recommendations/feedback**', route => route.fulfill({json: {...feedback, total: undone ? 1 : 2,
    items: [...(undone ? [] : feedback.items), {...feedback.items[0]!, movieId: '75000000-0000-0000-0000-000000000003', version: '7'}]}}));
  await page.route('**/api/frontend/movies/' + movieId + '/feedback/delete', route => {body = route.request().postData()!; undone = true; return route.fulfill({json: {saved: true}});});
  await page.goto('/app/recommendations/feedback');
  await page.getByRole('button', {name: 'Desfazer desinteresse em O reencontro fictício', exact: true}).first().click();
  await expect(page.locator('.feedback-list > li')).toHaveCount(1);
  expect(new URLSearchParams(body).get('version')).toBe('9007199254740993');
  await expect(page.locator('.feedback-work h3 a')).toHaveAttribute('href', '/app/movies/75000000-0000-0000-0000-000000000003');
});

test('undo pagination empty states reload and back forward follow the URL', async ({ page }) => {
  await setup(page);
  await page.route('**/api/frontend/recommendations/feedback**', route => {
    const number = Number(new URL(route.request().url()).searchParams.get('page') ?? 0);
    return route.fulfill({json: {...feedback, number, total: 26, hasNext: number === 0, items: number === 0 ? feedback.items : []}});
  });
  await page.goto('/app/recommendations/feedback'); await page.getByRole('link', {name: 'Próxima', exact: true}).click();
  await expect(page).toHaveURL('/app/recommendations/feedback?page=1'); await expect(page.getByRole('heading', {name: 'Nenhum filme nesta página'})).toBeVisible();
  await page.reload(); await expect(page.getByRole('heading', {name: 'Nenhum filme nesta página'})).toBeVisible();
  await page.goBack(); await expect(page.locator('.feedback-list > li')).toHaveCount(1);
  await page.goForward(); await expect(page.getByRole('heading', {name: 'Nenhum filme nesta página'})).toBeVisible();
});

test('late form responses cannot replace the current route', async ({ page }) => {
  await setup(page); let release!: () => void; const hold = new Promise<void>(resolve => release = resolve);
  await page.route('**' + local, async route => { await hold; try { await route.fulfill({json: rating}); } catch {} });
  await page.goto('/app/movies/' + movieId + '/rating');
  await page.getByRole('link', {name: 'Filmes sem interesse — desfazer', exact: true}).click();
  await expect(page.locator('.feedback-list')).toBeVisible(); release();
  await expect(page.getByRole('heading', {name: 'Filmes sem interesse', exact: true})).toBeVisible();
  await expect(page.locator('.reaction-choices')).toHaveCount(0);
});

test('a pending mutation cannot update another screen after navigating away', async ({ page }) => {
  await setup(page); let release!: () => void; const hold = new Promise<void>(resolve => release = resolve);
  await page.route('**' + local, async route => {
    if (route.request().method() === 'GET') return route.fallback();
    await hold; try { await route.fulfill({json: {saved: true}}); } catch {}
  });
  await page.goto('/app/movies/' + movieId + '/rating'); await page.getByRole('button', {name: 'Amei', exact: true}).click();
  await expect(page.getByRole('button', {name: 'Amei', exact: true})).toBeDisabled();
  await page.getByRole('link', {name: 'Filmes sem interesse — desfazer', exact: true}).click();
  await expect(page.locator('.feedback-list')).toBeVisible(); release();
  await expect(page).toHaveURL('/app/recommendations/feedback');
  await expect(page.locator('.reaction-button')).toHaveCount(0); await expect(page.locator('.form-feedback')).toHaveCount(0);
});

test('keyboard submission includes the focused reaction and changing the page clears the previous receipt', async ({ page }) => {
  await setup(page); let body = '';
  await page.route('**' + local, route => {
    if (route.request().method() === 'GET') return route.fallback();
    body = route.request().postData()!; return route.fulfill({status: 422, json: {message: 'Validação fictícia por teclado.'}});
  });
  await page.goto('/app/movies/' + movieId + '/rating'); await page.getByRole('button', {name: 'Like', exact: true}).focus();
  await page.keyboard.press('Enter'); await expect(page.locator('.form-feedback')).toContainText('Validação fictícia por teclado');
  expect(new URLSearchParams(body).get('score')).toBe('7,5');
  await page.getByRole('link', {name: 'Filmes sem interesse — desfazer', exact: true}).click();
  let undone = false;
  await page.route('**/api/frontend/recommendations/feedback**', route => {
    const number = Number(new URL(route.request().url()).searchParams.get('page') ?? 0);
    return route.fulfill({json: {...feedback, number, total: 26, hasNext: number === 0, items: undone ? [] : feedback.items}});
  });
  await page.route('**/api/frontend/movies/' + movieId + '/feedback/delete', route => { undone = true; return route.fulfill({json: {saved: true}}); });
  await page.getByRole('button', {name: 'Desfazer desinteresse em O reencontro fictício'}).click();
  await expect(page.locator('.form-feedback')).toContainText('Desinteresse desfeito');
  await page.getByRole('link', {name: 'Próxima', exact: true}).click();
  await expect(page.getByRole('heading', {name: 'Filmes sem interesse', exact: true})).toBeFocused();
  await expect(page.locator('.form-feedback')).toHaveCount(0);
});

test('load failures are safe recoverable and never display stale reaction controls', async ({ page }) => {
  let ready = false;
  await page.route('**/api/frontend/**', route => ready ? route.fulfill({json: rating}) : route.fulfill({status: 503, body: '<script>secret</script>'}));
  await page.goto('/app/movies/' + movieId + '/rating');
  await expect(page.getByRole('heading', {name: 'Não foi possível carregar as escolhas'})).toBeVisible();
  await expect(page.locator('main')).not.toContainText('secret'); await expect(page.locator('.reaction-button')).toHaveCount(0);
  ready = true; await page.getByRole('button', {name: 'Tentar novamente', exact: true}).click();
  await expect(page.locator('.reaction-button')).toHaveCount(4);
});

test('keyboard focus reduced motion and 320–1440 px keep choices legible without overflow', async ({ page }) => {
  await page.emulateMedia({reducedMotion: 'reduce'}); await setup(page); await page.goto('/app/movies/' + movieId + '/rating');
  await page.keyboard.press('Tab'); await expect(page.getByRole('link', {name: 'Pular para o conteúdo'})).toBeFocused();
  await page.keyboard.press('Enter'); await expect(page.locator('main')).toBeFocused();
  await expect(page.locator('.assessment-heading')).toHaveCSS('animation-name', 'none');
  for (const width of [1920, 1440, 1024, 768, 390, 320]) {
    await page.setViewportSize({width, height: 1000});
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    for (const button of await page.locator('.reaction-button').all()) { const box = await button.boundingBox(); expect(box!.width).toBeGreaterThanOrEqual(44); expect(box!.height).toBeGreaterThanOrEqual(44); }
  }
  await page.getByRole('button', {name: 'Deslike', exact: true}).focus();
  await expect(page.getByRole('button', {name: 'Deslike', exact: true})).toHaveCSS('outline-style', 'solid');
  await page.screenshot({path: 'test-results/assessment-mobile.png', fullPage: true, animations: 'disabled'});
});
