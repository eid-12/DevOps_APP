import { ChangeDetectionStrategy, Component, model } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { SelectComponent, SelectOption } from '@shared/ui/select.component';
import { DEPLOY_OPTIONS, EMAIL_OPTIONS, ROLE_OPTIONS, STATUS_OPTIONS, UserFilter } from './user-filter';

const PAGE_SIZES: SelectOption[] = ['5', '10', '25', '50'].map(size => ({ label: size, value: size, icon: 'pi pi-list' }));

@Component({
  selector: 'app-user-filters',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, SelectComponent],
  template: `
    <div class="panel u-pad-panel-sm u-mb-16">
      <div class="grid grid-4 admin-filters">
        <div class="field">
          <label for="user-search">Search Users</label>
          <input id="user-search" placeholder="Name or email" [ngModel]="filter().search" (ngModelChange)="change({ search: $event })" />
        </div>
        <div class="field">
          <span class="field-label">Role</span>
          <app-select label="Role" [options]="roles" [value]="filter().role" (valueChange)="change({ role: $event })" />
        </div>
        <div class="field">
          <span class="field-label">Account Status</span>
          <app-select label="Account status" [options]="statuses" [value]="filter().status" (valueChange)="change({ status: $event })" />
        </div>
        <div class="field">
          <span class="field-label">Deployment</span>
          <app-select label="Deployment" [options]="deploys" [value]="filter().deploy" (valueChange)="change({ deploy: $event })" />
        </div>
        <div class="field">
          <span class="field-label">Email</span>
          <app-select label="Email" [options]="emails" [value]="filter().email" (valueChange)="change({ email: $event })" />
        </div>
        <div class="field">
          <span class="field-label">Items per page</span>
          <app-select label="Items per page" [options]="pageSizes" [(value)]="pageSize" />
        </div>
      </div>
    </div>
  `
})
export class UserFiltersComponent {
  readonly filter = model.required<UserFilter>();
  readonly pageSize = model.required<string>();

  protected readonly roles = ROLE_OPTIONS;
  protected readonly statuses = STATUS_OPTIONS;
  protected readonly deploys = DEPLOY_OPTIONS;
  protected readonly emails = EMAIL_OPTIONS;
  protected readonly pageSizes = PAGE_SIZES;

  protected change(part: Partial<UserFilter>): void {
    this.filter.update(filter => ({ ...filter, ...part }));
  }
}
