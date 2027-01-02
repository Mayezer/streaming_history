import { TrailerComponent } from './trailer.component';
import { SynopsisComponent } from './synopsis.component';
import { CinemaCameraComponent } from './cinema-camera.component';
import { Component, computed, DestroyRef, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, DecimalPipe, registerLocaleData } from '@angular/common';
import localePt from '@angular/common/locales/pt';
import { timeout } from 'rxjs';
import { RouterLink } from '@angular/router';
import { IconComponent } from './icon.component';
import { Overview } from './overview';
import { Recommendations } from './recommendations';
import { FilmReelComponent, ReelItem } from './film-reel.component';

registerLocaleData(localePt);

@Component({
  selector: 'app-dashboard',
  imports: [TrailerComponent, SynopsisComponent, IconComponent, DatePipe, DecimalPipe, RouterLink, FilmReelComponent, CinemaCameraComponent],
  templateUrl: './dashboard.component.html',
})
export class DashboardComponent {
  private readonly http = inject(HttpClient);
  private readonly destroyRef = inject(DestroyRef);
  readonly overview = signal<Overview | null>(null);
  readonly loading = signal(false);
  readonly failed = signal(false);
  readonly suggestions = signal<Recommendations | null>(null);
  readonly suggestionsLoading = signal(false);
  readonly suggestionsFailed = signal(false);
  readonly recentItems = computed<ReelItem[]>(() => (this.overview()?.recent ?? []).map(film => ({
    id: film.id, title: film.title, year: film.year, route: ['/movies', film.id],
    detail: `${film.viewings} sessão(ões)`, ratingLabel: film.ratingLabel, date: film.lastDate,
  })));

  constructor() { this.reload(); this.reloadSuggestions(); }

  reloadSuggestions(): void {
    if (this.suggestionsLoading()) return;
    this.suggestionsLoading.set(true);
    this.suggestionsFailed.set(false);
    this.suggestions.set(null);
    this.http.get<Recommendations>('/api/frontend/recommendations').pipe(timeout(15_000), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: data => { this.suggestions.set(data); this.suggestionsLoading.set(false); },
      error: () => { this.suggestionsFailed.set(true); this.suggestionsLoading.set(false); },
    });
  }

  reload(): void {
    if (this.loading()) return;
    this.loading.set(true);
    this.failed.set(false);
    this.overview.set(null);
    this.http.get<Overview>('/api/frontend/overview').pipe(timeout(15_000), takeUntilDestroyed(this.destroyRef)).subscribe({
      next: data => { this.overview.set(data); this.loading.set(false); },
      error: () => { this.failed.set(true); this.loading.set(false); },
    });
  }
}
