import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { switchMap } from 'rxjs';
import { AuthService } from '@core/auth.service';
import { friendlyApiMessage } from '@core/friendly-error';
import { GitHubOAuthService } from '@core/github-oauth.service';

/** Where GitHub sends the browser back to; links the account and moves on. */
@Component({
  selector: 'app-github-callback-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink],
  template: `
    <div class="page">
      <div class="container github-callback">
        <section class="panel svc-panel">
          <h1 class="page-title github-callback-title">GitHub</h1>
          @if (error()) {
            <div class="pill pill-red notice" role="alert">{{ error() }}</div>
            <div class="modal-actions u-mt-16"><a class="btn btn-ghost" routerLink="/account">Back to Account</a></div>
          } @else {
            <p class="muted" role="status">Connecting your GitHub account…</p>
          }
        </section>
      </div>
    </div>
  `
})
export class GitHubCallbackPageComponent implements OnInit {
  // From the address GitHub opened.
  readonly code = input<string>();
  readonly state = input<string>();
  readonly denied = input<string>(undefined, { alias: 'error' });
  readonly deniedBecause = input<string>(undefined, { alias: 'error_description' });

  private readonly auth = inject(AuthService);
  private readonly github = inject(GitHubOAuthService);
  private readonly router = inject(Router);
  protected readonly error = signal('');

  ngOnInit(): void {
    let code: string;
    try {
      code = this.github.readAnswer({ code: this.code(), state: this.state(), error: this.deniedBecause() || this.denied() });
    } catch (error) {
      this.error.set((error as Error).message);
      return;
    }
    this.github.exchangeCode(code).pipe(switchMap(() => this.auth.refreshMe())).subscribe({
      next: () => void this.router.navigate(['/account'], { replaceUrl: true }),
      error: error => this.error.set(friendlyApiMessage(error, 'GitHub could not be connected. Try again from Account.'))
    });
  }
}
