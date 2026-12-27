import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { MessageService } from 'primeng/api';
import { Observable, catchError, finalize, map, of, shareReplay, tap } from 'rxjs';
import { environment } from '@env/environment';
import { AuthResponse, NotificationPrefs, TwoFactorEnabled, TwoFactorSetup, UserAccount } from './models';
import { isSafeReturnUrl } from './return-url';
import {
  clearStoredSession,
  readStoredToken,
  readStoredUser,
  sessionEnd,
  storeToken,
  storeUser
} from './stored-session';

const WARN_BEFORE_MS = 5 * 60 * 1000;
/** Going from page to page asks the API at most this often whether the session still stands. */
const RECHECK_MS = 20_000;
/** What the API answers when the token or its account is no longer good. */
const REFUSED = new Set([401, 403, 404]);

interface ApiMessage {
  message: string;
}

/** The signed-in user: their session in this browser and the requests that change their account. */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly messages = inject(MessageService);
  private readonly api = `${environment.apiBaseUrl || '/api'}/auth`;

  private readonly currentToken = signal('');
  private readonly currentUser = signal<UserAccount | null>(null);
  readonly token = this.currentToken.asReadonly();
  readonly user = this.currentUser.asReadonly();

  readonly isAuthenticated = computed(() => !!this.token() && !!this.user());
  readonly isAdmin = computed(() => this.user()?.role === 'ADMIN');
  /** Whether the user may create, deploy and change things. The API enforces the same rule. */
  readonly hasDeployAccess = computed(() => {
    const user = this.user();
    return !!user && (user.role === 'ADMIN' || (user.accountStatus === 'ACTIVE' && user.deploymentEnabled));
  });
  readonly isGitHubConnected = computed(() => !!this.user()?.github?.connected);
  readonly githubUsername = computed(() => this.user()?.github?.username ?? '');

  private checkedAt = 0;
  private check?: Observable<UserAccount | null>;
  private timers: ReturnType<typeof setTimeout>[] = [];

  constructor() {
    const token = readStoredToken();
    const user = readStoredUser();
    if (sessionEnd(token)) {
      this.useToken(token);
      if (user) this.currentUser.set(withDefaults(user));
    } else {
      clearStoredSession();
    }
  }

  // The session

  hasValidToken(): boolean {
    return sessionEnd(this.token()) !== null;
  }

  /**
   * The user as the API knows them now, or null when the session no longer stands (this browser is then signed out).
   * Route guards ask here: what the browser stored is never enough.
   */
  ensureSession(options: { fresh?: boolean } = {}): Observable<UserAccount | null> {
    if (!this.hasValidToken()) {
      this.logout();
      return of(null);
    }
    if (!options.fresh) {
      if (this.user() && Date.now() - this.checkedAt < RECHECK_MS) return of(this.user());
      if (this.check) return this.check;
    }
    const check = this.refreshMe().pipe(
      map(user => (user.accountStatus === 'SUSPENDED' ? null : user)),
      // During an outage the last known user stays: only the API's refusal ends a session.
      catchError((error: HttpErrorResponse) => of(REFUSED.has(error.status) ? null : this.user())),
      tap(user => (user ? (this.checkedAt = Date.now()) : this.logout())),
      finalize(() => (this.check = undefined)),
      shareReplay({ bufferSize: 1, refCount: true })
    );
    this.check = check;
    return check;
  }

  refreshMe(): Observable<UserAccount> {
    return this.keepUser(this.http.get<UserAccount>(`${this.api}/me`));
  }

  logout(): void {
    this.stopTimers();
    this.currentToken.set('');
    this.currentUser.set(null);
    this.checkedAt = 0;
    this.check = undefined;
    clearStoredSession();
  }

  // Signing in and up

  /** With two-step sign-in on, the answer holds a challenge instead of a session. */
  login(credentials: { email: string; password: string }): Observable<AuthResponse> {
    return this.keepSession(this.http.post<AuthResponse>(`${this.api}/login`, credentials));
  }

  /** The second step: the authenticator's code, or a recovery code, with the challenge of the first. */
  loginTwoFactor(twoFactorToken: string, code: string): Observable<AuthResponse> {
    return this.keepSession(this.http.post<AuthResponse>(`${this.api}/login/two-factor`, { twoFactorToken, code }));
  }

  register(account: { name: string; email: string; password: string }): Observable<AuthResponse> {
    return this.keepSession(this.http.post<AuthResponse>(`${this.api}/register`, account));
  }

  verifyEmail(email: string, code: string): Observable<ApiMessage> {
    return this.http.post<ApiMessage>(`${this.api}/verify-email`, { email, code });
  }

  resendVerification(email: string): Observable<ApiMessage> {
    return this.http.post<ApiMessage>(`${this.api}/resend-verification`, { email });
  }

  forgotPassword(email: string): Observable<ApiMessage> {
    return this.http.post<ApiMessage>(`${this.api}/forgot-password`, { email });
  }

  resetPassword(token: string, password: string): Observable<ApiMessage> {
    return this.http.post<ApiMessage>(`${this.api}/reset-password`, { token, password });
  }

  // The account

  updateName(name: string): Observable<UserAccount> {
    return this.keepUser(this.http.put<UserAccount>(`${this.api}/profile`, { name }));
  }

  /** Ends every other session; this one continues with the fresh token of the answer. */
  changePassword(currentPassword: string, newPassword: string): Observable<AuthResponse> {
    return this.keepSession(this.http.post<AuthResponse>(`${this.api}/change-password`, { currentPassword, newPassword }));
  }

  /** Ends every session of the account, this one included. */
  signOutEverywhere(): Observable<ApiMessage> {
    return this.http.post<ApiMessage>(`${this.api}/sign-out-everywhere`, {}).pipe(tap(() => this.logout()));
  }

  startTwoFactor(): Observable<TwoFactorSetup> {
    return this.http.post<TwoFactorSetup>(`${this.api}/two-factor/setup`, {});
  }

  /** Turns two-step sign-in on and returns the recovery codes. Ends every other session. */
  enableTwoFactor(password: string, code: string): Observable<string[]> {
    return this.http.post<TwoFactorEnabled>(`${this.api}/two-factor/enable`, { password, code }).pipe(
      tap(enabled => this.useSession(enabled.session)),
      map(enabled => enabled.recoveryCodes)
    );
  }

  disableTwoFactor(password: string, code: string): Observable<UserAccount> {
    return this.keepUser(this.http.post<UserAccount>(`${this.api}/two-factor/disable`, { password, code }));
  }

  updateNotifications(preferences: NotificationPrefs): Observable<UserAccount> {
    return this.keepUser(this.http.put<UserAccount>(`${this.api}/notifications`, preferences));
  }

  disconnectGitHub(): Observable<UserAccount> {
    return this.keepUser(this.http.delete<UserAccount>(`${this.api}/github`));
  }

  dismissOnboarding(): Observable<UserAccount> {
    return this.keepUser(this.http.post<UserAccount>(`${this.api}/onboarding/dismiss`, {}));
  }

  // Keeping the session

  private keepUser(response: Observable<UserAccount>): Observable<UserAccount> {
    return response.pipe(map(withDefaults), tap(user => this.useUser(user)));
  }

  private keepSession(response: Observable<AuthResponse>): Observable<AuthResponse> {
    // A challenge or an account still to be verified comes without a token: nobody is signed in yet.
    return response.pipe(tap(session => {
      if (session.token) this.useSession(session);
    }));
  }

  private useSession(session: AuthResponse): void {
    storeToken(session.token);
    this.useToken(session.token);
    this.useUser(withDefaults(session.user));
    this.checkedAt = Date.now();
  }

  private useUser(user: UserAccount): void {
    storeUser(user);
    this.currentUser.set(user);
  }

  private useToken(token: string): void {
    this.currentToken.set(token);
    this.stopTimers();
    const left = (sessionEnd(token) ?? 0) - Date.now();
    if (left > WARN_BEFORE_MS) this.timers.push(setTimeout(() => this.warnOfEnd(), left - WARN_BEFORE_MS));
    this.timers.push(setTimeout(() => this.expire(), left));
  }

  private stopTimers(): void {
    this.timers.forEach(clearTimeout);
    this.timers = [];
  }

  private warnOfEnd(): void {
    this.messages.add({
      severity: 'warn',
      summary: 'Session ending soon',
      detail: 'Your session ends in about 5 minutes. Save your work, then sign in again.',
      life: 12_000
    });
  }

  private expire(): void {
    const page = this.router.url;
    this.logout();
    void this.router.navigate(['/auth'], {
      queryParams: { mode: 'login', reason: 'expired', ...(isSafeReturnUrl(page) ? { returnUrl: page } : {}) }
    });
  }
}

/** The API leaves out what an account never set. */
function withDefaults(user: UserAccount): UserAccount {
  return {
    ...user,
    github: user.github?.connected ? user.github : null,
    notifications: user.notifications ?? { emailDeployments: true, emailFailures: true, emailWeeklyUsage: false }
  };
}
