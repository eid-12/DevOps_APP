import { DecimalPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { catchError, of } from 'rxjs';
import { Service, ServiceMetrics } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';

const UNAVAILABLE: ServiceMetrics = { available: false };

/** What the service uses now, out of what it may use. */
@Component({
  selector: 'app-resources-panel',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe],
  template: `
    <section class="panel svc-panel">
      <h3>Resources</h3>
      <div class="metric-row">
        <div class="metric">
          <span class="metric-label">CPU</span>
          <strong>
            @if (metrics().available) { {{ metrics().cpuPercent ?? 0 | number: '1.1-1' }}% } @else { — }
            <span class="metric-of">/ {{ service().quota.cpuMilli }}m</span>
          </strong>
          <div class="meter"><span [style.width.%]="cpuShare()"></span></div>
          <small>In use now, out of the limit</small>
        </div>
        <div class="metric">
          <span class="metric-label">Memory</span>
          <strong>
            @if (metrics().available) { {{ metrics().memoryUsageMb ?? 0 | number: '1.0-0' }} MB } @else { — }
            <span class="metric-of">/ {{ service().quota.memoryMb }} MB</span>
          </strong>
          <div class="meter"><span [style.width.%]="memoryShare()"></span></div>
          <small>In use now, out of the limit</small>
        </div>
        <div class="metric">
          <span class="metric-label">Storage</span>
          <strong>{{ service().volume?.sizeGb || service().quota.storageGb }} GB <span class="metric-of">allocated</span></strong>
          <small>
            @if (service().sourceType === 'DATABASE') {
              Your data is kept between deploys
            } @else if (service().volume; as volume) {
              Files in {{ volume.mountPath }} are kept between deploys
            } @else {
              No volume: files are not kept between deploys
            }
          </small>
        </div>
      </div>
    </section>
  `
})
export class ResourcesPanelComponent {
  readonly service = input.required<Service>();

  private readonly api = inject(ProjectsApi);
  /** Read again whenever the service starts or stops. */
  private readonly reading = rxResource({
    params: () => ({ id: this.service().id, status: this.service().status }),
    stream: ({ params }) => this.api.getMetrics(params.id, '1h').pipe(catchError(() => of(UNAVAILABLE)))
  });
  protected readonly metrics = computed(() => this.reading.value() ?? UNAVAILABLE);

  /** 100% of one core is 1000 millicores. */
  protected readonly cpuShare = computed(() =>
    share((this.metrics().cpuPercent ?? 0) * 10, this.service().quota.cpuMilli));
  protected readonly memoryShare = computed(() =>
    share(this.metrics().memoryUsageMb ?? 0, this.service().quota.memoryMb));
}

function share(used: number, limit: number): number {
  return Math.min(100, (used / Math.max(1, limit)) * 100);
}
