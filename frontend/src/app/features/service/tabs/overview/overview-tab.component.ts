import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ServiceStore } from '../../data/service.store';
import { DetailsPanelComponent } from './details-panel.component';
import { PreviewBannerComponent } from './preview-banner.component';
import { PreviewsPanelComponent } from './previews-panel.component';
import { ResourcesPanelComponent } from './resources-panel.component';
import { StatusAdviceComponent } from './status-advice.component';

@Component({
  selector: 'app-overview-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DetailsPanelComponent, PreviewBannerComponent, PreviewsPanelComponent, ResourcesPanelComponent, StatusAdviceComponent],
  template: `
    <app-status-advice />
    @if (store.service(); as service) {
      @if (service.previewOf) { <app-preview-banner [service]="service" /> }
      <div class="svc-panel-grid">
        <app-resources-panel [service]="service" />
        <app-details-panel [service]="service" />
      </div>
      @if (service.sourceType === 'GITHUB' && !service.previewOf) { <app-previews-panel [service]="service" /> }
    }
  `
})
export class OverviewTabComponent {
  protected readonly store = inject(ServiceStore);
}
