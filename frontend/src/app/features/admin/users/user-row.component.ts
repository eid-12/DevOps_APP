import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { AccountStatus, UserAccount } from '@core/models';

export type UserAction =
  | 'activate' | 'suspend' | 'verifyEmail' | 'resetPassword' | 'resetTwoFactor' | 'toggleDeploy' | 'toggleRole';

const STATUS: Record<AccountStatus, { label: string; colour: string }> = {
  PENDING_ACTIVATION: { label: 'Pending Activation', colour: 'pill-amber' },
  ACTIVE: { label: 'Active', colour: 'pill-emerald' },
  SUSPENDED: { label: 'Suspended', colour: 'pill-red' }
};

/** One user of the table, with what an administrator can do about them. */
@Component({
  // A table row has to be a real <tr>.
  selector: 'tr[app-user-row]',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <td class="cell-strong">{{ user().name }}</td>
    <td class="muted">{{ user().email }}</td>
    <td data-label="Email status"><span class="pill" [class]="user().emailVerified ? 'pill-emerald' : 'pill-amber'">{{ user().emailVerified ? 'Verified' : 'Unverified' }}</span></td>
    <td data-label="Role"><span class="pill" [class]="user().role === 'ADMIN' ? 'pill-violet' : 'pill-indigo'">{{ user().role }}</span></td>
    <td data-label="Account"><span class="pill" [class]="status[user().accountStatus].colour">{{ status[user().accountStatus].label }}</span></td>
    <td data-label="Deploys"><span class="pill" [class]="user().deploymentEnabled ? 'pill-emerald' : 'pill-red'">{{ user().deploymentEnabled ? 'Enabled' : 'Disabled' }}</span></td>
    <td>
      <div class="admin-actions-stack">
        @if (user().accountStatus !== 'ACTIVE') {
          <button
            type="button"
            class="btn btn-sm btn-ghost"
            [disabled]="busy() || !user().emailVerified"
            [title]="user().emailVerified ? 'Mark account active' : 'Verify email first'"
            (click)="action.emit('activate')"
          >Activate</button>
        }
        @if (!user().emailVerified) {
          <button type="button" class="btn btn-sm btn-ghost" title="Mark this inbox as verified" [disabled]="busy()" (click)="action.emit('verifyEmail')">Verify email</button>
        }
        <button type="button" class="btn btn-sm btn-ghost" [disabled]="busy()" (click)="action.emit('resetPassword')">Reset Password</button>
        @if (user().twoFactorEnabled) {
          <button type="button" class="btn btn-sm btn-ghost" [disabled]="busy()" (click)="action.emit('resetTwoFactor')">Reset 2FA</button>
        }
        @if (user().accountStatus !== 'SUSPENDED') {
          <button type="button" class="btn btn-sm btn-danger-soft" [disabled]="busy()" (click)="action.emit('suspend')">Suspend</button>
        }
      </div>
    </td>
    <td>
      <div class="admin-actions-stack">
        @if (user().role !== 'ADMIN') {
          <button
            type="button"
            class="btn btn-sm"
            [class]="user().deploymentEnabled ? 'btn-ghost' : 'btn-primary'"
            [disabled]="busy() || user().accountStatus !== 'ACTIVE' || !user().emailVerified"
            [title]="user().deploymentEnabled ? 'Lock deployments' : 'Approve deployments for this user'"
            (click)="action.emit('toggleDeploy')"
          >{{ user().deploymentEnabled ? 'Disable Deploy' : 'Enable Deploy' }}</button>
        }
        <button type="button" class="btn btn-sm btn-ghost" [disabled]="busy()" (click)="action.emit('toggleRole')">
          {{ user().role === 'ADMIN' ? 'Make User' : 'Make Admin' }}
        </button>
      </div>
    </td>
  `
})
export class UserRowComponent {
  readonly user = input.required<UserAccount>();
  readonly busy = input(false);
  readonly action = output<UserAction>();
  protected readonly status = STATUS;
}
