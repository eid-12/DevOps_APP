import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { ActionState } from '@shared/action-state';
import { AdminApi, InfrastructureOverview } from './admin-api.service';

/** The state of the server that runs everything, as Portainer reports it. */
@Component({
  selector: 'app-infrastructure-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="metrics-bar">
      <span class="pill" [class]="connected() ? 'pill-emerald pill-dot' : 'pill-red'">
        {{ connected() ? 'Live from Portainer' : overview() || problem() ? 'Portainer offline' : 'Connecting…' }}
      </span>
      <button type="button" class="btn btn-ghost btn-sm" [disabled]="reading.busy()" (click)="refresh()">
        {{ reading.busy() ? 'Refreshing...' : 'Refresh metrics' }}
      </button>
    </div>
    @if (problem()) { <div class="pill pill-red alert-banner u-mb-16" role="alert">{{ problem() }}</div> }

    @if (overview(); as info) {
      <div class="live-bar u-mb-20">
        <span>{{ info.endpointName || 'Host' }}</span>
        @if (info.endpointId) { <span>· Endpoint #{{ info.endpointId }}</span> }
        <span>· CPU: {{ info.hostCpuUsage || '—' }}</span>
        <span>· RAM: {{ info.hostRamUsage || '—' }}</span>
        <span>· Docker {{ info.dockerVersion || '—' }}</span>
      </div>
    }
    <div class="grid grid-4">
      @for (count of counts(); track count.label) {
        <div class="panel stat-card">
          <div class="stat-value">{{ count.value }}</div>
          <div class="stat-label">{{ count.label }}</div>
        </div>
      }
    </div>
    @if (overview(); as info) {
      <div class="panel infra-summary">
        <div class="infra-summary-item">
          <span class="section-label">Connection</span>
          <span class="pill" [class]="connected() ? 'pill-emerald' : 'pill-red'">{{ connected() ? 'Connected' : 'Offline' }}</span>
        </div>
        <div class="infra-summary-item">
          <span class="section-label">Container health</span>
          <div class="infra-summary-tags">
            <span class="pill pill-emerald">{{ info.healthyContainers }} healthy</span>
            @if (info.unhealthyContainers > 0) { <span class="pill pill-red">{{ info.unhealthyContainers }} unhealthy</span> }
            @if (info.totalContainers > info.activeContainers) {
              <span class="pill pill-slate">{{ info.totalContainers - info.activeContainers }} stopped</span>
            }
          </div>
        </div>
      </div>
    }
  `
})
export class InfrastructureTabComponent {
  private readonly admin = inject(AdminApi);
  protected readonly reading = new ActionState();
  protected readonly overview = signal<InfrastructureOverview | null>(null);

  protected readonly connected = computed(() => this.overview()?.portainerStatus.toLowerCase() === 'connected');
  protected readonly problem = computed(() => {
    const overview = this.overview();
    return this.reading.notice()?.text ?? (overview && !this.connected() ? overview.error || 'Portainer is offline' : '');
  });
  protected readonly counts = computed(() => {
    const info = this.overview();
    return [
      { label: 'Active containers', value: info ? `${info.activeContainers} / ${info.totalContainers}` : '—' },
      { label: 'Active stacks', value: info?.stacks ?? '—' },
      { label: 'Docker images', value: info?.images ?? '—' },
      { label: 'Volumes', value: info?.volumes ?? '—' }
    ];
  });

  constructor() {
    this.refresh();
  }

  protected refresh(): void {
    this.reading.run(this.admin.infrastructure(), 'The infrastructure could not be read.', overview => this.overview.set(overview));
  }
}
