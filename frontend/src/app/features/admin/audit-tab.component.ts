import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { friendlyApiMessage } from '@core/friendly-error';
import { TimeAgoPipe } from '@shared/pipes/time-ago.pipe';
import { TruncatePipe } from '@shared/pipes/truncate.pipe';
import { AdminApi, AuditLogEntry } from './admin-api.service';

const LABELS: Partial<Record<string, string>> = {
  PROJECT_CREATED: 'Project Created',
  SERVICE_CREATED: 'Service Created',
  SERVICE_DEPLOYED: 'Service Deployed',
  SERVICE_STOPPED: 'Service Stopped',
  SERVICE_DELETED: 'Service Deleted',
  DEPLOY_ACCESS_ENABLED: 'Deploy Enabled',
  DEPLOY_ACCESS_DISABLED: 'Deploy Disabled',
  ACCOUNT_ACTIVATED: 'Account Activated',
  ACCOUNT_SUSPENDED: 'Account Suspended',
  PASSWORD_RESET_SENT: 'Password Reset',
  ROLE_CHANGED: 'Role Changed',
  HOSTING_SETTINGS_UPDATED: 'Hosting Settings',
  TWO_FACTOR_RESET: 'Two-step Reset'
};

/** Actions that give something, that take something away, and that deserve a second look. The rest is grey. */
const COLOURS: Partial<Record<string, string>> = {
  PROJECT_CREATED: 'pill-emerald',
  SERVICE_DEPLOYED: 'pill-emerald',
  DEPLOY_ACCESS_ENABLED: 'pill-emerald',
  ACCOUNT_ACTIVATED: 'pill-emerald',
  HOSTING_SETTINGS_UPDATED: 'pill-emerald',
  SERVICE_DELETED: 'pill-red',
  DEPLOY_ACCESS_DISABLED: 'pill-red',
  ACCOUNT_SUSPENDED: 'pill-red',
  TWO_FACTOR_RESET: 'pill-red',
  ROLE_CHANGED: 'pill-violet',
  SERVICE_CREATED: 'pill-indigo'
};

/** Who did what on the platform, newest first. */
@Component({
  selector: 'app-audit-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, TimeAgoPipe, TruncatePipe],
  template: `
    <div class="panel table-scroll">
      <table class="data-table audit-table">
        <thead><tr><th>Time</th><th>Actor</th><th>Action</th><th>Target</th><th>Details</th></tr></thead>
        <tbody>
          @for (entry of entries(); track entry.id) {
            <tr>
              <td class="muted" [title]="entry.timestamp | date: 'medium'">{{ entry.timestamp | timeAgo }}</td>
              <td>
                <div class="cell-strong">{{ entry.actorName }}</div>
                <div class="muted u-text-12">{{ entry.actorEmail }}</div>
              </td>
              <td><span class="pill" [class]="colours[entry.action] ?? 'pill-slate'">{{ labels[entry.action] ?? entry.action }}</span></td>
              <td class="cell-strong">{{ entry.target }}</td>
              <td class="muted" [title]="entry.details">{{ entry.details | truncate: 72 }}</td>
            </tr>
          } @empty {
            <tr><td colspan="5" class="muted table-empty">{{ status() }}</td></tr>
          }
        </tbody>
      </table>
    </div>
  `
})
export class AuditTabComponent {
  protected readonly labels = LABELS;
  protected readonly colours = COLOURS;
  protected readonly entries = signal<AuditLogEntry[]>([]);
  protected readonly status = signal('Loading audit trail…');

  constructor() {
    inject(AdminApi).auditLog().subscribe({
      next: entries => {
        this.entries.set(entries);
        this.status.set('No audit events yet.');
      },
      error: error => this.status.set(friendlyApiMessage(error, 'The audit trail could not be loaded.'))
    });
  }
}
