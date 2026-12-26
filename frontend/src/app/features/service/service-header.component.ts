import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthService } from '@core/auth.service';
import { deployProgress } from '@shared/deployment-progress';
import { sourceSummary } from '@shared/service-info';
import { ServiceStateComponent } from '@shared/ui/service-state.component';
import { SourceMarkComponent } from '@shared/ui/source-mark.component';
import { ServiceStore } from './data/service.store';
import { statusAdvice } from './data/status-advice';

const QUARANTINED = 'CloudBase stopped this service because its network isolation could not be confirmed on the host. '
  + 'It starts again by itself once that is restored; you do not need to do anything.';

/** Name, state and the main actions of the service, above its tabs. */
@Component({
  selector: 'app-service-header',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, ServiceStateComponent, SourceMarkComponent],
  template: `
    <header class="page-top svc-topbar">
      <div>
        <a class="btn btn-ghost btn-sm back-btn" [routerLink]="store.project() ? ['/projects', store.project()?.id] : '/dashboard'">
          ← {{ store.project()?.name ?? 'Projects' }}
        </a>
        <div class="svc-title-row">
          @if (store.service(); as service) {
            <app-source-mark [type]="service.sourceType" />
            <h1 class="page-title">{{ service.name }}</h1>
            <app-service-state [service]="service" />
          } @else {
            <h1 class="page-title">{{ store.loading() ? '…' : 'Service' }}</h1>
          }
        </div>
        @if (situation(); as text) { <p class="svc-status-hint">{{ text }}</p> }
        <p class="page-sub">{{ summary() }}</p>
      </div>

      @if (store.service(); as service) {
        <div class="page-actions svc-actions">
          @if (service.status === 'RUNNING') {
            <button type="button" class="btn btn-sm btn-ghost" (click)="store.restart()" [disabled]="!store.canDeploy()">Restart</button>
          }
          @if (stoppable()) {
            <button type="button" class="btn btn-sm btn-danger-soft" (click)="store.stop()" [disabled]="store.busy() || !store.canManage()">
              {{ store.activeDeployment() ? 'Stop deploy' : 'Stop' }}
            </button>
          }
          <button type="button" class="btn btn-primary btn-sm" (click)="store.deploy()" [disabled]="!store.canDeploy()">
            {{ service.status === 'PENDING' || service.status === 'STOPPED' ? 'Deploy' : 'Redeploy' }}
          </button>
        </div>
      }
    </header>
  `
})
export class ServiceHeaderComponent {
  protected readonly store = inject(ServiceStore);
  private readonly auth = inject(AuthService);

  protected readonly summary = computed(() => {
    const service = this.store.service();
    return service ? sourceSummary(service) : '';
  });
  protected readonly stoppable = computed(() => {
    const status = this.store.service()?.status;
    return !!this.store.activeDeployment() || status === 'RUNNING' || status === 'BUILDING' || status === 'DEPLOYING';
  });

  /** One line on what is going on, when there is something to say. */
  protected readonly situation = computed(() => {
    const service = this.store.service();
    if (!service) return '';
    if (service.quarantined) return QUARANTINED;
    const active = this.store.activeDeployment();
    if (active) return deployProgress(active, service.sourceType).text;
    const latest = this.store.deployments().at(0);
    if (latest?.status === 'FAILED' && service.status === 'RUNNING') {
      return 'Your latest deploy failed, so the previous version is still running. Open Deployments to see why.';
    }
    return statusAdvice(service, latest, this.auth.isGitHubConnected())?.body ?? '';
  });
}
