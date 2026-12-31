import { Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { timeout } from 'rxjs';

export interface Synopsis {
  state: string; text: string | null; language: string | null; sourceTitle: string | null; sourceUrl: string | null;
  license: string | null; licenseUrl: string | null; fetchedAt: string | null; expiresAt: string | null;
  attemptedAt: string | null; stale: boolean; enabled: boolean;
}

@Component({
  selector: 'app-synopsis',
  imports: [DatePipe],
  template: `
    <section class="film-synopsis" [attr.aria-label]="title() ? 'Sinopse de ' + title() : 'Sinopse'" [attr.aria-busy]="loading()">
      <h3>{{ title() ? 'Sinopse de ' + title() : 'Sinopse' }}</h3>
      @if (loading()) { <p class="detail" role="status">Lendo sinopse local…</p> }
      @else if (failed()) {
        <p class="detail">Não foi possível ler a sinopse local.</p>
        <button class="text-action" type="button" (click)="reload()">Tentar leitura local novamente</button>
      } @else if (data()?.text) {
        <p class="synopsis-text" [attr.lang]="data()?.language">{{ preview() }}</p>
        @if (remainder()) {
          <details class="synopsis-expansion" (toggle)="toggle($event)">
            <summary>{{ expanded() ? 'Recolher sinopse' : 'Ler sinopse completa' }}</summary>
            <p class="synopsis-text" [attr.lang]="data()?.language">{{ remainder() }}</p>
          </details>
        }
        <p class="synopsis-credit">
          {{ data()?.language === 'pt' ? 'Português' : 'Inglês — idioma alternativo' }} ·
          @if (sourceUrl()) { <a [href]="sourceUrl()" target="_blank" rel="noopener noreferrer">Wikipedia e colaboradores: {{ data()?.sourceTitle }} (abre em nova aba)</a> }
          · <a href="https://creativecommons.org/licenses/by-sa/4.0/" target="_blank" rel="noopener noreferrer">CC BY-SA 4.0</a>.
          Texto em formato simples, sem referências. Pode revelar o enredo.
          @if (data()?.fetchedAt) { Consultado em {{ data()?.fetchedAt | date:'dd/MM/yyyy':'UTC' }} (UTC). }
        </p>
        @if (data()?.stale) { <p class="cache-warning">Sinopse anterior preservada. Atualize os metadados da obra para tentar consultar a fonte novamente.</p> }
      } @else {
        <p class="detail">Sinopse indisponível.</p>
        <p class="synopsis-credit">
          @switch (data()?.state) {
            @case ('UNLINKED') { Associe uma identidade revisada nos metadados do filme para consultar a fonte. }
            @case ('MISSING') { Nenhum enredo disponível nas páginas verificadas em português ou inglês. }
            @case ('UNLICENSED') { A fonte não confirmou permissão para reutilizar este texto. }
            @case ('UNAVAILABLE') { A fonte falhou na última consulta. Atualize os metadados para tentar novamente. }
            @default { Atualize os metadados da obra para consultar a fonte. }
          }
          @if (data()?.enabled === false) { A consulta externa está desativada nesta instalação. }
        </p>
      }
    </section>
  `,
})
export class SynopsisComponent {
  readonly reference = input.required<string | null>();
  readonly title = input<string | null>();
  readonly expandedChange = output<boolean>();
  readonly data = signal<Synopsis | null>(null);
  readonly loading = signal(false);
  readonly failed = signal(false);
  readonly expanded = signal(false);
  private readonly revision = signal(0);
  private readonly http = inject(HttpClient);
  readonly preview = computed(() => {
    const text = this.data()?.text ?? '';
    if (text.length <= 600) return text;
    const paragraph = text.lastIndexOf('\n\n', 500), word = text.lastIndexOf(' ', 500);
    return text.slice(0, paragraph > 0 ? paragraph : word > 0 ? word : 500);
  });
  readonly remainder = computed(() => (this.data()?.text ?? '').slice(this.preview().length).trimStart());
  readonly sourceUrl = computed(() => {
    const url = this.data()?.sourceUrl ?? '';
    return /^https:\/\/(pt|en)\.wikipedia\.org\/w\/index\.php\?oldid=[1-9][0-9]*$/.test(url) ? url : null;
  });

  constructor() {
    effect(onCleanup => {
      const reference = this.reference(); this.revision();
      this.data.set(null); this.failed.set(false); this.expanded.set(false); this.expandedChange.emit(false);
      this.loading.set(!!reference);
      if (!reference) return;
      const request = this.http.get<Synopsis>('/api/frontend/synopses/' + encodeURIComponent(reference)).pipe(timeout(10_000)).subscribe({
        next: data => { this.data.set(data); this.loading.set(false); },
        error: () => { this.failed.set(true); this.loading.set(false); },
      });
      onCleanup(() => request.unsubscribe());
    });
  }
  reload(): void { this.revision.update(value => value + 1); }
  toggle(event: Event): void {
    const open = (event.target as HTMLDetailsElement).open;
    this.expanded.set(open); this.expandedChange.emit(open);
  }
}
