import { ChangeDetectionStrategy, Component } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AccessStatusComponent } from './access-status.component';
import { EmailPreferencesComponent } from './email-preferences.component';
import { GitHubConnectionComponent } from './github-connection.component';
import { PasswordFormComponent } from './password-form.component';
import { ProfileFormComponent } from './profile-form.component';
import { SignOutEverywhereComponent } from './sign-out-everywhere.component';
import { TwoFactorComponent } from './two-factor/two-factor.component';

@Component({
  selector: 'app-account-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    AccessStatusComponent,
    EmailPreferencesComponent,
    GitHubConnectionComponent,
    PasswordFormComponent,
    ProfileFormComponent,
    RouterLink,
    SignOutEverywhereComponent,
    TwoFactorComponent
  ],
  template: `
    <div class="page">
      <div class="container account-wrap">
        <header class="page-top">
          <div>
            <h1 class="page-title">Account</h1>
            <p class="page-sub">Your sign-in, GitHub connection and notifications</p>
          </div>
          <div class="page-actions">
            <a routerLink="/billing" class="btn btn-ghost btn-sm">Usage</a>
            <a routerLink="/dashboard" class="btn btn-ghost btn-sm">Projects</a>
          </div>
        </header>
        <div class="account-grid">
          <section id="github-connect" class="panel svc-panel account-span-2"><app-github-connection /></section>
          <section class="panel svc-panel"><app-profile-form /></section>
          <section class="panel svc-panel">
            <h3>Security</h3>
            <app-password-form />
            <app-two-factor />
            <app-sign-out-everywhere />
          </section>
          <section class="panel svc-panel"><app-email-preferences /></section>
          <section class="panel svc-panel"><app-access-status /></section>
        </div>
      </div>
    </div>
  `
})
export class AccountPageComponent {}
