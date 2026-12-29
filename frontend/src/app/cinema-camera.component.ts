import { afterNextRender, Component, computed, DestroyRef, ElementRef, inject, input, signal } from '@angular/core';
import { FilmAutoplay } from './film-autoplay';

@Component({
  selector: 'app-cinema-camera',
  templateUrl: './cinema-camera.component.html',
  host: {
    'aria-hidden': 'true',
    '[attr.data-film-id]': 'filmId()',
    '[class.is-projecting]': 'running()',
    '[class.has-film]': '!!filmId()',
  },
})
export class CinemaCameraComponent {
  readonly filmId = input<string | null>(null);
  readonly paused = input(false);
  private readonly inView = signal(false);
  private readonly visible = signal(false);
  private readonly autoplay = inject(FilmAutoplay);
  readonly running = computed(() => this.autoplay.enabled() && !!this.filmId() && !this.paused() && this.inView() && this.visible());

  constructor() {
    const host = inject(ElementRef<HTMLElement>), destroy = inject(DestroyRef);
    afterNextRender(() => {
      const visibility = () => this.visible.set(!document.hidden);
      const observer = new IntersectionObserver(entries => this.inView.set(!!entries[0]?.isIntersecting));
      observer.observe(host.nativeElement); visibility();
      document.addEventListener('visibilitychange', visibility);
      destroy.onDestroy(() => { observer.disconnect(); document.removeEventListener('visibilitychange', visibility); });
    });
  }
}
