import { TrailerComponent } from './trailer.component';
import { SynopsisComponent } from './synopsis.component';
import { FilmFrameComponent } from './film-frame.component';
import { CinemaCameraComponent } from './cinema-camera.component';
import { afterNextRender, Component, computed, DestroyRef, ElementRef, inject, Injector, signal, viewChild, viewChildren } from '@angular/core';
import { DatePipe, DecimalPipe, NgTemplateOutlet, registerLocaleData } from '@angular/common';
import localePt from '@angular/common/locales/pt';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { catchError, combineLatest, map, of, startWith, Subject, switchMap, timeout } from 'rxjs';
import { IconComponent } from './icon.component';
import { Recommendations } from './recommendations';
import { ReleaseYearNoteComponent } from './release-year-note.component';
import { FilmReelComponent, ReelItem } from './film-reel.component';

registerLocaleData(localePt);
const pageSize = 25;

@Component({
  selector: 'app-recommendations',
  imports: [TrailerComponent, SynopsisComponent, DatePipe, DecimalPipe, NgTemplateOutlet, RouterLink, IconComponent, FilmReelComponent, CinemaCameraComponent, FilmFrameComponent, ReleaseYearNoteComponent],
  templateUrl: './recommendations.component.html',
})
export class RecommendationsComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly injector = inject(Injector);
  private readonly filmLinks = viewChildren<ElementRef<HTMLAnchorElement>>('filmLink');
  private readonly reel = viewChild(FilmReelComponent);
  private readonly refresh = new Subject<void>();
  private seenQuery = false;
  readonly trailerOpen = signal(false);
  readonly rewatch = this.route.snapshot.data['rewatch'] === true;
  readonly resultsTitle = viewChild<ElementRef<HTMLHeadingElement>>('resultsTitle');
  readonly destination = this.rewatch ? '/recommendations/rewatch' : '/recommendations';
  readonly data = signal<Recommendations | null>(null);
  readonly offset = computed(() => (this.data()?.number ?? 0) * pageSize);
  readonly pageCount = computed(() => Math.ceil((this.data()?.total ?? 0) / pageSize));
  readonly expanded = signal(new Set<string>());
  readonly loading = signal(true);
  readonly failure = signal<'page' | 'unavailable' | null>(null);
  readonly spotlightIndex = signal(0);
  readonly spotlightDirection = signal(1);
  readonly galleryHovered = signal(false);
  readonly galleryFocused = signal(false);
  readonly spotlight = computed(() => this.data()?.items[this.spotlightIndex()] ?? null);
  readonly reelItems = computed<ReelItem[]>(() => (this.data()?.items ?? []).map(film => ({
    id: film.id, title: film.title, year: film.metadata.year, route: ['/catalog', film.id],
    detail: film.id, ...(this.rewatch ? { ratingLabel: film.ratingLabel } : {}),
  })));

  constructor() {
    combineLatest([this.route.queryParams, this.refresh.pipe(startWith(undefined))]).pipe(
      switchMap(([params]) => {
        const nav = this.router.currentNavigation();
        const info = nav?.extras.info;
        const step = info === 'reel-previous' ? -1 : info === 'reel-next' ? 1 : 0;
        const returning = nav?.trigger === 'popstate' || info === 'return-to-film';
        const origin = returning ? nav?.previousNavigation?.finalUrl?.root.children['primary']?.segments[1]?.path : undefined;
        const focusList = !this.rewatch && !!nav && this.seenQuery;
        this.loading.set(true);
        this.failure.set(null);
        this.data.set(null);
        this.expanded.set(new Set());
        this.spotlightIndex.set(0);
        this.galleryHovered.set(false);
        this.galleryFocused.set(false);
        if (this.seenQuery) this.resultsTitle()?.nativeElement.focus({ preventScroll: true });
        this.seenQuery = true;
        return this.http.get<Recommendations>('/api/frontend' + this.destination, {
          params: params['page'] == null ? new HttpParams() : new HttpParams().set('page', params['page']),
        }).pipe(
          timeout(15_000),
          catchError((error: HttpErrorResponse) => {
            this.failure.set(error.status === 400 ? 'page' : 'unavailable');
            return of(null);
          }),
          map(data => ({ data, step, origin, focusList })),
        );
      }),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe(({ data, step, origin, focusList }) => {
      this.data.set(data);
      this.loading.set(false);
      if (!data?.items.length) return;
      const index = origin ? data.items.findIndex(film => film.id === origin || film.localId === origin) : -1;
      this.spotlightIndex.set(step === -1 ? data.items.length - 1 : Math.max(0, index));
      if (step || focusList || index >= 0) afterNextRender(() => {
        if (this.data() !== data) return;
        if (step === -1 || step === 1) this.reel()?.focusMove(step);
        else this.focusFilm(Math.max(0, index));
      }, { injector: this.injector });
    });
  }

  selectSpotlight(index: number): void {
    const previous = this.spotlightIndex(), count = this.data()?.items.length ?? 1;
    this.spotlightDirection.set(index === (previous + 1) % count || index > previous ? 1 : -1);
    this.spotlightIndex.set(index);
  }

  reload(): void { if (!this.loading()) this.refresh.next(); }

  focusFilm(index: number): void {
    this.filmLinks()[index]?.nativeElement.focus();
  }

  movePage(step: -1 | 1): void {
    const count = this.pageCount(), report = this.data();
    if (!report || count < 2) return;
    const page = (report.number + step + count) % count;
    void this.router.navigate([this.destination], {
      queryParams: { page }, scroll: 'manual', info: step < 0 ? 'reel-previous' : 'reel-next',
    });
  }

  toggleDetails(id: string, open: boolean): void {
    const expanded = new Set(this.expanded());
    if (open) expanded.add(id);
    else expanded.delete(id);
    this.expanded.set(expanded);
  }

  leaveGalleryFocus(event: FocusEvent): void {
    if (!(event.currentTarget as HTMLElement).contains(event.relatedTarget as Node | null)) this.galleryFocused.set(false);
  }

}
