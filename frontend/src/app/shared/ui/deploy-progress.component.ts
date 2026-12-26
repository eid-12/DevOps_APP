import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { DeployProgress } from '../deployment-progress';

/** The steps of a deployment and how far it has come. */
@Component({
  selector: 'app-deploy-progress',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <p class="dep-stage" role="status">{{ progress().text }}</p>
    <div class="deploy-timeline" aria-hidden="true">
      @for (step of progress().steps; track step; let i = $index; let last = $last) {
        <span
          class="deploy-step"
          [class.done]="i < progress().current"
          [class.active]="i === progress().current && !progress().failed"
          [class.failed]="i === progress().current && progress().failed"
        >{{ step }}</span>
        @if (!last) { <span class="deploy-step-sep">→</span> }
      }
    </div>
    <div class="deploy-progress" aria-hidden="true"><span [style.width.%]="progress().percent"></span></div>
  `
})
export class DeployProgressComponent {
  readonly progress = input.required<DeployProgress>();
}
