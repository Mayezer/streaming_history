import { expect, test, Page } from '@playwright/test';
import type { Poster } from '../src/app/poster.component';

const id = '71000000-0000-0000-0000-000000000001';
const csrf = {headerName: 'X-CSRF-TOKEN', token: 'fictional-poster-session'};
const key = 'a'.repeat(64), image = '/api/frontend/posters/assets/' + key;
const ready: Poster = {state: 'READY', url: image, sourceUrl: 'https://commons.wikimedia.org/wiki/File:Fictional.png',
  author: 'Autoria fictícia', license: 'CC BY 4.0', licenseUrl: 'https://creativecommons.org/licenses/by/4.0/',
  kind: 'IMAGE', fetchedAt: '2026-12-31T12:00:00Z', attemptedAt: '2026-12-31T12:00:00Z', enabled: true};
const empty: Poster = {...ready, state: 'UNKNOWN', url: null, sourceUrl: null, author: null, license: null, licenseUrl: null, kind: null, fetchedAt: null};
const pixel = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=', 'base64');
async function setup(page: Page, poster = empty, broken = false) {
  await page.route('**/api/frontend/**', route => {
    const path = new URL(route.request().url()).pathname;
    if (path.endsWith('/assets/' + key)) return broken ? route.fulfill({status: 404}) : route.fulfill({body: pixel, contentType: 'image/png'});
    if (path.includes('/posters/')) return route.fulfill({json: {poster, csrf}});
    return route.fulfill({json: {movie: {id,title:'Filme de verificação',year:1999},total:0,lastDate:null,ratingLabel:'Sem avaliação',ratingScore:null,items:[],number:0,hasNext:false}});
  });
  await page.goto('/app/movies/' + id);
  await expect(page.locator('.movie-introduction app-poster')).toBeVisible();
}

test('saved artwork survives reload with same-origin bytes and credits on the image link', async ({ page }) => {
  const external: string[] = [];
  page.on('request', request => {if (!request.url().startsWith('http://127.0.0.1:4173/')) external.push(request.url());});
  await setup(page,ready);
  const posts: string[] = [];
  page.on('request',request => {if(request.method() !== 'GET') posts.push(request.url());});
  await expect(page.locator('app-poster img')).toHaveAttribute('src',image);
  await expect(page.getByRole('link',{name:/Ver fonte da imagem/})).toHaveAttribute('rel','noopener noreferrer');
  await expect(page.locator('app-poster a')).toHaveAttribute('title',/Autoria fictícia.*CC BY 4.0.*Redimensionada/);
  await page.reload();await expect(page.locator('app-poster img')).toHaveAttribute('src',image);
  await expect(page.getByRole('button',{name:/Buscar imagem/})).toHaveCount(0);
  await expect(page.locator('.poster-controls')).toHaveCount(0);
  expect(external).toEqual([]);expect(posts).toEqual([]);
});

for (const state of ['UNLINKED','MISSING','UNLICENSED','STORAGE_UNAVAILABLE']) {
  test('honest fallback for ' + state,async ({page}) => {
    await setup(page,{...empty,state});
    await expect(page.locator('.movie-introduction h3')).toHaveText('Filme de verificação');
    await expect(page.locator('app-poster img')).toHaveAttribute('src','/ui/images/clapperboard.svg');
    await expect(page.getByRole('link',{name:'Avaliar filme',exact:true})).toBeVisible();
    if(state === 'UNLINKED') await expect(page.getByRole('button',{name:'Buscar imagem automaticamente'})).toHaveCount(0);
  });
}

test('broken image uses the decorative fallback and leaves personal workflows usable',async ({page}) => {
  await setup(page,ready,true);
  await expect(page.locator('app-poster img')).toHaveAttribute('src','/ui/images/clapperboard.svg');
  await expect(page.locator('.poster-controls')).toHaveCount(0);
  await expect(page.getByRole('link',{name:'Registrar visualização',exact:true})).toBeVisible();
});

test('a failed local image read keeps the cover fallback and never retries automatically',async ({page}) => {
  await setup(page);
  let reads = 0;
  await page.route('**/posters/' + id,route => { reads++; return route.abort('failed'); });
  await page.reload();
  await expect(page.locator('app-poster img')).toHaveAttribute('src','/ui/images/clapperboard.svg');
  await expect(page.getByRole('link',{name:'Avaliar filme',exact:true})).toBeVisible();
  expect(reads).toBe(1);
});

for (const width of [320,390,768,1440]) {
  test('image and title fit and image credits remain keyboard reachable at ' + width,async ({page}) => {
    await page.setViewportSize({width,height:1000}); await setup(page,ready);
    const component = page.locator('.movie-introduction app-poster');
    await component.scrollIntoViewIfNeeded();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true);
    await component.locator('a').focus();
    await expect(component.locator('a')).toBeFocused();
    await page.screenshot({path:'test-results/poster-'+width+'.png',fullPage:true,animations:'disabled'});
  });
}

async function catalog(page: Page, poster: Poster, broken = false) {
  await setup(page, poster, broken);
  const detail = {
    id:'Q151599',localId:null,target:null,enabled:true,warning:null,csrf,
    metadata:{id:'Q151599',title:'Metrópolis',sourceTitle:'Metropolis',year:1927,runtimeMinutes:153,
      description:'Filme de verificação',genres:[],directors:[],revision:'1',stale:false,
      fetchedAt:'2026-12-31T12:00:00Z',expiresAt:'2027-01-01T12:00:00Z'},
  };
  await page.route('**/api/frontend/catalog/Q151599', route => route.fulfill({json:detail}));
  await page.goto('/app/catalog/Q151599');
  await expect(page.locator('.catalog-work h2')).toHaveText('Metrópolis');
  return detail;
}

test('catalog poster occupies the original clapperboard slot beside the title without a second image or duplicate lookup', async ({page}) => {
  const reads: string[] = [];
  page.on('request', request => {
    if (new URL(request.url()).pathname === '/api/frontend/posters/Q151599') reads.push(request.method());
  });
  const detail = await catalog(page,ready);
  const cover = page.locator('.catalog-work .catalog-cover img');
  await expect(cover).toHaveAttribute('src',image);
  await expect(page.locator('.catalog-metadata img')).toHaveCount(1);
  await expect(page.locator('.poster-controls')).toHaveCount(0);
  await expect(page.getByRole('button',{name:/Buscar imagem/})).toHaveCount(0);
  await expect(page.locator('.catalog-work .catalog-cover')).toHaveAttribute('title',/Autoria fictícia.*CC BY 4.0/);
  for (const width of [320,390,768,1440]) {
    await page.setViewportSize({width,height:1000});
    const art = (await cover.boundingBox())!, title = (await page.locator('.catalog-work h2').boundingBox())!;
    expect(art.width).toBeGreaterThan(0); expect(title.x).toBeGreaterThanOrEqual(art.x + art.width);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await expect(cover).toHaveCSS('object-fit','contain');
  }
  expect(reads).toEqual(['GET']);
  const replacement = '/api/frontend/posters/assets/' + 'b'.repeat(64);
  await page.route('**/catalog/Q151599/refresh',async route => {
    expect(route.request().headers()['x-csrf-token']).toBe(csrf.token);
    await page.route('**/posters/Q151599',read => read.fulfill({json:{poster:{...ready,url:replacement},csrf}}));
    await route.fulfill({json:detail});
  });
  await page.route('**/posters/assets/' + 'b'.repeat(64),route => route.fulfill({body:pixel,contentType:'image/png'}));
  await page.getByRole('button',{name:'Consultar metadados no Wikidata'}).click();
  await expect(cover).toHaveAttribute('src',replacement);
  await expect(page.locator('.catalog-metadata img')).toHaveCount(1);
  await page.reload();await expect(cover).toHaveAttribute('src',replacement);
  await expect(page.locator('.catalog-work h2')).toHaveText('Metrópolis');
  await page.route('**/api/frontend/catalog/Q22222',route => route.fulfill({json:{...detail,id:'Q22222',metadata:{...detail.metadata,id:'Q22222'}}}));
  await page.goto('/app/catalog/Q22222');
  await expect(cover).toHaveAttribute('src',image);
  await expect(page.locator('.catalog-work h2')).toHaveText('Metrópolis');
  await page.reload();await expect(cover).toHaveAttribute('src',image);
});

test('a broken catalog poster returns the same title-adjacent slot to the clapperboard', async ({page}) => {
  await catalog(page,ready,true);
  await expect(page.locator('.catalog-cover img')).toHaveAttribute('src','/ui/images/clapperboard.svg');
  await expect(page.locator('.poster-controls')).toHaveCount(0);
  await expect(page.locator('.catalog-work h2')).toHaveText('Metrópolis');
  await expect(page.locator('.catalog-metadata img')).toHaveCount(1);
});

test('a missing catalog poster keeps the original cover and source lookup available', async ({page}) => {
  await catalog(page,{...empty,state:'MISSING'});
  await expect(page.locator('.catalog-cover img')).toHaveAttribute('src','/ui/images/clapperboard.svg');
  await expect(page.locator('.poster-controls')).toHaveCount(0);
  await expect(page.getByRole('button',{name:/Buscar imagem/})).toHaveCount(0);
  await expect(page.getByRole('button',{name:'Consultar metadados no Wikidata'})).toBeEnabled();
});
