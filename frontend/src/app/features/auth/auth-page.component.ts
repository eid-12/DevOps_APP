import { ChangeDetectionStrategy, Component, OnInit, computed, effect, inject, input } from '@angular/core';
import { AppConfigService } from '@core/app-config.service';
import { AUTH_MODES, AuthFlow, AuthMode } from './auth-flow';
import { ForgotFormComponent } from './forms/forgot-form.component';
import { ResetFormComponent } from './forms/reset-form.component';
import { SignInFormComponent } from './forms/sign-in-form.component';
import { SignUpFormComponent } from './forms/sign-up-form.component';
import { TwoFactorFormComponent } from './forms/two-factor-form.component';
import { VerifyFormComponent } from './forms/verify-form.component';

const TABS: ReadonlyArray<{ mode: AuthMode; label: string }> = [
  { mode: 'login', label: 'Sign in' },
  { mode: 'register', label: 'Sign up' },
  { mode: 'forgot', label: 'Reset' }
];

/** Signing in and up, verifying an email and resetting a password: one form at a time. */
@Component({
  selector: 'app-auth-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [AuthFlow],
  imports: [
    ForgotFormComponent,
    ResetFormComponent,
    SignInFormComponent,
    SignUpFormComponent,
    TwoFactorFormComponent,
    VerifyFormComponent
  ],
  template: `
    <div class="page">
      <div class="container auth-layout">
        <aside class="auth-side">
          <h1 class="section-title">{{ openMode() === 'register' ? 'Start deploying in minutes' : 'Welcome to CloudBase' }}</h1>
          <p class="section-desc">
            {{ openMode() === 'register'
              ? 'Create a free account. Once an admin approves it, connect GitHub and every push goes live.'
              : 'Your projects, their logs and their addresses are one sign-in away.' }}
          </p>
          <ul class="auth-points">
            <li>Push to GitHub and the new version deploys itself</li>
            <li>Each project runs on its own private network</li>
            <li>Every account is free, no card needed</li>
          </ul>
        </aside>

        <section class="panel auth-form-panel">
          <nav class="auth-tabs" role="tablist" aria-label="Account access">
            @for (tab of tabs; track tab.mode) {
              <button
                type="button"
                role="tab"
                class="auth-tab"
                [class.is-active]="openMode() === tab.mode"
                [attr.aria-selected]="openMode() === tab.mode"
                (click)="flow.go(tab.mode)"
              >{{ tab.label }}</button>
            }
          </nav>
          <h2 class="auth-form-title">{{ heading().title }}</h2>
          <p class="muted auth-form-sub">{{ heading().text }}</p>

          @if (flow.challenge()) {
            <app-two-factor-form />
          } @else {
            @switch (openMode()) {
              @case ('login') { <app-sign-in-form /> }
              @case ('register') { <app-sign-up-form /> }
              @case ('verify') { <app-verify-form /> }
              @case ('forgot') { <app-forgot-form /> }
              @case ('reset') { <app-reset-form [token]="token() ?? ''" /> }
            }
            <p class="auth-switch muted">
              @switch (openMode()) {
                @case ('login') {
                  New here? <button type="button" class="auth-link" (click)="flow.go('register')">Create account</button><br />
                  Have a code? <button type="button" class="auth-link" (click)="flow.go('verify')">Verify email</button>
                }
                @case ('register') {
                  Already have access? <button type="button" class="auth-link" (click)="flow.go('login')">Sign in</button>
                }
                @case ('verify') {
                  Finished here? <button type="button" class="auth-link" (click)="leaveVerification()">Back to sign in</button>
                }
                @default {
                  Remembered it? <button type="button" class="auth-link" (click)="flow.go('login')">Back to sign in</button>
                }
              }
            </p>
          }
        </section>
      </div>
    </div>
  `
})
export class AuthPageComponent implements OnInit {
  // From the address.
  readonly mode = input<string>();
  /** A password-reset link's token. */
  readonly token = input<string>();
  readonly email = input<string>();
  readonly reason = input<string>();
  readonly returnUrl = input<string>();

  protected readonly flow = inject(AuthFlow);
  private readonly config = inject(AppConfigService);

  protected readonly tabs = TABS;
  protected readonly openMode = computed<AuthMode>(() =>
    this.token() ? 'reset' : AUTH_MODES.find(mode => mode === this.mode()) ?? 'login');
  protected readonly heading = computed(() => headingOf(this.openMode(), this.config.emailEnabled()));

  constructor() {
    effect(() => {
      this.flow.mode.set(this.openMode());
      this.flow.returnUrl.set(this.returnUrl() ?? '');
    });
  }

  ngOnInit(): void {
    this.flow.mode.set(this.openMode());
    this.flow.email.set(this.email() ?? '');
    if (this.reason() === 'expired') this.flow.say('Your session expired after the time limit. Please sign in again.', 'error');
    if (this.reason() === 'suspended') this.flow.say('This account is suspended.', 'error');
  }

  protected leaveVerification(): void {
    this.flow.forgetPendingEmail();
    this.flow.go('login');
  }
}

function headingOf(mode: AuthMode, emailEnabled: boolean): { title: string; text: string } {
  switch (mode) {
    case 'login':
      return { title: 'Sign in to your account', text: 'Use the email and password of your CloudBase account.' };
    case 'register':
      return {
        title: 'Create your account',
        text: emailEnabled
          ? 'We’ll email a 6-digit code to verify your address.'
          : 'Create an account, then wait for an admin to enable Deploy.'
      };
    case 'verify':
      return { title: 'Verify your email', text: 'Enter the 6-digit code we sent to confirm this inbox is yours.' };
    case 'forgot':
      return {
        title: 'Reset your password',
        text: emailEnabled
          ? 'We’ll email a secure reset link if the account exists.'
          : 'Email delivery is off. Ask an administrator to reset your password.'
      };
    case 'reset':
      return { title: 'Choose a new password', text: 'Enter a strong password, then confirm it.' };
  }
}
