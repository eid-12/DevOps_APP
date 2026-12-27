import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { AuthService } from '@core/auth.service';
import { GitHubOAuthService } from '@core/github-oauth.service';
import { ActionState } from '@shared/action-state';
import { TimeAgoPipe } from '@shared/pipes/time-ago.pipe';
import { NoticeComponent } from '@shared/ui/notice.component';
import { GitHubSwitchStepsComponent } from './github-switch-steps.component';

const SWITCH_QUESTION = `Switch GitHub account?

1) CloudBase will disconnect the current link.
2) You must sign out of GitHub in this browser.
3) Then connect the new account.

Without signing out of GitHub, it will keep returning the first user.`;

@Component({
  selector: 'app-github-connection',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [GitHubSwitchStepsComponent, NoticeComponent, TimeAgoPipe],
  template: `
    <div class="svc-panel-head">
      <h3>GitHub</h3>
      <span class="state" [class.state-ok]="account()">{{ account() ? 'Connected' : 'Not connected' }}</span>
    </div>
    <app-notice [(notice)]="action.notice" />

    @if (account(); as account) {
      <div class="github-connected">
        @if (account.avatarUrl) {
          <img class="github-avatar-img" [src]="account.avatarUrl" alt="" width="44" height="44" referrerpolicy="no-referrer" />
        } @else {
          <div class="github-avatar" aria-hidden="true">GH</div>
        }
        <div>
          <strong>{{ account.displayName || '@' + account.username }}</strong>
          @if (account.displayName) { <div class="muted u-text-13 u-mt-2">&#64;{{ account.username }}</div> }
          <p class="muted u-text-13 u-mt-4">
            @if (account.connectedAt) { Connected {{ account.connectedAt | timeAgo }} · } Scopes: {{ account.scopes?.join(', ') }}
          </p>
        </div>
      </div>
      <div class="modal-actions u-mt-14">
        <button type="button" class="btn btn-ghost" [disabled]="action.busy()" (click)="switchAccount()">Switch GitHub account</button>
        <button type="button" class="btn btn-danger-soft" [disabled]="action.busy()" (click)="disconnect()">Disconnect</button>
      </div>
    } @else if (switching()) {
      <app-github-switch-steps (connect)="connect()" (cancelled)="switching.set(false)" />
    } @else {
      <p class="muted u-mb-14 u-text-13">
        Connect GitHub to deploy private repositories, enable auto-deploy on push, and sync branches.
      </p>
      @if (github.isConfigured()) {
        <button type="button" class="btn btn-primary" (click)="connect()"><i class="pi pi-github" aria-hidden="true"></i> Connect with GitHub</button>
        <p class="muted u-mt-10 u-text-12 u-lh-145">
          If the wrong GitHub user keeps coming back, use <strong>Switch GitHub account</strong> after connecting once,
          or sign out at github.com/logout first.
        </p>
      } @else {
        <div class="pill pill-amber notice u-mb-12">
          Connecting GitHub is not available yet. An administrator has to set it up first.
        </div>
      }
    }
  `
})
export class GitHubConnectionComponent {
  protected readonly github = inject(GitHubOAuthService);
  private readonly auth = inject(AuthService);
  protected readonly account = computed(() => this.auth.user()?.github ?? null);
  protected readonly switching = signal(false);
  protected readonly action = new ActionState();

  protected connect(): void {
    try {
      this.github.startLogin();
    } catch (error) {
      this.action.notice.set({ text: (error as Error).message, tone: 'error' });
    }
  }

  /** GitHub answers with whoever is signed in to it, so changing accounts takes the user through its sign-out. */
  protected switchAccount(): void {
    if (!confirm(SWITCH_QUESTION)) return;
    this.unlink('Disconnected. Sign out of GitHub (step 1), then connect the new account.', () => this.switching.set(true));
  }

  protected disconnect(): void {
    if (!confirm('Disconnect GitHub? Auto-deploy from private repos will stop working until you reconnect.')) return;
    this.unlink('GitHub disconnected');
  }

  private unlink(message: string, then?: () => void): void {
    this.action.run(this.auth.disconnectGitHub(), 'GitHub could not be disconnected.', () => {
      then?.();
      return message;
    });
  }
}
