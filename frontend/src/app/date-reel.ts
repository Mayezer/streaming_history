import { clamp, rubberBand, stepSpring } from './liquid-glass/vendor/engine';

// Drum geometry and motion values from bilalgursen/liquid-glass Date Reel (MIT).
// The native date input remains the form/validation source of truth.
const DRUM = { row: 36, angle: 20 * Math.PI / 180, radius: 3.36, depth: 4, fade: 1.5,
  drag: 42, friction: 3, spring: { omega: 17.5, zeta: 1.04 }, wheel: 60,
  wheelSpring: { omega: 52.5, zeta: 1.18 } };
type Unit = 'day' | 'month' | 'year';
type Parts = Record<Unit, number>;
let serial = 0;
const days = (year: number, month: number) => month === 2 ? (year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0) ? 29 : 28) : [4, 6, 9, 11].includes(month) ? 30 : 31;
const iso = (p: Parts) => `${String(p.year).padStart(4, '0')}-${String(p.month).padStart(2, '0')}-${String(p.day).padStart(2, '0')}`;
const parts = (value: string): Parts => {
  const now = new Date(), match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value);
  return match ? { year: +match[1]!, month: +match[2]!, day: +match[3]! } : { year: now.getFullYear(), month: now.getMonth() + 1, day: now.getDate() };
};

function mountDateReel(input: HTMLInputElement): () => void {
  const id = `date-reel-${++serial}`;
  const description = input.getAttribute('aria-description');
  const pickerName = `Escolher data — ${input.labels?.[0]?.textContent?.trim() || input.getAttribute('aria-label') || 'Data'}`;
  const trigger = document.createElement('button');
  trigger.type = 'button'; trigger.className = 'date-reel-trigger';
  trigger.setAttribute('aria-label', pickerName);
  trigger.setAttribute('aria-haspopup', 'dialog'); trigger.setAttribute('aria-expanded', 'false');
  input.after(trigger);
  input.classList.add('date-reel-input'); input.setAttribute('data-date-reel', '');
  if (!input.hasAttribute('aria-description')) input.setAttribute('aria-description', 'Alt + seta para baixo abre as rodas de data. Você também pode digitar no campo.');
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');
  let popup: HTMLDivElement | null = null, draft = parts(input.value), returnFocus = true, dead = false, opened = false;
  let opener: HTMLElement = input;
  let cleanupColumns: (() => void)[] = [], refreshColumns: (() => void)[] = [], stopColumns: (() => void)[] = [], flushColumns: (() => void)[] = [];
  const invalidSegments = new Set<Unit>();
  let error: HTMLElement, apply: HTMLButtonElement;
  const units: Unit[] = ['day', 'month', 'year'];
  const monthFormat = new Intl.DateTimeFormat('pt-BR', { month: 'long', timeZone: 'UTC' });
  const months = Array.from({ length: 12 }, (_, index) => monthFormat.format(new Date(Date.UTC(2024, index, 1))));
  const limits = (unit: Unit): [number, number] => unit === 'day' ? [1, days(draft.year, draft.month)] : unit === 'month' ? [1, 12] : [+(input.min.slice(0, 4) || 1), +(input.max.slice(0, 4) || 9999)];
  const label = (unit: Unit, value: number) => unit === 'month' ? months[value - 1]!.slice(0, 3) : unit === 'year' ? String(value).padStart(4, '0') : String(value).padStart(2, '0');
  const parseSegment = (unit: Unit, text: string): number | null => {
    const token = text.trim().toLocaleLowerCase('pt-BR');
    if (/^\d+$/.test(token)) {
      const value = Number(token), [min, max] = limits(unit);
      return value >= min && value <= max ? value : null;
    }
    if (unit !== 'month' || !token) return null;
    const matches = months.filter(month => month.startsWith(token));
    return matches.length === 1 ? months.indexOf(matches[0]!) + 1 : null;
  };
  const bounded = (unit: Unit, value: number) => {
    const [min, max] = limits(unit);
    return unit === 'year' ? clamp(value, min, max) : min + ((value - min) % (max - min + 1) + max - min + 1) % (max - min + 1);
  };
  const validate = () => {
    const value = iso(draft), invalid = invalidSegments.size > 0 || (input.min && value < input.min) || (input.max && value > input.max);
    error.textContent = invalidSegments.has('month') ? 'Informe o mês de 1 a 12 ou digite o nome completo.'
      : invalidSegments.size ? 'Informe um dia, mês e ano válidos.' : invalid ? `Escolha uma data entre ${input.min || '0001-01-01'} e ${input.max || '9999-12-31'}.` : '';
    apply.disabled = !!invalid;
  };
  const update = (unit: Unit, value: number) => {
    flushColumns.forEach(flush => flush());
    invalidSegments.delete(unit);
    draft[unit] = bounded(unit, value); draft.day = Math.min(draft.day, days(draft.year, draft.month));
    refreshColumns.forEach(refresh => refresh()); validate();
  };
  const land = () => {
    flushColumns.forEach(flush => flush()); draft.day = Math.min(draft.day, days(draft.year, draft.month));
    refreshColumns.forEach(refresh => refresh()); validate();
  };
  const close = (focus = true) => {
    if (!popup) return;
    returnFocus = focus;
    opened = false; document.removeEventListener('scroll', position, true);
    if (typeof popup.showPopover === 'function' && popup.matches(':popover-open')) popup.hidePopover();
    else { popup.hidden = true; trigger.setAttribute('aria-expanded', 'false'); if (focus && opener.isConnected) opener.focus({ preventScroll: true }); }
    stopColumns.forEach(stop => stop());
  };
  const commit = (value: string) => {
    input.value = value;
    input.dispatchEvent(new Event('input', { bubbles: true })); input.dispatchEvent(new Event('change', { bubbles: true })); close();
  };
  const position = () => {
    if (!popup || !opened) return;
    const rect = input.getBoundingClientRect(), width = Math.min(360, document.documentElement.clientWidth - 24);
    const height = Math.min(popup.offsetHeight || 350, innerHeight - 24);
    const top = rect.bottom + height + 8 < innerHeight ? rect.bottom + 8 : Math.max(12, rect.top - height - 8);
    Object.assign(popup.style, { width: `${width}px`, left: `${clamp(rect.left, 12, document.documentElement.clientWidth - width - 12)}px`, top: `${top}px`, maxHeight: `${innerHeight - 24}px` });
  };
  const makeColumn = (unit: Unit, parent: HTMLElement) => {
    const column = document.createElement('div'); column.className = 'date-reel-column';
    const name = { day: 'Dia', month: 'Mês', year: 'Ano' }[unit];
    const field = document.createElement('input'); field.type = 'text'; field.inputMode = 'numeric'; field.setAttribute('role', 'spinbutton');
    field.className = 'date-reel-segment'; field.setAttribute('aria-label', name); field.setAttribute('autocomplete', 'off');
    const drum = document.createElement('div'); drum.className = 'date-reel-drum'; drum.setAttribute('aria-hidden', 'true');
    const rows = Array.from({ length: 9 }, () => { const row = document.createElement('span'); drum.append(row); return row; });
    column.append(drum, field); parent.append(column);
    const spring = { x: 0, v: 0 }; let goal = 0, base = draft[unit], frame = 0, previous = 0;
    let editing = false;
    let pace = DRUM.spring;
    let pointer: number | null = null, startY = 0, lastY = 0, lastTime = 0, velocity = 0;
    const draw = () => {
      const [min, max] = limits(unit);
      field.setAttribute('aria-valuemin', String(min)); field.setAttribute('aria-valuemax', String(max));
      field.setAttribute('aria-valuenow', String(draft[unit])); field.setAttribute('aria-valuetext', label(unit, draft[unit]));
      if (!invalidSegments.has(unit)) {
        field.value = label(unit, draft[unit]);
        field.removeAttribute('aria-invalid');
      }
      field.style.color = Math.abs(spring.x) > .01 ? 'transparent' : '';
      for (let index = 0; index < rows.length; index++) {
        const delta = Math.round(spring.x) + index - 4, theta = (delta - spring.x) * DRUM.angle, cos = Math.cos(theta);
        const perspective = DRUM.depth / (DRUM.depth + 1 - cos), raw = base + delta;
        const row = rows[index]!;
        row.textContent = unit === 'year' && (raw < min || raw > max) ? '' : label(unit, bounded(unit, raw));
        row.style.transform = `translate3d(0,${DRUM.radius * DRUM.row * Math.sin(theta)}px,0) scale(${perspective},${perspective * cos})`;
        // At rest the editable field alone renders the selected row, including an empty draft.
        const covered = delta === 0 && Math.abs(spring.x) <= .01;
        row.style.opacity = !covered && Math.abs(theta) < Math.PI / 2 ? `${Math.pow(Math.max(0, cos), DRUM.fade)}` : '0';
      }
    };
    const stop = () => { cancelAnimationFrame(frame); frame = previous = 0; goal = spring.x = spring.v = 0; pointer = null; };
    const refresh = () => { stop(); base = draft[unit]; draw(); };
    const tick = (stamp: number) => {
      frame = 0;
      const dt = Math.min(.032, previous ? (stamp - previous) / 1000 : 1 / 60); previous = stamp;
      const moving = stepSpring(spring, goal, pace, dt); draw();
      if (moving) frame = requestAnimationFrame(tick);
      else { const value = base + Math.round(goal); stop(); update(unit, value); }
    };
    const turn = (delta: number, wheel = false) => {
      pace = wheel ? DRUM.wheelSpring : DRUM.spring;
      goal += delta;
      if (unit === 'year') goal = bounded(unit, base + goal) - base;
      if (reduced.matches) { const value = base + Math.round(goal); stop(); update(unit, value); }
      else if (!frame) frame = requestAnimationFrame(tick);
    };
    const wheel = (event: WheelEvent) => { event.preventDefault(); turn(event.deltaY / DRUM.wheel, true); };
    const key = (event: KeyboardEvent) => {
      const amount = { ArrowUp: 1, ArrowDown: -1, PageUp: 10, PageDown: -10 }[event.key as 'ArrowUp'];
      if (amount) { event.preventDefault(); turn(amount); }
      else if (event.key === 'Home' || event.key === 'End') { event.preventDefault(); update(unit, limits(unit)[event.key === 'Home' ? 0 : 1]); }
      else if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
        event.preventDefault(); const fields = popup!.querySelectorAll<HTMLInputElement>('.date-reel-segment'); fields[clamp(units.indexOf(unit) + (event.key === 'ArrowRight' ? 1 : -1), 0, 2)]?.focus();
      }
    };
    const typed = () => {
      if (!editing) return;
      editing = false; stop();
      const value = parseSegment(unit, field.value);
      if (value !== null) update(unit, value);
      else { invalidSegments.add(unit); field.setAttribute('aria-invalid', 'true'); validate(); }
    };
    const edit = () => {
      editing = true; stop(); field.style.color = '';
      if (invalidSegments.has(unit) && parseSegment(unit, field.value) !== null) {
        invalidSegments.delete(unit); field.removeAttribute('aria-invalid'); validate();
      }
    };
    const focus = () => field.select();
    const down = (event: PointerEvent) => {
      if (event.button) return; event.preventDefault(); pointer = event.pointerId;
      pace = DRUM.spring;
      startY = lastY = event.clientY; lastTime = event.timeStamp; velocity = 0; cancelAnimationFrame(frame); frame = 0;
      column.setPointerCapture(event.pointerId);
    };
    const move = (event: PointerEvent) => {
      if (event.pointerId !== pointer) return;
      const elapsed = Math.max(1, event.timeStamp - lastTime);
      velocity = .6 * velocity + .4 * (lastY - event.clientY) / DRUM.drag * 1000 / elapsed;
      lastY = event.clientY; lastTime = event.timeStamp;
      let value = (startY - event.clientY) / DRUM.drag;
      if (unit === 'year') {
        const limit = bounded(unit, base + value) - base;
        value = limit + rubberBand(value - limit, 3, .5);
      }
      spring.x = reduced.matches ? Math.round(value) : value; draw();
    };
    const up = (event: PointerEvent) => {
      if (event.pointerId !== pointer) return; pointer = null;
      const dragged = Math.abs(event.clientY - startY) > 5;
      const tap = Math.asin(clamp((event.clientY - column.getBoundingClientRect().top - column.clientHeight / 2) / (DRUM.radius * DRUM.row), -1, 1)) / DRUM.angle;
      goal = Math.round(dragged ? spring.x + clamp(velocity / DRUM.friction, -12, 12) : tap);
      if (event.type === 'pointercancel') goal = 0;
      if (unit === 'year') goal = bounded(unit, base + goal) - base;
      if (reduced.matches) { const value = base + goal; stop(); update(unit, value); }
      else if (!frame) frame = requestAnimationFrame(tick);
    };
    column.addEventListener('wheel', wheel, { passive: false }); column.addEventListener('pointerdown', down);
    column.addEventListener('pointermove', move); column.addEventListener('pointerup', up); column.addEventListener('pointercancel', up);
    field.addEventListener('keydown', key); field.addEventListener('input', edit); field.addEventListener('change', typed); field.addEventListener('focus', focus);
    refreshColumns.push(refresh); stopColumns.push(stop);
    flushColumns.push(() => { if (frame || pointer !== null) { draft[unit] = bounded(unit, base + Math.round(pointer !== null ? spring.x : goal)); stop(); } });
    refresh();
    cleanupColumns.push(() => { stop(); column.removeEventListener('wheel', wheel); column.removeEventListener('pointerdown', down); column.removeEventListener('pointermove', move); column.removeEventListener('pointerup', up); column.removeEventListener('pointercancel', up); field.removeEventListener('keydown', key); field.removeEventListener('input', edit); field.removeEventListener('change', typed); field.removeEventListener('focus', focus); });
  };
  const open = (source: HTMLElement = input) => {
    if (dead || input.matches(':disabled') || input.readOnly) return;
    opener = source;
    if (!popup) {
      popup = document.createElement('div'); popup.id = id; popup.className = 'date-reel-popup'; popup.popover = 'auto';
      popup.setAttribute('role', 'dialog'); popup.setAttribute('aria-modal', 'false'); popup.setAttribute('data-motion-local', '');
      const title = document.createElement('h3'); title.id = id + '-title'; title.textContent = pickerName;
      popup.setAttribute('aria-labelledby', title.id); popup.append(title);
      const wheels = document.createElement('div'); wheels.className = 'date-reel-wheels'; popup.append(wheels);
      draft = parts(input.value); units.forEach(unit => makeColumn(unit, wheels));
      error = document.createElement('p'); error.className = 'date-reel-error'; error.setAttribute('role', 'status'); popup.append(error);
      const actions = document.createElement('div'); actions.className = 'date-reel-actions';
      apply = document.createElement('button'); apply.type = 'button'; apply.className = 'button primary'; apply.textContent = 'Usar data'; apply.onclick = () => { land(); if (!apply.disabled) commit(iso(draft)); };
      const clear = document.createElement('button'); clear.type = 'button'; clear.className = 'button secondary'; clear.textContent = 'Limpar'; clear.onclick = () => commit('');
      const cancel = document.createElement('button'); cancel.type = 'button'; cancel.className = 'text-action'; cancel.textContent = 'Fechar'; cancel.onclick = () => close();
      actions.append(apply, clear, cancel); popup.append(actions);
      popup.addEventListener('keydown', event => {
        if (event.key === 'Enter' && (event.target as Element).matches('.date-reel-segment')) {
          event.preventDefault(); (event.target as HTMLInputElement).dispatchEvent(new Event('change')); land(); if (!apply.disabled) commit(iso(draft));
        }
        if (event.key === 'Escape') { event.stopPropagation(); event.preventDefault(); close(); } });
      popup.addEventListener('toggle', () => {
        const shown = typeof popup!.showPopover === 'function' ? popup!.matches(':popover-open') : !popup!.hidden; opened = shown; trigger.setAttribute('aria-expanded', String(shown));
        if (!shown) document.removeEventListener('scroll', position, true);
        if (!shown) { stopColumns.forEach(stop => stop()); if (returnFocus && opener.isConnected) opener.focus({ preventScroll: true }); }
      });
      document.body.append(popup); trigger.setAttribute('aria-controls', id);
    }
    returnFocus = true; invalidSegments.clear(); draft = parts(input.value); refreshColumns.forEach(refresh => refresh()); validate();
    popup.hidden = false; opened = true; position();
    if (typeof popup.showPopover === 'function' && !popup.matches(':popover-open')) popup.showPopover({ source: opener });
    position();
    document.addEventListener('scroll', position, true); trigger.setAttribute('aria-expanded', 'true');
    popup.querySelector<HTMLInputElement>('.date-reel-segment')?.focus({ preventScroll: true });
  };
  const click = (event: MouseEvent) => { event.preventDefault(); open(event.currentTarget === trigger ? trigger : input); };
  const key = (event: KeyboardEvent) => { if ((event.altKey && event.key === 'ArrowDown') || event.key === 'F4') { event.preventDefault(); open(); } };
  const preference = () => { if (reduced.matches) refreshColumns.forEach(refresh => refresh()); };
  const visibility = () => { if (document.hidden) close(false); };
  const outside = (event: PointerEvent) => { if (popup && !popup.contains(event.target as Node) && event.target !== input) returnFocus = false; };
  trigger.addEventListener('click', click);
  input.addEventListener('click', click); input.addEventListener('keydown', key);
  window.addEventListener('resize', position); document.addEventListener('visibilitychange', visibility); document.addEventListener('pointerdown', outside, true);
  reduced.addEventListener('change', preference);
  return () => {
    dead = true; cleanupColumns.forEach(clean => clean()); cleanupColumns = []; refreshColumns = []; stopColumns = []; flushColumns = [];
    popup?.remove(); document.removeEventListener('scroll', position, true); input.removeEventListener('click', click); input.removeEventListener('keydown', key);
    window.removeEventListener('resize', position); document.removeEventListener('visibilitychange', visibility); document.removeEventListener('pointerdown', outside, true); reduced.removeEventListener('change', preference);
    input.classList.remove('date-reel-input'); input.removeAttribute('data-date-reel');
    trigger.removeEventListener('click', click); trigger.remove();
    if (description === null) input.removeAttribute('aria-description');
  };
}

export function mountDateReels(root: HTMLElement): () => void {
  const fields = new Map<HTMLInputElement, () => void>();
  const scan = () => {
    for (const [field, remove] of fields) if (!field.isConnected) { remove(); fields.delete(field); }
    for (const field of root.querySelectorAll<HTMLInputElement>('input[type="date"]')) if (!fields.has(field)) fields.set(field, mountDateReel(field));
  };
  const observer = new MutationObserver(records => { if (records.some(record => !(record.target instanceof Element && record.target.closest('[data-motion-local]')))) scan(); });
  observer.observe(root, { childList: true, subtree: true }); scan();
  return () => { observer.disconnect(); fields.forEach(remove => remove()); fields.clear(); };
}
