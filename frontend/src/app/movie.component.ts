import { TrailerComponent } from './trailer.component';
import { SynopsisComponent } from './synopsis.component';
import { PosterComponent } from './poster.component';
import { Component, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { catchError, combineLatest, of, startWith, Subject, switchMap, timeout } from 'rxjs';
import { MovieDetail } from './movie';
import { IconComponent } from './icon.component';

@Component({
  selector: 'app-movie',
  imports: [TrailerComponent, SynopsisComponent, PosterComponent, DatePipe, DecimalPipe, RouterLink, IconComponent],
  templateUrl: './movie.component.html',
})
export class MovieComponent {
  private readonly http = inject(HttpClient);
  private readonly route = inject(ActivatedRoute);
  private readonly refresh = new Subject<void>();
  readonly resultsTitle = viewChild<ElementRef<HTMLElement>>('resultsTitle');
  readonly data = signal<MovieDetail | null>(null);
  readonly loading = signal(true);
  readonly failure = signal<'invalid' | 'missing' | 'unavailable' | null>(null);
  readonly id = signal('');
  readonly page = signal('0');
  private seen = false;

  constructor() {
    combineLatest([this.route.paramMap, this.route.queryParamMap, this.refresh.pipe(startWith(undefined))]).pipe(
      switchMap(([params, query]) => {
        this.id.set(params.get('id') ?? '');
        this.page.set(query.get('page') ?? '0');
        this.loading.set(true); this.failure.set(null); this.data.set(null);
        if (this.seen) this.resultsTitle()?.nativeElement.focus({ preventScroll: true });
        this.seen = true;
        return this.http.get<MovieDetail>('/api/frontend/movies/' + encodeURIComponent(this.id()), {
          params: new HttpParams().set('page', this.page()),
        }).pipe(timeout(15_000), catchError((error: HttpErrorResponse) => {
          this.failure.set(error.status === 404 ? 'missing' : error.status === 400 ? 'invalid' : 'unavailable');
          return of(null);
        }));
      }), takeUntilDestroyed(inject(DestroyRef)),
    ).subscribe(data => { this.data.set(data); this.loading.set(false); });
  }

  reload(): void { if (!this.loading()) this.refresh.next(); }
}
