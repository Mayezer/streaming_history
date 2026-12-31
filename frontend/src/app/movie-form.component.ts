import { PosterComponent } from './poster.component';
import { Component, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { catchError, combineLatest, of, startWith, Subject, switchMap, takeUntil, timeout } from 'rxjs';
import { NewMovieForm, ViewingEditor } from './movie';

type Mode = 'movie' | 'add' | 'edit' | 'delete';

@Component({
  selector: 'app-movie-form',
  imports: [PosterComponent, DatePipe, RouterLink],
  templateUrl: './movie-form.component.html',
})
export class MovieFormComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly refresh = new Subject<void>();
  private readonly contextChanged = new Subject<void>();
  private endpoint = '';
  readonly feedback = viewChild<ElementRef<HTMLElement>>('feedback');
  readonly mode = signal<Mode>('movie');
  readonly newMovie = signal<NewMovieForm | null>(null);
  readonly editor = signal<ViewingEditor | null>(null);
  readonly loading = signal(true);
  readonly loadFailure = signal<'missing' | 'invalid' | 'unavailable' | null>(null);
  readonly saving = signal(false);
  readonly blocked = signal(false);
  readonly message = signal('');
  readonly reference = signal('');

  constructor() {
    combineLatest([this.route.data, this.route.paramMap, this.route.queryParamMap, this.refresh.pipe(startWith(undefined))]).pipe(
      switchMap(([data, params, query]) => {
        this.contextChanged.next(); this.saving.set(false); this.blocked.set(false);
        this.mode.set(data['mode'] as Mode);
        this.loading.set(true); this.loadFailure.set(null); this.message.set(''); this.reference.set('');
        this.newMovie.set(null); this.editor.set(null);
        const id = encodeURIComponent(params.get('id') ?? '');
        this.endpoint = this.mode() === 'movie' ? '/api/frontend/movies'
          : this.mode() === 'add' ? '/api/frontend/viewings' : '/api/frontend/viewings/' + id + '/' + this.mode();
        const url = this.mode() === 'movie' ? this.endpoint + '/new'
          : this.mode() === 'add' ? this.endpoint + '/new?movieId=' + encodeURIComponent(query.get('movieId') ?? '') : this.endpoint;
        return this.http.get<NewMovieForm | ViewingEditor>(url).pipe(timeout(15_000), catchError((error: HttpErrorResponse) => {
          this.loadFailure.set(error.status === 404 ? 'missing' : error.status === 400 || error.status === 422 ? 'invalid' : 'unavailable');
          return of(null);
        }));
      }), takeUntilDestroyed(this.destroyRef),
    ).subscribe(data => {
      if (data && 'commandId' in data) this.newMovie.set(data);
      else if (data) this.editor.set(data);
      this.loading.set(false);
    });
  }

  title(): string {
    return ({movie: 'Cadastrar filme', add: 'Registrar visualização', edit: 'Editar visualização', delete: 'Excluir visualização'})[this.mode()];
  }

  reload(): void { if (!this.loading() && !this.saving()) this.refresh.next(); }

  submit(event: Event): void {
    event.preventDefault();
    if (this.saving() || this.blocked() || this.loading()) return;
    const csrf = this.newMovie()?.csrf ?? this.editor()?.csrf;
    if (!csrf) return;
    const values = new FormData(event.target as HTMLFormElement);
    let body = new HttpParams();
    for (const [key, value] of values) if (typeof value === 'string' && value !== '') body = body.set(key, value);
    this.saving.set(true); this.message.set(''); this.reference.set('');
    this.http.post<{movieId: string}>(this.endpoint, body, { headers: { [csrf.headerName]: csrf.token } }).pipe(
      timeout(20_000), takeUntil(this.contextChanged), takeUntilDestroyed(this.destroyRef),
    ).subscribe({
      next: result => {
        this.message.set('Salvo. Abrindo o filme…');
        void this.router.navigate(['/movies', result.movieId], { replaceUrl: true }).then(navigated => {
          if (!navigated) { this.saving.set(false); this.blocked.set(true); this.message.set('Salvo. Abra o detalhe do filme para conferir o resultado.'); }
        });
      },
      error: (error: HttpErrorResponse) => {
        this.saving.set(false);
        this.blocked.set([403, 404, 409].includes(error.status));
        const safe = [400, 409, 422].includes(error.status) && typeof error.error?.message === 'string';
        this.message.set(error.status === 403 ? 'O formulário expirou ou a solicitação foi recusada. Recarregue o formulário antes de salvar.'
          : error.status === 404 ? 'O filme ou a visualização não está mais disponível. Confira o detalhe antes de continuar.'
          : safe ? error.error.message
          : 'Não foi possível confirmar o resultado. Confira o filme antes de tentar novamente; o mesmo formulário mantém o identificador do envio.');
        if (typeof error.error?.reference === 'string') this.reference.set(error.error.reference);
        // Focus after Angular renders the response; field values and command/version stay untouched.
        setTimeout(() => this.feedback()?.nativeElement.focus(), 0);
      },
    });
  }
}
