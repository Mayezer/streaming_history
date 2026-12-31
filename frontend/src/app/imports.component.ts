import { PosterComponent } from './poster.component';
import { Component, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { catchError, combineLatest, of, startWith, Subject, switchMap, takeUntil, timeout } from 'rxjs';
import { ImportIndex, ImportReport, ImportReview } from './imports';

@Component({
  selector: 'app-imports',
  imports: [PosterComponent, DatePipe, DecimalPipe, RouterLink],
  templateUrl: './imports.component.html',
})
export class ImportsComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly refresh = new Subject<void>();
  private readonly contextChanged = new Subject<void>();
  private context = '';
  private endpoint = '';
  readonly feedback = viewChild<ElementRef<HTMLElement>>('feedback');
  readonly screenTitle = viewChild<ElementRef<HTMLElement>>('screenTitle');
  readonly decisionConfirmation = viewChild<ElementRef<HTMLInputElement>>('decisionConfirmation');
  readonly mode = signal('index');
  readonly batchId = signal('');
  readonly reportPage = signal('0');
  readonly index = signal<ImportIndex | null>(null);
  readonly report = signal<ImportReport | null>(null);
  readonly review = signal<ImportReview | null>(null);
  readonly loading = signal(true);
  readonly loadFailure = signal<'missing' | 'invalid' | 'unavailable' | null>(null);
  readonly saving = signal(false);
  readonly blocked = signal(false);
  readonly message = signal('');
  readonly reference = signal('');
  readonly action = signal('');
  readonly eventId = signal('');
  readonly receiptId = signal('');
  readonly confirmed = signal(false);

  constructor() {
    combineLatest([this.route.data, this.route.paramMap, this.route.queryParamMap, this.refresh.pipe(startWith(undefined))]).pipe(
      switchMap(([data, params, query]) => {
        const context = JSON.stringify([data['mode'], params.get('batch'), params.get('id'), query.keys.map(key => [key, query.getAll(key)])]);
        if (context !== this.context) { this.message.set(''); this.reference.set(''); }
        if (this.context) this.screenTitle()?.nativeElement.focus({ preventScroll: true });
        this.context = context; this.contextChanged.next();
        this.mode.set(data['mode']); this.batchId.set(params.get('batch') ?? '');
        this.reportPage.set(query.get('reportPage') ?? '0');
        this.saving.set(false); this.blocked.set(false); this.action.set(''); this.eventId.set(''); this.receiptId.set(''); this.confirmed.set(false);
        this.loading.set(true); this.loadFailure.set(null); this.index.set(null); this.report.set(null); this.review.set(null);
        this.endpoint = '/api/frontend/imports' + (this.mode() === 'index' ? '' : '/' + encodeURIComponent(this.batchId()))
          + (this.mode() === 'review' ? '/items/' + encodeURIComponent(params.get('id') ?? '') : '');
        let options = new HttpParams();
        for (const key of this.mode() === 'review' ? ['title', 'movieId', 'page', 'receiptPage', 'eventPage'] : ['page']) {
          if (query.has(key)) options = options.set(key, query.get(key)!);
        }
        return this.http.get<ImportIndex | ImportReport | ImportReview>(this.endpoint, { params: options }).pipe(
          timeout(20_000), catchError((error: HttpErrorResponse) => {
            this.loadFailure.set(error.status === 404 ? 'missing' : [400, 422].includes(error.status) ? 'invalid' : 'unavailable');
            return of(null);
          }),
        );
      }), takeUntilDestroyed(this.destroyRef),
    ).subscribe(data => {
      if (data && 'batches' in data) this.index.set(data);
      else if (data && 'records' in data) this.report.set(data);
      else if (data) this.review.set(data);
      this.loading.set(false);
      if (this.message()) this.focusFeedback();
    });
  }

  title(): string { return this.mode() === 'index' ? 'Importações' : this.mode() === 'report' ? 'Relatório de importação' : 'Revisar registro importado'; }
  effect(): string { return this.review()?.actions.find(option => option.value === this.action())?.effect ?? ''; }
  chooseAction(value: string): void { this.action.set(value); this.eventId.set(''); this.receiptId.set(''); this.clearConfirmation(); }
  clearConfirmation(): void {
    this.confirmed.set(false);
    // Native input state can change before Angular's scheduled render. Clear it
    // synchronously so even two actions in one render require fresh consent.
    const input = this.decisionConfirmation()?.nativeElement;
    if (input) input.checked = false;
  }
  reload(): void {
    if (this.loading() || this.saving()) return;
    this.message.set(''); this.reference.set(''); this.refresh.next();
  }
  search(event: Event): void {
    event.preventDefault();
    const title = new FormData(event.target as HTMLFormElement).get('title');
    void this.router.navigate([], { relativeTo: this.route, queryParams: {title, page: 0}, queryParamsHandling: 'merge' });
  }
  submit(event: Event, kind: 'upload' | 'process' | 'decision'): void {
    event.preventDefault();
    if (this.loading() || this.saving() || this.blocked()) return;
    if (kind === 'decision' && !this.confirmed()) return;
    const csrf = this.index()?.csrf ?? this.report()?.csrf ?? this.review()?.csrf;
    if (!csrf) return;
    const form = new FormData(event.target as HTMLFormElement);
    const review = this.review();
    if (kind === 'decision' && review) {
      form.set('version', review.version); form.set('action', this.action());
      if (review.receipt) form.set('receiptVersion', review.receipt.version);
      if (review.selectedMovie && ['NEW', 'MOVE', 'REASSIGN', 'RECREATE'].includes(this.action())) form.set('movieId', review.selectedMovie.id);
      if (review.event && ['MOVE', 'REASSIGN', 'FORGET'].includes(this.action())) form.set('targetVersion', review.event.version);
      if (['LINK', 'REASSIGN'].includes(this.action())) {
        const target = review.events.items.find(item => item.id === this.eventId());
        if (target) {
          form.set('eventId', target.id); form.set('eventVersion', target.version);
          if (this.action() === 'LINK') form.set('targetVersion', target.version);
        }
      }
      if (this.action() === 'DUPLICATE') {
        const target = review.receipts.items.find(item => item.receipt.id === this.receiptId());
        if (target) {
          form.set('receiptId', target.receipt.id); form.set('targetVersion', target.receipt.version);
          if (target.event) form.set('eventVersion', target.event.version);
        }
      }
    }
    let body: HttpParams | FormData = form;
    if (kind !== 'upload') {
      body = new HttpParams();
      for (const [key, value] of form) if (typeof value === 'string' && value !== '') body = body.set(key, value);
    }
    this.saving.set(true); this.message.set(''); this.reference.set('');
    this.http.post<{ batchId?: string }>(this.endpoint + (kind === 'process' ? '/process' : ''), body,
      { headers: { [csrf.headerName]: csrf.token } }).pipe(
      timeout(60_000), takeUntil(this.contextChanged), takeUntilDestroyed(this.destroyRef),
    ).subscribe({
      next: result => {
        this.saving.set(false);
        if (kind === 'upload' && result.batchId) {
          void this.router.navigate(['/imports', result.batchId]); return;
        }
        this.message.set(kind === 'process' ? 'Processamento solicitado. Consulte o progresso com Reler dados locais; a solicitação não confirma a conclusão do lote.' : 'Decisão confirmada pelo serviço local.');
        this.refresh.next();
      },
      error: (error: HttpErrorResponse) => {
        this.saving.set(false); this.blocked.set(![400, 413, 415, 422].includes(error.status));
        const safe = [400, 409, 413, 415, 422].includes(error.status) && typeof error.error?.message === 'string';
        this.message.set(error.status === 403 ? 'O formulário expirou ou a solicitação foi recusada. Releia os dados antes de continuar.'
          : safe ? error.error.message : 'Não foi possível confirmar o resultado. Confira o estado atual antes de enviar outra alteração.');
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
