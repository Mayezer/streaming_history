import { mountDateReels } from '../date-reel';
import { mountNavigation } from './navigation';
import { mountMenu } from './menu';
import { mountSurface, type GlassSurface } from './surfaces';

export function mountLiquidGlass(root: HTMLElement): () => void {
  const dateCleanup = mountDateReels(root);
  const transparency = matchMedia('(prefers-reduced-transparency: reduce)');
  const colors = matchMedia('(forced-colors: active)');
  const surfaces = new Map<HTMLElement, GlassSurface>();
  let dead = false, navCleanup: (() => void) | undefined, menuCleanup: (() => void) | undefined;
  const selector = 'button:not(.menu-backdrop, .more-toggle, .date-reel-trigger, .skip-link), a.button, a.text-action, .discovery-tabs a, .control-nav a';
  const enabled = () => !transparency.matches && !colors.matches;
  const scan = () => {
    if (dead) return;
    if (!enabled()) {
      navCleanup?.(); menuCleanup?.(); navCleanup = menuCleanup = undefined;
      surfaces.forEach(surface => surface.destroy()); surfaces.clear(); return;
    }
    const nav = root.querySelector<HTMLElement>('.main-nav');
    const toggle = root.querySelector<HTMLElement>('.more-toggle');
    const panel = root.querySelector<HTMLElement>('.more-panel');
    if (nav && !navCleanup) navCleanup = mountNavigation(nav);
    if (toggle && panel && !menuCleanup) menuCleanup = mountMenu(toggle, panel);
    for (const [node, surface] of surfaces) if (!node.isConnected) { surface.destroy(); surfaces.delete(node); }
    for (const node of root.querySelectorAll<HTMLElement>(selector)) {
      if (node.closest('.main-nav') || node.closest('.liquid-canvas')) continue;
      if (!surfaces.has(node)) surfaces.set(node, mountSurface(node, { button: true }));
    }
  };
  // Added canvases are decorative; they must not recursively trigger registration.
  const observer = new MutationObserver(records => {
    const relevant = records.filter(record => !(record.target instanceof Element && record.target.closest('[data-motion-local]')));
    if (relevant.some(record => record.type === 'characterData' || [...record.addedNodes, ...record.removedNodes]
      .some(node => !(node instanceof HTMLCanvasElement) && !(node instanceof HTMLElement && node.classList.contains('nav-lens'))))) scan();
    for (const record of relevant) {
      const target = record.target instanceof HTMLElement ? record.target : record.target.parentElement;
      const control = target?.closest<HTMLElement>(selector);
      if (control) surfaces.get(control)?.dirty();
    }
  });
  observer.observe(root, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ['disabled', 'aria-disabled', 'aria-pressed'] });
  transparency.addEventListener('change', scan); colors.addEventListener('change', scan); scan();
  return () => {
    dead = true; dateCleanup(); observer.disconnect(); navCleanup?.(); menuCleanup?.();
    surfaces.forEach(surface => surface.destroy()); surfaces.clear();
    transparency.removeEventListener('change', scan); colors.removeEventListener('change', scan);
  };
}
