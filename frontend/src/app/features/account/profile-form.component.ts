import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { AuthService } from '@core/auth.service';
import { ActionState } from '@shared/action-state';
import { NoticeComponent } from '@shared/ui/notice.component';

@Component({
  selector: 'app-profile-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NoticeComponent, ReactiveFormsModule],
  template: `
    <h3>Profile</h3>
    <app-notice [(notice)]="action.notice" />
    <form [formGroup]="form" (ngSubmit)="save()">
      <div class="field">
        <label for="acc-name">Full name</label>
        <input id="acc-name" formControlName="name" autocomplete="name" />
        @if (form.invalid && form.touched) { <small class="auth-error">Name must be 2–80 characters.</small> }
      </div>
      <div class="field">
        <label for="acc-email">Email</label>
        <input id="acc-email" type="email" [value]="auth.user()?.email ?? ''" disabled />
        <p class="muted u-m-0 u-text-12">You sign in with this email. It cannot be changed.</p>
      </div>
      <div class="modal-actions u-mt-14">
        <button type="submit" class="btn btn-primary" [disabled]="action.busy()">{{ action.busy() ? 'Saving…' : 'Save Profile' }}</button>
      </div>
    </form>
  `
})
export class ProfileFormComponent {
  protected readonly auth = inject(AuthService);
  protected readonly action = new ActionState();
  protected readonly form = new FormGroup({
    name: new FormControl(this.auth.user()?.name ?? '', {
      nonNullable: true,
      validators: [Validators.required, Validators.pattern(/^\s*\S.{0,78}\S\s*$/)]
    })
  });

  protected save(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid) return;
    this.action.run(this.auth.updateName(this.form.getRawValue().name.trim()), 'Your profile could not be saved.', user => {
      this.form.reset({ name: user.name });
      return 'Profile updated';
    });
  }
}
