import { PosterComponent } from './poster.component';
import { Component, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { catchError, combineLatest, of, startWith, Subject, switchMap, takeUntil, timeout } from 'rxjs';
import { FeedbackPage, PreferenceEditor, RatingEditor } from './assessment';

type Mode = 'local' | 'rating' | 'preferences' | 'feedback';
type Action = 'rate' | 'remove' | 'interest' | 'undoInterest' | 'dismiss' | 'undoFeedback';

@Component({
  selector: 'app-assessment',
  imports: [PosterComponent, DatePipe, DecimalPipe, RouterLink],
  templateUrl: './assessment.component.html',
})
export class AssessmentComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  private readonly refresh = new Subject<void>();
  private readonly contextChanged = new Subject<void>();
  private context = '';
  private endpoint = '';
  readonly feedback = viewChild<ElementRef<HTMLElement>>('feedback');
  readonly screenTitle = viewChild<ElementRef<HTMLElement>>('screenTitle');
  readonly mode = signal<Mode>('local');
  readonly id = signal('');
  readonly rewatch = signal(false);
  readonly returnPage = signal('0');
  readonly rating = signal<RatingEditor | null>(null);
  readonly preferences = signal<PreferenceEditor | null>(null);
  readonly dismissed = signal<FeedbackPage | null>(null);
  readonly loading = signal(true);
  readonly loadFailure = signal<'missing' | 'invalid' | 'unavailable' | null>(null);
  readonly saving = signal(false);
  readonly blocked = signal(false);
  readonly dismissalConfirmed = signal(false);
  readonly message = signal('');
  readonly reference = signal('');

  constructor() {
    combineLatest([this.route.data, this.route.paramMap, this.route.queryParamMap, this.refresh.pipe(startWith(undefined))]).pipe(
      switchMap(([data, params, query]) => {
        const context = JSON.stringify([data['mode'], params.get('id'), query.keys.map(key => [key, query.getAll(key)])]);
        if (context !== this.context) { this.message.set(''); this.reference.set(''); }
        if (this.context) this.screenTitle()?.nativeElement.focus({ preventScroll: true });
        this.context = context;
        this.contextChanged.next(); this.saving.set(false); this.blocked.set(false); this.dismissalConfirmed.set(false);
        this.mode.set(data['mode'] as Mode); this.id.set(params.get('id') ?? '');
        this.rewatch.set(query.get('rewatch') === 'true'); this.returnPage.set(query.get('page') ?? '0');
        this.loading.set(true); this.loadFailure.set(null);
        this.rating.set(null); this.preferences.set(null); this.dismissed.set(null);
        this.endpoint = '/api/frontend/' + (this.mode() === 'local' ? 'movies/' : 'recommendations/')
          + (this.mode() === 'feedback' ? 'feedback' : encodeURIComponent(this.id()) + '/' + (this.mode() === 'preferences' ? 'preferences' : 'rating'));
        const options = this.mode() === 'feedback' ? new HttpParams().set('page', this.returnPage())
          : this.mode() === 'preferences' ? new HttpParams().set('rewatch', this.rewatch()) : new HttpParams();
        return this.http.get<RatingEditor | PreferenceEditor | FeedbackPage>(this.endpoint, { params: options }).pipe(
          timeout(15_000), catchError((error: HttpErrorResponse) => {
            this.loadFailure.set(error.status === 404 ? 'missing' : error.status === 400 || error.status === 422 ? 'invalid' : 'unavailable');
            return of(null);
          }),
        );
      }), takeUntilDestroyed(this.destroyRef),
    ).subscribe(data => {
      if (data && 'choices' in data) this.rating.set(data);
      else if (data && 'strategy' in data) this.preferences.set(data);
      else if (data) this.dismissed.set(data);
      this.loading.set(false);
      if (this.message()) this.focusFeedback();
    });
  }

  title(): string {
    return this.mode() === 'preferences' ? 'Interesse e desinteresse' : this.mode() === 'feedback' ? 'Filmes sem interesse'
      : this.mode() === 'local' ? 'Minha avaliação' : this.rewatch() ? 'Alterar minha avaliação' : 'Já assisti — dar nota';
  }

  reload(): void {
    if (this.loading() || this.saving()) return;
    this.message.set(''); this.reference.set(''); this.refresh.next();
  }

  submit(event: Event, action: Action): void {
    event.preventDefault();
    if (this.loading() || this.saving() || this.blocked()) return;
    const csrf = this.rating()?.csrf ?? this.preferences()?.csrf ?? this.dismissed()?.csrf;
    if (!csrf) return;
    const form = new FormData(event.target as HTMLFormElement);
    const submitter = (event as SubmitEvent).submitter as HTMLButtonElement | null;
    if (submitter?.name) form.set(submitter.name, submitter.value);
    let body = new HttpParams();
    for (const [key, value] of form) if (typeof value === 'string' && value !== '') body = body.set(key, value);
    let endpoint = this.endpoint;
    if (action === 'remove') endpoint += '/delete';
    else if (['interest', 'undoInterest', 'dismiss'].includes(action)) endpoint = '/api/frontend/recommendations/'
      + encodeURIComponent(this.id()) + (action === 'dismiss' ? '/feedback' : '/interest' + (action === 'undoInterest' ? '/delete' : ''));
    else if (action === 'undoFeedback') endpoint = '/api/frontend/movies/' + encodeURIComponent(String(form.get('movieId'))) + '/feedback/delete';
    this.saving.set(true); this.message.set(''); this.reference.set('');
    this.http.post(endpoint, body, { headers: { [csrf.headerName]: csrf.token } }).pipe(
      timeout(20_000), takeUntil(this.contextChanged), takeUntilDestroyed(this.destroyRef),
    ).subscribe({
      next: () => {
        this.saving.set(false);
        this.message.set(({rate: 'Avaliação salva.', remove: 'Avaliação removida. O filme está sem avaliação.',
          interest: 'Interesse registrado.', undoInterest: 'Interesse desfeito.', dismiss: 'Desinteresse registrado.',
          undoFeedback: 'Desinteresse desfeito. A elegibilidade será verificada na próxima consulta às recomendações.'})[action]);
        if (action === 'dismiss') {
          this.blocked.set(true); this.dismissalConfirmed.set(true); this.focusFeedback();
          // The dismissed candidate is no longer eligible; retain the confirmed receipt and explicit navigation.
        } else {
          // Refresh only after confirmed success; never replay a mutation with a newly read version.
          this.refresh.next();
        }
      },
      error: (error: HttpErrorResponse) => {
        this.saving.set(false);
        this.blocked.set(![400, 422].includes(error.status));
        const safe = [400, 409, 422].includes(error.status) && typeof error.error?.message === 'string';
        this.message.set(error.status === 403 ? 'O formulário expirou ou a solicitação foi recusada. Recarregue antes de continuar.'
          : error.status === 404 ? 'Esta obra ou ação não está mais disponível. Confira o estado atual.'
          : safe ? error.error.message : 'Não foi possível confirmar o resultado. Confira o estado atual antes de fazer outra alteração.');
        if (typeof error.error?.reference === 'string') this.reference.set(error.error.reference);
        this.focusFeedback();
      },
    });
  }

  private focusFeedback(): void {
    const context = this.context;
    setTimeout(() => { if (!this.destroyRef.destroyed && context === this.context) this.feedback()?.nativeElement.focus(); }, 0);
  }
}
