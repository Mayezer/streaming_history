import { PosterComponent } from './poster.component';
import { Component, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { DatePipe, DecimalPipe, KeyValue, KeyValuePipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { ActivatedRoute, RouterLink, RouterLinkActive } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, of, startWith, Subject, switchMap, takeUntil, timeout } from 'rxjs';
import { Comparison, ModelForm, TrainingForm, downloadPrivate } from './controls';
import { Csrf } from './movie';
import { ModelEvaluationComponent } from './model-evaluation.component';
import { ReleaseYearNoteComponent } from './release-year-note.component';

type Mode = 'model' | 'training' | 'comparison';
@Component({ selector: 'app-controls', imports: [PosterComponent, DatePipe, DecimalPipe, KeyValuePipe, RouterLink, RouterLinkActive, ModelEvaluationComponent, ReleaseYearNoteComponent], templateUrl: './controls.component.html' })
export class ControlsComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  private readonly refresh = new Subject<string>();
  private readonly contextChanged = new Subject<void>();
  private epoch = 0;
  private csrf: Csrf | null = null;
  readonly heading = viewChild<ElementRef<HTMLElement>>('heading');
  readonly feedback = viewChild<ElementRef<HTMLElement>>('feedback');
  readonly mode = signal<Mode>('model');
  readonly model = signal<ModelForm | null>(null);
  readonly training = signal<TrainingForm | null>(null);
  readonly comparison = signal<Comparison | null>(null);
  readonly loading = signal(true);
  readonly saving = signal(false);
  readonly blocked = signal(false);
  readonly failure = signal(false);
  readonly message = signal('');
  readonly reference = signal('');
  readonly ratingOrder = (a: KeyValue<string, number>, b: KeyValue<string, number>): number => Number(a.key) - Number(b.key);
  readonly title = () => this.mode() === 'model' ? 'Modelo de recomendações' : this.mode() === 'training' ? 'Dados para treino' : 'Comparação de recomendações';

  constructor() {
    this.route.data.pipe(switchMap(data => {
      this.mode.set(data['mode'] as Mode);
      return this.refresh.pipe(startWith(''));
    }), switchMap(notice => {
      this.epoch++; this.contextChanged.next(); this.csrf = null;
      this.loading.set(true); this.saving.set(false); this.blocked.set(false); this.failure.set(false);
      this.model.set(null); this.training.set(null); this.comparison.set(null);
      this.message.set(notice); this.reference.set('');
      return this.http.get<ModelForm | TrainingForm | Comparison>('/api/frontend/recommendations/' + this.mode()).pipe(
        timeout(15_000), catchError(() => {this.failure.set(true); return of(null);}),
      );
    }), takeUntilDestroyed(this.destroyRef)).subscribe(data => {
      this.loading.set(false);
      if (data) {
        if ('csrf' in data) this.csrf = data.csrf;
        if ('learning' in data) this.model.set(data);
        else if ('coverage' in data) this.training.set(data);
        else this.comparison.set(data);
      }
      if (this.message()) this.focusFeedback();
    });
  }
  reload(): void {
    if (!this.loading() && !this.saving()) { this.heading()?.nativeElement.focus({preventScroll: true}); this.refresh.next(''); }
  }
  action(event: Event, action: 'preferences' | 'automatic' | 'deactivate' | 'activate' | 'snapshot'): void {
    event.preventDefault();
    if (this.loading() || this.saving() || this.blocked() || !this.csrf) return;
    const fields = new FormData(event.target as HTMLFormElement);
    let params = new HttpParams();
    for (const [name, value] of fields) if (typeof value === 'string') params = params.append(name, value);
    const body = action === 'activate' ? fields : params;
    const endpoint = '/api/frontend/recommendations/' + (action === 'snapshot' ? 'training/snapshot' : 'model/' + action);
    this.saving.set(true); this.message.set(''); this.reference.set('');
    const options = {headers: {[this.csrf.headerName]: this.csrf.token}};
    if (action === 'snapshot') {
      this.http.post(endpoint, body, {...options, observe: 'response', responseType: 'blob'}).pipe(
        timeout(60_000), takeUntil(this.contextChanged), takeUntilDestroyed(this.destroyRef),
      ).subscribe({next: response => {
        this.saving.set(false);
        if (response.body) {
          const name = response.headers.get('Content-Disposition')?.match(/recommender-dataset-[a-f0-9]{64}\.json/)?.[0] ?? 'recommender-dataset.json';
          downloadPrivate(response.body, name);
          this.message.set('Download solicitado. Confira a pasta de downloads e guarde o snapshot fora do Git. Os dados foram relidos para este arquivo.'); this.focusFeedback();
        }
      }, error: (error: HttpErrorResponse) => {void this.handleError(error);}});
    } else {
      this.http.post(endpoint, body, options).pipe(timeout(60_000), takeUntil(this.contextChanged), takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => this.refresh.next(action === 'preferences' ? 'Preferências salvas. As próximas listas usam suas escolhas; um modelo anterior pode aguardar novo treino. Suas notas e seu histórico foram preservados.' : action === 'automatic' ? 'Aprendizado automático ativado. A atualização ocorre em segundo plano; releia o estado para conferir.' : action === 'deactivate' ? 'Modelo e aprendizado automático desativados. A baseline usa os dados locais.' : 'Modelo validado e ativado. Confira o estado atual abaixo.'),
        error: (error: HttpErrorResponse) => {void this.handleError(error);},
      });
    }
  }
  private async handleError(error: HttpErrorResponse): Promise<void> {
    const epoch = this.epoch;
    let details = error.error;
    if (details instanceof Blob) { try {details = JSON.parse(await details.text());} catch {details = null;} }
    if (this.destroyRef.destroyed || epoch !== this.epoch) return;
    this.saving.set(false); this.blocked.set(![400, 413, 422].includes(error.status));
    this.message.set(error.status === 403 ? 'O formulário expirou ou a solicitação foi recusada. Releia os dados locais antes de continuar.'
      : [400, 409, 413, 422].includes(error.status) && typeof details?.message === 'string' ? details.message
      : 'Não foi possível confirmar o resultado. Releia os dados locais antes de repetir a ação.');
    if (typeof details?.reference === 'string') this.reference.set(details.reference);
    this.focusFeedback();
  }
  private focusFeedback(): void {
    const epoch = this.epoch;
    setTimeout(() => { if (!this.destroyRef.destroyed && epoch === this.epoch) this.feedback()?.nativeElement.focus(); }, 0);
  }
}
