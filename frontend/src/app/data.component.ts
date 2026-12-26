import { Component, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { DatePipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, of, startWith, Subject, switchMap, takeUntil, timeout } from 'rxjs';
import { DataForm, downloadPrivate } from './controls';

@Component({selector: 'app-data', imports: [DatePipe, RouterLink], templateUrl: './data.component.html'})
export class DataComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly refresh = new Subject<void>();
  private readonly contextChanged = new Subject<void>();
  private epoch = 0;
  readonly heading = viewChild<ElementRef<HTMLElement>>('heading');
  readonly feedback = viewChild<ElementRef<HTMLElement>>('feedback');
  readonly restore = signal(false);
  readonly form = signal<DataForm | null>(null);
  readonly loading = signal(true);
  readonly saving = signal(false);
  readonly blocked = signal(false);
  readonly failure = signal(false);
  readonly restored = signal(false);
  readonly message = signal('');
  readonly reference = signal('');
  readonly collectionNames: Record<string, string> = {
    movie: 'Filmes', platform: 'Plataformas', catalog_metadata: 'Metadados associados', movie_external_identity: 'Identidades externas',
    viewing_command: 'Comandos de visualização', viewing_event: 'Visualizações', personal_rating: 'Avaliações pessoais',
    recommendation_feedback: 'Desinteresses', import_scope: 'Perfis de importação', import_batch: 'Lotes de importação',
    source_record: 'Recibos de procedência', import_item: 'Registros de importação', recommendation_interest: 'Interesses',
  };
  constructor() {
    this.route.data.pipe(switchMap(data => {
      this.restore.set(data['restore'] === true);
      return this.refresh.pipe(startWith(undefined));
    }), switchMap(() => {
      this.epoch++; this.contextChanged.next(); this.form.set(null); this.restored.set(false);
      this.loading.set(true); this.saving.set(false); this.blocked.set(false); this.failure.set(false); this.message.set(''); this.reference.set('');
      return this.http.get<DataForm>('/api/frontend/data').pipe(timeout(15_000), catchError(() => {this.failure.set(true); return of(null);}));
    }), takeUntilDestroyed(this.destroyRef)).subscribe(data => {this.form.set(data); this.loading.set(false);});
  }
  reload(): void {
    if (!this.loading() && !this.saving()) { this.heading()?.nativeElement.focus({preventScroll: true}); this.refresh.next(); }
  }
  action(event: Event, action: 'validate' | 'confirm'): void {
    event.preventDefault(); const form = this.form();
    if (this.loading() || this.saving() || this.blocked() || !form || (action === 'confirm' && !form.preview)) return;
    const fields = new FormData(event.target as HTMLFormElement);
    const body = action === 'validate' ? fields : new HttpParams().set('previewToken', form.preview!.token).set('confirmed', String(fields.get('confirmed') ?? 'false'));
    this.saving.set(true); this.message.set(''); this.reference.set('');
    this.http.post<DataForm | {saved: boolean}>('/api/frontend/data/restore/' + action, body, {headers: {[form.csrf.headerName]: form.csrf.token}}).pipe(
      timeout(60_000), takeUntil(this.contextChanged), takeUntilDestroyed(this.destroyRef),
    ).subscribe({next: data => {
      this.saving.set(false);
      if ('preview' in data) { void this.router.navigate(['/data/restore']); }
      else {
        this.restored.set(true); this.form.set({...form, preview: null});
        this.message.set('Restauração concluída. Os dados foram confirmados no banco. O aprendizado permanece desabilitado.'); this.focusFeedback();
      }
    }, error: (error: HttpErrorResponse) => {void this.handleError(error);}});
  }
  download(): void {
    if (this.loading() || this.saving() || this.blocked()) return;
    this.saving.set(true); this.message.set(''); this.reference.set('');
    this.http.get('/api/frontend/data/export', {responseType: 'blob'}).pipe(
      timeout(60_000), takeUntil(this.contextChanged), takeUntilDestroyed(this.destroyRef),
    ).subscribe({next: blob => {
      this.saving.set(false); downloadPrivate(blob, 'streaming-history-export-v1.json');
      this.message.set('Download solicitado. Confira a pasta de downloads e guarde a exportação pessoal fora do Git.'); this.focusFeedback();
    }, error: (error: HttpErrorResponse) => {void this.handleError(error);}});
  }
  private async handleError(error: HttpErrorResponse): Promise<void> {
    const epoch = this.epoch; let details = error.error;
    if (details instanceof Blob) {try {details = JSON.parse(await details.text());} catch {details = null;} }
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
    setTimeout(() => {if (!this.destroyRef.destroyed && epoch === this.epoch) this.feedback()?.nativeElement.focus();}, 0);
  }
}
