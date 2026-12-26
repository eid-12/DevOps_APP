import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { Service } from '@core/models';
import { RUNTIMES } from '@shared/runtimes';
import { SOURCE_LABELS, publicHost, sourceSummary } from '@shared/service-info';
import { CopyButtonComponent } from '@shared/ui/copy-button.component';
import { DatabaseConnectionComponent } from './database-connection.component';

@Component({
  selector: 'app-details-panel',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [CopyButtonComponent, DatabaseConnectionComponent, DatePipe],
  template: `
    <section class="panel svc-panel">
      <h3>Details</h3>
      <dl class="svc-dl">
        <div><dt>Source</dt><dd>{{ sourceLabels[service().sourceType] }}</dd></div>
        @switch (service().sourceType) {
          @case ('GITHUB') { <div><dt>Runtime</dt><dd>{{ runtimes[service().runtime].label }}</dd></div> }
          @case ('DOCKER') { <div><dt>Image</dt><dd>{{ summary() }}</dd></div> }
          @case ('DATABASE') { <div><dt>Engine</dt><dd>{{ summary() }}</dd></div> }
        }
        <div><dt>Created</dt><dd>{{ service().createdAt | date: 'medium' }}</dd></div>
        @if (service().sourceType !== 'DATABASE') {
          <div>
            <dt>Public URL</dt>
            <dd class="conn-value">
              @if (host(); as host) {
                <a [href]="'https://' + host" target="_blank" rel="noopener">{{ host }}</a>
                <app-copy-button [text]="'https://' + host" label="Copy public URL" />
              } @else {
                <span class="muted">Assigned on the first deploy</span>
              }
            </dd>
          </div>
        }
        <div><dt>Latest deploy</dt><dd class="mono">{{ service().latestDeploymentId || '—' }}</dd></div>
      </dl>

      @if (service().sourceType === 'DATABASE') {
        <app-database-connection [serviceId]="service().id" />
      }
    </section>
  `
})
export class DetailsPanelComponent {
  readonly service = input.required<Service>();

  protected readonly sourceLabels = SOURCE_LABELS;
  protected readonly runtimes = RUNTIMES;
  protected readonly host = computed(() => publicHost(this.service()));
  protected readonly summary = computed(() => sourceSummary(this.service()));
}
