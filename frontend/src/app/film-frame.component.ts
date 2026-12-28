import { afterRenderEffect, Component, DestroyRef, ElementRef, inject, input, viewChild } from '@angular/core';

@Component({
  selector: 'app-film-frame',
  template: '<div #frame class="film-frame-content"><ng-content/></div>',
})
export class FilmFrameComponent {
  readonly frameId = input.required<string>();
  readonly direction = input(1);
  readonly frame = viewChild<ElementRef<HTMLElement>>('frame');
  private previous: HTMLElement | null = null;
  private identity = '';
  private readonly host = inject(ElementRef<HTMLElement>);
  private animations: Animation[] = [];
  private ghost: HTMLElement | null = null;

  constructor() {
    const clean = () => {
      this.animations.forEach(animation => animation.cancel()); this.animations = [];
      this.ghost?.remove(); this.ghost = null; this.host.nativeElement.removeAttribute('data-transporting');
    };
    const media = matchMedia('(prefers-reduced-motion: reduce)');
    const preference = () => { if (media.matches) clean(); };
    const visibility = () => { if (document.hidden) clean(); };
    media.addEventListener('change', preference); document.addEventListener('visibilitychange', visibility);
    inject(DestroyRef).onDestroy(() => { clean(); media.removeEventListener('change', preference); document.removeEventListener('visibilitychange', visibility); });
    afterRenderEffect(() => {
      const id = this.frameId(), frame = this.frame()?.nativeElement;
      if (!frame) return;
      if (this.identity && id !== this.identity && this.previous && !matchMedia('(prefers-reduced-motion: reduce)').matches) {
        clean();
        const ghost = this.previous;
        ghost.classList.add('film-frame-ghost'); ghost.setAttribute('aria-hidden', 'true'); ghost.inert = true;
        for (const node of [ghost, ...ghost.querySelectorAll<HTMLElement>('*')]) {
          node.removeAttribute('id'); node.removeAttribute('aria-labelledby'); node.removeAttribute('aria-describedby');
        }
        this.host.nativeElement.append(ghost); this.ghost = ghost;
        const direction = this.direction() < 0 ? -1 : 1;
        this.host.nativeElement.setAttribute('data-transporting', direction > 0 ? 'forward' : 'backward');
        const timing = { duration: 480, easing: 'cubic-bezier(.28,.05,.18,1)', fill: 'both' as FillMode };
        this.animations = [ghost.animate([{ transform: 'translateY(0)' }, { transform: `translateY(${-100 * direction}%)` }], timing),
          frame.animate([{ transform: `translateY(${100 * direction}%)` }, { transform: 'translateY(0)' }], timing)];
        const current = this.animations[1]!;
        current.finished.then(() => { if (this.animations.includes(current)) clean(); }, () => {});
      }
      this.identity = id;
      this.previous = frame.cloneNode(true) as HTMLElement;
    });
  }
}
