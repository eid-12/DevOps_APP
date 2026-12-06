import { CommonModule } from '@angular/common';
import {
  Component,
  DestroyRef,
  OnInit,
  computed,
  inject,
  signal
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  FormBuilder,
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  ValidationErrors,
  ValidatorFn,
  Validators
} from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { EMPTY } from 'rxjs';
import { catchError, finalize, switchMap, tap } from 'rxjs/operators';
import { AuthService } from '../core/auth.service';
import { AppConfigService } from '../core/app-config.service';
import { isSafeReturnUrl } from '../core/auth.guard';
type AuthMode = 'login' | 'register' | 'forgot' | 'reset' | 'verify';
type FieldName = 'name' | 'email' | 'password' | 'confirmPassword' | 'code';

/** Stricter than Angular's default email validator. */
const EMAIL_PATTERN = /^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}$/;

/** 8 to 72 characters (BCrypt reads only 72 bytes), upper, lower, digit, special. */
const STRONG_PASSWORD = /^(?=.*[a-z])(?=.*[A-Z])(?=.*\d)(?=.*[@$!%*?&#._-]).{8,72}$/;

function passwordMatchValidator(passwordKey: string, confirmKey: string): ValidatorFn {
  return (group: AbstractControl): ValidationErrors | null => {
    const password = group.get(passwordKey);
    const confirm = group.get(confirmKey);
    if (!password || !confirm) return null;
    if (!confirm.value) return null;
    if (password.value !== confirm.value) {
      confirm.setErrors({ ...(confirm.errors ?? {}), mismatch: true });
      return { mismatch: true };
    }
    if (confirm.hasError('mismatch')) {
      const { mismatch: _removed, ...rest } = confirm.errors ?? {};
      confirm.setErrors(Object.keys(rest).length ? rest : null);
    }
    return null;
  };
}

import { friendlyApiMessage } from '../core/friendly-error';

const PENDING_VERIFY_KEY = 'cloudbase.pendingVerificationEmail';

@Component({
  selector: 'app-auth-page',
  standalone: true,
  imports: [CommonModule, ReactiveFormsModule],
  template: `
    <div class="page">
      <div class="container auth-layout">
        <aside class="panel auth-side">
          <p class="section-label">Secure Access</p>
          <h1 class="section-title">{{ mode() === 'register' ? 'Start deploying in minutes' : 'Welcome to CloudBase' }}</h1>
          <p class="section-desc">
            @if (mode() === 'register') {
              Create a free account. Once an admin approves it, connect GitHub and every push goes live.
            } @else {
              Sign in to manage deployments, monitor containers, and access your private cloud dashboard.
            }
          </p>
          <ul class="auth-points">
            <li><span class="auth-point-icon" aria-hidden="true">↗</span>Push to GitHub, and every commit deploys itself</li>
            <li><span class="auth-point-icon" aria-hidden="true">⛨</span>Each project runs on its own private network</li>
            <li><span class="auth-point-icon" aria-hidden="true">✓</span>Free plan for every account, no credit card</li>
          </ul>
        </aside>

        <section class="panel auth-form-panel">
          <nav class="auth-tabs" role="tablist" aria-label="Auth mode">
            @for (item of modes; track item.id) {
              <button
                type="button"
                role="tab"
                class="auth-tab"
                [class.is-active]="mode() === item.id"
                [attr.aria-selected]="mode() === item.id"
                (click)="setMode(item.id)"
              >
                {{ item.label }}
              </button>
            }
          </nav>

          <h2 class="auth-form-title">{{ copy().title }}</h2>
          <p class="muted auth-form-sub">{{ copy().subtitle }}</p>

          @if (twoFactorToken()) {
          <form class="auth-form" [formGroup]="twoFactorForm" (ngSubmit)="submitTwoFactor()" novalidate>
            <p class="muted auth-form-sub">
              Open your authenticator app and enter the 6-digit code for CloudBase.
              Lost your phone? Enter one of your recovery codes instead.
            </p>
            <div class="field">
              <label for="auth-2fa">Authentication code</label>
              <input
                id="auth-2fa"
                formControlName="code"
                inputmode="numeric"
                maxlength="20"
                placeholder="123456"
                autocomplete="one-time-code"
              />
            </div>
            @if (feedback()) {
              <div class="pill" role="status" [class.pill-emerald]="feedback()!.kind === 'success'" [class.pill-red]="feedback()!.kind === 'error'">
                {{ feedback()!.text }}
              </div>
            }
            <button type="submit" class="btn btn-primary auth-submit" [disabled]="loading() || !twoFactorCode.value.trim()">
              {{ loading() ? 'Checking…' : 'Verify and sign in' }}
            </button>
            <button type="button" class="btn btn-ghost auth-submit" [disabled]="loading()" (click)="cancelTwoFactor()">
              Back
            </button>
          </form>
          } @else {
          <form class="auth-form" [formGroup]="form" (ngSubmit)="submit()" novalidate>
            @if (mode() === 'register') {
              <div class="field">
                <label for="auth-name">Full name</label>
                <input id="auth-name" formControlName="name" autocomplete="name" placeholder="Your name" />
                @if (showError('name')) {
                  <small class="auth-error">{{ fieldError('name') }}</small>
                }
              </div>
            }

            @if (mode() !== 'reset') {
              <div class="field">
                <label for="auth-email">Email</label>
                <input
                  id="auth-email"
                  type="email"
                  formControlName="email"
                  autocomplete="email"
                  placeholder="you@company.com"
                  [readonly]="mode() === 'verify' && emailLocked()"
                />
                @if (showError('email')) {
                  <small class="auth-error">{{ fieldError('email') }}</small>
                }
        </div>
            }

            @if (mode() === 'verify') {
              <div class="field">
                <label for="auth-code">Verification code</label>
                <input
                  id="auth-code"
                  formControlName="code"
                  inputmode="numeric"
                  maxlength="6"
                  placeholder="123456"
                  autocomplete="one-time-code"
                />
                @if (showError('code')) {
                  <small class="auth-error">{{ fieldError('code') }}</small>
                }
          </div>
            }

            @if (mode() !== 'forgot' && mode() !== 'verify') {
          <div class="field">
                <div class="auth-label-row">
                  <label for="auth-password">{{ mode() === 'reset' ? 'New password' : 'Password' }}</label>
                  @if (mode() === 'login') {
                    <button type="button" class="auth-link" (click)="setMode('forgot')">Forgot?</button>
                  }
                </div>
                <div class="password-wrap">
                  <input
                    id="auth-password"
                    [type]="showPassword() ? 'text' : 'password'"
                    formControlName="password"
                    [attr.autocomplete]="mode() === 'login' ? 'current-password' : 'new-password'"
                    [attr.placeholder]="mode() === 'login' ? 'Your password' : 'At least 8 characters'"
                  />
                  <button
                    type="button"
                    class="password-toggle"
                    (click)="toggleShowPassword()"
                    [attr.aria-label]="showPassword() ? 'Hide password' : 'Show password'"
                  >
                    @if (showPassword()) {
                      <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8">
                        <path d="M3 3l18 18" />
                        <path d="M10.6 10.6a2 2 0 002.8 2.8" />
                        <path d="M9.9 5.1A9.8 9.8 0 0112 5c5 0 9.3 3.1 11 7-0.6 1.4-1.5 2.7-2.7 3.7" />
                        <path d="M6.1 6.1C4.2 7.4 2.7 9.2 1.5 12c1.7 3.9 6 7 10.5 7 1.4 0 2.8-.3 4-.8" />
                      </svg>
                    } @else {
                      <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8">
                        <path d="M1.5 12C3.2 8.1 7.5 5 12 5s8.8 3.1 10.5 7c-1.7 3.9-6 7-10.5 7S3.2 15.9 1.5 12z" />
                        <circle cx="12" cy="12" r="3" />
                      </svg>
                    }
                  </button>
                </div>
                @if (showError('password')) {
                  <small class="auth-error">{{ fieldError('password') }}</small>
                }
                @if (mode() === 'register' || mode() === 'reset') {
                  <ul class="password-rules" aria-label="Password requirements">
                    <li [class.ok]="liveRules.length">8 to 72 characters</li>
                    <li [class.ok]="liveRules.upper">One uppercase letter</li>
                    <li [class.ok]="liveRules.lower">One lowercase letter</li>
                    <li [class.ok]="liveRules.digit">One number</li>
                    <li [class.ok]="liveRules.special">One special character (&#64; $ ! % * ? # . _ -)</li>
                  </ul>
                }
          </div>
            }

            @if (mode() === 'register' || mode() === 'reset') {
          <div class="field">
                <label for="auth-confirm">Confirm password</label>
                <div class="password-wrap">
                  <input
                    id="auth-confirm"
                    [type]="showConfirmPassword() ? 'text' : 'password'"
                    formControlName="confirmPassword"
                    autocomplete="new-password"
                    placeholder="Repeat the password"
                  />
                  <button
                    type="button"
                    class="password-toggle"
                    (click)="toggleShowConfirmPassword()"
                    [attr.aria-label]="showConfirmPassword() ? 'Hide confirm password' : 'Show confirm password'"
                  >
                    @if (showConfirmPassword()) {
                      <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8">
                        <path d="M3 3l18 18" />
                        <path d="M10.6 10.6a2 2 0 002.8 2.8" />
                        <path d="M9.9 5.1A9.8 9.8 0 0112 5c5 0 9.3 3.1 11 7-0.6 1.4-1.5 2.7-2.7 3.7" />
                        <path d="M6.1 6.1C4.2 7.4 2.7 9.2 1.5 12c1.7 3.9 6 7 10.5 7 1.4 0 2.8-.3 4-.8" />
                      </svg>
                    } @else {
                      <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8">
                        <path d="M1.5 12C3.2 8.1 7.5 5 12 5s8.8 3.1 10.5 7c-1.7 3.9-6 7-10.5 7S3.2 15.9 1.5 12z" />
                        <circle cx="12" cy="12" r="3" />
                      </svg>
                    }
                  </button>
                </div>
                @if (showError('confirmPassword')) {
                  <small class="auth-error">{{ fieldError('confirmPassword') }}</small>
                }
              </div>
            }

            @if (feedback()) {
              <div
                class="pill"
                role="status"
                [class.pill-emerald]="feedback()!.kind === 'success'"
                [class.pill-red]="feedback()!.kind === 'error'"
              >
                {{ feedback()!.text }}
          </div>
            }

            <button
              type="submit"
              class="btn btn-primary auth-submit"
              [disabled]="loading() || (mode() === 'forgot' && emailCooldown() > 0)"
            >
              {{ submitLabel() }}
            </button>

            @if (mode() === 'verify') {
              <button
                type="button"
                class="btn btn-ghost auth-submit"
                [disabled]="loading() || emailCooldown() > 0"
                (click)="resendCode()"
              >
                @if (emailCooldown() > 0) {
                  Resend code ({{ emailCooldown() }}s)
                } @else {
                  Resend code
                }
          </button>
            }
        </form>
          }

          <p class="auth-switch muted" [hidden]="!!twoFactorToken()">
            @if (mode() === 'login') {
              New here?
              <button type="button" class="auth-link" (click)="setMode('register')">Create account</button>
              <br />
              Have a code?
              <button type="button" class="auth-link" (click)="openVerify()">Verify email</button>
            } @else if (mode() === 'register') {
              Already have access?
              <button type="button" class="auth-link" (click)="setMode('login')">Sign in</button>
            } @else if (mode() === 'verify') {
              Finished here?
              <button type="button" class="auth-link" (click)="backToSignIn()">Back to sign in</button>
            } @else {
              Remembered it?
              <button type="button" class="auth-link" (click)="setMode('login')">Back to sign in</button>
            }
          </p>
    </section>
      </div>
    </div>
  `,
  styleUrls: ['./auth-page.component.scss']
})
export class AuthPageComponent implements OnInit {
  private readonly fb = inject(FormBuilder);
  private readonly auth = inject(AuthService);
  private readonly appConfig = inject(AppConfigService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);

  readonly modes: ReadonlyArray<{ id: AuthMode; label: string }> = [
    { id: 'login', label: 'Sign in' },
    { id: 'register', label: 'Sign up' },
    { id: 'forgot', label: 'Reset' }
  ];

  readonly mode = signal<AuthMode>('login');
  readonly loading = signal(false);
  readonly feedback = signal<{ kind: 'success' | 'error'; text: string } | null>(null);
  /** Set after a correct password on an account with two-step sign-in: the code step is showing. */
  readonly twoFactorToken = signal<string | null>(null);
  readonly twoFactorCode = new FormControl('', { nonNullable: true });
  /** Its own group, so Angular handles the submit (a bare <form> would reload the page). */
  readonly twoFactorForm = new FormGroup({ code: this.twoFactorCode });
  readonly submitted = signal(false);
  readonly resetToken = signal('');
  readonly showPassword = signal(false);
  readonly showConfirmPassword = signal(false);
  /** Seconds left before another verification / reset email can be requested. */
  readonly emailCooldown = signal(0);
  /** The verify screen is for a known account: show its email read-only. */
  readonly emailLocked = signal(false);

  private emailCooldownTimer: ReturnType<typeof setInterval> | null = null;

  constructor() {
    this.destroyRef.onDestroy(() => {
      if (this.emailCooldownTimer) {
        clearInterval(this.emailCooldownTimer);
        this.emailCooldownTimer = null;
      }
    });
  }

  readonly form = this.fb.nonNullable.group(
    {
    name: [''],
      email: ['', [Validators.required, Validators.pattern(EMAIL_PATTERN)]],
      password: ['', [Validators.required]],
      confirmPassword: [''],
      code: ['']
    },
    { validators: passwordMatchValidator('password', 'confirmPassword') }
  );

  readonly copy = computed(() => {
    const emailOn = this.appConfig.emailEnabled();
    switch (this.mode()) {
      case 'register':
        return {
          title: 'Create your account',
          subtitle: emailOn
            ? 'We’ll email a 6-digit code to verify your address.'
            : 'Create an account, then wait for an admin to enable Deploy.'
        };
      case 'verify':
        return {
          title: 'Verify your email',
          subtitle: 'Enter the 6-digit code we sent to confirm this inbox is yours.'
        };
      case 'forgot':
        return {
          title: 'Reset your password',
          subtitle: emailOn
            ? 'We’ll email a secure reset link if the account exists.'
            : 'Email delivery is off. Ask an administrator to reset your password.'
        };
      case 'reset':
        return {
          title: 'Choose a new password',
          subtitle: 'Enter a strong password, then confirm it.'
        };
      default:
        return {
          title: 'Sign in to your account',
          subtitle: 'Enter your credentials to access the platform.'
        };
    }
  });

  readonly submitLabel = computed(() => {
    if (this.loading()) return 'Please wait…';
    if (this.mode() === 'forgot' && this.emailCooldown() > 0) {
      return `Wait ${this.emailCooldown()}s`;
    }
    switch (this.mode()) {
      case 'register':
        return 'Create account';
      case 'verify':
        return 'Verify email';
      case 'forgot':
        return 'Send reset link';
      case 'reset':
        return 'Update password';
      default:
        return 'Sign in';
    }
  });

  ngOnInit(): void {
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((params) => {
      const token = params.get('token') ?? '';
      const requested = params.get('mode');
      if (requested === 'reset' || token) {
        this.resetToken.set(token);
        this.applyMode('reset', false);
        return;
      }
      if (requested === 'verify') {
        const email = params.get('email') || this.readPendingEmail();
        if (email) {
          this.form.patchValue({ email });
          this.emailLocked.set(true);
        }
        this.applyMode('verify', false);
        return;
      }
      if (requested === 'login' || requested === 'register' || requested === 'forgot') {
        this.applyMode(requested, false);
        if (requested === 'login' && params.get('reason') === 'expired') {
          this.feedback.set({
            kind: 'error',
            text: 'Your session expired after the time limit. Please sign in again.'
          });
        }
      } else {
        this.syncValidators('login');
      }
    });
  }

  passwordRules(value: string) {
    return {
      length: value.length >= 8 && value.length <= 72,
      upper: /[A-Z]/.test(value),
      lower: /[a-z]/.test(value),
      digit: /\d/.test(value),
      special: /[@$!%*?&#._-]/.test(value)
    };
  }

  /** Live checklist bound to current password control. */
  get liveRules() {
    return this.passwordRules(this.form.controls.password.value ?? '');
  }

  setMode(mode: AuthMode): void {
    this.applyMode(mode, true);
  }

  /** Returning without the password: the code alone completes verification. */
  openVerify(): void {
    const email = this.readPendingEmail();
    if (email) this.form.patchValue({ email });
    this.emailLocked.set(!!email);
    this.applyMode('verify', true);
  }

  backToSignIn(): void {
    this.clearPendingEmail();
    this.emailLocked.set(false);
    this.applyMode('login', true);
  }

  /** The email only, never the password or code; it survives refresh and closing the browser. */
  private openVerifyFor(email: string, feedback: { kind: 'success' | 'error'; text: string }): void {
    try {
      localStorage.setItem(PENDING_VERIFY_KEY, email);
    } catch {
      /* storage blocked: the URL state and signing in again still work */
    }
    this.form.patchValue({ code: '' });
    this.emailLocked.set(true);
    this.applyMode('verify', true);
    this.feedback.set(feedback);
  }

  private readPendingEmail(): string {
    try {
      return localStorage.getItem(PENDING_VERIFY_KEY) ?? '';
    } catch {
      return '';
    }
  }

  private clearPendingEmail(): void {
    try {
      localStorage.removeItem(PENDING_VERIFY_KEY);
    } catch {
      /* nothing stored */
    }
  }

  toggleShowPassword(): void {
    this.showPassword.update((v) => !v);
  }

  toggleShowConfirmPassword(): void {
    this.showConfirmPassword.update((v) => !v);
  }

  showError(controlName: FieldName): boolean {
    const control = this.form.controls[controlName];
    return control.invalid && (control.touched || this.submitted());
  }

  fieldError(controlName: FieldName): string {
    const control = this.form.controls[controlName];
    const errors = control.errors;
    if (!errors) return '';

    if (controlName === 'name') {
      if (errors['required']) return 'Full name is required.';
      if (errors['minlength']) return 'Name must be at least 2 characters.';
    }
    if (controlName === 'email') {
      if (errors['required']) return 'Email is required.';
      if (errors['pattern'] || errors['email']) return 'Enter a valid email like name@domain.com.';
    }
    if (controlName === 'password') {
      if (errors['required']) return 'Password is required.';
      if (errors['minlength']) return 'Password must be at least 8 characters.';
      if (errors['pattern']) {
        return 'Password needs 8 to 72 characters with upper, lower, number, and special character.';
      }
    }
    if (controlName === 'confirmPassword') {
      if (errors['required']) return 'Please confirm your password.';
      if (errors['mismatch']) return 'Passwords do not match.';
    }
    if (controlName === 'code') {
      if (errors['required']) return 'Verification code is required.';
      if (errors['pattern']) return 'Enter the 6-digit code from your email.';
    }
    return 'Invalid value.';
  }

  resendCode(): void {
    const email = this.form.controls.email.value;
    if (!email || this.emailCooldown() > 0 || this.loading()) return;
    this.loading.set(true);
    this.feedback.set(null);
    this.auth
      .resendVerification(email)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.loading.set(false))
      )
      .subscribe({
        next: (res) => {
          this.feedback.set({ kind: 'success', text: res.message });
          this.startEmailCooldown(60);
        },
        error: (err) => {
          this.feedback.set({ kind: 'error', text: this.readError(err) });
          this.applyCooldownFromError(err);
        }
      });
  }

  submit(): void {
    // A double click reaches here twice before the disabled button re-renders.
    if (this.loading()) return;
    this.submitted.set(true);
    this.feedback.set(null);
    this.syncValidators(this.mode());
    this.form.updateValueAndValidity();

    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }

    const { name, email, password, code } = this.form.getRawValue();
    this.loading.set(true);

    if (this.mode() === 'forgot') {
      if (this.emailCooldown() > 0) {
        this.loading.set(false);
        return;
      }
      this.auth
        .forgotPassword(email)
        .pipe(
          takeUntilDestroyed(this.destroyRef),
          finalize(() => this.loading.set(false))
        )
        .subscribe({
          next: (res) => {
            this.feedback.set({ kind: 'success', text: res.message });
            this.startEmailCooldown(60);
          },
          error: (err) => {
            this.feedback.set({ kind: 'error', text: this.readError(err) });
            this.applyCooldownFromError(err);
          }
        });
      return;
    }

    if (this.mode() === 'reset') {
      const token = this.resetToken();
      if (!token) {
        this.loading.set(false);
        this.feedback.set({ kind: 'error', text: 'Missing reset token. Open the link from your email.' });
        return;
      }
      this.auth
        .resetPassword(token, password)
        .pipe(
          takeUntilDestroyed(this.destroyRef),
          finalize(() => this.loading.set(false))
        )
        .subscribe({
          next: (res) => {
            this.feedback.set({ kind: 'success', text: res.message });
            this.applyMode('login', true);
          },
          error: (err) => {
            if ((err as { status?: number })?.status === 400 && /reset token/i.test(this.readError(err))) {
              // A used or expired link cannot be retried: go straight to requesting a new one.
              this.resetToken.set('');
              this.applyMode('forgot', true);
              this.feedback.set({ kind: 'error', text: 'This reset link has expired or was already used. Enter your email to get a new one.' });
              return;
            }
            this.feedback.set({ kind: 'error', text: this.readError(err) });
          }
        });
      return;
    }

    if (this.mode() === 'verify') {
      this.auth
        .verifyEmail(email, code.trim())
        .pipe(
          switchMap(res => {
            this.clearPendingEmail();
            this.emailLocked.set(false);
            this.form.patchValue({ code: '' });
            if (password) {
              // One subscription owns loading until verification AND automatic sign-in finish.
              return this.auth.login({ email, password }).pipe(
                tap(response => {
                  this.feedback.set({ kind: 'success', text: res.message });
                  window.setTimeout(() => this.router.navigateByUrl(response.user.role === 'ADMIN' ? '/admin' : '/dashboard'), 400);
                }),
                catchError(() => {
                  this.applyMode('login', true);
                  this.feedback.set({ kind: 'success', text: res.message });
                  return EMPTY;
                })
              );
            }
            this.applyMode('login', true);
            this.feedback.set({ kind: 'success', text: res.message });
            return EMPTY;
          }),
          takeUntilDestroyed(this.destroyRef),
          finalize(() => this.loading.set(false))
        )
        .subscribe({
          error: (err) => {
            this.feedback.set({ kind: 'error', text: this.readError(err) });
            this.applyCooldownFromError(err);
          }
        });
      return;
    }

    const request$ =
      this.mode() === 'login'
        ? this.auth.login({ email, password })
        : this.auth.register({ name: name.trim(), email, password });

    request$
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.loading.set(false))
      )
      .subscribe({
        next: (response) => {
          if (response.twoFactorRequired && response.twoFactorToken) {
            this.twoFactorToken.set(response.twoFactorToken);
            this.twoFactorCode.setValue('');
            this.feedback.set(null);
            setTimeout(() => document.getElementById('auth-2fa')?.focus(), 0);
            return;
          }
          this.feedback.set({ kind: 'success', text: response.message });
          if (response.token) {
            const returnUrl = this.route.snapshot.queryParamMap.get('returnUrl');
            const target =
              returnUrl && isSafeReturnUrl(returnUrl)
                ? returnUrl
                : response.user.role === 'ADMIN'
                  ? '/admin'
                  : '/dashboard';
            window.setTimeout(() => this.router.navigateByUrl(target), 400);
          } else if (this.mode() === 'register') {
            this.openVerifyFor(email, { kind: 'success', text: response.message });
            this.startEmailCooldown(60);
          } else {
            this.applyMode('login', true);
          }
        },
        error: (err) => {
          if (this.mode() === 'login' && err?.status === 403 && /email not verified/i.test(this.readError(err))) {
            this.openVerifyFor(email, {
              kind: 'error',
              text: 'This email is not verified yet. Enter the 6-digit code from your inbox, or resend it. Codes expire after 15 minutes.'
            });
            return;
          }
          this.feedback.set({ kind: 'error', text: this.readError(err) });
        }
      });
  }

  submitTwoFactor(): void {
    const token = this.twoFactorToken();
    const code = this.twoFactorCode.value.trim();
    if (!token || !code || this.loading()) return;
    this.loading.set(true);
    this.feedback.set(null);
    this.auth.loginTwoFactor(token, code)
      .pipe(takeUntilDestroyed(this.destroyRef), finalize(() => this.loading.set(false)))
      .subscribe({
        next: response => {
          this.feedback.set({ kind: 'success', text: response.message });
          const returnUrl = this.route.snapshot.queryParamMap.get('returnUrl');
          const target = returnUrl && isSafeReturnUrl(returnUrl)
            ? returnUrl
            : response.user.role === 'ADMIN' ? '/admin' : '/dashboard';
          window.setTimeout(() => this.router.navigateByUrl(target), 400);
        },
        error: err => {
          const text = this.readError(err);
          this.twoFactorCode.setValue('');
          if (err?.status === 401 && /timed out/i.test(text)) {
            this.twoFactorToken.set(null); // back to the password step
          }
          this.feedback.set({ kind: 'error', text });
        }
      });
  }

  cancelTwoFactor(): void {
    this.twoFactorToken.set(null);
    this.twoFactorCode.setValue('');
    this.feedback.set(null);
  }

  private applyMode(mode: AuthMode, navigate: boolean): void {
    const changed = mode !== this.mode();
    this.mode.set(mode);
    this.submitted.set(false);
    this.showPassword.set(false);
    this.showConfirmPassword.set(false);
    // The URL update re-enters here with the same mode; that must keep the message just shown.
    if (mode !== 'verify' && changed) {
      this.feedback.set(null);
    }
    this.syncValidators(mode);

    if (navigate) {
      const queryParams: Record<string, string> = { mode };
      if (mode === 'reset' && this.resetToken()) {
        queryParams['token'] = this.resetToken();
      }
      this.router.navigate([], {
        relativeTo: this.route,
        queryParams,
        replaceUrl: true
      });
    }
  }

  private syncValidators(mode: AuthMode): void {
    const name = this.form.controls.name;
    const email = this.form.controls.email;
    const password = this.form.controls.password;
    const confirm = this.form.controls.confirmPassword;
    const code = this.form.controls.code;

    name.clearValidators();
    email.clearValidators();
    password.clearValidators();
    confirm.clearValidators();
    code.clearValidators();

    if (mode === 'register') {
      name.setValidators([Validators.required, Validators.minLength(2)]);
      email.setValidators([Validators.required, Validators.pattern(EMAIL_PATTERN)]);
      password.setValidators([Validators.required, Validators.pattern(STRONG_PASSWORD)]);
      confirm.setValidators([Validators.required]);
    } else if (mode === 'verify') {
      email.setValidators([Validators.required, Validators.pattern(EMAIL_PATTERN)]);
      code.setValidators([Validators.required, Validators.pattern(/^\d{6}$/)]);
    } else if (mode === 'reset') {
      password.setValidators([Validators.required, Validators.pattern(STRONG_PASSWORD)]);
      confirm.setValidators([Validators.required]);
    } else if (mode === 'forgot') {
      email.setValidators([Validators.required, Validators.pattern(EMAIL_PATTERN)]);
      password.setValue('');
      confirm.setValue('');
    } else {
      email.setValidators([Validators.required, Validators.pattern(EMAIL_PATTERN)]);
      password.setValidators([Validators.required, Validators.minLength(6)]);
    }

    name.updateValueAndValidity({ emitEvent: false });
    email.updateValueAndValidity({ emitEvent: false });
    password.updateValueAndValidity({ emitEvent: false });
    confirm.updateValueAndValidity({ emitEvent: false });
    code.updateValueAndValidity({ emitEvent: false });
    this.form.updateValueAndValidity({ emitEvent: false });
  }

  private startEmailCooldown(seconds: number): void {
    if (this.emailCooldownTimer) {
      clearInterval(this.emailCooldownTimer);
      this.emailCooldownTimer = null;
    }
    this.emailCooldown.set(Math.max(0, Math.floor(seconds)));
    if (this.emailCooldown() <= 0) return;
    this.emailCooldownTimer = setInterval(() => {
      const next = this.emailCooldown() - 1;
      this.emailCooldown.set(next);
      if (next <= 0 && this.emailCooldownTimer) {
        clearInterval(this.emailCooldownTimer);
        this.emailCooldownTimer = null;
      }
    }, 1000);
  }

  private applyCooldownFromError(error: unknown): void {
    const text = this.readError(error);
    const match = text.match(/(?:wait|in)\s+(\d+)\s+seconds/i);
    if (match) {
      this.startEmailCooldown(Number(match[1]));
    }
  }

  private readError(error: unknown): string {
    const err = error as {
      status?: number;
      error?: { message?: string; error?: string } | string;
      message?: string;
    };
    if (typeof err?.error === 'string' && err.error.trim()) return friendlyApiMessage(err, 'Request failed');
    if (err?.status === 0) return friendlyApiMessage(err, 'Request failed');
    if (err?.error && typeof err.error === 'object') {
      if (err.error.message) return err.error.message;
      if (err.error.error) return err.error.error;
    }
    return err?.message ?? 'Request failed';
  }
}
