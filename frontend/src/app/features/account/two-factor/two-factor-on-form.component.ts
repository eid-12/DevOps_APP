import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import qrcode from 'qrcode-generator';
import { TwoFactorSetup } from '@core/models';
import type { TwoFactorProof } from './two-factor.component';

/** Adds CloudBase to an authenticator app and proves it with the first code. */
@Component({
  selector: 'app-two-factor-on-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule],
  template: `
    <p class="muted-hint">
      1. Scan this code with an authenticator app (Google Authenticator, Microsoft Authenticator, 1Password…).<br />
      2. Enter the 6-digit code the app shows.
    </p>
    <img class="account-2fa-qr" [src]="qrCode()" width="184" height="184" alt="QR code to add CloudBase to your authenticator app" />
    <p class="muted-hint">Can't scan it? Enter this key in the app: <code class="account-2fa-key">{{ key() }}</code></p>
    <form [formGroup]="form" (ngSubmit)="confirm()">
      <div class="field">
        <label for="acc-2fa-code">6-digit code</label>
        <input id="acc-2fa-code" formControlName="code" inputmode="numeric" autocomplete="one-time-code" maxlength="8" placeholder="123456" />
      </div>
      <div class="field">
        <label for="acc-2fa-on-pass">Your password</label>
        <input id="acc-2fa-on-pass" formControlName="password" type="password" autocomplete="current-password" />
      </div>
      <div class="modal-actions">
        <button type="button" class="btn btn-ghost btn-sm" [disabled]="busy()" (click)="cancelled.emit()">Cancel</button>
        <button type="submit" class="btn btn-primary btn-sm" [disabled]="busy() || form.invalid">{{ busy() ? 'Checking…' : 'Turn on' }}</button>
      </div>
    </form>
  `
})
export class TwoFactorOnFormComponent {
  readonly setup = input.required<TwoFactorSetup>();
  readonly busy = input.required<boolean>();
  readonly confirmed = output<TwoFactorProof>();
  readonly cancelled = output();

  protected readonly form = inject(NonNullableFormBuilder).group({
    code: ['', [Validators.required, Validators.minLength(6)]],
    password: ['', Validators.required]
  });
  /** In groups of four, easier to type. */
  protected readonly key = computed(() => this.setup().secret.replace(/(.{4})/g, '$1 ').trim());
  /** Drawn here in the browser, so the secret never goes to anyone else. */
  protected readonly qrCode = computed(() => {
    const code = qrcode(0, 'M');
    code.addData(this.setup().otpauthUri);
    code.make();
    return code.createDataURL(4, 8);
  });

  protected confirm(): void {
    const { code, password } = this.form.getRawValue();
    this.confirmed.emit({ code: code.trim(), password });
    this.form.controls.code.reset();
  }
}
