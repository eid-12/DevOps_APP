import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { Observable, Subject, finalize, switchMap, takeWhile, timer } from 'rxjs';
import { startPage } from '@core/auth.guard';
import { friendlyApiMessage } from '@core/friendly-error';
import { AuthResponse } from '@core/models';
import { isSafeReturnUrl } from '@core/return-url';
import { Notice } from '@shared/ui/notice.component';

export const AUTH_MODES = ['login', 'register', 'forgot', 'reset', 'verify'] as const;
export type AuthMode = (typeof AUTH_MODES)[number];

const PENDING_EMAIL_KEY = 'cloudbase.pendingVerificationEmail';
/** The API sends one email a minute to an address. */
const EMAIL_PAUSE_S = 60;

/**
 * What the forms of the sign-in page share: the request under way, its message, the typed email, and moving from one
 * form to the next. Which form is open is part of the address.
 */
@Injectable()
export class AuthFlow {
  private readonly router = inject(Router);

  /** Set by the page from its address. */
  readonly mode = signal<AuthMode>('login');
  readonly returnUrl = signal('');

  readonly loading = signal(false);
  readonly email = signal('');
  /** Typed on the way to the code, so that the right code also signs in. Kept in memory only. */
  password = '';
  /** Proof of a correct password on an account with two-step sign-in, whose code is asked for next. */
  readonly challenge = signal('');
  /** Seconds until another email can be asked for. */
  readonly emailPause = signal(0);
  private readonly said = signal<(Notice & { mode: AuthMode }) | null>(null);
  /** The message for the open form; one meant for another form is not shown. */
  readonly message = computed(() => (this.said()?.mode === this.mode() ? this.said() : null));

  private readonly pauses = new Subject<number>();

  constructor() {
    this.pauses.pipe(
      switchMap(seconds => timer(0, 1000).pipe(takeWhile(passed => {
        this.emailPause.set(seconds - passed);
        return passed < seconds;
      }))),
      takeUntilDestroyed(inject(DestroyRef))
    ).subscribe();
  }

  go(mode: AuthMode, message?: Notice): void {
    this.challenge.set('');
    this.said.set(message ? { ...message, mode } : null);
    void this.router.navigate(['/auth'], {
      queryParams: { mode, ...(this.returnUrl() ? { returnUrl: this.returnUrl() } : {}) },
      replaceUrl: true
    });
  }

  say(text: string, tone: Notice['tone']): void {
    this.said.set({ text, tone, mode: this.mode() });
  }

  /**
   * Sends a form. A second submit while one is under way is ignored: a double click gets here before the button is
   * disabled. A failure is shown, unless the form deals with it itself by returning true.
   */
  send<T>(request: Observable<T>, done: (answer: T) => void, failed?: (text: string, status: number) => boolean): void {
    if (this.loading()) return;
    this.loading.set(true);
    this.said.set(null);
    request.pipe(finalize(() => this.loading.set(false))).subscribe({
      next: done,
      error: (error: { status: number }) => {
        const text = friendlyApiMessage(error, 'The request failed. Try again.');
        if (failed?.(text, error.status)) return;
        this.say(text, 'error');
        const wait = /(?:wait|in)\s+(\d+)\s+seconds/i.exec(text);
        if (wait) this.pauses.next(Number(wait[1]));
      }
    });
  }

  emailSent(text: string): void {
    this.say(text, 'ok');
    this.pauseEmails();
  }

  pauseEmails(): void {
    this.pauses.next(EMAIL_PAUSE_S);
  }

  signedIn(session: AuthResponse): void {
    const url = isSafeReturnUrl(this.returnUrl()) ? this.returnUrl() : startPage(session.user);
    void this.router.navigateByUrl(url);
  }

  // The address that waits for its code is remembered, so the code can still be entered after closing the browser.

  verify(account: { email: string; password: string }, message: Notice): void {
    try {
      localStorage.setItem(PENDING_EMAIL_KEY, account.email);
    } catch { /* storage is blocked: signing in leads back here too */ }
    this.email.set(account.email);
    this.password = account.password;
    this.go('verify', message);
  }

  pendingEmail(): string {
    try {
      return localStorage.getItem(PENDING_EMAIL_KEY) ?? '';
    } catch {
      return '';
    }
  }

  forgetPendingEmail(): void {
    try {
      localStorage.removeItem(PENDING_EMAIL_KEY);
    } catch { /* nothing was stored */ }
  }
}
