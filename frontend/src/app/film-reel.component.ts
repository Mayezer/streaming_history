import { TrailerComponent } from './trailer.component';
import { SynopsisComponent } from './synopsis.component';
import { PosterComponent } from './poster.component';
import { afterNextRender, afterRenderEffect, Component, computed, DestroyRef, effect, ElementRef, inject, input, output, signal, viewChild, viewChildren } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { IconComponent } from './icon.component';
import { FilmAutoplay } from './film-autoplay';

// Six cards fill complete groups at all three reel capacities.
const windowSize = 6;

export interface ReelItem {
  id: string;
  title: string | null;
  year: number | null;
  route: string[];
  detail?: string;
  ratingLabel?: string;
  date?: string | null;
}

@Component({
  selector: 'app-film-reel',
  imports: [TrailerComponent, SynopsisComponent, PosterComponent, DatePipe, RouterLink, IconComponent],
  templateUrl: './film-reel.component.html',
})
export class FilmReelComponent {
  readonly trailerOpen = signal(false);
  readonly items = input.required<ReelItem[]>();
  readonly label = input.required<string>();
  readonly reelId = input.required<string>();
  readonly emptyText = input('Nenhum filme neste rolo.');
  readonly suspended = input(false);
  readonly showSynopsis = input(true);
  readonly offset = input(0);
  readonly total = input<number>();
  readonly activeIndex = input<number>();
  readonly size = computed(() => this.total() ?? this.items().length);
  readonly pageStep = output<-1 | 1>();
  readonly selectionChange = output<number>();
  readonly reduced = signal(true);
  readonly hovered = signal(false);
  readonly focused = signal(false);
  readonly visible = signal(false);
  readonly inView = signal(false);
  private readonly selected = signal(0);
  readonly cycle = signal(0);
  readonly index = computed(() => Math.min(this.activeIndex() ?? this.selected(), Math.max(0, this.items().length - 1)));
  readonly windowStart = computed(() => Math.floor(this.index() / windowSize) * windowSize);
  readonly visibleItems = computed(() => this.items().slice(this.windowStart(), this.windowStart() + windowSize));
  private readonly autoplay = inject(FilmAutoplay);
  readonly running = computed(() => this.autoplay.enabled() && this.items().length > 1 && !this.reduced()
    && !this.suspended() && !this.trailerOpen() && !this.hovered() && !this.focused() && this.visible() && this.inView());
  readonly scroller = viewChild<ElementRef<HTMLElement>>('scroller');
  readonly cards = viewChildren<ElementRef<HTMLElement>>('card');
  private readonly controls = viewChildren<ElementRef<HTMLButtonElement>>('moveButton');
  private readonly host = inject(ElementRef<HTMLElement>);
  private readonly destroyRef = inject(DestroyRef);

  constructor() {
    afterNextRender(() => {
      const media = matchMedia('(prefers-reduced-motion: reduce)');
      const preference = () => this.reduced.set(media.matches);
      const visibility = () => this.visible.set(document.visibilityState === 'visible');
      preference(); visibility();
      media.addEventListener('change', preference);
      document.addEventListener('visibilitychange', visibility);
      const observer = new IntersectionObserver(entries => this.inView.set(entries[0]?.isIntersecting ?? false));
      observer.observe(this.host.nativeElement);
      this.destroyRef.onDestroy(() => {
        media.removeEventListener('change', preference);
        document.removeEventListener('visibilitychange', visibility);
        observer.disconnect();
      });
    });
    effect(onCleanup => {
      const running = this.running();
      this.cycle();
      this.items();
      if (running) {
        const timer = setTimeout(() => {
          if (this.running()) this.select((this.index() + 1) % this.items().length);
        }, 5_000);
        onCleanup(() => clearTimeout(timer));
      }
    });
    let positioned = false;
    afterRenderEffect(onCleanup => {
      const cards = this.cards().map(card => card.nativeElement);
      const index = this.index() - this.windowStart(), reduced = this.reduced();
      const scroller = this.scroller()?.nativeElement;
      if (!cards.length || !scroller) return;
      const follow = () => scroller.parentElement?.style.setProperty('--film-offset', `${-scroller.scrollLeft}px`);
      const position = (animate: boolean) => {
        const capacity = Math.max(1, Number(getComputedStyle(scroller).getPropertyValue('--reel-capacity')) || 1);
        const first = cards[Math.floor(index / capacity) * capacity];
        if (!first || !cards[0]) return;
        scroller.scrollTo({ left: first.offsetLeft - cards[0].offsetLeft,
          behavior: animate && !reduced ? 'smooth' : 'instant' });
        follow();
      };
      scroller.addEventListener('scroll', follow, { passive: true });
      position(positioned); positioned = true;
      let width = scroller.clientWidth;
      const resize = new ResizeObserver(() => {
        if (width !== scroller.clientWidth) { width = scroller.clientWidth; position(false); }
      });
      resize.observe(scroller);
      onCleanup(() => { resize.disconnect(); scroller.removeEventListener('scroll', follow); });
    });
  }

  select(index: number): void {
    if (index < 0 || index >= this.items().length) return;
    this.selected.set(index);
    this.cycle.update(value => value + 1);
    this.selectionChange.emit(index);
  }

  move(direction: -1 | 1): void {
    const next = this.index() + direction, count = this.items().length;
    // Only an explicit user action can fetch a different page. Autoplay stays local.
    if (this.size() > count && (next < 0 || next >= count)) this.pageStep.emit(direction);
    else this.select((next + count) % count);
  }

  focusMove(direction: -1 | 1): void {
    this.controls()[direction < 0 ? 0 : 1]?.nativeElement.focus();
  }

  leaveFocus(event: FocusEvent): void {
    if (!this.host.nativeElement.contains(event.relatedTarget as Node | null)) this.focused.set(false);
  }
}
