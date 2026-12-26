import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { AuthService } from '@core/auth.service';
import { ActionState } from '@shared/action-state';
import { formError } from '@shared/form-error';
import { NEW_PASSWORD, PASSWORD_MESSAGES, confirmError, samePasswords } from '@shared/password';
import { NoticeComponent } from '@shared/ui/notice.component';
import { PasswordFieldComponent } from '@shared/ui/password-field.component';

@Component({
  selector: 'app-password-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NoticeComponent, PasswordFieldComponent, ReactiveFormsModule],
  template: `
    <app-notice [(notice)]="action.notice" />
    <form [formGroup]="form" (ngSubmit)="save()">
      <app-password-field
        fieldId="acc-cur"
        label="Current password"
        autocomplete="current-password"
        [control]="form.controls.current"
        [error]="errorOf('current')"
      />
      <app-password-field
        fieldId="acc-new"
        label="New password"
        autocomplete="new-password"
        [showRules]="form.controls.password.dirty"
        [control]="form.controls.password"
        [error]="errorOf('password')"
      />
      <app-password-field
        fieldId="acc-confirm"
        label="Confirm new password"
        autocomplete="new-password"
        [control]="form.controls.confirm"
        [error]="confirmError()"
      />
      <div class="modal-actions u-mt-14">
        <button type="submit" class="btn btn-primary" [disabled]="action.busy()">{{ action.busy() ? 'Saving…' : 'Change Password' }}</button>
      </div>
    </form>
  `
})
export class PasswordFormComponent {
  private readonly auth = inject(AuthService);
  protected readonly action = new ActionState();
  protected readonly form = inject(NonNullableFormBuilder).group({
    current: ['', Validators.required],
    password: ['', NEW_PASSWORD],
    confirm: ['', Validators.required]
  }, { validators: samePasswords });

  protected errorOf(field: 'current' | 'password'): string {
    return formError(this.form.controls[field], PASSWORD_MESSAGES);
  }

  protected confirmError(): string {
    return confirmError(this.form);
  }

  protected save(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    const { current, password } = this.form.getRawValue();
    this.action.run(this.auth.changePassword(current, password), 'Your password could not be changed.', () => {
      this.form.reset();
      return 'Password changed. Your other sessions were signed out.';
    });
  }
}
