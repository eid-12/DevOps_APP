import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { AuthService } from '@core/auth.service';
import { TwoFactorSetup } from '@core/models';
import { ActionState } from '@shared/action-state';
import { NoticeComponent } from '@shared/ui/notice.component';
import { RecoveryCodesComponent } from './recovery-codes.component';
import { TwoFactorOffFormComponent } from './two-factor-off-form.component';
import { TwoFactorOnFormComponent } from './two-factor-on-form.component';

export interface TwoFactorProof {
  password: string;
  code: string;
}

/** Two-step sign-in: turning it on, keeping the recovery codes, turning it off. */
@Component({
  selector: 'app-two-factor',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NoticeComponent, RecoveryCodesComponent, TwoFactorOffFormComponent, TwoFactorOnFormComponent],
  host: { id: 'two-step', class: 'account-2fa u-mt-14' },
  template: `
    <h4 class="account-2fa-title">Two-step sign-in</h4>
    <app-notice [(notice)]="action.notice" />
    @if (recoveryCodes(); as codes) {
      <app-recovery-codes [codes]="codes" (saved)="recoveryCodes.set(null)" />
    } @else if (auth.user()?.twoFactorEnabled) {
      <app-two-factor-off-form [busy]="action.busy()" (confirmed)="turnOff($event)" />
    } @else if (setup(); as setup) {
      <app-two-factor-on-form [setup]="setup" [busy]="action.busy()" (confirmed)="turnOn($event)" (cancelled)="this.setup.set(null)" />
    } @else {
      <p class="muted-hint">Add a code from your phone to your password, so a stolen password alone cannot open your account.</p>
      <button type="button" class="btn btn-primary btn-sm" [disabled]="action.busy()" (click)="start()">
        {{ action.busy() ? 'Preparing…' : 'Turn on two-step sign-in' }}
      </button>
    }
  `
})
export class TwoFactorComponent {
  protected readonly auth = inject(AuthService);
  protected readonly action = new ActionState();
  protected readonly setup = signal<TwoFactorSetup | null>(null);
  protected readonly recoveryCodes = signal<string[] | null>(null);

  protected start(): void {
    this.action.run(this.auth.startTwoFactor(), 'Two-step sign-in could not be started. Try again.', setup => this.setup.set(setup));
  }

  protected turnOn({ password, code }: TwoFactorProof): void {
    this.action.run(this.auth.enableTwoFactor(password, code), 'That code is not right. Try the current one from your app.', codes => {
      this.setup.set(null);
      this.recoveryCodes.set(codes);
      return 'Two-step sign-in is on. Other sessions were signed out.';
    });
  }

  protected turnOff({ password, code }: TwoFactorProof): void {
    if (!confirm('Turn off two-step sign-in? Your password alone will open your account again.')) return;
    this.action.run(this.auth.disableTwoFactor(password, code), 'The password or the code is not right.',
      () => 'Two-step sign-in is off.');
  }
}
