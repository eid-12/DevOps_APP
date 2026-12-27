import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { Deployment } from '@core/models';
import { ModalComponent } from '@shared/ui/modal.component';

@Component({
  selector: 'app-rollback-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, ModalComponent],
  template: `
    <app-modal heading="Rollback deployment" (closed)="cancelled.emit()">
      <p class="modal-desc">
        Deploys this earlier version again and makes it the live version of <strong>{{ serviceName() }}</strong>.
        The current version keeps running until the new one is up. Your variables, settings and data stay as they are now.
      </p>
      <dl class="rollback-summary panel">
        <div class="rollback-summary-row"><dt>Deployment</dt><dd class="mono">{{ target().id }}</dd></div>
        <div class="rollback-summary-row">
          <dt>Commit or image</dt>
          <dd class="mono">{{ target().commitSha ? '#' + target().commitSha : target().image || target().imageTag || '—' }}</dd>
        </div>
        <div class="rollback-summary-row"><dt>First deployed</dt><dd>{{ target().startedAt | date: 'medium' }}</dd></div>
        <div class="rollback-summary-row"><dt>Started by</dt><dd>{{ target().triggeredBy }}</dd></div>
      </dl>
      <div class="modal-actions u-mt-16">
        <button type="button" class="btn btn-ghost" (click)="cancelled.emit()">Cancel</button>
        <button type="button" class="btn btn-primary" (click)="confirmed.emit()">Confirm rollback</button>
      </div>
    </app-modal>
  `
})
export class RollbackDialogComponent {
  readonly target = input.required<Deployment>();
  readonly serviceName = input.required<string>();
  readonly confirmed = output<void>();
  readonly cancelled = output<void>();
}
