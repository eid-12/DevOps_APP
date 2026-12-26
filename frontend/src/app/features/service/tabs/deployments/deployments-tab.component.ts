import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { Deployment } from '@core/models';
import { ServiceStore } from '../../data/service.store';
import { DeploymentItemComponent } from './deployment-item.component';
import { RollbackDialogComponent } from './rollback-dialog.component';

@Component({
  selector: 'app-deployments-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DeploymentItemComponent, RollbackDialogComponent],
  template: `
    @if (store.service(); as service) {
      <section class="panel svc-panel">
        <div class="svc-panel-head">
          <h3>Deployments</h3>
          <button type="button" class="btn btn-primary btn-sm" (click)="store.deploy()" [disabled]="!store.canDeploy()">
            Deploy now
          </button>
        </div>

        <div class="dep-list">
          @for (deployment of store.deployments(); track deployment.id; let newest = $first) {
            <app-deployment-item
              [deployment]="deployment"
              [source]="service.sourceType"
              [live]="deployment.status === 'SUCCESS' && deployment.id === service.latestDeploymentId"
              [active]="deployment.id === store.activeDeployment()?.id"
              [newest]="newest"
              [canManage]="store.canManage()"
              [canDeploy]="store.canDeploy()"
              (cancel)="store.cancel(deployment)"
              (redeploy)="store.deploy()"
              (rollback)="rollbackTarget.set(deployment)"
            />
          } @empty {
            <div class="empty u-pad-empty-sm">
              <p>No deployments yet.</p>
              <p class="empty-sub">Deploy now fetches or builds the image and starts the service.</p>
            </div>
          }
        </div>
        @if (store.hasOlderDeployments()) {
          <button type="button" class="btn btn-ghost btn-sm u-mt-10" (click)="store.loadOlderDeployments()">
            Load older deployments
          </button>
        }
      </section>

      @if (rollbackTarget(); as target) {
        <app-rollback-dialog
          [target]="target"
          [serviceName]="service.name"
          (confirmed)="rollback(target)"
          (cancelled)="rollbackTarget.set(null)"
        />
      }
    }
  `
})
export class DeploymentsTabComponent {
  protected readonly store = inject(ServiceStore);
  protected readonly rollbackTarget = signal<Deployment | null>(null);

  protected rollback(target: Deployment): void {
    this.rollbackTarget.set(null);
    this.store.rollback(target);
  }
}
