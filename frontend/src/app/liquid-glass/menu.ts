import { clamp, lerp, MENU, smooth, stepSpring, type Spring } from './vendor/engine';

// Move and clip the actual disclosure, keeping its content inside the same
// surface throughout the reference's reach/size spring transition.
export function mountMenu(trigger: HTMLElement, panel: HTMLElement): () => void {
  const content = panel.querySelector<HTMLElement>('.more-content')!;
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');
  let goal = panel.hidden ? 0 : 1, dead = false, frame = 0, previous = 0;
  let from = trigger.getBoundingClientRect(), to = panel.getBoundingClientRect(), contentWidth = 0;
  const progress: Spring = { x: goal, v: 0 }, reach: Spring = { x: goal, v: 0 }, size: Spring = { x: goal, v: 0 };
  const across: Spring = { x: goal, v: 0 }, breadth: Spring = { x: goal, v: 0 };
  const clear = () => {
    panel.removeAttribute('data-morphing'); panel.removeAttribute('data-menu-closing');
    panel.removeAttribute('aria-hidden'); panel.inert = false;
    trigger.removeAttribute('data-menu-morphing');
    for (const property of ['left', 'top', 'width', 'height', 'max-width', 'max-height', 'transform', 'translate', 'scale', 'transform-origin', 'border-radius']) panel.style.removeProperty(property);
    for (const property of ['opacity', 'transform', 'filter', 'width']) content.style.removeProperty(property);
  };
  const settle = () => {
    cancelAnimationFrame(frame); frame = previous = 0;
    for (const spring of [progress, reach, size, across, breadth]) { spring.x = goal; spring.v = 0; }
    clear();
  };
  const paint = () => {
    const horizontal = Math.abs(to.left - from.left) > Math.abs(to.top - from.top);
    const w = Math.max(1, lerp(from.width, to.width, horizontal ? size.x : breadth.x));
    const h = Math.max(1, lerp(from.height, to.height, horizontal ? breadth.x : size.x));
    const x = lerp(from.left + from.width / 2, to.left + to.width / 2, horizontal ? reach.x : across.x);
    const y = lerp(from.top + from.height / 2, to.top + to.height / 2, horizontal ? across.x : reach.x);
    // Viewport coordinates avoid compounding the normal translateY(-50%) with a scale.
    panel.style.left = `${x - w / 2}px`; panel.style.top = `${y - h / 2}px`;
    panel.style.width = `${w}px`; panel.style.height = `${h}px`;
    panel.style.maxWidth = panel.style.maxHeight = 'none';
    panel.style.transform = panel.style.translate = panel.style.scale = 'none';
    panel.style.borderRadius = `${lerp(Math.min(w, h) / 2, 24, smooth(MENU.roundFrom, MENU.roundUntil, progress.x))}px`;
    content.style.width = `${contentWidth}px`;
    const shown = goal ? smooth(MENU.contentFrom, MENU.contentTo, progress.x) : clamp(progress.x);
    content.style.opacity = `${shown}`;
    content.style.transform = `scale(${1 + MENU.contentZoom * (1 - smooth(MENU.contentZoomFrom, 1, progress.x))})`;
    content.style.filter = `blur(${MENU.contentBlur * (1 - shown)}px)`;
  };
  const draw = (stamp: number) => {
    frame = 0; if (dead) return;
    if (reduced.matches || document.hidden) { settle(); return; }
    const dt = Math.min(.032, previous ? (stamp - previous) / 1000 : 1 / 60); previous = stamp;
    const closing = { omega: 2 * Math.PI / MENU.close, zeta: 1 - MENU.closeBounce };
    const law = (response: number, bounce: number) => goal ? { omega: 2 * Math.PI / response, zeta: 1 - bounce } : closing;
    const moving = [stepSpring(progress, goal, law(MENU.open, MENU.openBounce), dt),
      stepSpring(reach, goal, law(MENU.reach, MENU.reachBounce), dt),
      stepSpring(size, goal, law(MENU.size, MENU.sizeBounce), dt),
      stepSpring(across, goal, law(MENU.reachAcross, MENU.reachAcrossBounce), dt),
      stepSpring(breadth, goal, law(MENU.sizeAcross, MENU.sizeAcrossBounce), dt)].some(Boolean);
    paint();
    if (moving) frame = requestAnimationFrame(draw); else settle();
  };
  const change = () => {
    const next = panel.hidden ? 0 : 1; if (next === goal) return;
    goal = next; from = trigger.getBoundingClientRect();
    if (goal) {
      clear(); to = panel.getBoundingClientRect(); contentWidth = content.getBoundingClientRect().width;
    } else {
      panel.setAttribute('data-menu-closing', ''); panel.setAttribute('aria-hidden', 'true'); panel.inert = true;
    }
    if (!from.width || !to.width || reduced.matches) { settle(); return; }
    panel.setAttribute('data-morphing', ''); trigger.setAttribute('data-menu-morphing', '');
    // Paint the trigger-sized starting surface before the browser can show the full panel.
    paint();
    if (!frame) frame = requestAnimationFrame(draw);
  };
  const observer = new MutationObserver(change); observer.observe(panel, { attributes: true, attributeFilter: ['hidden'] });
  const focus = () => { if (goal) settle(); };
  const visibility = () => { if (document.hidden) settle(); };
  panel.addEventListener('focusin', focus); reduced.addEventListener('change', settle);
  document.addEventListener('visibilitychange', visibility); window.addEventListener('resize', settle);
  return () => {
    dead = true; settle(); observer.disconnect(); panel.removeEventListener('focusin', focus);
    reduced.removeEventListener('change', settle); document.removeEventListener('visibilitychange', visibility); window.removeEventListener('resize', settle);
  };
}
