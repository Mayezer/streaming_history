import { clamp, PULL, rubberBand, SPRINGS, stepSpring } from './vendor/engine';
import type { GlassSurface, SurfaceOptions } from './surfaces';

// Keep the reference's motion without synchronous optical rendering. Native click,
// keyboard, focus, disabled state and submission remain owned by the control.
export function mountButtonMotion(host: HTMLElement, options: SurfaceOptions): GlassSurface {
  if (!options.button) return { dirty() {}, destroy() {} };
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');
  const scale = { x: 1, v: 0 }, x = { x: 0, v: 0 }, y = { x: 0, v: 0 };
  let frame = 0, previous = 0, hover = false, held = false, pointer: number | null = null, dead = false;
  let originX = 0, originY = 0, cursorX = 0, cursorY = 0;
  const disabled = () => host.matches(':disabled, [aria-disabled="true"]');
  const reset = () => {
    scale.x = 1; scale.v = x.x = x.v = y.x = y.v = 0;
    host.style.removeProperty('scale'); host.style.removeProperty('translate');
    host.style.removeProperty('--glass-press');
  };
  const draw = (stamp: number) => {
    frame = 0;
    if (dead || document.hidden || !host.isConnected) return;
    if (disabled() || reduced.matches) { reset(); previous = 0; return; }
    const dt = Math.min(.032, previous ? (stamp - previous) / 1000 : 1 / 60); previous = stamp;
    const rect = host.getBoundingClientRect(), w = Math.max(1, host.offsetWidth), h = Math.max(1, host.offsetHeight);
    const size = Math.max(w, h), small = size <= PULL.smallUntil;
    const limit = small ? PULL.smallReach + PULL.smallReachPerPx * size : Math.min(PULL.reachMax, PULL.reach + PULL.reachPerPx * size);
    const left = rect.left - x.x, top = rect.top - y.x;
    const dx = small ? cursorX - originX : cursorX - clamp(cursorX, left, left + w);
    const dy = small ? cursorY - originY : cursorY - clamp(cursorY, top, top + h);
    const pull = held && pointer !== null && options.pull !== false;
    const spring = pull ? { omega: 2 * Math.PI / (PULL.follow + PULL.followPerPx * size), zeta: 1 }
      : { omega: 2 * Math.PI / PULL.release, zeta: 1 - PULL.releaseBounce };
    const a = stepSpring(scale, held ? 1.08 : hover ? 1.04 : 1, SPRINGS.press, dt);
    const b = stepSpring(x, pull ? rubberBand(dx, limit, PULL.resistance) : 0, spring, dt);
    const c = stepSpring(y, pull ? rubberBand(dy, limit, PULL.resistance) : 0, spring, dt);
    const most = small ? PULL.smallStretchMax : PULL.stretchMax;
    const kx = Math.min(most, PULL.stretch * Math.abs(x.x) / w + PULL.stretchPerSpeed * Math.abs(x.v));
    const ky = Math.min(most, PULL.stretch * Math.abs(y.x) / h + PULL.stretchPerSpeed * Math.abs(y.v));
    host.style.scale = `${scale.x * (1 + kx) / Math.sqrt(1 + ky)} ${scale.x * (1 + ky) / Math.sqrt(1 + kx)}`;
    host.style.translate = `${x.x}px ${y.x}px`;
    host.style.setProperty('--glass-press', held ? '.18' : hover ? '.06' : '0');
    if (a || b || c) frame = requestAnimationFrame(draw); else previous = 0;
  };
  const wake = () => { if (!frame && !dead) frame = requestAnimationFrame(draw); };
  const light = (event: PointerEvent) => {
    const rect = host.getBoundingClientRect();
    host.style.setProperty('--glass-light-x', `${event.clientX - rect.left}px`);
    host.style.setProperty('--glass-light-y', `${event.clientY - rect.top}px`);
  };
  const enter = () => { hover = true; wake(); }, leave = () => { hover = false; wake(); };
  const down = (event: PointerEvent) => {
    if (event.button || disabled()) return;
    pointer = event.pointerId; held = true;
    originX = cursorX = event.clientX; originY = cursorY = event.clientY; light(event);
    window.addEventListener('pointermove', move, { passive: true }); wake();
  };
  const move = (event: PointerEvent) => {
    if (event.pointerId === pointer) { cursorX = event.clientX; cursorY = event.clientY; wake(); }
    light(event);
  };
  const up = (event: PointerEvent) => { if (event.pointerId === pointer) { held = false; pointer = null; window.removeEventListener('pointermove', move); wake(); } };
  const keyDown = (event: KeyboardEvent) => { if (['Enter', ' '].includes(event.key) && !disabled()) { held = true; wake(); } };
  const release = () => { held = false; pointer = null; window.removeEventListener('pointermove', move); wake(); };
  const visibility = () => { if (document.hidden) { release(); cancelAnimationFrame(frame); frame = previous = 0; reset(); } else wake(); };
  host.setAttribute('data-glass-motion', '');
  host.addEventListener('pointerenter', enter); host.addEventListener('pointerleave', leave); host.addEventListener('pointerdown', down);
  host.addEventListener('keydown', keyDown); host.addEventListener('keyup', release); host.addEventListener('blur', release);
  host.addEventListener('pointermove', light, { passive: true }); window.addEventListener('pointerup', up); window.addEventListener('pointercancel', up);
  document.addEventListener('visibilitychange', visibility); reduced.addEventListener('change', release);
  return {
    dirty: wake,
    destroy() {
      dead = true; cancelAnimationFrame(frame); reset(); host.removeAttribute('data-glass-motion');
      host.style.removeProperty('--glass-light-x'); host.style.removeProperty('--glass-light-y');
      host.removeEventListener('pointerenter', enter); host.removeEventListener('pointerleave', leave); host.removeEventListener('pointerdown', down);
      host.removeEventListener('keydown', keyDown); host.removeEventListener('keyup', release); host.removeEventListener('blur', release);
      host.removeEventListener('pointermove', light); window.removeEventListener('pointermove', move); window.removeEventListener('pointerup', up); window.removeEventListener('pointercancel', up);
      document.removeEventListener('visibilitychange', visibility); reduced.removeEventListener('change', release);
    },
  };
}
