import { createTabBarMotion, TAB_BAR } from './vendor/glass-tab-bar-motion';
import { mountSurface } from './surfaces';

export function mountNavigation(nav: HTMLElement): () => void {
  const controls = [...nav.querySelectorAll<HTMLElement>(':scope > a, :scope > button')];
  const pill = document.createElement('span');
  pill.className = 'nav-lens'; pill.setAttribute('aria-hidden', 'true');
  nav.prepend(pill); nav.setAttribute('data-liquid-navigation', '');
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');
  let vertical = nav.offsetHeight > nav.offsetWidth;
  let pointer: number | null = null, moved = false, fromX = 0, fromY = 0, suppressUntil = 0;
  let frame = 0, previous = 0, dead = false;
  const selected = () => {
    const expanded = controls.findIndex(el => el.getAttribute('aria-expanded') === 'true');
    const current = controls.findIndex(el => el.getAttribute('aria-current') === 'page');
    return expanded >= 0 ? expanded : current >= 0 ? current : controls.findIndex(el => el.classList.contains('active'));
  };
  const measure = () => ({
    w: vertical ? nav.offsetHeight : nav.offsetWidth,
    h: vertical ? nav.offsetWidth : nav.offsetHeight,
    slots: controls.map(el => ({ x: vertical ? el.offsetTop + el.offsetHeight / 2 : el.offsetLeft + el.offsetWidth / 2,
      w: (vertical ? el.offsetHeight : el.offsetWidth) + 8 })),
  });
  pill.hidden = selected() < 0;
  const motion = createTabBarMotion(measure(), Math.max(0, selected()));
  const surface = mountSurface(nav, { floating: true, flash: .45 });
  const tab = { up: 0, size: 0 };
  const lens = mountSurface(pill, { follows: true, floating: true, lens: true, tab });
  const point = (event: PointerEvent) => {
    const rect = nav.getBoundingClientRect();
    return vertical ? { x: event.clientY - rect.top, y: event.clientX - rect.left }
      : { x: event.clientX - rect.left, y: event.clientY - rect.top };
  };
  const draw = (stamp: number) => {
    frame = 0;
    if (dead || document.hidden) return;
    pill.hidden = pointer === null && selected() < 0;
    const dt = Math.min(.032, previous ? (stamp - previous) / 1000 : 1 / 60); previous = stamp;
    if (reduced.matches) { motion.release(false); motion.rest(Math.max(0, selected())); }
    const state = motion.step(dt), across = measure().h;
    const thick = (across - 8 + state.lens.grow) * state.lens.sy;
    const length = state.lens.w;
    const x = vertical ? (across - thick) / 2 : state.lens.x - length / 2;
    const y = vertical ? state.lens.x - length / 2 : (across - thick) / 2;
    pill.style.width = `${vertical ? thick : length}px`;
    pill.style.height = `${vertical ? length : thick}px`;
    pill.style.transform = `translate(${x}px, ${y}px)`;
    nav.style.translate = `${vertical ? state.bar.y : state.bar.x}px ${vertical ? state.bar.x : state.bar.y}px`;
    nav.style.scale = `${vertical ? state.bar.sy : state.bar.sx} ${vertical ? state.bar.sx : state.bar.sy}`;
    pill.dataset.lift = state.up > .01 ? 'raised' : 'rest';
    controls.forEach((el, index) => el.style.setProperty('--tab-zoom', `${index === motion.over ? 1 + TAB_BAR.magnify * state.size : 1}`));
    tab.up = state.up; tab.size = state.size; lens.dirty();
    if (!reduced.matches && state.moving) frame = requestAnimationFrame(draw);
    else previous = 0;
  };
  const wake = () => { if (!frame && !dead) frame = requestAnimationFrame(draw); };
  const sync = () => { const index = selected(); if (index >= 0) motion.select(index); wake(); };
  const layout = () => {
    vertical = nav.offsetHeight > nav.offsetWidth; motion.layout(measure()); motion.rest(Math.max(0, selected())); surface.dirty(); wake();
  };
  const down = (event: PointerEvent) => {
    if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey || reduced.matches) return;
    if (!motion.press(point(event))) return;
    pointer = event.pointerId; moved = false; fromX = event.clientX; fromY = event.clientY; wake();
  };
  const move = (event: PointerEvent) => {
    if (event.pointerId !== pointer) return;
    moved ||= Math.hypot(event.clientX - fromX, event.clientY - fromY) > 6;
    motion.move(point(event)); wake();
  };
  const up = (event: PointerEvent) => {
    if (event.pointerId !== pointer) return;
    const index = motion.release(event.type !== 'pointercancel'); pointer = null;
    if (moved && event.type !== 'pointercancel') {
      suppressUntil = performance.now() + 400;
      controls[index]?.click();
    }
    wake();
  };
  const click = (event: MouseEvent) => {
    if (event.isTrusted && event.detail > 0 && performance.now() < suppressUntil) { event.preventDefault(); event.stopImmediatePropagation(); }
  };
  const observe = new MutationObserver(sync);
  observe.observe(nav, { subtree: true, attributes: true, attributeFilter: ['class', 'aria-current', 'aria-expanded'] });
  const resize = new ResizeObserver(layout); resize.observe(nav);
  const drag = (event: DragEvent) => event.preventDefault();
  nav.addEventListener('dragstart', drag);
  nav.addEventListener('pointerdown', down); nav.addEventListener('click', click, true);
  window.addEventListener('pointermove', move, { passive: true });
  window.addEventListener('pointerup', up); window.addEventListener('pointercancel', up);
  const visibility = () => {
    if (document.hidden) { cancelAnimationFrame(frame); frame = previous = 0; pointer = null; motion.release(false); }
    else layout();
  };
  document.addEventListener('visibilitychange', visibility);
  reduced.addEventListener('change', layout);
  document.fonts.ready.then(() => { if (!dead) layout(); });
  layout();
  return () => {
    dead = true; cancelAnimationFrame(frame); observe.disconnect(); resize.disconnect();
    nav.removeEventListener('dragstart', drag);
    nav.removeEventListener('pointerdown', down); nav.removeEventListener('click', click, true);
    window.removeEventListener('pointermove', move); window.removeEventListener('pointerup', up); window.removeEventListener('pointercancel', up);
    document.removeEventListener('visibilitychange', visibility);
    reduced.removeEventListener('change', layout); surface.destroy(); lens.destroy(); pill.remove();
    nav.removeAttribute('data-liquid-navigation'); nav.style.removeProperty('translate'); nav.style.removeProperty('scale');
    controls.forEach(el => el.style.removeProperty('--tab-zoom'));
  };
}
