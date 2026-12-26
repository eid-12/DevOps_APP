import { ChangeDetectionStrategy, Component } from '@angular/core';
import { PasswordFormComponent } from '@features/account/password-form.component';
import { ProfileFormComponent } from '@features/account/profile-form.component';
import { TwoFactorComponent } from '@features/account/two-factor/two-factor.component';

/** The administrator's own name and sign-in: the same forms as on the account page. */
@Component({
  selector: 'app-admin-account-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [PasswordFormComponent, ProfileFormComponent, TwoFactorComponent],
  template: `
    <div class="admin-account-grid">
      <section class="panel svc-panel"><app-profile-form /></section>
      <section class="panel svc-panel">
        <h3>Security</h3>
        <app-password-form />
        <app-two-factor />
      </section>
    </div>
  `
})
export class AdminAccountTabComponent {}
