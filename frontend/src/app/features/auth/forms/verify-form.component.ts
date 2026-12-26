import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { catchError, map, of, switchMap } from 'rxjs';
import { AuthService } from '@core/auth.service';
import { formError } from '@shared/form-error';
import { AuthFlow } from '../auth-flow';
import { AuthSubmitComponent } from './auth-submit.component';
import { EMAIL, EmailFieldComponent } from './email-field.component';

/** Proves that a new account's email is the user's own, with the code sent to it. */
@Component({
  selector: 'app-verify-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AuthSubmitComponent, EmailFieldComponent, ReactiveFormsModule],
  template: `
    <form class="auth-form" [formGroup]="form" (ngSubmit)="submit()">
      <app-email-field [control]="form.controls.email" [locked]="known" />
      <div class="field">
        <label for="auth-code">Verification code</label>
        <input id="auth-code" formControlName="code" inputmode="numeric" maxlength="6" placeholder="123456" autocomplete="one-time-code" />
        @if (codeError(); as error) { <small class="auth-error">{{ error }}</small> }
      </div>
      <app-auth-submit label="Verify email" />
      <button type="button" class="btn btn-ghost auth-submit" [disabled]="flow.loading() || flow.emailPause() > 0" (click)="resend()">
        {{ resendLabel() }}
      </button>
    </form>
  `
})
export class VerifyFormComponent {
  protected readonly flow = inject(AuthFlow);
  private readonly auth = inject(AuthService);
  private readonly pending = this.flow.email() || this.flow.pendingEmail();
  /** The code belongs to one address, so it is shown but not changed here. */
  protected readonly known = !!this.pending;
  protected readonly form = inject(NonNullableFormBuilder).group({
    email: [this.pending, EMAIL],
    code: ['', [Validators.required, Validators.pattern(/^\s*\d{6}\s*$/)]]
  });
  protected readonly resendLabel = computed(() =>
    this.flow.emailPause() > 0 ? `Resend code (${this.flow.emailPause()}s)` : 'Resend code');

  protected codeError(): string {
    return formError(this.form.controls.code, {
      required: 'Verification code is required.',
      pattern: 'Enter the 6-digit code from your email.'
    });
  }

  protected submit(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const { email, code } = this.form.getRawValue();
    const { password } = this.flow;
    const signIn = password ? this.auth.login({ email, password }).pipe(catchError(() => of(null))) : of(null);
    this.flow.send(
      this.auth.verifyEmail(email, code.trim()).pipe(
        switchMap(verified => signIn.pipe(map(session => ({ session, message: verified.message }))))
      ),
      ({ session, message }) => {
        this.flow.forgetPendingEmail();
        this.flow.email.set(email);
        this.flow.password = '';
        if (session?.token) this.flow.signedIn(session);
        else this.flow.go('login', { text: message, tone: 'ok' });
      }
    );
  }

  protected resend(): void {
    if (this.form.controls.email.invalid) {
      this.form.controls.email.markAsTouched();
      return;
    }
    this.flow.send(this.auth.resendVerification(this.form.controls.email.value), answer => this.flow.emailSent(answer.message));
  }
}
