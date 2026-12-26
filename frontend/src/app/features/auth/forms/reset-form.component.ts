import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { AuthService } from '@core/auth.service';
import { formError } from '@shared/form-error';
import { NEW_PASSWORD, PASSWORD_MESSAGES, confirmError, samePasswords } from '@shared/password';
import { PasswordFieldComponent } from '@shared/ui/password-field.component';
import { AuthFlow } from '../auth-flow';
import { AuthSubmitComponent } from './auth-submit.component';

const DEAD_LINK = 'This reset link has expired or was already used. Enter your email to get a new one.';

/** Chooses a new password with the link from the email. */
@Component({
  selector: 'app-reset-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AuthSubmitComponent, PasswordFieldComponent, ReactiveFormsModule],
  template: `
    <form class="auth-form" [formGroup]="form" (ngSubmit)="submit()">
      <app-password-field
        fieldId="auth-password"
        label="New password"
        autocomplete="new-password"
        placeholder="At least 8 characters"
        [showRules]="true"
        [control]="form.controls.password"
        [error]="passwordError()"
      />
      <app-password-field
        fieldId="auth-confirm"
        label="Confirm password"
        autocomplete="new-password"
        placeholder="Repeat the password"
        [control]="form.controls.confirm"
        [error]="confirmError()"
      />
      <app-auth-submit label="Update password" />
    </form>
  `
})
export class ResetFormComponent {
  /** From the link. */
  readonly token = input.required<string>();

  private readonly flow = inject(AuthFlow);
  private readonly auth = inject(AuthService);
  protected readonly form = inject(NonNullableFormBuilder).group({
    password: ['', NEW_PASSWORD],
    confirm: ['', Validators.required]
  }, { validators: samePasswords });

  protected passwordError(): string {
    return formError(this.form.controls.password, PASSWORD_MESSAGES);
  }

  protected confirmError(): string {
    return confirmError(this.form);
  }

  protected submit(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.flow.send(
      this.auth.resetPassword(this.token(), this.form.getRawValue().password),
      answer => this.flow.go('login', { text: answer.message, tone: 'ok' }),
      (text, status) => {
        // Such a link cannot be tried again, so the next step is a new one.
        const dead = !this.token() || (status === 400 && /reset token/i.test(text));
        if (dead) this.flow.go('forgot', { text: DEAD_LINK, tone: 'error' });
        return dead;
      }
    );
  }
}
