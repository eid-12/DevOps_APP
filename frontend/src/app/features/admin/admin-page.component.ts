import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CurrentTabInViewDirective } from '@shared/directives/current-tab-in-view.directive';
import { AdminAccountTabComponent } from './admin-account-tab.component';
import { AuditTabComponent } from './audit-tab.component';
import { HostingTabComponent } from './hosting/hosting-tab.component';
import { InfrastructureTabComponent } from './infrastructure-tab.component';
import { UsersTabComponent } from './users/users-tab.component';

const TABS = [
  { id: 'infrastructure', label: 'Infrastructure' },
  { id: 'governance', label: 'User Governance' },
  { id: 'audit', label: 'Audit Trail' },
  { id: 'hosting', label: 'Hosting' },
  { id: 'account', label: 'Account' }
] as const;

/** The platform's own pages. The open tab is part of the address; each tab reads its data when it opens. */
@Component({
  selector: 'app-admin-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    AdminAccountTabComponent,
    AuditTabComponent,
    CurrentTabInViewDirective,
    HostingTabComponent,
    InfrastructureTabComponent,
    RouterLink,
    UsersTabComponent
  ],
  template: `
    <div class="page">
      <div class="container">
        <div class="page-header">
          <div>
            <h1 class="section-title">Admin</h1>
            <p class="section-desc">Users, infrastructure, hosting tokens, and your account.</p>
          </div>
        </div>
        <nav class="tabs" [appCurrentTabInView]="open()" aria-label="Admin sections">
          @for (item of tabs; track item.id) {
            <a
              class="tab"
              routerLink="/admin"
              [queryParams]="{ tab: item.id }"
              [class.active]="open() === item.id"
              [attr.aria-current]="open() === item.id ? 'page' : null"
            >{{ item.label }}</a>
          }
        </nav>
        @switch (open()) {
          @case ('infrastructure') { <app-infrastructure-tab /> }
          @case ('governance') { <app-users-tab /> }
          @case ('audit') { <app-audit-tab /> }
          @case ('hosting') { <app-hosting-tab /> }
          @case ('account') { <app-admin-account-tab /> }
        }
      </div>
    </div>
  `
})
export class AdminPageComponent {
  /** From the address. */
  readonly tab = input<string>();
  protected readonly tabs = TABS;
  protected readonly open = computed(() => TABS.find(tab => tab.id === this.tab())?.id ?? 'infrastructure');
}
