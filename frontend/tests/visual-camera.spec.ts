import { expect, test } from '@playwright/test';
import type { Recommendations } from '../src/app/recommendations';

const items: Recommendations['items'] = [1, 2, 3].map(i => ({
  totals: [], rawPosition: i, id: `Q99900${i}`, localId: null, title: `Projeção fictícia ${i}`, ratingLabel: 'Sem avaliação', score: i / 10,
  interested: false, reasons: [], modelReasons: [],
  metadata: { sourceTitle: null, year: 2026, runtimeMinutes: 90, description: null, genres: [], directors: [], revision: 1,
    fetchedAt: '2026-12-27T12:00:00Z', expiresAt: '2027-01-01T12:00:00Z', stale: false },
  availability: { enabled: false, warning: null, identityKnown: true, known: false, stale: false, offers: [], fetchedAt: null, expiresAt: null, attemptedAt: null },
}));
const report: Recommendations = { rewatch: false, mode: 'GENERAL', strategy: 'content-v2', model: null,
  learning: { enabled: false, state: 'DISABLED', message: '', updatedAt: null },
  diversity: { version: 'director-2-in-10-v1', moved: 0, withheld: 0, maxPerDirector: 1, types: 0, withoutTypes: 2 },
  pool: { total: 3, minimumYear: 1985, countryExclusions: {}, yearExclusions: {}, eligible: 3, unresolved: 0, stale: false, generatedAt: '2026-12-27T12:00:00Z', refresh: null },
  number: 0, total: 3, hasNext: false, interestCount: 0, catalogEnabled: false, refreshRunning: false, items };

test('camera follows the actual highlight, pauses and stays decorative with local synopsis reads', async ({ page }) => {
  const requests: string[] = [], errors: string[] = [];
  page.on('pageerror', error => errors.push(error.message));
  page.on('console', message => { if (message.type() === 'error') errors.push(message.text()); });
  await page.route('**/api/frontend/**', route => { if (!route.request().url().includes('/synopses/') && !route.request().url().includes('/trailers/')) requests.push(route.request().method() + ' ' + route.request().url()); return route.fulfill({ json: report }); });
  await page.goto('/app/recommendations');
  const camera = page.locator('app-cinema-camera');
  await expect(camera).toHaveAttribute('aria-hidden', 'true');
  await expect(camera).toHaveAttribute('data-film-id', items[0]!.id);
  await expect(camera.locator('svg')).toHaveAttribute('focusable', 'false');
  const before = [...requests];
  await page.getByRole('button', { name: 'Próximo filme', exact: true }).click();
  await expect(camera).toHaveAttribute('data-film-id', items[1]!.id);
  await expect(page.locator('#spotlight-title')).toHaveText(items[1]!.title);
  await page.locator('.discovery-gallery').dispatchEvent('pointerenter');
  await expect(camera).not.toHaveClass(/is-projecting/);
  await page.locator('.discovery-gallery').dispatchEvent('pointerleave');
  await camera.scrollIntoViewIfNeeded(); await page.locator('.topbar .wordmark').focus(); await page.mouse.move(0, 0);
  await expect(camera).toHaveClass(/is-projecting/);
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await expect(camera.locator('.camera-reel').first()).toHaveCSS('animation-name', 'none');
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-transparency', value: 'reduce' }] });
  expect(await camera.evaluate(e => getComputedStyle(e, '::before').display)).toBe('none');
  await page.emulateMedia({ forcedColors: 'active' }); await expect(camera).toBeHidden();
  expect(requests).toEqual(before); expect(errors).toEqual([]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});

test('camera and complete scenes fit mobile through ultrawide without covering actions', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.route('**/api/frontend/recommendations', route => route.fulfill({ json: report }));
  await page.route('**/api/frontend/overview', route => route.fulfill({ status: 503, json: {} }));
  for (const path of ['/app/', '/app/recommendations']) {
    await page.goto(path);
    for (const width of [320, 390, 768, 1024, 1440, 1920, 3440]) {
      await page.setViewportSize({ width, height: 1100 });
      const camera = page.locator('app-cinema-camera'); await expect(camera).toBeVisible();
      const box = (await camera.boundingBox())!;
      expect(box.x).toBeGreaterThanOrEqual(0); expect(box.x + box.width).toBeLessThanOrEqual(width);
      for (const link of await page.locator('.entry-actions a, .spotlight-actions a').all()) {
        await link.scrollIntoViewIfNeeded();
        expect(await link.evaluate(e => { const r = e.getBoundingClientRect(); return e.contains(document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2)); })).toBe(true);
      }
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      if ([390, 1440, 3440].includes(width)) {
        await page.evaluate(() => scrollTo(0, 0));
        await page.screenshot({ path: `test-results/visual-camera/${path.endsWith('recommendations') ? 'discovery' : 'home'}-${width}.png`, fullPage: true });
      }
    }
  }
});
