import { afterNextRender, Component, ElementRef, HostListener, inject, Injector, signal, viewChild } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { IconComponent } from './icon.component';

@Component({
  selector: 'app-root',
  imports: [RouterLink, RouterLinkActive, RouterOutlet, IconComponent],
  templateUrl: './app.component.html',
})
export class AppComponent {
  private readonly injector = inject(Injector);
  private activated = false;
  readonly menuOpen = signal(false);
  readonly menuButton = viewChild<ElementRef<HTMLButtonElement>>('menuButton');
  readonly content = viewChild<ElementRef<HTMLElement>>('content');
  readonly sidebar = viewChild<ElementRef<HTMLElement>>('sidebar');

  skipToContent(event: Event): void {
    event.preventDefault();
    this.content()?.nativeElement.focus();
  }

  closeMenu(): void {
    if (this.menuOpen()) {
      this.menuOpen.set(false);
      this.content()?.nativeElement.focus({ preventScroll: true });
    }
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
        && !this.sidebar()?.nativeElement.contains(target)) this.menuOpen.set(false);
  }

  @HostListener('window:resize')
  resize(): void {
    if (window.matchMedia('(min-width: 901px)').matches) this.menuOpen.set(false);
  }

  @HostListener('document:keydown.escape')
  escape(): void {
    if (this.menuOpen()) {
      this.dismissMenu();
    }
  }
}
