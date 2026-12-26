import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule } from '@angular/forms';
import { AuthService } from '@core/auth.service';
import { ActionState } from '@shared/action-state';
import { NoticeComponent } from '@shared/ui/notice.component';

@Component({
  selector: 'app-email-preferences',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NoticeComponent, ReactiveFormsModule],
  template: `
    <h3>Notifications</h3>
    <p class="muted u-text-13 u-mb-12 u-lh-145">
      You always see alerts here in CloudBase. Choose which ones also go to your email.
    </p>
    <app-notice [(notice)]="action.notice" />
    <form [formGroup]="form" (ngSubmit)="save()">
      <label class="toggle-field"><input type="checkbox" formControlName="emailDeployments" /><span>A deploy succeeded</span></label>
      <label class="toggle-field"><input type="checkbox" formControlName="emailFailures" /><span>A deploy failed</span></label>
      <div class="modal-actions u-mt-14">
        <button type="submit" class="btn btn-primary" [disabled]="action.busy()">{{ action.busy() ? 'Saving…' : 'Save Preferences' }}</button>
      </div>
    </form>
  `
})
export class EmailPreferencesComponent {
  private readonly auth = inject(AuthService);
  private readonly saved = this.auth.user()?.notifications;
  protected readonly action = new ActionState();
  protected readonly form = inject(NonNullableFormBuilder).group({
    emailDeployments: this.saved?.emailDeployments ?? true,
    emailFailures: this.saved?.emailFailures ?? true
  });

  protected save(): void {
    const preferences = { emailWeeklyUsage: this.saved?.emailWeeklyUsage ?? false, ...this.form.getRawValue() };
    this.action.run(this.auth.updateNotifications(preferences), 'Your preferences could not be saved.',
      () => 'Notification preferences saved');
  }
}
