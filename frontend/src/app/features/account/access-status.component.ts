import { TitleCasePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { AuthService } from '@core/auth.service';

/** What this account may do. Only an administrator changes it. */
@Component({
  selector: 'app-access-status',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [TitleCasePipe],
  template: `
    <h3>Access status</h3>
    <dl class="svc-dl">
      <div><dt>Role</dt><dd>{{ auth.user()?.role | titlecase }}</dd></div>
      <div><dt>Account</dt><dd>{{ auth.user()?.accountStatus | titlecase }}</dd></div>
      <div>
        <dt>Deploy</dt>
        <dd>
          <span class="pill" [class]="auth.hasDeployAccess() ? 'pill-green' : 'pill-red'">
            {{ auth.hasDeployAccess() ? 'Enabled' : 'Locked' }}
          </span>
        </dd>
      </div>
      <div>
        <dt>GitHub</dt>
        <dd>
          <span class="pill" [class]="auth.isGitHubConnected() ? 'pill-green' : 'pill-amber'">
            {{ auth.isGitHubConnected() ? 'Linked' : 'Not linked' }}
          </span>
        </dd>
      </div>
    </dl>
    @if (!auth.hasDeployAccess()) {
      <div class="pill pill-red notice pill-block">
        Deploying is locked. You can look around, but creating, deploying, changing, stopping and deleting wait until an
        admin enables Deploy for your account.
      </div>
    }
  `
})
export class AccessStatusComponent {
  protected readonly auth = inject(AuthService);
}
