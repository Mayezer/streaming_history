import { Component, DestroyRef, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe, DecimalPipe, registerLocaleData } from '@angular/common';
import localePt from '@angular/common/locales/pt';
import { timeout } from 'rxjs';
import { RouterLink } from '@angular/router';
import { IconComponent } from './icon.component';
import { Overview } from './overview';

registerLocaleData(localePt);

@Component({
  selector: 'app-dashboard',
  imports: [IconComponent, DatePipe, DecimalPipe, RouterLink],
  templateUrl: './dashboard.component.html',
})
export class DashboardComponent {
  private readonly http = inject(HttpClient);
  private readonly destroyRef = inject(DestroyRef);
  readonly overview = signal<Overview | null>(null);
  readonly loading = signal(false);
  readonly failed = signal(false);

  constructor() { this.reload(); }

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
