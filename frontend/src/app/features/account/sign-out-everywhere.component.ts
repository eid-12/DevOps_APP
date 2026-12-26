import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { Router } from '@angular/router';
import { AuthService } from '@core/auth.service';
import { ActionState } from '@shared/action-state';
import { NoticeComponent } from '@shared/ui/notice.component';

@Component({
  selector: 'app-sign-out-everywhere',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NoticeComponent],
  host: { class: 'account-signout-all u-mt-14' },
  template: `
    <p class="muted-hint">
      Lost a device or signed in on a shared computer? End every session of this account, on all devices including this one.
    </p>
    <app-notice [(notice)]="action.notice" />
    <button type="button" class="btn btn-ghost btn-sm" [disabled]="action.busy()" (click)="signOut()">
      {{ action.busy() ? 'Signing out…' : 'Sign out everywhere' }}
    </button>
  `
})
export class SignOutEverywhereComponent {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  protected readonly action = new ActionState();

  protected signOut(): void {
    if (!confirm('Sign out on every device, including this one? You will need to sign in again.')) return;
    this.action.run(this.auth.signOutEverywhere(), 'Your sessions could not be ended. Try again.', () => {
      void this.router.navigate(['/auth']);
    });
  }
}
