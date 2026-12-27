import { ChangeDetectionStrategy, Component, OnInit, computed, effect, inject, input } from '@angular/core';
import { Title } from '@angular/platform-browser';
import { RouterLink } from '@angular/router';
import { AuthService } from '@core/auth.service';
import { CurrentTabInViewDirective } from '@shared/directives/current-tab-in-view.directive';
import { STATUS_LABELS } from '@shared/service-info';
import { NoticeComponent } from '@shared/ui/notice.component';
import { SERVICE_TABS } from './data/service-tab';
import { ServiceStore } from './data/service.store';
import { SettingsForm } from './data/settings-form';
import { TerminalSession } from './data/terminal-session';
import { VariablesDraft } from './data/variables-draft';
import { ServiceHeaderComponent } from './service-header.component';
import { BackupsTabComponent } from './tabs/backups/backups-tab.component';
import { DeploymentsTabComponent } from './tabs/deployments/deployments-tab.component';
import { LogsTabComponent } from './tabs/logs-tab.component';
import { MetricsTabComponent } from './tabs/metrics-tab.component';
import { NetworkTabComponent } from './tabs/network/network-tab.component';
import { OverviewTabComponent } from './tabs/overview/overview-tab.component';
import { SettingsTabComponent } from './tabs/settings/settings-tab.component';
import { TerminalTabComponent } from './tabs/terminal-tab.component';
import { VariablesTabComponent } from './tabs/variables-tab.component';

/** One service: header, notices and the open tab. The tabs read and change it through {@link ServiceStore}. */
@Component({
  selector: 'app-service-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [ServiceStore, SettingsForm, TerminalSession, VariablesDraft],
  imports: [
    BackupsTabComponent,
    CurrentTabInViewDirective,
    DeploymentsTabComponent,
    LogsTabComponent,
    MetricsTabComponent,
    NetworkTabComponent,
    NoticeComponent,
    OverviewTabComponent,
    RouterLink,
    ServiceHeaderComponent,
    SettingsTabComponent,
    TerminalTabComponent,
    VariablesTabComponent
  ],
  host: { '(window:beforeunload)': 'warnBeforeClosing($event)' },
  template: `
    <div class="page svc-page">
      <div class="container">
        <app-service-header />

        @if (store.service() && !store.canManage()) {
          <div class="pill pill-red notice field-gap">
            Your account cannot deploy yet. Changes to this service are locked until an admin enables deploys.
          </div>
        }
        <app-notice [(notice)]="store.notice" />

        @if (store.service()) {
          <nav class="svc-tabs" [appCurrentTabInView]="openTab()" aria-label="Service">
            @for (item of tabs; track item.id) {
              <button
                type="button"
                class="svc-tab"
                [class.active]="openTab() === item.id"
                [attr.aria-current]="openTab() === item.id ? 'page' : null"
                (click)="store.openTab(item.id)"
              >{{ item.label }}</button>
            }
          </nav>
          @switch (openTab()) {
            @case ('overview') { <app-overview-tab /> }
            @case ('deployments') { <app-deployments-tab /> }
            @case ('metrics') { <app-metrics-tab /> }
            @case ('logs') { <app-logs-tab /> }
            @case ('terminal') { <app-terminal-tab /> }
            @case ('variables') { <app-variables-tab /> }
            @case ('backups') { <app-backups-tab /> }
            @case ('network') { <app-network-tab /> }
            @case ('settings') { <app-settings-tab /> }
          }
        } @else if (store.loading()) {
          <div class="svc-skeleton" aria-hidden="true">
            <div class="skeleton skeleton-tabs"></div>
            <div class="svc-panel-grid">
              @for (panel of [1, 2]; track panel) {
                <div class="panel skeleton-card">
                  <div class="skeleton skeleton-line w-40"></div>
                  <div class="skeleton skeleton-line"></div>
                  <div class="skeleton skeleton-line w-70"></div>
                </div>
              }
            </div>
          </div>
        } @else {
          <div class="empty panel">
            <p>Service not found.</p>
            <p class="empty-sub">It may have been deleted, or it belongs to another account.</p>
            <a class="btn btn-ghost btn-sm u-mt-10" [routerLink]="['/projects', projectId()]">← Back to project</a>
          </div>
        }
      </div>
    </div>
  `
})
export class ServicePageComponent implements OnInit {
  /** From the address; the tab is unknown or absent for a plain link. */
  readonly projectId = input.required<string>();
  readonly serviceId = input.required<string>();
  readonly tab = input<string>();

  protected readonly store = inject(ServiceStore);
  private readonly title = inject(Title);
  private readonly auth = inject(AuthService);
  private readonly draft = inject(VariablesDraft);

  protected readonly tabs = SERVICE_TABS;
  protected readonly openTab = computed(() => SERVICE_TABS.find(item => item.id === this.tab())?.id ?? 'overview');

  constructor() {
    // The browser tab follows the deploy, so it can be watched from another one.
    effect(() => {
      const service = this.store.service();
      if (service) this.title.setTitle(`${STATUS_LABELS[service.status]} · ${service.name} · CloudBase`);
    });
  }

  ngOnInit(): void {
    this.store.open(this.projectId(), this.serviceId());
  }

  /** Asked by the router before another page opens; another tab of this page keeps the edits. */
  mayLeave(): boolean {
    return !this.hasUnsaved() || confirm('Leave without saving? Your changes to the variables will be lost.');
  }

  protected warnBeforeClosing(event: BeforeUnloadEvent): void {
    if (this.hasUnsaved()) event.preventDefault();
  }

  private hasUnsaved(): boolean {
    return this.draft.dirty() && !!this.store.service() && this.auth.isAuthenticated();
  }
}
