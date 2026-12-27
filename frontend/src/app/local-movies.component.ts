import { Component, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Params, Router, RouterLink } from '@angular/router';
import { catchError, combineLatest, of, startWith, Subject, switchMap, timeout } from 'rxjs';
import { Movie } from './movie';

interface LocalMovies { items: Movie[]; number: number; total: number; hasNext: boolean }

@Component({
  selector: 'app-local-movies',
  imports: [RouterLink],
  templateUrl: './local-movies.component.html',
})
export class LocalMoviesComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly refresh = new Subject<void>();
  private seen = false;
  readonly resultsTitle = viewChild<ElementRef<HTMLElement>>('resultsTitle');
  readonly query = signal<Params>({});
  readonly draft = signal({ title: '', year: '' });
  readonly data = signal<LocalMovies | null>(null);
  readonly loading = signal(true);
  readonly failure = signal<'filters' | 'unavailable' | null>(null);

  constructor() {
    combineLatest([this.route.queryParams, this.refresh.pipe(startWith(undefined))]).pipe(
      switchMap(([params]) => {
        this.query.set(params);
        this.draft.set({ title: String(params['title'] ?? ''), year: String(params['year'] ?? '') });
        this.loading.set(true); this.data.set(null); this.failure.set(null);
        if (this.seen) this.resultsTitle()?.nativeElement.focus({ preventScroll: true });
        this.seen = true;
        return this.http.get<LocalMovies>('/api/frontend/movies/search', { params: new HttpParams({ fromObject: params }) }).pipe(
          timeout(15_000), catchError((error: HttpErrorResponse) => {
            this.failure.set(error.status === 400 ? 'filters' : 'unavailable');
            return of(null);
          }),
        );
      }), takeUntilDestroyed(inject(DestroyRef)),
    ).subscribe(data => { this.data.set(data); this.loading.set(false); });
  }

  edit(event: Event): void {
    const input = event.target;
    if (input instanceof HTMLInputElement && (input.name === 'title' || input.name === 'year')) {
      this.draft.update(draft => ({ ...draft, [input.name]: input.value }));
    }
  }

  apply(event: Event): void {
    event.preventDefault();
    const params: Params = {};
    for (const [key, value] of new FormData(event.target as HTMLFormElement)) {
      if (typeof value === 'string' && value !== '') params[key] = value;
    }
    const current = this.query();
    if (Object.keys(current).length === Object.keys(params).length
        && Object.entries(params).every(([key, value]) => current[key] === value)) this.reload();
    else void this.router.navigate([], { relativeTo: this.route, queryParams: params });
  }

  reload(): void { if (!this.loading()) this.refresh.next(); }
  pageParams(page: number): Params { return { ...this.query(), page }; }
  classicUrl(): string {
    const query = new HttpParams({ fromObject: this.query() }).toString();
    return '/movies/search' + (query ? '?' + query : '');
  }
}
