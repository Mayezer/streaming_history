import { expect, Page, test } from '@playwright/test';
import type { FeedbackPage, PreferenceEditor, RatingEditor } from '../src/app/assessment';
import type { ViewingEditor } from '../src/app/movie';

const movieId = '87000000-0000-0000-0000-000000000001';
const eventId = '87000000-0000-0000-0000-000000000002';
const commandId = '87000000-0000-0000-0000-000000000003';
const csrf = { headerName: 'X-CSRF-TOKEN', token: 'fictional-visual-assessment' };
const rating: RatingEditor = {
  movieId, externalId: 'Q987001', title: 'A memória das sessões fictícias', year: null, viewings: 2,
  version: '9007199254740993', ratingScore: '0,0', ratingLabel: 'Deslike', reaction: 'DISLIKE', csrf,
  choices: [{ name: 'DISLIKE', label: 'Deslike', icon: '👎', score: '2,5' }, { name: 'ONCE', label: 'Uma vez só', icon: '🎬', score: '5,0' },
    { name: 'LIKE', label: 'Like', icon: '👍', score: '7,5' }, { name: 'LOVE', label: 'Amei', icon: '👍👍', score: '10,0' }],
};
const preference: PreferenceEditor = { externalId: 'Q987001', title: rating.title, year: null, version: rating.version,
  strategy: 'content-v1', rewatch: true, interestId: commandId, interestedAt: '2026-12-25T12:30:15Z', csrf };
const feedback: FeedbackPage = { number: 2, total: 52, hasNext: true, csrf, items: [
  { movieId, title: rating.title, year: null, version: rating.version, updatedAt: preference.interestedAt! },
  { movieId: eventId, title: rating.title, year: 1982, version: '0', updatedAt: preference.interestedAt! },
  { movieId: commandId, title: null, year: null, version: '1', updatedAt: preference.interestedAt! },
] };
const viewing: ViewingEditor = { movie: { id: movieId, title: rating.title, year: null }, eventId, csrf,
  form: { movieId, commandId, version: rating.version, observedDate: '2026-12-25', localTime: '23:30:12', utcOffsetMinutes: -180,
    zoneId: 'America/Sao_Paulo', timePrecision: 'INSTANT', platform: 'Plataforma fictícia', completion: 'INCOMPLETE', confirmRepeat: false },
  precisions: [{ value: 'UNKNOWN', label: 'Não lembro a data' }, { value: 'DATE', label: 'Somente data' },
    { value: 'LOCAL_TIME', label: 'Data e hora local' }, { value: 'INSTANT', label: 'Data, hora e deslocamento UTC' }],
  completions: [{ value: 'UNKNOWN', label: 'Conclusão desconhecida' }, { value: 'COMPLETED', label: 'Concluído' }, { value: 'INCOMPLETE', label: 'Não concluído' }],
};
const paths = { local: `/movies/${movieId}/rating`, candidate: '/recommendations/Q987001/rating',
  preferences: '/recommendations/Q987001/preferences?rewatch=true&page=2', feedback: '/recommendations/feedback?page=2',
  movie: '/movies/new', add: `/viewings/new?movieId=${movieId}`, edit: `/viewings/${eventId}/edit`, delete: `/viewings/${eventId}/delete` };

async function setup(page: Page, overrides: { rating?: RatingEditor; preference?: PreferenceEditor; viewing?: ViewingEditor; feedback?: FeedbackPage } = {}) {
  const reads: string[] = [], writes: string[] = [], external: string[] = [], errors: string[] = [];
  page.on('pageerror', e => errors.push(e.message));
  page.on('request', request => {
    const url = new URL(request.url());
    if (url.origin !== 'http://127.0.0.1:4173') external.push(request.url());
    if (url.pathname.startsWith('/api/')) (request.method() === 'GET' ? reads : writes).push(url.pathname);
  });
  await page.addInitScript(() => {
    (window as any).violations = [];
    document.addEventListener('securitypolicyviolation', event => (window as any).violations.push(event.violatedDirective));
  });
  await page.route('**/api/frontend/**', route => {
    const path = new URL(route.request().url()).pathname;
    const json = path.endsWith('/preferences') ? overrides.preference ?? preference
      : path.endsWith('/feedback') ? overrides.feedback ?? feedback
      : path.endsWith('/rating') ? overrides.rating ?? (path.includes('/recommendations/') ? { ...rating, movieId: null, viewings: 0, ratingScore: null, ratingLabel: 'Sem avaliação', reaction: null } : rating)
      : path.endsWith('/movies/new') ? { commandId, csrf } : overrides.viewing ?? viewing;
    return route.fulfill({ json });
  });
  return { reads, writes, external, errors };
}

for (const mode of Object.keys(paths) as (keyof typeof paths)[]) test(`optical ${mode} keeps identity, actions and complete fields at six design widths`, async ({ page }) => {
  const observed = await setup(page); await page.emulateMedia({ reducedMotion: 'reduce' });
  for (const width of [320, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 1000 }); await page.goto('/app' + paths[mode]);
    await expect(page.locator('.assessment-editor, .feedback-list, .record-layout').first()).toBeVisible();
    await page.evaluate(() => document.fonts.ready);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `${mode} at ${width}`).toBe(true);
    for (const element of await page.locator('.choice-work h2, .reaction-button, .record-form input:not([type=hidden]), .record-form select, .feedback-work, .feedback-list button').all()) {
      const box = (await element.boundingBox())!;
      expect(box.x).toBeGreaterThanOrEqual(0); expect(box.x + box.width).toBeLessThanOrEqual(width + 1);
      if (await element.evaluate(el => el.matches('input,select,button'))) {
        const target = await element.evaluate(el => { const b = (el.matches('input[type=checkbox]') ? el.closest('label')! : el).getBoundingClientRect(); return { width: b.width, height: b.height }; });
        expect(target.height).toBeGreaterThanOrEqual(44); expect(target.width).toBeGreaterThanOrEqual(44);
      }
    }
    if (mode === 'local' || mode === 'candidate' || mode === 'preferences') {
      const context = (await page.locator('.assessment-context').boundingBox())!, panel = (await page.locator('.assessment-panel').boundingBox())!;
      if (width > 1100) expect(context.x + context.width).toBeLessThan(panel.x);
      else expect(context.y + context.height).toBeLessThanOrEqual(panel.y);
      if (mode === 'preferences') {
        await expect(page.locator('.choice-identity')).toHaveText('Q987001');
        await expect(page.locator('.preference-section')).toHaveCount(2);
        await expect(page.getByRole('link', { name: 'Alterar minha avaliação', exact: true })).toHaveAttribute('href', '/app/recommendations/Q987001/rating?rewatch=true&page=2');
      } else {
        await expect(page.locator('.reaction-button')).toHaveCount(4);
        await expect(page.locator('.assessment-current')).toContainText(mode === 'local' ? 'Deslike' : 'Sem avaliação');
        await expect(page.locator('#assessment-effect')).toContainText(mode === 'local' ? 'não registra consumo' : 'Será registrada a primeira visualização');
        if (mode === 'local') await expect(page.locator('.reaction-button[aria-pressed=true] small')).toHaveText('Atual');
        else await expect(page.getByLabel('Data em que assisti (opcional)', { exact: true })).toHaveValue('');
      }
    } else if (mode === 'feedback') {
      await expect(page.locator('.feedback-work h3')).toHaveText([rating.title!, rating.title!, 'Título desconhecido']);
      await expect(page.locator('.feedback-list input[name=version]').first()).toHaveValue(rating.version);
      await expect(page.getByRole('link', { name: 'Anterior', exact: true })).toHaveAttribute('href', '/app/recommendations/feedback?page=1');
    } else {
      const context = (await page.locator('.record-context').boundingBox())!, form = (await page.locator('.record-form').boundingBox())!;
      if (width > 1100) expect(context.x + context.width).toBeLessThan(form.x);
      else expect(context.y + context.height).toBeLessThan(form.y);
      if (mode === 'movie') {
        await expect(page.getByLabel('Título', { exact: true })).toHaveValue(''); await expect(page.getByLabel('Ano (opcional)')).toHaveValue('');
      } else if (mode === 'delete') {
        await expect(page.getByRole('checkbox', { name: 'Confirmo a exclusão desta visualização.' })).not.toBeChecked();
        await expect(page.locator('.delete-warning')).toContainText('a avaliação e as outras sessões serão preservados');
      } else {
        await expect(page.getByRole('group', { name: 'Quando aconteceu', exact: true })).toBeVisible();
        await expect(page.getByLabel('Hora local (se conhecida)')).toHaveValue('23:30:12');
        await expect(page.getByLabel('Deslocamento UTC em minutos (somente para instante conhecido)')).toHaveValue('-180');
        await expect(page.getByLabel('Conclusão', { exact: true })).toHaveValue('INCOMPLETE');
      }
    }
    await expect(page.getByRole('img')).toHaveCount(0);
    for (const cover of await page.locator('.editor-cover img').all()) {
      await cover.scrollIntoViewIfNeeded();
      await expect.poll(() => cover.evaluate(el => (el as HTMLImageElement).complete && (el as HTMLImageElement).naturalWidth > 0)).toBe(true);
    }
    await page.evaluate(() => scrollTo(0, 0));
    await page.screenshot({ path: `test-results/visual-assessment-forms/${mode}-${width}.png`, fullPage: true, animations: 'disabled' });
  }
  expect(observed.reads).toHaveLength(mode === 'movie' ? 6 : mode === 'feedback' ? 24 : 12); expect(observed.writes).toEqual([]); expect(observed.external).toEqual([]); expect(observed.errors).toEqual([]);
  expect(await page.evaluate(() => (window as any).violations)).toEqual([]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});

test('long literal identities and failed decorative assets preserve choices and fields without injected markup', async ({ page }) => {
  const literal = '<img src=x onerror=alert(1)> ' + 'Título fictício extenso '.repeat(14);
  const observed = await setup(page, { rating: { ...rating, title: literal, ratingScore: null, ratingLabel: 'Sem avaliação', reaction: null },
    viewing: { ...viewing, movie: { ...viewing.movie, title: literal } } });
  await page.route('**/ui/images/clapperboard.svg', route => route.abort()); await page.route('**/*.woff2', route => route.abort());
  for (const width of [320, 768, 1440]) {
    await page.setViewportSize({ width, height: 1000 });
    for (const path of [paths.local, paths.edit]) {
      await page.goto('/app' + path); await expect(page.locator('.choice-work h2')).toHaveText(literal);
      await expect(page.locator('.choice-work h2 img')).toHaveCount(0);
      await expect(page.locator('.editor-cover')).toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      if (path === paths.local) { await expect(page.getByRole('button', { name: 'Remover avaliação', exact: true })).toHaveCount(0); await expect(page.locator('.reaction-button[aria-pressed=true]')).toHaveCount(0); }
      else await expect(page.getByLabel('Fuso conhecido (opcional)')).toHaveValue('America/Sao_Paulo');
    }
  }
  expect(observed.errors).toEqual([]); expect(observed.writes).toEqual([]);
});

test('motion and transparency preferences change live and opaque fallback retains usable controls', async ({ page }) => {
  const observed = await setup(page); const cdp = await page.context().newCDPSession(page);
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'no-preference' }, { name: 'prefers-reduced-transparency', value: 'no-preference' }] });
  await page.goto('/app' + paths.local);
  await expect(page.locator('.choice-lens')).toHaveCSS('backdrop-filter', 'blur(12px)');
  await expect(page.locator('.reaction-button').first()).toHaveCSS('transition-duration', '0.22s, 0.22s, 0.22s');
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'reduce' }, { name: 'prefers-reduced-transparency', value: 'reduce' }] });
  await expect(page.locator('.assessment-heading')).toHaveCSS('animation-name', 'none');
  await expect(page.locator('.reaction-button').first()).toHaveCSS('transition-duration', '0s');
  await expect(page.locator('.choice-lens')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.choice-lens')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'no-preference' }, { name: 'prefers-reduced-transparency', value: 'no-preference' }] });
  await expect(page.locator('.choice-lens')).toHaveCSS('backdrop-filter', 'blur(12px)');
  await page.evaluate(() => {
    for (const sheet of [...document.styleSheets]) for (let i = sheet.cssRules.length - 1; i >= 0; i--) {
      const rule = sheet.cssRules[i];
      if (rule instanceof CSSSupportsRule && rule.conditionText.includes('backdrop-filter')) sheet.deleteRule(i);
    }
  });
  await expect(page.locator('.choice-lens')).toHaveCSS('backdrop-filter', 'none');
  await expect(page.locator('.choice-lens')).toHaveCSS('background-color', 'rgb(28, 32, 35)');
  await expect(page.getByRole('button', { name: 'Amei', exact: true })).toBeEnabled();
  expect(observed.reads).toHaveLength(2); expect(observed.writes).toEqual([]);
  expect(await page.evaluate(() => (window as any).violations)).toEqual([]);
});

test('keyboard reaches reactions, session submit and deletion confirmation above a short forced-colors mobile dock', async ({ page }) => {
  const observed = await setup(page); await page.setViewportSize({ width: 320, height: 560 });
  await page.emulateMedia({ reducedMotion: 'reduce', forcedColors: 'active' });
  for (const mode of ['local', 'edit', 'delete'] as const) {
    await page.goto('/app' + paths[mode]);
    await expect(page.locator('.choice-lens')).toBeVisible();
    const controls = mode === 'local' ? page.locator('.reaction-button') : page.locator('.record-form input:not([type=hidden]), .record-form select, .record-form button');
    for (const control of await controls.all()) {
      await control.focus(); await page.keyboard.press('Shift+Tab'); await page.keyboard.press('Tab'); await expect(control).toBeFocused();
      await expect(control).toHaveCSS('outline-style', 'solid');
      const box = (await control.boundingBox())!, dock = (await page.getByRole('navigation', { name: 'Navegação principal' }).boundingBox())!;
      expect(box.y + box.height).toBeLessThanOrEqual(dock.y);
      expect(await control.evaluate(el => { const b = el.getBoundingClientRect(); return el.contains(document.elementFromPoint(b.x + b.width / 2, b.y + b.height / 2)); })).toBe(true);
    }
    if (mode === 'delete') { await page.getByRole('checkbox').focus(); await page.keyboard.press('Space'); await expect(page.getByRole('checkbox')).toBeChecked(); }
    await page.screenshot({ path: `test-results/visual-assessment-forms/keyboard-${mode}-320.png`, animations: 'disabled' });
  }
  expect(observed.writes).toEqual([]); expect(observed.errors).toEqual([]);
});
