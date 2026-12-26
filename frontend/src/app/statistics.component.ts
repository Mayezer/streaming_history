import { Component, DestroyRef, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { DatePipe, DecimalPipe, registerLocaleData } from '@angular/common';
import localePt from '@angular/common/locales/pt';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Params, Router, RouterLink } from '@angular/router';
import { catchError, combineLatest, of, startWith, Subject, switchMap, timeout } from 'rxjs';
import { IconComponent } from './icon.component';
import { Statistics } from './statistics';

registerLocaleData(localePt);

const draftFrom = (params: Params): { from: string; to: string } => ({
  from: String(params['from'] ?? ''), to: String(params['to'] ?? ''),
});

@Component({
  selector: 'app-statistics',
  imports: [DatePipe, DecimalPipe, RouterLink, IconComponent],
  templateUrl: './statistics.component.html',
})
export class StatisticsComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly refresh = new Subject<void>();
  private seenQuery = false;
  readonly resultsTitle = viewChild<ElementRef<HTMLHeadingElement>>('resultsTitle');
  readonly query = signal<Params>({});
  readonly draft = signal(draftFrom({}));
  readonly data = signal<Statistics | null>(null);
  readonly loading = signal(true);
  readonly failure = signal<'filters' | 'unavailable' | null>(null);
  // Presentation scales only; all counts, ordering and the formatted mean come from Java.
  readonly yearMaximum = computed(() => this.data()?.periods.reduce((max, row) => Math.max(max, row.viewings), 1) ?? 1);
  readonly genreMaximum = computed(() => this.data()?.genres.reduce((max, row) => Math.max(max, row.viewings), 1) ?? 1);
  readonly bounded = computed(() => !!(this.query()['from'] || this.query()['to']));

  constructor() {
    combineLatest([this.route.queryParams, this.refresh.pipe(startWith(undefined))]).pipe(
      switchMap(([params]) => {
        this.query.set(params);
        this.draft.set(draftFrom(params));
        this.loading.set(true);
        this.failure.set(null);
        this.data.set(null);
        if (this.seenQuery) this.resultsTitle()?.nativeElement.focus({ preventScroll: true });
        this.seenQuery = true;
        return this.http.get<Statistics>('/api/frontend/statistics', { params: new HttpParams({ fromObject: params }) }).pipe(
          timeout(15_000),
          catchError((error: HttpErrorResponse) => {
            this.failure.set(error.status === 400 ? 'filters' : 'unavailable');
            return of(null);
          }),
        );
      }),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe(data => { this.data.set(data); this.loading.set(false); });
  }

  edit(event: Event): void {
    const input = event.target;
    if (input instanceof HTMLInputElement && (input.name === 'from' || input.name === 'to')) {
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
    if (Object.keys(params).length === Object.keys(current).length
        && Object.entries(params).every(([key, value]) => current[key] === value)) this.reload();
    else void this.router.navigate([], { relativeTo: this.route, queryParams: params });
  }

  reload(): void { if (!this.loading()) this.refresh.next(); }
  resetDraft(): void { this.draft.set(draftFrom({})); }

  classicUrl(): string {
    const search = new HttpParams({ fromObject: this.query() }).toString();
    return '/statistics' + (search ? '?' + search : '');
  }
}
