import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { PlanService } from '@core/plan.service';

/** What the account uses, in one line above its projects. */
@Component({
  selector: 'app-usage-totals',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink],
  template: `
    @if (plan.usage(); as usage) {
      <div class="totals panel">
        <div class="total"><span>Services</span><strong>{{ usage.services }}</strong></div>
        <div class="total" [class.over]="usage.memoryMbUsed > usage.memoryMbLimit">
          <span>Memory</span><strong>{{ usage.memoryMbUsed }} of {{ usage.memoryMbLimit }} MB</strong>
        </div>
        <div class="total"><span>Deploys this month</span><strong>{{ usage.deploymentsThisMonth }}</strong></div>
        <a routerLink="/billing" class="btn btn-ghost btn-sm">View usage</a>
      </div>
      @if (plan.isOverLimits()) {
        <div class="pill pill-red notice">
          You are over the limits of your plan. Reduce the memory, CPU or storage of a service before adding more.
          <a routerLink="/billing" class="link-inline">Usage</a>
        </div>
      }
    }
  `
})
export class UsageTotalsComponent {
  protected readonly plan = inject(PlanService);
}
