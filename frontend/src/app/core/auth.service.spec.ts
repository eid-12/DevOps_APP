import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { MessageService } from 'primeng/api';
import { aToken, aUser } from '../../testing/fixtures';
import { AuthService } from './auth.service';
import { UserAccount } from './models';
import { readStoredToken, storeToken, storeUser } from './stored-session';

describe('AuthService', () => {
  let http: HttpTestingController;

  /** The service as it starts in a browser that holds this session. */
  function start(stored?: UserAccount): AuthService {
    if (stored) {
      storeToken(aToken());
      storeUser(stored);
    }
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), MessageService] });
    http = TestBed.inject(HttpTestingController);
    return TestBed.inject(AuthService);
  }

  const answerMe = () => http.expectOne(request => request.url.endsWith('/auth/me'));

  afterEach(() => {
    http.verify();
    TestBed.inject(AuthService).logout(); // stops its timers
  });

  it('starts signed out, and does not ask the API without a token', () => {
    const auth = start();
    let user: UserAccount | null | undefined;
    auth.ensureSession().subscribe(answer => (user = answer));
    expect(auth.isAuthenticated()).toBe(false);
    expect(user).toBeNull();
  });

  it('takes the role from the API, not from what the browser stored', () => {
    const auth = start(aUser({ role: 'ADMIN' }));
    auth.ensureSession({ fresh: true }).subscribe();
    answerMe().flush(aUser({ role: 'USER' }));
    expect(auth.isAdmin()).toBe(false);
  });

  it('asks once for several checks at the same time', () => {
    const auth = start(aUser());
    const answers: Array<UserAccount | null> = [];
    auth.ensureSession().subscribe(user => answers.push(user));
    auth.ensureSession().subscribe(user => answers.push(user));
    answerMe().flush(aUser());
    expect(answers.map(user => user?.id)).toEqual(['u1', 'u1']);
  });

  it.each([401, 403, 404])('signs out when the API refuses the session with %i', status => {
    const auth = start(aUser());
    auth.ensureSession().subscribe();
    answerMe().flush({}, { status, statusText: 'refused' });
    expect(auth.isAuthenticated()).toBe(false);
    expect(readStoredToken()).toBe('');
  });

  it.each([0, 500, 503])('keeps the session during an outage (%i)', status => {
    const auth = start(aUser());
    let user: UserAccount | null | undefined;
    auth.ensureSession().subscribe(answer => (user = answer));
    const request = answerMe();
    if (status) request.flush({}, { status, statusText: 'outage' });
    else request.error(new ProgressEvent('error'));
    expect(user?.id).toBe('u1');
    expect(auth.isAuthenticated()).toBe(true);
  });

  it('comes back to the open page after a session that ran out of time', () => {
    vi.useFakeTimers();
    try {
      const auth = start(aUser());
      const router = TestBed.inject(Router);
      vi.spyOn(router, 'url', 'get').mockReturnValue('/projects/p1?tab=variables');
      const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
      vi.advanceTimersByTime(24 * 60 * 60 * 1000);
      expect(auth.isAuthenticated()).toBe(false);
      expect(navigate).toHaveBeenCalledWith(['/auth'], {
        queryParams: { mode: 'login', reason: 'expired', returnUrl: '/projects/p1?tab=variables' }
      });
    } finally {
      vi.useRealTimers();
    }
  });

  it('is not signed in after a correct password while the second step is missing', () => {
    const auth = start();
    auth.login({ email: 'sara@example.test', password: 'x' }).subscribe();
    http.expectOne(request => request.url.endsWith('/auth/login'))
      .flush({ token: null, user: null, message: '', twoFactorRequired: true, twoFactorToken: 'challenge' });
    expect(auth.isAuthenticated()).toBe(false);
  });

  it.each([
    ['an approved account', aUser(), true],
    ['an administrator', aUser({ role: 'ADMIN', deploymentEnabled: false }), true],
    ['an account without approval', aUser({ deploymentEnabled: false }), false],
    ['a suspended account', aUser({ accountStatus: 'SUSPENDED' }), false]
  ])('knows whether %s may deploy', (_who, user, allowed) => {
    expect(start(user).hasDeployAccess()).toBe(allowed);
  });
});
