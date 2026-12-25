import { Component, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { DatePipe, DecimalPipe, registerLocaleData } from '@angular/common';
import localePt from '@angular/common/locales/pt';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Params, Router, RouterLink } from '@angular/router';
import { catchError, combineLatest, of, startWith, Subject, switchMap, timeout } from 'rxjs';
import { IconComponent } from './icon.component';
import { HistoryPage, ReactionOption } from './history';

registerLocaleData(localePt);

const fields = ['title', 'from', 'to', 'platform', 'genre', 'director', 'minCount', 'maxCount',
  'minRating', 'maxRating', 'unrated', 'sort'] as const;
type FilterField = typeof fields[number];
type Draft = Record<FilterField, string>;
const draftFrom = (params: Params): Draft => Object.fromEntries(
  fields.map(key => [key, String(params[key] ?? (key === 'sort' ? 'last' : ''))]),
) as Draft;

@Component({
  selector: 'app-history',
  imports: [DatePipe, DecimalPipe, RouterLink, IconComponent],
  templateUrl: './history.component.html',
})
export class HistoryComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly refresh = new Subject<void>();
  private seenQuery = false;
  readonly resultsTitle = viewChild<ElementRef<HTMLHeadingElement>>('resultsTitle');
  readonly query = signal<Params>({});
  readonly draft = signal<Draft>(draftFrom({}));
  readonly data = signal<HistoryPage | null>(null);
  readonly reactions = signal<ReactionOption[]>([]);
  readonly loading = signal(true);
  readonly failure = signal<'filters' | 'unavailable' | null>(null);
  readonly advancedOpen = signal(false);

  constructor() {
    combineLatest([this.route.queryParams, this.refresh.pipe(startWith(undefined))]).pipe(
      switchMap(([params]) => {
        this.query.set(params);
        this.draft.set(draftFrom(params));
        if (['genre', 'director', 'minCount', 'maxCount', 'minRating', 'maxRating', 'unrated'].some(key => params[key])) {
          this.advancedOpen.set(true);
        }
        this.loading.set(true);
        this.failure.set(null);
        this.data.set(null);
        if (this.seenQuery) this.resultsTitle()?.nativeElement.focus({ preventScroll: true });
        this.seenQuery = true;
        return this.http.get<HistoryPage>('/api/frontend/history', { params: new HttpParams({ fromObject: params }) }).pipe(
          timeout(15_000),
          catchError((error: HttpErrorResponse) => {
            this.failure.set(error.status === 400 ? 'filters' : 'unavailable');
            // Validation responses also supply the Java reaction choices so an invalid URL can be corrected.
            if (Array.isArray(error.error?.reactions)) this.reactions.set(error.error.reactions);
            return of(null);
          }),
        );
      }),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe(data => {
      this.data.set(data);
      if (data) this.reactions.set(data.reactions);
      this.loading.set(false);
    });
  }

  edit(event: Event): void {
    const input = event.target;
    if (!(input instanceof HTMLInputElement || input instanceof HTMLSelectElement)) return;
    const key = fields.find(field => field === input.name);
    if (key) this.draft.update(draft => ({ ...draft, [key]: input instanceof HTMLInputElement && input.type === 'checkbox'
      ? (input.checked ? 'true' : '') : input.value }));
  }

  apply(event: Event): void {
    event.preventDefault();
    const params: Params = {};
    for (const [key, value] of new FormData(event.target as HTMLFormElement)) {
      if (typeof value === 'string' && value !== '') params[key] = value;
    }
    // Submitting identical filters still refreshes data after edits in the classical interface.
    const current = this.query();
    if (Object.keys(params).length === Object.keys(current).length
        && Object.entries(params).every(([key, value]) => current[key] === value)) {
      this.reload();
    } else {
      void this.router.navigate([], { relativeTo: this.route, queryParams: params });
    }
  }

  reload(): void { if (!this.loading()) this.refresh.next(); }

  resetDraft(): void { this.draft.set(draftFrom({})); this.advancedOpen.set(false); }

  pageParams(page: number): Params { return { ...this.query(), page }; }

  classicUrl(): string {
    const search = new HttpParams({ fromObject: this.query() }).toString();
    return '/history' + (search ? '?' + search : '');
  }

  hasFilters(): boolean {
    return fields.some(key => key !== 'sort' && (key === 'unrated'
      ? ['true', 'on', 'yes', '1'].includes(String(this.query()[key]).toLowerCase()) : !!this.query()[key]));
  }

  unratedChecked(): boolean { return ['true', 'on', 'yes', '1'].includes(this.draft().unrated.toLowerCase()); }

  customRating(field: 'minRating' | 'maxRating'): boolean {
    const value = this.draft()[field];
    return !!value && !this.reactions().some(reaction => (field === 'minRating' ? reaction.minimumScore : reaction.score) === value);
  }

  setAdvanced(event: Event): void { this.advancedOpen.set((event.target as HTMLDetailsElement).open); }
}
