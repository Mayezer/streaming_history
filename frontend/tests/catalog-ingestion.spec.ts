import { expect, test } from '@playwright/test';
import type { CatalogPool, CatalogRun } from '../src/app/catalog';

const csrf = {headerName: 'X-CSRF-TOKEN', token: 'fictional-ingestion'};
const run: CatalogRun = {id: 'fictional-run', scope: 'ALL', queryVersion: 'wikidata-direct-film-v1', policyVersion: 'country-year-1985-v2',
  state: 'PARTIAL', nextOffset: 120, pages: 6, received: 120, uniqueReceived: 119, verified: 116, added: 81, ready: 91,
  pendingIdentity: 3, pendingCountry: 8, pendingYear: 6, blockedCountry: 4, blockedYear: 7,
  startedAt: '2026-12-31T10:00:00Z', updatedAt: '2026-12-31T10:10:00Z', retryAt: null};
const pool: CatalogPool = {total: 181, enabled: true, running: false, attemptedAt: run.updatedAt, succeededAt: run.updatedAt,
  failed: false, stale: false, generatedAt: run.updatedAt, csrf, runs: [run], genres: [{id: 'Q157443', label: 'Comédia'}],
  coverage: {metadata: 230, outsidePool: 49, eligible: 200, pendingCountry: 8, pendingYear: 6, blockedCountry: 4, blockedYear: 12,
    withGenres: 189, withTypes: 65, withArtwork: 12, withSynopsis: 23, withTrailer: 7}};

test('explicit scope resumes with CSRF and restart requires its own checked control', async ({page}) => {
  const posts: URLSearchParams[] = [];
  await page.route('**/api/frontend/catalog/update', route => {
    if (route.request().method() === 'POST') {
      expect(route.request().headers()['x-csrf-token']).toBe(csrf.token);
      posts.push(new URLSearchParams(route.request().postData()!));
    }
    return route.fulfill({json: pool});
  });
  await page.goto('/app/catalog/update');
  await expect(page.getByRole('heading', {name: 'Cobertura local'})).toBeVisible();
  await page.reload(); expect(posts).toHaveLength(0);
  await page.getByLabel('Escopo da consulta').selectOption('Q157443');
  await page.getByRole('button', {name: 'Atualizar candidatos no Wikidata'}).click();
  await expect(page.getByRole('status').filter({hasText: 'Solicitação'})).toBeVisible();
  expect(posts[0]!.get('scope')).toBe('Q157443'); expect(posts[0]!.has('restart')).toBe(false);
  await page.getByLabel('Iniciar nova consulta deste escopo, preservando o catálogo').check();
  await page.getByRole('button', {name: 'Atualizar candidatos no Wikidata'}).click();
  await expect.poll(() => posts.length).toBe(2); expect(posts[1]!.get('restart')).toBe('true');
});

for (const width of [320, 390, 1024, 1440]) {
  test(`progress, partial coverage and source limits remain readable at ${width}px`, async ({page}) => {
    await page.setViewportSize({width, height: 1000});
    const external: string[] = [], errors: string[] = [];
    page.on('request', r => {if (!r.url().startsWith('http://127.0.0.1:')) external.push(r.url());});
    page.on('pageerror', e => errors.push(e.message));
    await page.route('**/api/frontend/catalog/update', route => route.fulfill({json: {...pool, runs: [run,
      {...run, id: 'limited', scope: 'Q157443', state: 'LIMITED', nextOffset: 10000},
      {...run, id: 'failed', state: 'FAILED', retryAt: '2027-01-01T10:00:00Z'},
      {...run, id: 'complete', state: 'COMPLETE'}]}}));
    await page.goto('/app/catalog/update');
    await expect(page.locator('main')).toContainText('páginas restantes é desconhecido');
    await expect(page.locator('main')).toContainText('não significam mais avaliações');
    const coverage = page.getByRole('region', {name: 'Cobertura local'});
    await expect(coverage.locator('dt:text-is("Com gênero identificado") + dd')).toHaveText('189');
    await expect(coverage.locator('dt:text-is("Com tipo de filme identificado") + dd')).toHaveText('65');
    await expect(coverage.locator('dt:text-is("Com sinopse salva") + dd')).toHaveText('23');
    await expect(coverage.locator('dt:text-is("Com link de trailer") + dd')).toHaveText('7');
    await expect(coverage).toContainText('apenas filmes avaliados com link conferido');
    for (const summary of await page.locator('.catalog-run summary').all()) {
      await summary.focus(); await summary.press('Enter');
    }
    await expect(page.locator('.catalog-run').nth(1)).toContainText('Outros filmes podem existir');
    await expect(page.locator('.catalog-run').nth(2)).toContainText('A pausa vale para todos os escopos');
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
    expect(external).toEqual([]); expect(errors).toEqual([]);
    await page.screenshot({path: `test-results/catalog-ingestion-${width}.png`, fullPage: true, animations: 'disabled'});
  });
}
