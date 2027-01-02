import { Component, computed, DestroyRef, effect, ElementRef, inject, input, output, signal, untracked, viewChild } from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { DomSanitizer, SafeResourceUrl } from '@angular/platform-browser';
import { timeout } from 'rxjs';

export interface TrailerLink {
  videoId: string; title: string; channel: string; language: 'pt' | 'en' | 'und';
  kind: 'TRAILER' | 'TEASER'; official: boolean | null; checkedAt: string;
}
export interface TrailerView { state: string; trailer: TrailerLink | null; }

@Component({
  selector: 'app-trailer',
  imports: [DatePipe],
  template: `
    <section class="film-trailer" [attr.aria-label]="title() ? 'Trailer de ' + title() : 'Trailer'" [attr.aria-busy]="loading()">
      @if (loading()) { <p class="detail" role="status">Lendo link de trailer local…</p> }
      @else if (failed()) {
        <p class="detail">Não foi possível ler o link de trailer local.</p>
        <button class="text-action" type="button" (click)="reload()">Tentar ler trailer novamente</button>
      } @else if (videoId()) {
        <div class="trailer-actions">
          <button class="button glass" type="button" (click)="open($event)">Assistir trailer</button>
          <a class="text-action" [href]="sourceUrl()" target="_blank" rel="noopener noreferrer">Abrir no YouTube (nova aba)</a>
        </div>
        <p class="synopsis-credit">
          {{ data()?.trailer?.kind === 'TEASER' ? 'Teaser' : 'Trailer' }} ·
          {{ data()?.trailer?.language === 'pt' ? 'Português — áudio ou legendas' : data()?.trailer?.language === 'en' ? 'Inglês' : 'Idioma não confirmado' }} ·
          Canal: {{ data()?.trailer?.channel }}.
          {{ data()?.trailer?.official === true ? 'Canal oficial conferido.' : 'Origem oficial não confirmada.' }}
          Link conferido em {{ data()?.trailer?.checkedAt | date:'dd/MM/yyyy':'UTC' }} (UTC).
        </p>
        <p class="synopsis-credit">O player do YouTube só será carregado ao escolher Assistir trailer.</p>
      } @else {
        <p class="detail">Trailer indisponível.</p>
        <p class="synopsis-credit">{{ data()?.state === 'UNRATED' ? 'A pesquisa de trailers está limitada aos filmes com avaliação.' : 'Ainda não há um link de trailer conferido para esta obra.' }}</p>
      }
    </section>
    <dialog #playerDialog class="trailer-dialog" [attr.aria-label]="'Trailer: ' + (title() ?? data()?.trailer?.title ?? 'filme')"
      (cancel)="cancel($event)" (close)="close()">
      <div class="trailer-dialog-heading">
        <h2>{{ title() ?? data()?.trailer?.title ?? 'Trailer' }}</h2>
        <button class="button glass" type="button" autofocus (click)="close()">Fechar trailer</button>
      </div>
      @if (playerUrl(); as url) {
        <iframe class="trailer-player" [src]="url" [title]="'Trailer: ' + (title() ?? data()?.trailer?.title ?? 'filme')"
          referrerpolicy="strict-origin-when-cross-origin" allow="encrypted-media; fullscreen; picture-in-picture" allowfullscreen
          (error)="frameFailed()"></iframe>
      }
      @if (playerFailed()) { <p role="status">Não foi possível carregar o player.</p> }
      <p>Use Fechar trailer para sair. Com o foco nos controles do aplicativo, Escape também fecha o vídeo.</p>
      <p>Se o vídeo estiver removido, bloqueado na sua região ou não permitir reprodução aqui, tente abrir no YouTube.</p>
      @if (sourceUrl()) { <a class="text-action" [href]="sourceUrl()" target="_blank" rel="noopener noreferrer">Abrir no YouTube (nova aba)</a> }
    </dialog>
  `,
})
export class TrailerComponent {
  readonly reference = input.required<string | null>();
  readonly title = input<string | null>();
  readonly openedChange = output<boolean>();
  readonly data = signal<TrailerView | null>(null);
  readonly loading = signal(false);
  readonly failed = signal(false);
  readonly playerUrl = signal<SafeResourceUrl | null>(null);
  readonly playerFailed = signal(false);
  readonly videoId = computed(() => {
    const id = this.data()?.trailer?.videoId ?? '';
    return this.data()?.state === 'READY' && /^[A-Za-z0-9_-]{11}$/.test(id) ? id : null;
  });
  readonly sourceUrl = computed(() => this.videoId() ? 'https://www.youtube.com/watch?v=' + this.videoId() : null);
  readonly dialog = viewChild<ElementRef<HTMLDialogElement>>('playerDialog');
  private readonly http = inject(HttpClient);
  private readonly sanitizer = inject(DomSanitizer);
  private readonly revision = signal(0);
  private trigger: HTMLElement | null = null;

  constructor() {
    effect(onCleanup => {
      const reference = this.reference(); this.revision();
      untracked(() => this.close(false)); this.data.set(null); this.failed.set(false); this.loading.set(!!reference);
      if (!reference) return;
      const request = this.http.get<TrailerView>('/api/frontend/trailers/' + encodeURIComponent(reference)).pipe(timeout(10_000)).subscribe({
        next: data => { this.data.set(data); this.loading.set(false); },
        error: () => { this.failed.set(true); this.loading.set(false); },
      });
      onCleanup(() => request.unsubscribe());
    });
    inject(DestroyRef).onDestroy(() => this.close(false));
  }
  reload(): void { this.revision.update(value => value + 1); }
  open(event: Event): void {
    const id = this.videoId(), dialog = this.dialog()?.nativeElement;
    if (!id || !dialog) return;
    this.trigger = event.currentTarget as HTMLElement; this.playerFailed.set(false);
    this.playerUrl.set(this.sanitizer.bypassSecurityTrustResourceUrl('https://www.youtube-nocookie.com/embed/' + id + '?autoplay=0&playsinline=1&rel=0'));
    dialog.showModal(); this.openedChange.emit(true);
  }
  cancel(event: Event): void { event.preventDefault(); this.close(); }
  close(returnFocus = true): void {
    this.playerUrl.set(null);
    const dialog = this.dialog()?.nativeElement;
    if (dialog?.open) dialog.close();
    this.openedChange.emit(false);
    if (returnFocus && this.trigger?.isConnected) this.trigger.focus({preventScroll: true});
    this.trigger = null;
  }
  frameFailed(): void { this.playerUrl.set(null); this.playerFailed.set(true); }
}
