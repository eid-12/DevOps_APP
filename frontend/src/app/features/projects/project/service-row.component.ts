import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Service } from '@core/models';
import { deployProgress } from '@shared/deployment-progress';
import { RUNTIMES } from '@shared/runtimes';
import { publicHost, sourceSummary } from '@shared/service-info';
import { DeployProgressComponent } from '@shared/ui/deploy-progress.component';
import { ServiceStateComponent } from '@shared/ui/service-state.component';
import { SourceMarkComponent } from '@shared/ui/source-mark.component';
import { ProjectStore, isDeploying } from './project.store';

/** One service of the project: its state, its address and the quick actions. */
@Component({
  selector: 'app-service-row',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DeployProgressComponent, RouterLink, ServiceStateComponent, SourceMarkComponent],
  template: `
    <article class="service" (click)="open()">
      <div>
        <div class="service-head">
          <app-source-mark [type]="service().sourceType" />
          <a class="service-name" [routerLink]="link()" (click)="$event.stopPropagation()">{{ service().name }}</a>
          <app-service-state [service]="service()" />
          @if (service().previewOf) { <span class="pill pill-indigo">Preview</span> }
        </div>
        <div class="service-facts">
          @if (host(); as host) {
            @if (service().status === 'RUNNING') {
              <a class="service-url" [href]="'https://' + host" target="_blank" rel="noopener" (click)="$event.stopPropagation()">{{ host }}</a>
            } @else {
              <!-- Not linked while the service is not running: the address would only show an error page. -->
              <span class="service-url-off" [title]="host + ' answers once the service is running'">{{ whyNotLive() }}</span>
            }
          }
          <span class="mono">{{ summary() }}</span>
          @if (service().sourceType === 'GITHUB') { <span>{{ runtimes[service().runtime].label }}</span> }
        </div>
      </div>

      <div class="service-actions" (click)="$event.stopPropagation()">
        <button type="button" class="btn btn-sm btn-ghost" (click)="open('logs')">Logs</button>
        <button type="button" class="btn btn-sm btn-ghost" (click)="open('terminal')" [disabled]="service().status !== 'RUNNING'">Terminal</button>
        <button type="button" class="btn btn-sm" (click)="store.deploy(service())" [disabled]="locked() || deploying()">
          {{ service().status === 'RUNNING' || deploying() ? 'Redeploy' : 'Deploy' }}
        </button>
        <button
          type="button"
          class="btn btn-sm btn-ghost"
          title="Stop the service, or cancel its deploy"
          (click)="store.stop(service())"
          [disabled]="locked() || (service().status === 'STOPPED' && !deploying())"
        >Stop</button>
        <button type="button" class="btn btn-sm btn-ghost danger" (click)="remove.emit()" [disabled]="!store.canManage()">Delete</button>
      </div>

      @if (progress(); as progress) {
        <app-deploy-progress class="service-deploy" [progress]="progress" (click)="$event.stopPropagation()" />
      }
    </article>
  `
})
export class ServiceRowComponent {
  readonly service = input.required<Service>();
  readonly remove = output<void>();

  protected readonly store = inject(ProjectStore);
  private readonly router = inject(Router);

  protected readonly runtimes = RUNTIMES;
  protected readonly host = computed(() => publicHost(this.service()));
  protected readonly summary = computed(() => sourceSummary(this.service()));
  protected readonly link = computed(() => ['/projects', this.service().projectId, 'services', this.service().id]);
  protected readonly deploying = computed(() => isDeploying(this.service()));
  protected readonly locked = computed(() => !this.store.canManage() || this.store.isBusy(this.service()));
  protected readonly progress = computed(() => {
    const { status, sourceType } = this.service();
    return status === 'BUILDING' || status === 'DEPLOYING' ? deployProgress({ status }, sourceType) : null;
  });
  protected readonly whyNotLive = computed(() => {
    switch (this.service().status) {
      case 'FAILED':
      case 'CRASHED':
        return 'Not live: open the service to see why';
      case 'STOPPED':
        return 'Stopped: not serving';
      default:
        return 'Goes live after the deploy';
    }
  });

  protected open(tab?: 'logs' | 'terminal'): void {
    void this.router.navigate(this.link(), tab ? { queryParams: { tab } } : undefined);
  }
}
