import { FilmFrameComponent } from './film-frame.component';
import { CinemaCameraComponent } from './cinema-camera.component';
import { Component, computed, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { DatePipe, DecimalPipe, NgTemplateOutlet, registerLocaleData } from '@angular/common';
import localePt from '@angular/common/locales/pt';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Params, RouterLink } from '@angular/router';
import { catchError, combineLatest, of, startWith, Subject, switchMap, timeout } from 'rxjs';
import { IconComponent } from './icon.component';
import { Recommendations } from './recommendations';
import { FilmReelComponent, ReelItem } from './film-reel.component';

registerLocaleData(localePt);

@Component({
  selector: 'app-recommendations',
  imports: [DatePipe, DecimalPipe, NgTemplateOutlet, RouterLink, IconComponent, FilmReelComponent, CinemaCameraComponent, FilmFrameComponent],
  templateUrl: './recommendations.component.html',
})
export class RecommendationsComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  private readonly refresh = new Subject<void>();
  private seenQuery = false;
  readonly rewatch = this.route.snapshot.data['rewatch'] === true;
  readonly resultsTitle = viewChild<ElementRef<HTMLHeadingElement>>('resultsTitle');
  readonly query = signal<Params>({});
  readonly data = signal<Recommendations | null>(null);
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
        this.query.set(params);
        this.loading.set(true);
        this.failure.set(null);
        this.data.set(null);
        this.spotlightIndex.set(0);
        this.galleryHovered.set(false);
        this.galleryFocused.set(false);
        if (this.seenQuery) this.resultsTitle()?.nativeElement.focus({ preventScroll: true });
        this.seenQuery = true;
        return this.http.get<Recommendations>('/api/frontend/recommendations' + (this.rewatch ? '/rewatch' : ''), {
          params: this.rewatch ? new HttpParams({ fromObject: params }) : new HttpParams(),
        }).pipe(
          timeout(15_000),
          catchError((error: HttpErrorResponse) => {
            this.failure.set(error.status === 400 ? 'page' : 'unavailable');
            return of(null);
          }),
        );
      }),
      takeUntilDestroyed(this.destroyRef),
    ).subscribe(data => { this.data.set(data); this.loading.set(false); });
  }

  selectSpotlight(index: number): void {
    const previous = this.spotlightIndex(), count = this.data()?.items.length ?? 1;
    this.spotlightDirection.set(index === (previous + 1) % count || index > previous ? 1 : -1);
    this.spotlightIndex.set(index);
  }

  reload(): void { if (!this.loading()) this.refresh.next(); }

  leaveGalleryFocus(event: FocusEvent): void {
    if (!(event.currentTarget as HTMLElement).contains(event.relatedTarget as Node | null)) this.galleryFocused.set(false);
  }

}
