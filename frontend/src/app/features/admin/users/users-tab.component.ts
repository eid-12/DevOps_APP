import { ChangeDetectionStrategy, Component, computed, inject, linkedSignal, signal } from '@angular/core';
import { Observable, switchMap } from 'rxjs';
import { UserAccount } from '@core/models';
import { ActionState } from '@shared/action-state';
import { NoticeComponent } from '@shared/ui/notice.component';
import { AdminApi } from '../admin-api.service';
import { EVERYONE, filterUsers } from './user-filter';
import { UserFiltersComponent } from './user-filters.component';
import { UserAction, UserRowComponent } from './user-row.component';

/** Who uses the platform and what each account may do. */
@Component({
  selector: 'app-users-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NoticeComponent, UserFiltersComponent, UserRowComponent],
  template: `
    <app-user-filters [(filter)]="filter" [(pageSize)]="pageSize" />
    <app-notice [(notice)]="action.notice" />

    <div class="panel table-scroll">
      <table class="data-table audit-table users-table">
        <thead>
          <tr>
            <th>Name</th><th>Email</th><th>Email Status</th><th>Role</th><th>Account Status</th><th>Deployment Status</th>
            <th>Account Actions</th><th>Access / Role</th>
          </tr>
        </thead>
        <tbody>
          @for (user of shown(); track user.id) {
            <tr app-user-row [user]="user" [busy]="action.busy()" (action)="act(user, $event)"></tr>
          } @empty {
            <tr><td colspan="8" class="muted table-empty">{{ users() ? 'No users match the current filters.' : 'Loading users…' }}</td></tr>
          }
        </tbody>
      </table>
    </div>

    @if (matching().length > 0) {
      <div class="admin-pager">
        <span class="muted u-text-13">Showing {{ first() + 1 }}–{{ first() + shown().length }} of {{ matching().length }}</span>
        <div class="admin-pager-btns">
          <button type="button" class="btn btn-sm btn-ghost" [disabled]="page() === 0" (click)="page.set(page() - 1)">Previous</button>
          <span class="muted u-text-13">Page {{ page() + 1 }} / {{ pages() }}</span>
          <button type="button" class="btn btn-sm btn-ghost" [disabled]="page() >= pages() - 1" (click)="page.set(page() + 1)">Next</button>
        </div>
      </div>
    }
  `
})
export class UsersTabComponent {
  private readonly admin = inject(AdminApi);
  protected readonly action = new ActionState();
  /** Null until they are read. */
  protected readonly users = signal<UserAccount[] | null>(null);
  protected readonly filter = signal(EVERYONE);
  protected readonly pageSize = signal('5');

  protected readonly matching = computed(() => filterUsers(this.users() ?? [], this.filter()));
  protected readonly pages = computed(() => Math.max(1, Math.ceil(this.matching().length / Number(this.pageSize()))));
  /** Stays within the pages there are, and returns to the first one when the filter or the size changes. */
  protected readonly page = linkedSignal<{ pages: number; view: string }, number>({
    source: () => ({ pages: this.pages(), view: JSON.stringify([this.filter(), this.pageSize()]) }),
    computation: (now, before) => (before?.source.view === now.view ? Math.min(before.value, now.pages - 1) : 0)
  });
  protected readonly first = computed(() => this.page() * Number(this.pageSize()));
  protected readonly shown = computed(() => this.matching().slice(this.first(), this.first() + Number(this.pageSize())));

  constructor() {
    this.action.run(this.admin.users(), 'The users could not be loaded.', users => this.users.set(users));
  }

  protected act(user: UserAccount, action: UserAction): void {
    const { question, request, done } = this.plan(user, action);
    if (question && !confirm(question)) return;
    this.action.run(request.pipe(switchMap(() => this.admin.users())), 'The change could not be made.', users => {
      this.users.set(users);
      return done;
    });
  }

  private plan(user: UserAccount, action: UserAction): { question?: string; request: Observable<unknown>; done: string } {
    switch (action) {
      case 'activate':
        return { request: this.admin.setAccountStatus(user.id, 'ACTIVE'), done: `${user.name} is now active.` };
      case 'suspend':
        return {
          question: `Suspend ${user.name}? Their sessions end and their running services are stopped.`,
          request: this.admin.setAccountStatus(user.id, 'SUSPENDED'),
          done: `${user.name} suspended.`
        };
      case 'verifyEmail':
        return { request: this.admin.verifyEmail(user.id), done: `${user.name} email marked verified.` };
      case 'resetPassword':
        return { request: this.admin.sendPasswordReset(user.id), done: `Password reset link sent to ${user.email}.` };
      case 'resetTwoFactor':
        return {
          question: `Turn off two-step sign-in for ${user.name}? Use this only when they lost their phone and their recovery codes; their sessions end.`,
          request: this.admin.resetTwoFactor(user.id),
          done: `Two-step sign-in turned off for ${user.name}. They sign in with their password and can set it up again.`
        };
      case 'toggleDeploy':
        return {
          request: this.admin.setDeploymentAccess(user.id, !user.deploymentEnabled),
          done: `Deploy ${user.deploymentEnabled ? 'disabled' : 'enabled'} for ${user.name}.`
        };
      case 'toggleRole': {
        const demote = user.role === 'ADMIN';
        return {
          question: `Make ${user.name} an ${demote ? 'ordinary user' : 'administrator'}?`,
          request: this.admin.setRole(user.id, demote ? 'USER' : 'ADMIN'),
          done: `${user.name} is now ${demote ? 'an ordinary user' : 'an administrator'}.`
        };
      }
    }
  }
}
