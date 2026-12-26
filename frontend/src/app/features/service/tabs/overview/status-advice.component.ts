import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthService } from '@core/auth.service';
import { ServiceStore } from '../../data/service.store';
import { statusAdvice } from '../../data/status-advice';

/** Explains a service that is not running and offers the next step. Shows nothing while it runs. */
@Component({
  selector: 'app-status-advice',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink],
  template: `
    @if (advice(); as advice) {
      <section class="panel svc-panel status-feedback" [attr.data-tone]="advice.tone">
        <h3>{{ advice.title }}</h3>
        <p>{{ advice.body }}</p>
        @if (advice.detail) {
          <p class="status-feedback-detail">{{ advice.detail }}</p>
        }
        <div class="status-feedback-actions">
          @if (advice.deployLabel) {
            <button type="button" class="btn btn-primary btn-sm" (click)="store.deploy()" [disabled]="!store.canDeploy()">
              {{ advice.deployLabel }}
            </button>
          }
          @if (advice.connectGitHub) {
            <a routerLink="/account" fragment="github-connect" class="btn btn-primary btn-sm">Connect GitHub</a>
          }
          <button type="button" class="btn btn-ghost btn-sm" (click)="store.openTab(advice.seeAlso)">
            {{ advice.seeAlso === 'logs' ? 'View logs' : 'View deployments' }}
          </button>
        </div>
      </section>
    }
  `
})
export class StatusAdviceComponent {
  protected readonly store = inject(ServiceStore);
  private readonly auth = inject(AuthService);

  protected readonly advice = computed(() => {
    const service = this.store.service();
    return service && statusAdvice(service, this.store.deployments().at(0), this.auth.isGitHubConnected());
  });
}
