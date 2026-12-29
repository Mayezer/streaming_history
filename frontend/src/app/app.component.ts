import { afterNextRender, Component, DestroyRef, ElementRef, HostListener, inject, Injector, signal, viewChild } from '@angular/core';
import { NavigationStart, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { IconComponent } from './icon.component';
import { FilmAutoplay } from './film-autoplay';

@Component({
  selector: 'app-root',
  imports: [RouterLink, RouterLinkActive, RouterOutlet, IconComponent],
  templateUrl: './app.component.html',
})
export class AppComponent {
  private readonly injector = inject(Injector);
  private activated = false;
  readonly menuOpen = signal(false);
  readonly autoplay = inject(FilmAutoplay);
  readonly menuButton = viewChild<ElementRef<HTMLButtonElement>>('menuButton');
  readonly content = viewChild<ElementRef<HTMLElement>>('content');
  readonly morePanel = viewChild<ElementRef<HTMLElement>>('morePanel');
  readonly exactPage = { paths: 'exact', queryParams: 'ignored', matrixParams: 'ignored', fragment: 'ignored' } as const;
  private desktop = window.matchMedia('(min-width: 901px)').matches;

  constructor() {
    const host = inject(ElementRef<HTMLElement>);
    let destroyed = false, dispose: (() => void) | undefined;
    inject(DestroyRef).onDestroy(() => { destroyed = true; dispose?.(); });
    afterNextRender(() => {
      import('./liquid-glass/runtime').then(module => {
        if (!destroyed) dispose = module.mountLiquidGlass(host.nativeElement);
      }).catch(() => { /* Native controls retain their complete CSS fallback. */ });
    });
    inject(Router).events.pipe(takeUntilDestroyed()).subscribe(event => {
      if (event instanceof NavigationStart) this.closeMenu();
    });
  }

  skipToContent(event: Event): void {
    event.preventDefault();
    this.menuOpen.set(false);
    this.content()?.nativeElement.focus();
  }

  closeMenu(): void {
    if (this.menuOpen()) this.selectPage();
  }

  selectPage(): void {
    this.menuOpen.set(false);
    this.content()?.nativeElement.focus({ preventScroll: true });
  }

  dismissMenu(): void {
    this.menuOpen.set(false);
    this.menuButton()?.nativeElement.focus({ preventScroll: true });
  }

  activateScreen(): void {
    // Preserve the initial skip-link tab order. Later screen changes announce their own heading.
    if (this.activated) afterNextRender(() => {
      const heading = this.content()?.nativeElement.querySelector('h1');
      heading?.setAttribute('tabindex', '-1');
      heading?.focus({ preventScroll: true });
    }, { injector: this.injector });
    this.activated = true;
  }

  @HostListener('document:focusin', ['$event'])
  leaveMenu(event: FocusEvent): void {
    const target = event.target;
    if (this.menuOpen() && target instanceof Node && target !== this.menuButton()?.nativeElement
        && !this.morePanel()?.nativeElement.contains(target)) this.menuOpen.set(false);
  }

  @HostListener('window:resize')
  resize(): void {
    const desktop = window.matchMedia('(min-width: 901px)').matches;
    if (desktop !== this.desktop && this.menuOpen()) this.dismissMenu();
    this.desktop = desktop;
  }

  @HostListener('document:keydown.escape')
  escape(): void {
    if (this.menuOpen()) {
      this.dismissMenu();
    }
  }
}
