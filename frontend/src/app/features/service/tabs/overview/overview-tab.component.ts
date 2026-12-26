import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ServiceStore } from '../../data/service.store';
import { DetailsPanelComponent } from './details-panel.component';
import { ResourcesPanelComponent } from './resources-panel.component';
import { StatusAdviceComponent } from './status-advice.component';

@Component({
  selector: 'app-overview-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DetailsPanelComponent, ResourcesPanelComponent, StatusAdviceComponent],
  template: `
    <app-status-advice />
    @if (store.service(); as service) {
      <div class="svc-panel-grid">
        <app-resources-panel [service]="service" />
        <app-details-panel [service]="service" />
      </div>
    }
  `
})
export class OverviewTabComponent {
  protected readonly store = inject(ServiceStore);
}
