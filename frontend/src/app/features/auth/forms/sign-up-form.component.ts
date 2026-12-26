import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { AuthService } from '@core/auth.service';
import { formError } from '@shared/form-error';
import { NEW_PASSWORD, PASSWORD_MESSAGES, confirmError, samePasswords } from '@shared/password';
import { PasswordFieldComponent } from '@shared/ui/password-field.component';
import { AuthFlow } from '../auth-flow';
import { AuthSubmitComponent } from './auth-submit.component';
import { EMAIL, EmailFieldComponent } from './email-field.component';

@Component({
  selector: 'app-sign-up-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AuthSubmitComponent, EmailFieldComponent, PasswordFieldComponent, ReactiveFormsModule],
  template: `
    <form class="auth-form" [formGroup]="form" (ngSubmit)="submit()">
      <div class="field">
        <label for="auth-name">Full name</label>
        <input id="auth-name" formControlName="name" autocomplete="name" placeholder="Your name" />
        @if (nameError(); as error) { <small class="auth-error">{{ error }}</small> }
      </div>
      <app-email-field [control]="form.controls.email" />
      <app-password-field
        fieldId="auth-password"
        label="Password"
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
      <app-auth-submit label="Create account" />
    </form>
  `
})
export class SignUpFormComponent {
  private readonly flow = inject(AuthFlow);
  private readonly auth = inject(AuthService);
  protected readonly form = inject(NonNullableFormBuilder).group({
    name: ['', [Validators.required, Validators.minLength(2)]],
    email: [this.flow.email(), EMAIL],
    password: ['', NEW_PASSWORD],
    confirm: ['', Validators.required]
  }, { validators: samePasswords });

  protected nameError(): string {
    return formError(this.form.controls.name, {
      required: 'Full name is required.',
      minlength: 'Name must be at least 2 characters.'
    });
  }

  protected passwordError(): string {
    return formError(this.form.controls.password, PASSWORD_MESSAGES);
  }

  protected confirmError(): string {
    return confirmError(this.form);
  }

  protected submit(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const { name, email, password } = this.form.getRawValue();
    this.flow.send(this.auth.register({ name: name.trim(), email, password }), answer => {
      if (answer.token) return this.flow.signedIn(answer);
      this.flow.verify({ email, password }, { text: answer.message, tone: 'ok' });
      this.flow.pauseEmails();
    });
  }
}
