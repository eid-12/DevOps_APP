import { ChangeDetectionStrategy, Component, inject, output } from '@angular/core';
import { GitHubOAuthService } from '@core/github-oauth.service';

@Component({
  selector: 'app-github-switch-steps',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'github-switch-wizard' },
  template: `
    <p class="pill pill-amber notice pill-block u-mb-14">
      GitHub keeps the old user signed in inside this browser. CloudBase cannot override that.
      Sign out of GitHub first, then connect the new account.
    </p>
    <ol class="github-switch-steps">
      <li>
        <strong>Sign out of GitHub</strong>
        <p class="muted">Opens GitHub. Press <em>Sign out</em> there and confirm.</p>
        <a class="btn btn-ghost btn-sm" [href]="github.logoutUrl" target="_blank" rel="noopener noreferrer">1. Open GitHub logout</a>
      </li>
      <li>
        <strong>Revoke old app access (recommended)</strong>
        <p class="muted">Removes CloudBase from the previous GitHub user.</p>
        <a class="btn btn-ghost btn-sm" [href]="github.revokeUrl()" target="_blank" rel="noopener noreferrer">2. Open GitHub app settings</a>
      </li>
      <li>
        <strong>Connect the new account</strong>
        <p class="muted">Only after you signed out, otherwise GitHub sends you back as the first user.</p>
        <button type="button" class="btn btn-primary btn-sm" (click)="connect.emit()">3. Connect new GitHub account</button>
      </li>
    </ol>
    <button type="button" class="btn btn-ghost btn-sm u-mt-8" (click)="cancelled.emit()">Cancel</button>
  `
})
export class GitHubSwitchStepsComponent {
  readonly connect = output();
  readonly cancelled = output();
  protected readonly github = inject(GitHubOAuthService);
}
