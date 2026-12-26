import { ChangeDetectionStrategy, Component, inject, input, output } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import type { TwoFactorProof } from './two-factor.component';

@Component({
  selector: 'app-two-factor-off-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule],
  template: `
    <p class="muted-hint"><span class="pill pill-emerald">On</span> Signing in asks for a code from your authenticator app.</p>
    <form [formGroup]="form" (ngSubmit)="confirm()">
      <div class="field">
        <label for="acc-2fa-pass">Password</label>
        <input id="acc-2fa-pass" formControlName="password" type="password" autocomplete="current-password" />
      </div>
      <div class="field">
        <label for="acc-2fa-off">Code from your app (or a recovery code)</label>
        <input id="acc-2fa-off" formControlName="code" inputmode="numeric" autocomplete="one-time-code" maxlength="20" />
      </div>
      <div class="modal-actions">
        <button type="submit" class="btn btn-ghost btn-sm" [disabled]="busy() || form.invalid">
          {{ busy() ? 'Turning off…' : 'Turn off two-step sign-in' }}
        </button>
      </div>
    </form>
  `
})
export class TwoFactorOffFormComponent {
  readonly busy = input.required<boolean>();
  readonly confirmed = output<TwoFactorProof>();
  protected readonly form = inject(NonNullableFormBuilder).group({
    password: ['', Validators.required],
    code: ['', Validators.required]
  });

  protected confirm(): void {
    const { code, password } = this.form.getRawValue();
    this.confirmed.emit({ code: code.trim(), password });
    this.form.controls.code.reset();
  }
}
