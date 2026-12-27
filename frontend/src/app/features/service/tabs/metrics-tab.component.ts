import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { Observable, Subject, catchError, exhaustMap, filter, finalize, merge, of, startWith, switchMap, timer } from 'rxjs';
import { MetricsRange, MetricsSample, ServiceMetrics } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { ServiceStore } from '../data/service.store';
import { MetricChartComponent } from './metric-chart.component';

const RANGES: MetricsRange[] = ['1h', '6h', '1d', '7d', '30d'];
const POLL_MS = 15_000;
const FAILED: ServiceMetrics = { available: false, error: 'The readings could not be loaded.' };

/** CPU and memory over time, read again while the tab is open. */
@Component({
  selector: 'app-metrics-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MetricChartComponent],
  template: `
    <section class="metrics-section">
      <div class="metrics-toolbar">
        <div class="metrics-ranges" role="group" aria-label="Time shown">
          @for (option of ranges; track option) {
            <button
              type="button"
              class="metrics-range-btn"
              [class.active]="range() === option"
              [attr.aria-pressed]="range() === option"
              (click)="range.set(option)"
            >{{ option }}</button>
          }
        </div>
        <button type="button" class="btn btn-ghost btn-sm" (click)="refresh.next()" [disabled]="loading()">
          {{ loading() ? 'Refreshing…' : 'Refresh' }}
        </button>
      </div>

      @if (samples().length) {
        <div class="metrics-grid">
          <app-metric-chart heading="CPU" tone="cpu" [points]="cpu()" [scale]="100" [format]="percent" />
          <app-metric-chart heading="Memory" tone="mem" [points]="memory()" [scale]="memoryLimit()" [format]="megabytes" />
        </div>
      } @else if (metrics(); as metrics) {
        <div class="panel svc-panel">
          <p class="muted">{{ metrics.error || (store.service()?.status === 'RUNNING'
            ? 'No readings yet. The first ones appear a few minutes after the start.'
            : 'No readings yet. They appear while the service is running.') }}</p>
        </div>
      } @else {
        <div class="metrics-grid" aria-hidden="true">
          @for (chart of [1, 2]; track chart) {
            <article class="panel metrics-card skeleton-card">
              <div class="skeleton skeleton-line w-40"></div>
              <div class="skeleton skeleton-chart"></div>
            </article>
          }
        </div>
      }
    </section>
  `
})
export class MetricsTabComponent {
  private readonly api = inject(ProjectsApi);
  protected readonly store = inject(ServiceStore);

  protected readonly ranges = RANGES;
  protected readonly range = signal<MetricsRange>('1h');
  protected readonly loading = signal(false);
  protected readonly metrics = signal<ServiceMetrics | null>(null);
  protected readonly refresh = new Subject<void>();

  protected readonly samples = computed(() => samplesOf(this.metrics()));
  protected readonly cpu = computed(() => this.samples().map(s => ({ t: s.t, value: s.cpuPercent })));
  protected readonly memory = computed(() => this.samples().map(s => ({ t: s.t, value: s.memoryUsageMb })));
  protected readonly memoryLimit = computed(() =>
    this.metrics()?.memoryLimitMb ?? this.store.service()?.quota.memoryMb ?? 0);

  protected readonly percent = (value: number) => `${value.toFixed(1)}%`;
  protected readonly megabytes = (value: number) => `${Math.round(value)} MB`;

  constructor() {
    const lookAgain = merge(this.refresh, timer(POLL_MS, POLL_MS).pipe(filter(() => !document.hidden)));
    toObservable(this.range).pipe(
      switchMap(range => lookAgain.pipe(startWith(null), exhaustMap(() => this.read(range)))),
      takeUntilDestroyed()
    ).subscribe(metrics => this.metrics.set(metrics));
  }

  private read(range: MetricsRange): Observable<ServiceMetrics> {
    this.loading.set(true);
    return this.api.getMetrics(this.store.service()?.id ?? '', range).pipe(
      catchError(() => of(FAILED)),
      finalize(() => this.loading.set(false))
    );
  }
}

/** The recorded readings, or the one of right now while none are recorded yet. */
function samplesOf(metrics: ServiceMetrics | null): MetricsSample[] {
  if (metrics?.history?.length) return metrics.history;
  if (!metrics?.available) return [];
  return [{ t: Date.now(), cpuPercent: metrics.cpuPercent ?? 0, memoryUsageMb: metrics.memoryUsageMb ?? 0 }];
}
