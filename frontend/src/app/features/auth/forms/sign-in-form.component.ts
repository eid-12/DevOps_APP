import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { AuthService } from '@core/auth.service';
import { formError } from '@shared/form-error';
import { PASSWORD_MESSAGES } from '@shared/password';
import { PasswordFieldComponent } from '@shared/ui/password-field.component';
import { AuthFlow } from '../auth-flow';
import { AuthSubmitComponent } from './auth-submit.component';
import { EMAIL, EmailFieldComponent } from './email-field.component';

const UNVERIFIED = 'This email is not verified yet. Enter the 6-digit code from your inbox, or resend it. '
  + 'Codes expire after 15 minutes.';

@Component({
  selector: 'app-sign-in-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AuthSubmitComponent, EmailFieldComponent, PasswordFieldComponent, ReactiveFormsModule],
  template: `
    <form class="auth-form" [formGroup]="form" (ngSubmit)="submit()">
      <app-email-field [control]="form.controls.email" />
      <app-password-field
        fieldId="auth-password"
        label="Password"
        autocomplete="current-password"
        placeholder="Your password"
        [control]="form.controls.password"
        [error]="passwordError()"
      >
        <button type="button" class="auth-link" (click)="flow.go('forgot')">Forgot?</button>
      </app-password-field>
      <app-auth-submit label="Sign in" />
    </form>
  `
})
export class SignInFormComponent {
  protected readonly flow = inject(AuthFlow);
  private readonly auth = inject(AuthService);
  protected readonly form = inject(NonNullableFormBuilder).group({
    email: [this.flow.email(), EMAIL],
    password: ['', Validators.required]
  });

  protected passwordError(): string {
    return formError(this.form.controls.password, PASSWORD_MESSAGES);
  }

  protected submit(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const credentials = this.form.getRawValue();
    this.flow.email.set(credentials.email);
    this.flow.send(
      this.auth.login(credentials),
      answer => (answer.twoFactorToken ? this.flow.challenge.set(answer.twoFactorToken) : this.flow.signedIn(answer)),
      (text, status) => {
        const unverified = status === 403 && /email not verified/i.test(text);
        if (unverified) this.flow.verify(credentials, { text: UNVERIFIED, tone: 'error' });
        return unverified;
      }
    );
  }
}
