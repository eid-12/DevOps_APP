import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { AuthService } from '@core/auth.service';
import { AuthFlow } from '../auth-flow';
import { AuthSubmitComponent } from './auth-submit.component';
import { EMAIL, EmailFieldComponent } from './email-field.component';

/** Asks for a password-reset link. */
@Component({
  selector: 'app-forgot-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AuthSubmitComponent, EmailFieldComponent, ReactiveFormsModule],
  template: `
    <form class="auth-form" [formGroup]="form" (ngSubmit)="submit()">
      <app-email-field [control]="form.controls.email" />
      <app-auth-submit [label]="label()" [disabled]="flow.emailPause() > 0" />
    </form>
  `
})
export class ForgotFormComponent {
  protected readonly flow = inject(AuthFlow);
  private readonly auth = inject(AuthService);
  protected readonly form = inject(NonNullableFormBuilder).group({ email: [this.flow.email(), EMAIL] });
  protected readonly label = computed(() =>
    this.flow.emailPause() > 0 ? `Wait ${this.flow.emailPause()}s` : 'Send reset link');

  protected submit(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid || this.flow.emailPause() > 0) return;
    this.flow.send(this.auth.forgotPassword(this.form.getRawValue().email), answer => this.flow.emailSent(answer.message));
  }
}
