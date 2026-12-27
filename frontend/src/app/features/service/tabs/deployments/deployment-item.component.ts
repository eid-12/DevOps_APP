import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { deployFailureReason } from '@core/friendly-error';
import { Deployment, DeploymentStatus, ServiceSourceType } from '@core/models';
import { DeployProgressComponent } from '@shared/ui/deploy-progress.component';
import { deployProgress } from '@shared/deployment-progress';
import { localTime } from '@shared/log-time';

const LABELS: Record<DeploymentStatus, string> = {
  QUEUED: 'Queued',
  BUILDING: 'Building',
  DEPLOYING: 'Deploying',
  SUCCESS: 'Success',
  FAILED: 'Failed',
  CANCELLED: 'Cancelled'
};
const LOG_LINES = 80;

/** One deployment: what it deployed, how it went, and what can be done with it. */
@Component({
  selector: 'app-deployment-item',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DeployProgressComponent],
  template: `
    <article class="dep-item" [class.is-live]="live()" [class.is-active]="active()" [class.is-failed]="failed()">
      <div class="dep-item-main">
        <div class="dep-item-left">
          <span class="dep-status dep-{{ deployment().status.toLowerCase() }}">{{ label() }}</span>
          @if (live()) { <span class="pill pill-green dep-live-pill">Live</span> }
          @if (deployment().rollbackOf) { <span class="pill pill-indigo dep-live-pill">Rollback</span> }
          @if (failure(); as reason) { <p class="dep-error muted">{{ reason }}</p> }
          <span class="dep-id mono">{{ deployment().id }}</span>
          <span class="dep-when">{{ deployment().triggeredBy }} · {{ deployment().startedAt | date: 'short' }}</span>
          @if (deployment().commitSha; as commit) { <span class="mono dep-chip">#{{ commit }}</span> }
          @if (deployment().image || deployment().imageTag; as tag) { <span class="mono dep-chip">{{ tag }}</span> }
        </div>
        <div class="dep-item-actions">
          @if (active()) {
            <button type="button" class="btn btn-ghost btn-sm" (click)="cancel.emit()" [disabled]="!canManage()">Cancel</button>
          }
          @if (live()) {
            <button type="button" class="btn btn-ghost btn-sm" (click)="redeploy.emit()" [disabled]="!canDeploy()">Redeploy</button>
          } @else if (deployment().status === 'SUCCESS' && canDeploy()) {
            <button type="button" class="btn btn-ghost btn-sm" (click)="rollback.emit()">Rollback</button>
          }
        </div>
      </div>

      @if (active() || (newest() && failed())) {
        <app-deploy-progress class="dep-item-progress" [progress]="progress()" />
      }
      @if (log(); as log) {
        <pre class="dep-logs">{{ log }}</pre>
      }
    </article>
  `
})
export class DeploymentItemComponent {
  readonly deployment = input.required<Deployment>();
  readonly source = input.required<ServiceSourceType>();
  /** The one that serves traffic. */
  readonly live = input.required<boolean>();
  /** The one under way. */
  readonly active = input.required<boolean>();
  readonly newest = input.required<boolean>();
  readonly canManage = input.required<boolean>();
  readonly canDeploy = input.required<boolean>();

  readonly cancel = output<void>();
  readonly redeploy = output<void>();
  readonly rollback = output<void>();

  protected readonly label = computed(() => LABELS[this.deployment().status]);
  protected readonly failed = computed(() => this.deployment().status === 'FAILED');
  protected readonly failure = computed(() => this.failed() && deployFailureReason(this.deployment().errorMessage));
  protected readonly progress = computed(() => deployProgress(this.deployment(), this.source()));
  protected readonly log = computed(() =>
    (this.deployment().logs ?? '').split(/\r?\n/).map(line => line.trim()).filter(Boolean).slice(-LOG_LINES).map(localTime).join('\n'));
}
