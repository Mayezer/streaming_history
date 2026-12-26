import { Component, DestroyRef, ElementRef, inject, signal, viewChild } from '@angular/core';
import { DatePipe, DecimalPipe, registerLocaleData } from '@angular/common';
import localePt from '@angular/common/locales/pt';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Params, RouterLink } from '@angular/router';
import { catchError, combineLatest, of, startWith, Subject, switchMap, timeout } from 'rxjs';
import { IconComponent } from './icon.component';
import { Recommendations } from './recommendations';

registerLocaleData(localePt);

@Component({
  selector: 'app-recommendations',
  imports: [DatePipe, DecimalPipe, RouterLink, IconComponent],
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

  constructor() {
    combineLatest([this.route.queryParams, this.refresh.pipe(startWith(undefined))]).pipe(
      switchMap(([params]) => {
        this.query.set(params);
        this.loading.set(true);
        this.failure.set(null);
        this.data.set(null);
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

  reload(): void { if (!this.loading()) this.refresh.next(); }

  classicUrl(): string {
    const search = this.rewatch ? new HttpParams({ fromObject: this.query() }).toString() : '';
    return '/recommendations' + (this.rewatch ? '/rewatch' : '') + (search ? '?' + search : '');
  }
}
