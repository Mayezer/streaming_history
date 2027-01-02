import { expect, test, Page } from '@playwright/test';
import type { TrailerView } from '../src/app/trailer.component';

const id = '18000000-0000-0000-0000-000000000001';
const ready: TrailerView = {state:'READY',trailer:{videoId:'abcdefghijk',title:'Fictional official trailer',channel:'Fictional publisher',
  language:'en',kind:'TRAILER',official:null,checkedAt:'2026-12-31T12:00:00Z'}};
async function trailer(page: Page, value: TrailerView = ready) {
  await page.route('**/api/frontend/trailers/*',route=>route.fulfill({json:value}));
}
async function movie(page: Page, value: TrailerView = ready) {
  await trailer(page,value);
  await page.route('**/api/frontend/movies/'+id+'**',route=>route.fulfill({json:{movie:{id,title:'Filme fictício',year:1999},
    total:0,lastDate:null,ratingLabel:'Like',ratingScore:75,items:[],number:0,hasNext:false}}));
  await page.goto('/app/movies/'+id);
  await expect(page.locator('app-trailer')).not.toContainText('Lendo link');
}
test('no external request before click and a fixed privacy-enhanced player uses a minimal referrer',async ({page})=>{
  const external:string[]=[], errors:string[]=[], referrers:string[]=[];
  page.on('request',r=>{if(!r.url().startsWith('http://127.0.0.1:4173/'))external.push(r.url());});
  page.on('pageerror',e=>errors.push(e.message));
  await page.route('https://www.youtube-nocookie.com/embed/**',route=>{
    referrers.push(route.request().headers()['referer']??''); return route.fulfill({contentType:'text/html',body:'<p>Silent fictional player</p>'});
  });
  await movie(page); await expect(page.locator('app-trailer iframe')).toHaveCount(0); expect(external).toEqual([]);
  await expect(page.locator('app-trailer')).toContainText('Inglês');
  await expect(page.locator('app-trailer')).toContainText('Origem oficial não confirmada');
  const button=page.getByRole('button',{name:'Assistir trailer',exact:true}); await button.click();
  const dialog=page.getByRole('dialog'); await expect(dialog).toBeVisible();
  await expect(dialog.locator('iframe')).toHaveAttribute('src','https://www.youtube-nocookie.com/embed/abcdefghijk?autoplay=0&playsinline=1&rel=0');
  await expect(dialog.locator('iframe')).toHaveAttribute('referrerpolicy','strict-origin-when-cross-origin');
  await expect(dialog.getByRole('link',{name:/Abrir no YouTube/})).toHaveAttribute('href','https://www.youtube.com/watch?v=abcdefghijk');
  await expect.poll(()=>referrers).toEqual(['http://127.0.0.1:4173/']);
  await dialog.locator('iframe').focus(); await page.keyboard.press('Shift+Tab');
  await expect(dialog.getByRole('button',{name:'Fechar trailer'})).toBeFocused(); await page.keyboard.press('Escape'); await expect(dialog).not.toBeVisible(); await expect(button).toBeFocused();
  await expect(page.locator('iframe')).toHaveCount(0); expect(errors).toEqual([]);
});
test('closing or navigating removes the player and reopening creates a new frame',async ({page})=>{
  await page.route('https://www.youtube-nocookie.com/embed/**',route=>route.fulfill({contentType:'text/html',body:'<button>Silent player</button>'}));
  await movie(page); await page.getByRole('button',{name:'Assistir trailer'}).click();
  await page.getByRole('button',{name:'Fechar trailer'}).click(); await expect(page.locator('iframe')).toHaveCount(0);
  await page.getByRole('button',{name:'Assistir trailer'}).click(); await expect(page.locator('iframe')).toHaveCount(1);
  await page.goto('/app/'); await expect(page.locator('iframe')).toHaveCount(0);
});
for(const reason of ['Vídeo removido','Vídeo bloqueado na sua região','Incorporação desativada','Falha de rede']) {
  test('visible external fallback remains usable for '+reason,async ({page})=>{
    await page.route('https://www.youtube-nocookie.com/embed/**',route=>reason==='Falha de rede' ? route.abort('failed') : route.fulfill({contentType:'text/html',body:'<p>'+reason+'</p>'}));
    await movie(page); await page.getByRole('button',{name:'Assistir trailer'}).click();
    const dialog=page.getByRole('dialog'); await expect(dialog.getByRole('link',{name:/Abrir no YouTube/})).toBeVisible();
    await expect(dialog).toContainText('bloqueado na sua região');
    await page.getByRole('button',{name:'Fechar trailer'}).click();
    await expect(page.getByRole('link',{name:'Avaliar filme',exact:true})).toBeVisible();
  });
}
for(const state of ['MISSING','UNRATED','UNLINKED']) {
  test('honest missing state without a player for '+state,async ({page})=>{
    await movie(page,{state,trailer:null}); await expect(page.locator('app-trailer')).toContainText('Trailer indisponível');
    await expect(page.getByRole('button',{name:'Assistir trailer'})).toHaveCount(0);
    await expect(page.locator('iframe')).toHaveCount(0);
  });
}
test('unsafe IDs cannot create a player or link and metadata stays escaped',async ({page})=>{
  await movie(page,{...ready,trailer:{...ready.trailer!,videoId:'https://evil.invalid/<script>'}});
  await expect(page.locator('app-trailer')).toContainText('Trailer indisponível');
  await expect(page.locator('app-trailer a, app-trailer iframe')).toHaveCount(0);
  await movie(page,{...ready,trailer:{...ready.trailer!,channel:'<img src=x onerror=alert(1)>',kind:'TEASER',language:'pt',official:true}});
  await expect(page.locator('app-trailer')).toContainText('<img src=x onerror=alert(1)>');
  await expect(page.locator('app-trailer img')).toHaveCount(0); await expect(page.locator('app-trailer')).toContainText('Teaser');
});
test('failed local reads recover only through the local retry',async ({page})=>{
  await movie(page); await page.route('**/api/frontend/trailers/*',route=>route.abort('failed')); await page.reload();
  await expect(page.locator('app-trailer')).toContainText('Não foi possível ler');
  await trailer(page); await page.getByRole('button',{name:'Tentar ler trailer novamente'}).click();
  await expect(page.getByRole('button',{name:'Assistir trailer'})).toBeVisible();
});
for(const width of [320,390,768,1440]) {
  test('player dialog fits the viewport and keyboard focus at '+width,async ({page})=>{
    await page.setViewportSize({width,height:900});
    await page.route('https://www.youtube-nocookie.com/embed/**',route=>route.fulfill({contentType:'text/html',body:'<p>Silent player</p>'}));
    await movie(page); await page.getByRole('button',{name:'Assistir trailer'}).click();
    const dialog=page.getByRole('dialog'); await expect(page.getByRole('button',{name:'Fechar trailer'})).toBeFocused();
    expect(await dialog.evaluate(e=>e.scrollWidth<=e.clientWidth+1)).toBe(true);
    const rect=await dialog.locator('iframe').boundingBox(); expect(rect!.width).toBeGreaterThanOrEqual(200); expect(rect!.height).toBeGreaterThanOrEqual(200);
    expect(rect!.x+rect!.width).toBeLessThanOrEqual(width);
    await page.screenshot({path:'test-results/trailer-'+width+'.png',fullPage:true,animations:'disabled'});
    await page.keyboard.press('Escape'); await expect(page.getByRole('button',{name:'Assistir trailer'})).toBeFocused();
  });
}
test('an open trailer suspends the shared reel and identity changes replace its link',async ({page})=>{
  await page.clock.install(); await page.emulateMedia({reducedMotion:'no-preference'}); await trailer(page);
  await page.route('https://www.youtube-nocookie.com/embed/**',route=>route.fulfill({contentType:'text/html',body:'<p>Silent player</p>'}));
  const recent=[{id,title:'Primeiro filme',year:1999,viewings:1,lastDate:null,ratingLabel:'Like'},
    {id:'18000000-0000-0000-0000-000000000002',title:'Segundo filme',year:2000,viewings:1,lastDate:null,ratingLabel:'Like'}];
  await page.route('**/api/frontend/overview',route=>route.fulfill({json:{summary:{films:2,viewings:2,ratedFilms:2,averageLabel:'Like',undatedViewings:2},recent,generatedAt:'2026-12-31T12:00:00Z'}}));
  await page.route('**/api/frontend/recommendations',route=>route.fulfill({json:{items:[]}}));
  await page.goto('/app/'); const reel=page.locator('app-film-reel');
  await reel.getByRole('button',{name:'Assistir trailer'}).click(); await page.mouse.move(0,0); await page.clock.runFor(12_000);
  await expect(page.getByRole('dialog')).toHaveAttribute('aria-label','Trailer: Primeiro filme');
  await page.getByRole('button',{name:'Fechar trailer'}).click();
  await page.route('**/api/frontend/trailers/'+recent[1].id,route=>route.fulfill({json:{...ready,trailer:{...ready.trailer!,videoId:'zyxwvutsrqp'}}}));
  await reel.getByRole('button',{name:'Próximo filme',exact:true}).click();
  await expect(reel.locator('app-trailer .trailer-actions a')).toHaveAttribute('href','https://www.youtube.com/watch?v=zyxwvutsrqp');
  await expect(page.locator('iframe')).toHaveCount(0);
});
