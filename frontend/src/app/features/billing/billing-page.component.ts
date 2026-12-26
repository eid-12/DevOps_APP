import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { PlanInfo } from '@core/models';
import { PlanService } from '@core/plan.service';

interface UsageRow {
  label: string;
  value: string;
  /** Set for what the plan limits. */
  percent?: number;
}

@Component({
  selector: 'app-billing-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink],
  template: `
    <div class="page">
      <div class="container account-wrap">
        <header class="page-top">
          <div>
            <h1 class="page-title">Usage &amp; plan</h1>
            <p class="page-sub">What you use now, and how much you can use</p>
          </div>
          <div class="page-actions">
            <a routerLink="/account" class="btn btn-ghost btn-sm">Account</a>
            <a routerLink="/dashboard" class="btn btn-ghost btn-sm">Projects</a>
          </div>
        </header>

        <div class="billing-grid">
          <section class="panel svc-panel">
            <h3>Plan</h3>
            @if (plan(); as plan) {
              <div class="plan-hero"><strong>{{ plan.name }}</strong><span>{{ plan.priceLabel }}</span></div>
              <ul class="plan-features">
                <li><strong>{{ plan.memoryMbLimit }} MB</strong> memory</li>
                @if (usage(); as usage) { <li><strong>{{ cores(usage.cpuMilliLimit) }}</strong> of CPU</li> }
                <li><strong>{{ plan.storageGbLimit }} GB</strong> storage</li>
                <li>Unlimited projects, services and deploys</li>
                <li>An HTTPS address for every app, and your own domains</li>
                <li>Community support</li>
              </ul>
              <p class="plan-note">Every account is on the Free plan. There is nothing to pay and no upgrade to buy.</p>
            } @else {
              <p class="muted">{{ planFailed() ? 'Could not load plan details. Refresh the page to try again.' : 'Loading plan…' }}</p>
            }
          </section>

          <section class="panel svc-panel">
            <h3>Usage</h3>
            @if (usage()) {
              <div class="billing-usage-list">
                @for (row of rows(); track row.label) {
                  <div class="billing-usage-row">
                    <div><span class="metric-label">{{ row.label }}</span><strong>{{ row.value }}</strong></div>
                    @if (row.percent !== undefined) { <div class="meter"><span [style.width.%]="row.percent"></span></div> }
                  </div>
                }
              </div>
            } @else {
              <p class="muted">{{ usageFailed() ? 'Could not load usage. Refresh the page to try again.' : 'Loading usage…' }}</p>
            }
          </section>
        </div>
      </div>
    </div>
  `
})
export class BillingPageComponent {
  private readonly plans = inject(PlanService);
  protected readonly usage = this.plans.usage;
  protected readonly usageFailed = this.plans.failed;
  protected readonly plan = signal<PlanInfo | null>(null);
  protected readonly planFailed = signal(false);
  protected readonly cores = cores;

  protected readonly rows = computed<UsageRow[]>(() => {
    const usage = this.usage();
    if (!usage) return [];
    return [
      { label: 'Projects', value: `${usage.projects}` },
      { label: 'Services', value: `${usage.services}` },
      { label: 'Memory', value: `${usage.memoryMbUsed} / ${usage.memoryMbLimit} MB`, percent: percent(usage.memoryMbUsed, usage.memoryMbLimit) },
      { label: 'CPU', value: `${usage.cpuMilliUsed / 1000} / ${cores(usage.cpuMilliLimit)}`, percent: percent(usage.cpuMilliUsed, usage.cpuMilliLimit) },
      { label: 'Storage', value: `${usage.storageGbUsed} / ${usage.storageGbLimit} GB`, percent: percent(usage.storageGbUsed, usage.storageGbLimit) },
      { label: 'Deployments this month', value: `${usage.deploymentsThisMonth}` }
    ];
  });

  constructor() {
    this.plans.refresh();
    this.plans.getPlan().subscribe({ next: plan => this.plan.set(plan), error: () => this.planFailed.set(true) });
  }
}

function cores(milli: number): string {
  const count = milli / 1000;
  return `${Number.isInteger(count) ? count : count.toFixed(1)} ${count === 1 ? 'core' : 'cores'}`;
}

function percent(used: number, limit: number): number {
  return Math.min(100, Math.round((used / Math.max(1, limit)) * 100));
}
