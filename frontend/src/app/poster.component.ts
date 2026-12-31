import { Component, effect, inject, input, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { timeout } from 'rxjs';

export interface Poster {
  state: string; url: string | null; sourceUrl: string | null; author: string | null;
  license: string | null; licenseUrl: string | null; kind: string | null;
  fetchedAt: string | null; attemptedAt: string | null; enabled: boolean;
}

@Component({
  selector: 'app-poster',
  template: `
    @if (showImage()) {
      <div class="poster-picture">
        <a [attr.href]="poster()?.sourceUrl ?? null" [attr.title]="credits()" [attr.aria-label]="credits()" target="_blank" rel="noopener noreferrer">
          <img [src]="imageUrl()" width="640" height="960" loading="lazy" decoding="async" alt="" aria-hidden="true" (error)="broken.set(true)">
        </a>
      </div>
    }
  `,
})
export class PosterComponent {
  readonly reference = input.required<string | null>();
  readonly showImage = input(true);
  readonly poster = signal<Poster | null>(null);
  readonly broken = signal(false);
  private readonly http = inject(HttpClient);
  private readonly revision = signal(0);

  constructor() {
    effect(onCleanup => {
      const id = this.reference();
      this.revision();
      this.poster.set(null); this.broken.set(false);
      if (!id) return;
      const request = this.http.get<{poster: Poster}>('/api/frontend/posters/' + encodeURIComponent(id)).pipe(timeout(10_000)).subscribe({
        next: data => this.poster.set(data.poster ?? null),
        error: () => this.poster.set(null),
      });
      onCleanup(() => request.unsubscribe());
    });
  }

  reload(): void { this.revision.update(value => value + 1); }
  imageUrl(): string {
    const url = this.poster()?.url;
    return !this.broken() && url && /^\/api\/frontend\/posters\/assets\/[a-f0-9]{64}$/.test(url) ? url : '/ui/images/clapperboard.svg';
  }
  credits(): string {
    const poster = this.poster();
    return poster?.sourceUrl ? `Ver fonte da imagem: ${poster.author} · ${poster.license} · Wikimedia Commons · Redimensionada para exibição local (abre em nova aba)` : 'Ilustração do filme';
  }
}
