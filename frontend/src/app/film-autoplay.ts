import { Injectable, signal } from '@angular/core';

const key = 'streaming-history.autoplay';

@Injectable({ providedIn: 'root' })
export class FilmAutoplay {
  private readonly preference = signal(true);
  readonly enabled = this.preference.asReadonly();

  constructor() {
    try {
      this.preference.set(localStorage.getItem(key) !== 'off');
    } catch { /* Storage can be unavailable in private contexts. */ }
  }

  set(enabled: boolean): void {
    this.preference.set(enabled);
    try {
      if (enabled) localStorage.removeItem(key);
      else localStorage.setItem(key, 'off');
    } catch { /* Keep the preference for this session. */ }
  }
}
