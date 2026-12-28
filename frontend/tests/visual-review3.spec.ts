import { expect, Page, test } from '@playwright/test';

const films = Array.from({ length: 6 }, (_, i) => ({ id: `10000000-0000-0000-0000-${String(i+1).padStart(12,'0')}`, title: `Memória fictícia ${i+1}`, year: 2026, viewings: 1, lastDate: null, ratingLabel: 'Sem avaliação' }));
async function home(page: Page) {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.route('**/api/frontend/overview', r => r.fulfill({ json: { summary: { films:6,viewings:6,ratedFilms:0,averageLabel:null,undatedViewings:6 }, recent: films, generatedAt:'2026-12-28T12:00:00Z' } }));
  await page.route('**/api/frontend/recommendations', r => r.fulfill({ status:503,json:{} }));
  await page.goto('/app/'); await expect(page.locator('.reel-card')).toHaveCount(6);
}
for (const width of [1440,3440]) test(`film gate fills ${width}px with three frames and advances without empty spacers`, async ({ page }) => {
  await page.setViewportSize({width,height:1100}); await home(page);
  const list=page.locator('.reel-list');
  async function visible() { return list.evaluate(e => { const gate=e.getBoundingClientRect(); return [...e.children].map((node,index) => ({index,rect:node.getBoundingClientRect()})).filter(({rect}) => rect.right>gate.left+17 && rect.left<gate.right-17).map(({index})=>index); }); }
  expect(await visible()).toEqual([0,1,2]);
  const geometry=await list.evaluate(e=>({width:e.clientWidth,card:(e.firstElementChild as HTMLElement).clientWidth,gap:parseFloat(getComputedStyle(e).columnGap)}));
  expect(geometry.card).toBeGreaterThan((geometry.width-64)/3-4);
  await expect(page.getByText('Até seis filmes', {exact:false})).toHaveCount(0);
  for(let i=0;i<3;i++) await page.getByRole('button',{name:'Próximo filme',exact:true}).click();
  await expect.poll(visible).toEqual([3,4,5]);
  await expect(list.locator('h3')).toHaveText(films.map(f=>f.title));
});

test('More starts at the actual trigger before the first animation frame', async ({page})=>{
  await page.route('**/api/frontend/**',r=>r.fulfill({status:503,json:{}}));
  for (const width of [390,1440,3440]) {
    await page.setViewportSize({width,height:1100});
    await page.goto('/app/'); await expect(page.locator('.nav-lens')).toHaveCount(1);
    // Mutation observers capture the opening geometry before the first real animation frame.
    // Initialize each width before navigation so a pending resize cannot close the new menu.
    await page.evaluate(()=>{
      (window as any).firstMenuFrame=null;
      new MutationObserver(()=>{
        const panel=document.querySelector<HTMLElement>('.more-panel')!;
        if (panel.hidden || (window as any).firstMenuFrame) return;
        const button=document.querySelector('.more-toggle')!.getBoundingClientRect(), box=panel.getBoundingClientRect();
        (window as any).firstMenuFrame={distance:Math.hypot(box.x+box.width/2-button.x-button.width/2,box.y+box.height/2-button.y-button.height/2),widthDifference:Math.abs(box.width-button.width),heightDifference:Math.abs(box.height-button.height)};
      }).observe(document.querySelector('.more-panel')!,{attributes:true,attributeFilter:['hidden']});
    });
    const toggle=page.locator('.more-toggle'); await toggle.press('Enter');
    await expect(toggle).toHaveAttribute('aria-expanded','true');
    const result=await page.evaluate(()=>(window as any).firstMenuFrame);
    expect(result).not.toBeNull(); expect(result.distance,JSON.stringify({width,...result})).toBeLessThan(2);
    expect(result.widthDifference).toBeLessThan(2); expect(result.heightDifference).toBeLessThan(2);
    await expect(page.locator('.more-panel')).not.toHaveAttribute('data-morphing');
    await page.keyboard.press('Escape'); await expect(page.locator('.more-panel')).toBeHidden();
  }
});

test('More scrim retains its dark material while the pointer crosses the page',async({page})=>{
  await home(page); await page.getByRole('button',{name:'Mais',exact:true}).click();
  const scrim=page.locator('.menu-backdrop'); const before=await scrim.evaluate(e=>getComputedStyle(e).backgroundColor);
  await page.mouse.move(1400,100); await expect(scrim).toHaveCSS('background-color',before);
  await expect(scrim).not.toHaveAttribute('data-glass-motion');
  await expect(page.getByRole('link',{name:/clássic/i})).toHaveCount(0);
});

test('local library rows keep readable titles and actions through ultrawide and mobile layouts',async({page})=>{
  await page.emulateMedia({reducedMotion:'reduce'});
  const title='Arquivo sem data — fictício';
  await page.route('**/api/frontend/movies/search**',r=>r.fulfill({json:{items:[{id:films[0].id,title,year:null}],number:0,total:1,hasNext:false}}));
  await page.goto('/app/movies/search'); await expect(page.locator('.local-movies-list h3')).toHaveText(title);
  for(const width of [3440,1440,768,390,320]) {
    await page.setViewportSize({width,height:1000});
    const row=page.locator('.local-movies-list article').first(), heading=row.locator('h3'), action=row.getByRole('link',{name:'Registrar visualização de '+title});
    const box=(await heading.boundingBox())!; expect(box.width).toBeGreaterThan(Math.min(250,width-100));
    expect((await action.boundingBox())!.height).toBeLessThan(120);
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth)).toBe(true);
  }
});
