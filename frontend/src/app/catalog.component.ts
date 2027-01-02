import { TrailerComponent } from './trailer.component';
import { SynopsisComponent } from './synopsis.component';
import { PosterComponent } from './poster.component';
import { Component, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { DatePipe, NgTemplateOutlet } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, combineLatest, of, startWith, Subject, switchMap, takeUntil, timeout } from 'rxjs';
import { CatalogAvailability, CatalogDetail, CatalogSearch, CatalogPool } from './catalog';
import { Csrf } from './movie';

type Mode = 'pool' | 'search' | 'detail' | 'movie' | 'availability';
type Response = CatalogSearch | CatalogDetail | CatalogAvailability | CatalogPool;
@Component({ selector: 'app-catalog', imports: [TrailerComponent, SynopsisComponent, PosterComponent, DatePipe, NgTemplateOutlet, RouterLink], templateUrl: './catalog.component.html' })
export class CatalogComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly refresh = new Subject<void>();
  private readonly contextChanged = new Subject<void>();
  private context = '';
  private endpoint = '';
  private csrf: Csrf | null = null;
  private searchIntent: { query: string; csrf: Csrf } | null = null;
  readonly heading = viewChild<ElementRef<HTMLElement>>('heading');
  readonly artwork = viewChild(PosterComponent);
  readonly synopsis = viewChild(SynopsisComponent);
  readonly feedback = viewChild<ElementRef<HTMLElement>>('feedback');
  readonly mode = signal<Mode>('search');
  readonly pool = signal<CatalogPool | null>(null);
  readonly search = signal<CatalogSearch | null>(null);
  readonly detail = signal<CatalogDetail | null>(null);
  readonly availability = signal<CatalogAvailability | null>(null);
  readonly loading = signal(true);
  readonly saving = signal(false);
  readonly blocked = signal(false);
  readonly identityConfirmed = signal(false);
  readonly failure = signal<'missing' | 'invalid' | 'unavailable' | null>(null);
  readonly message = signal('');
  readonly reference = signal('');
  readonly title = signal('');
  readonly year = signal('');
  readonly movieId = signal('');
  readonly page = signal('0');
  readonly rewatch = signal(false);
  readonly scope = signal('ALL');
  runState(state: string): string {
    return ({PARTIAL: 'Parcial — há continuação', COMPLETE: 'Consulta esgotada', LIMITED: 'Limite da consulta atingido', FAILED: 'Interrompida — retome após a pausa'} as Record<string, string>)[state] ?? state;
  }
  scopeLabel(scope: string): string { return scope === 'ALL' ? 'Catálogo geral' : this.pool()?.genres.find(g => g.id === scope)?.label ?? scope; }

  constructor() {
    combineLatest([this.route.data, this.route.paramMap, this.route.queryParamMap, this.refresh.pipe(startWith(undefined))]).pipe(
      switchMap(([data, params, query]) => {
        const context = JSON.stringify([data['mode'], params.get('id'), query.keys.map(key => [key, query.getAll(key)])]);
        if (this.context) this.heading()?.nativeElement.focus({preventScroll: true});
        this.context = context; this.contextChanged.next();
        this.identityConfirmed.set(false);
        this.mode.set(data['mode'] as Mode); this.loading.set(true); this.saving.set(false); this.blocked.set(false);
        this.failure.set(null); this.message.set(''); this.reference.set('');
        this.pool.set(null); this.search.set(null); this.detail.set(null); this.availability.set(null);
        this.title.set(query.get('title') ?? ''); this.year.set(query.get('year') ?? '');
        this.movieId.set(query.get('movieId') ?? ''); this.page.set(query.get('page') ?? '0');
        this.rewatch.set(query.get('rewatch') === 'true');
        const id = encodeURIComponent(params.get('id') ?? '');
        this.endpoint = '/api/frontend/' + (this.mode() === 'pool' ? 'catalog/update' : this.mode() === 'search' ? 'catalog/search' : this.mode() === 'movie'
          ? 'movies/' + id + '/catalog' : this.mode() === 'availability' ? 'recommendations/' + id + '/availability' : 'catalog/' + id);
        let options = new HttpParams();
        if (this.mode() === 'search') options = this.searchParams();
        else if (this.mode() === 'pool') this.scope.set(query.get('scope') ?? this.scope());
        else if (this.mode() === 'detail' && this.movieId()) options = options.set('movieId', this.movieId());
        const intent = this.searchIntent; this.searchIntent = null;
        const external = this.mode() === 'search' && intent?.query === this.searchParams().toString();
        const request = external ? this.http.post<Response>(this.endpoint, options, {headers: {[intent.csrf.headerName]: intent.csrf.token}})
          : this.http.get<Response>(this.endpoint, {params: options});
        this.saving.set(external);
        return request.pipe(timeout(external ? 60_000 : 15_000), catchError((error: HttpErrorResponse) => {
          this.failure.set(error.status === 404 ? 'missing' : [400, 422].includes(error.status) ? 'invalid' : 'unavailable');
          if (external) this.handleError(error);
          return of(null);
        }));
      }), takeUntilDestroyed(this.destroyRef),
    ).subscribe(data => {
      this.accept(data); this.loading.set(false); this.saving.set(false);
      if (this.message()) this.focusFeedback();
    });
  }
  private searchParams(): HttpParams {
    let params = new HttpParams().set('title', this.title()).set('page', this.page());
    if (this.year()) params = params.set('year', this.year());
    if (this.movieId()) params = params.set('movieId', this.movieId());
    return params;
  }
  private accept(data: Response | null): void {
    if (!data) return;
    this.csrf = data.csrf;
    if ('consulted' in data) this.search.set(data);
    else if ('metadata' in data) this.detail.set(data);
    else if ('offers' in data) this.availability.set(data);
    else this.pool.set(data);
  }
  async submitSearch(event: Event): Promise<void> {
    event.preventDefault();
    if (this.loading() || this.saving() || this.blocked() || !this.csrf) return;
    const fields = new FormData(event.target as HTMLFormElement);
    this.title.set(String(fields.get('title') ?? '').trim()); this.year.set(String(fields.get('year') ?? '')); this.page.set('0');
    await this.searchPage(0);
  }
  async searchPage(page: number): Promise<void> {
    if (this.loading() || this.saving() || this.blocked() || !this.csrf) return;
    this.page.set(String(page));
    this.searchIntent = { query: this.searchParams().toString(), csrf: this.csrf };
    const tree = this.router.createUrlTree(['/catalog/search'], {queryParams: {
      title: this.title(), year: this.year() || null, page: page || null, movieId: this.movieId() || null,
    }});
    this.saving.set(true);
    if (this.router.url === this.router.serializeUrl(tree)) this.refresh.next();
    else if (!await this.router.navigateByUrl(tree)) { this.searchIntent = null; this.saving.set(false); }
  }
  reload(): void { if (!this.loading() && !this.saving()) this.refresh.next(); }
  action(event: Event, action: 'refresh' | 'select' | 'availability' | 'pool'): void {
    event.preventDefault();
    if (this.loading() || this.saving() || this.blocked() || !this.csrf) return;
    let body = new HttpParams();
    for (const [key, value] of new FormData(event.target as HTMLFormElement)) if (typeof value === 'string' && value !== '') body = body.set(key, value);
    const endpoint = action === 'availability' || action === 'pool' ? this.endpoint : '/api/frontend/catalog/'
      + encodeURIComponent(this.detail()?.id ?? '') + '/' + action;
    if (action === 'refresh') this.identityConfirmed.set(false);
    this.saving.set(true); this.message.set(''); this.reference.set('');
    this.http.post<Response | {movieId: string}>(endpoint, body, {headers: {[this.csrf.headerName]: this.csrf.token}}).pipe(
      timeout(60_000), takeUntil(this.contextChanged), takeUntilDestroyed(this.destroyRef),
    ).subscribe({
      next: data => {
        this.saving.set(false);
        if ('movieId' in data) { void this.router.navigate(['/movies', data.movieId], {replaceUrl: true}); return; }
        this.accept(data);
        if (action === 'refresh') { this.artwork()?.reload(); this.synopsis()?.reload(); }
        this.message.set(action === 'pool' ? 'Solicitação de atualização concluída. Confira o estado e as datas do catálogo.' : action === 'refresh' ? 'Solicitação de metadados concluída. Confira a revisão, as datas e os avisos.'
          : 'Solicitação de disponibilidade concluída. Confira as datas e os avisos da fonte.');
        this.focusFeedback();
      },
      error: (error: HttpErrorResponse) => { this.saving.set(false); this.handleError(error); this.focusFeedback(); },
    });
  }
  private handleError(error: HttpErrorResponse): void {
    this.blocked.set(![400, 422].includes(error.status));
    this.message.set(error.status === 403 ? 'O formulário expirou ou a solicitação foi recusada. Releia os dados locais antes de continuar.'
      : [400, 409, 422, 429].includes(error.status) && typeof error.error?.message === 'string' ? error.error.message
      : 'Não foi possível confirmar o resultado. Releia os dados locais antes de repetir a ação.');
    if (typeof error.error?.reference === 'string') this.reference.set(error.error.reference);
  }
  private focusFeedback(): void {
    const context = this.context;
    setTimeout(() => { if (!this.destroyRef.destroyed && context === this.context) this.feedback()?.nativeElement.focus(); }, 0);
  }
}
