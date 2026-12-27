import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, afterNextRender, computed, inject, signal } from '@angular/core';
import { catchError, of, timeout } from 'rxjs';
import { PublicLocaleService } from '@core/public-locale.service';
import { environment } from '@env/environment';

interface PlatformStatus {
  online: boolean;
  activeContainers: number;
  totalContainers: number;
  stacks: number;
  images: number;
  volumes: number;
}

const OFFLINE: PlatformStatus = { online: false, activeContainers: 0, totalContainers: 0, stacks: 0, images: 0, volumes: 0 };
const PATIENCE_MS = 10_000;

/** Whether the platform is up and how much runs on it right now. */
@Component({
  selector: 'app-platform-status',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="readings">
      <div class="container readings-inner">
        <div class="readings-state" role="status" aria-live="polite"><strong>{{ headline() }}</strong><span class="muted">{{ detail() }}</span></div>
        @for (reading of readings(); track reading.label) {
          <dl class="reading"><dt>{{ reading.label }}</dt><dd>{{ reading.value }}</dd></dl>
        }
        <button type="button" class="btn btn-ghost btn-sm" (click)="load()" [disabled]="loading()">{{ loading() ? copy().refreshing : copy().refresh }}</button>
      </div>
    </section>
  `
})
export class PlatformStatusComponent {
  protected readonly copy = inject(PublicLocaleService).copy;
  private readonly http = inject(HttpClient);

  protected readonly loading = signal(true);
  private readonly status = signal<PlatformStatus | null>(null);

  protected readonly headline = computed(() => {
    const status = this.status();
    if (!status) return this.copy().checking;
    return status.online ? this.copy().online : this.copy().offline;
  });
  protected readonly detail = computed(() => {
    const status = this.status();
    if (!status) return this.copy().moment;
    return status.online
      ? this.copy().runningCount.replace('{count}', String(status.activeContainers))
      : this.copy().keepRunning;
  });
  protected readonly readings = computed(() => {
    const status = this.status();
    const labels = this.copy().statLabels;
    const show = (value: (status: PlatformStatus) => unknown, unknown = '—') => (status?.online ? String(value(status)) : unknown);
    return [
      { label: labels.containers, value: show(s => `${s.activeContainers} / ${s.totalContainers || s.activeContainers}`, '— / —') },
      { label: labels.stacks, value: show(s => s.stacks) },
      { label: labels.images, value: show(s => s.images) },
      { label: labels.volumes, value: show(s => s.volumes) }
    ];
  });

  constructor() {
    afterNextRender(() => this.load());
  }

  protected load(): void {
    this.loading.set(true);
    this.http.get<PlatformStatus>(`${environment.apiBaseUrl || '/api'}/public/platform-status`)
      .pipe(timeout(PATIENCE_MS), catchError(() => of(OFFLINE)))
      .subscribe(status => {
        this.status.set(status);
        this.loading.set(false);
      });
  }
}
