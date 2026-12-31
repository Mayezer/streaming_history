import { expect, test, Page } from '@playwright/test';
import type { Synopsis } from '../src/app/synopsis.component';

const id = '17000000-0000-0000-0000-000000000001';
const csrf = {headerName:'X-CSRF-TOKEN', token:'fictional-synopsis-session'};
const text = ('Uma viajante fictícia encontra um mapa que reúne cartas de diferentes cidades. ' +
  'Ela parte para devolver as cartas e descobre uma rede de amizades. ').repeat(8) + '\n\nO encontro final encerra esta história fictícia.';
const ready: Synopsis = {state:'READY',text,language:'pt',sourceTitle:'Artigo fictício',sourceUrl:'https://pt.wikipedia.org/w/index.php?oldid=123',
  license:'CC BY-SA 4.0',licenseUrl:'https://creativecommons.org/licenses/by-sa/4.0/',fetchedAt:'2026-12-31T12:00:00Z',
  expiresAt:'2027-01-30T12:00:00Z',attemptedAt:'2026-12-31T12:00:00Z',stale:false,enabled:true};
async function synopsis(page: Page, value: Synopsis = ready) {
  await page.route('**/api/frontend/synopses/*',route => route.fulfill({json:value}));
}
async function movie(page: Page, value: Synopsis = ready) {
  await synopsis(page,value);
  await page.route('**/api/frontend/movies/'+id+'**',route => route.fulfill({json:{movie:{id,title:'Filme fictício',year:1999},
    total:0,lastDate:null,ratingLabel:'Sem avaliação',ratingScore:null,items:[],number:0,hasNext:false}}));
  await page.goto('/app/movies/'+id);
  await expect(page.locator('app-synopsis')).toContainText(value.text ? 'Uma viajante' : 'Sinopse indisponível');
}

test('plain plot expands with native keyboard controls attribution language and no external requests',async ({page}) => {
  const external: string[] = [], posts: string[] = [], errors: string[] = [];
  page.on('request', r => { if (!r.url().startsWith('http://127.0.0.1:4173/')) external.push(r.url()); if(r.method()==='POST') posts.push(r.url()); });
  page.on('pageerror', error => errors.push(error.message));
  await movie(page);
  const component = page.locator('app-synopsis'), summary = component.locator('summary');
  await expect(component).toContainText('Português'); await expect(component.locator('.synopsis-text').first()).toHaveAttribute('lang','pt');
  await expect(component.getByRole('link',{name:/Wikipedia e colaboradores/})).toHaveAttribute('href',ready.sourceUrl!);
  await expect(component.getByRole('link',{name:'CC BY-SA 4.0'})).toHaveAttribute('href',ready.licenseUrl!);
  await expect(component.locator('.synopsis-text').last()).toBeHidden();
  await summary.focus(); await page.keyboard.press('Enter');
  await expect(summary).toHaveText('Recolher sinopse'); await expect(component).toContainText('O encontro final');
  await page.keyboard.press('Space'); await expect(summary).toHaveText('Ler sinopse completa');
  await page.reload(); await expect(component).toContainText('Uma viajante');
  await expect(component.locator('details')).not.toHaveAttribute('open','');
  expect(external).toEqual([]); expect(posts).toEqual([]); expect(errors).toEqual([]);
});

for (const state of ['UNKNOWN','UNLINKED','MISSING','UNLICENSED','UNAVAILABLE']) {
  test('explicit missing state and usable personal actions for '+state, async ({page}) => {
    await movie(page,{...ready,state,text:null,sourceUrl:null});
    await expect(page.locator('app-synopsis')).toContainText('Sinopse indisponível.');
    await expect(page.locator('app-synopsis summary')).toHaveCount(0);
    await expect(page.getByRole('link',{name:'Avaliar filme',exact:true})).toBeVisible();
  });
}

test('English fallback is labelled and stale text retains its actual consultation date',async ({page}) => {
  await movie(page,{...ready,language:'en',sourceUrl:'https://en.wikipedia.org/w/index.php?oldid=123',state:'UNAVAILABLE',stale:true});
  await expect(page.locator('app-synopsis')).toContainText('Inglês — idioma alternativo');
  await expect(page.locator('.synopsis-text').first()).toHaveAttribute('lang','en');
  await expect(page.locator('app-synopsis')).toContainText('31/12/2026');
  await expect(page.locator('app-synopsis')).toContainText('Sinopse anterior preservada');
});

test('source markup remains escaped and untrusted source URLs never become links',async ({page}) => {
  await synopsis(page,{...ready,text:'<img src=x onerror=alert(1)> Texto & história.',sourceUrl:'javascript:alert(1)'});
  await page.route('**/api/frontend/movies/'+id+'**',route => route.fulfill({json:{movie:{id,title:'Filme',year:1999},items:[],total:0,number:0}}));
  await page.goto('/app/movies/'+id);
  await expect(page.locator('.synopsis-text')).toHaveText('<img src=x onerror=alert(1)> Texto & história.');
  await expect(page.locator('app-synopsis img')).toHaveCount(0); await expect(page.locator('app-synopsis a[href^="javascript:"]')).toHaveCount(0);
});

test('failed local reads recover only on an explicit local retry',async ({page}) => {
  await movie(page);
  await page.route('**/api/frontend/synopses/*',route => route.abort('failed'));
  await page.reload(); await expect(page.locator('app-synopsis')).toContainText('Não foi possível ler');
  await synopsis(page); await page.getByRole('button',{name:'Tentar leitura local novamente'}).click();
  await expect(page.locator('app-synopsis')).toContainText('Uma viajante');
});

for (const width of [320,390,768,1440]) {
  test('long expanded synopsis reflows and credits stay keyboard reachable at '+width,async ({page}) => {
    await page.setViewportSize({width,height:1000}); await movie(page);
    await page.locator('app-synopsis summary').click();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth+1)).toBe(true);
    const source = page.locator('app-synopsis a').first(); await source.focus(); await expect(source).toBeFocused();
    await page.screenshot({path:'test-results/synopsis-'+width+'.png',fullPage:true,animations:'disabled'});
  });
}

test('metadata refresh rereads the saved synopsis and keeps short description separate',async ({page}) => {
  let value = {...ready,text:null} as Synopsis;
  const detail = {id:'Q9900701',localId:null,target:null,enabled:true,warning:null,csrf,
    metadata:{id:'Q9900701',title:'Filme fictício',sourceTitle:null,year:1999,runtimeMinutes:90,description:'Descrição curta separada.',
      genres:[],directors:[],revision:'1',fetchedAt:ready.fetchedAt,expiresAt:ready.expiresAt,stale:false}};
  await page.route('**/api/frontend/synopses/*',route => route.fulfill({json:value}));
  await page.route('**/api/frontend/catalog/Q9900701',route => route.fulfill({json:detail}));
  await page.route('**/api/frontend/catalog/Q9900701/refresh',route => {
    expect(route.request().headers()['x-csrf-token']).toBe(csrf.token); value=ready; return route.fulfill({json:detail});
  });
  await page.goto('/app/catalog/Q9900701'); await expect(page.locator('app-synopsis')).toContainText('Sinopse indisponível');
  await page.getByRole('button',{name:'Consultar metadados no Wikidata'}).click();
  await expect(page.locator('app-synopsis')).toContainText('Uma viajante');
  await expect(page.locator('.catalog-work')).toContainText('Descrição curta separada.');
});

test('shared reel follows exact identities and resets expanded text when selection changes',async ({page}) => {
  await page.clock.install(); await page.emulateMedia({reducedMotion:'no-preference'}); await synopsis(page);
  const recent = [{id,title:'Primeiro filme',year:1999,viewings:1,lastDate:null,ratingLabel:'Sem avaliação'},
    {id:'17000000-0000-0000-0000-000000000002',title:'Segundo filme',year:2000,viewings:1,lastDate:null,ratingLabel:'Sem avaliação'}];
  await page.route('**/api/frontend/overview',route => route.fulfill({json:{summary:{films:2,viewings:2,ratedFilms:0,averageLabel:'Sem avaliações',undatedViewings:2},recent,generatedAt:ready.fetchedAt}}));
  await page.route('**/api/frontend/recommendations',route => route.fulfill({json:{items:[]}}));
  await page.goto('/app/');
  const reel = page.locator('app-film-reel'); await expect(reel.locator('app-synopsis')).toContainText('Sinopse de Primeiro filme');
  await reel.locator('summary').click(); await expect(reel.locator('details')).toHaveAttribute('open','');
  await page.locator('.topbar .wordmark').focus(); await page.mouse.move(0,0); await page.clock.runFor(12_000);
  await expect(reel.locator('app-synopsis')).toContainText('Sinopse de Primeiro filme');
  await page.route('**/api/frontend/synopses/'+recent[1].id,route => route.fulfill({json:{...ready,text:'Outro enredo. Sem relação com o primeiro.'}}));
  await reel.getByRole('button',{name:'Próximo filme',exact:true}).click();
  await expect(reel.locator('app-synopsis')).toContainText('Sinopse de Segundo filme');
  await expect(reel.locator('app-synopsis')).toContainText('Outro enredo.');
  await expect(reel.locator('app-synopsis')).not.toContainText('Uma viajante');
});


test('recommendation synopsis stays outside decorative camera and film frames',async ({page}) => {
  await synopsis(page);
  const item = {id:'Q9900701',localId:null,title:'Filme fictício',ratingLabel:'Sem avaliação',score:0,rawPosition:1,totals:[],
    reasons:[],modelReasons:[],interested:false,metadata:{year:1999,runtimeMinutes:90,genres:[],directors:[],stale:false},
    availability:{known:false,identityKnown:false,offers:[],enabled:false}};
  await page.route('**/api/frontend/recommendations',route=>route.fulfill({json:{rewatch:false,mode:'GENERAL',strategy:'content-v3',
    model:null,learning:{enabled:false,state:'DISABLED'},pool:{total:1,eligible:1,unresolved:0,minimumYear:1985,yearExclusions:{},countryExclusions:{}},
    diversity:{version:'director-2-in-10-v1',moved:0,withheld:0,maxPerDirector:2,types:0,withoutTypes:1},
    items:[item],number:0,total:1,hasNext:false,interestCount:0,catalogEnabled:false,refreshRunning:false}}));
  for(const width of [320,390,768,1440]) {
    await page.setViewportSize({width,height:1000}); await page.goto('/app/recommendations');
    const component=page.locator('.discovery-gallery > app-synopsis');
    await expect(component).toContainText('Uma viajante');
    const camera=await page.locator('.discovery-gallery app-cinema-camera').boundingBox(), plot=await component.boundingBox();
    if(camera) expect(camera.y+camera.height).toBeLessThanOrEqual(plot!.y);
    await expect(page.locator('.spotlight-work app-synopsis')).toHaveCount(0);
  }
});
