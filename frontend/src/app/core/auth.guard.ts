import { inject } from '@angular/core';
import { CanActivateFn, CanMatchFn, Router, UrlTree } from '@angular/router';
import { Observable, map, of } from 'rxjs';
import { AuthService } from './auth.service';
import { UserAccount } from './models';
import { isSafeReturnUrl } from './return-url';

/** Pages for signed-in users. The API confirms the session; what the browser stored is not enough. */
export const authenticatedGuard: CanActivateFn = (_route, state) => signedIn(state.url);
/** The same before a page's code is even downloaded. */
export const authenticatedMatch: CanMatchFn = (_route, segments) => signedIn('/' + segments.join('/'));

/** Administrators only. The role is asked from the API each time instead of taken from the last check. */
export const adminGuard: CanActivateFn = (_route, state) => signedIn(state.url, true);
export const adminMatch: CanMatchFn = (_route, segments) => signedIn('/' + segments.join('/'), true);

/** Pages for visitors: someone who is signed in goes to their own start page. */
export const guestGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  const router = inject(Router);
  if (!auth.isAuthenticated() || !auth.hasValidToken()) return true;
  return auth.ensureSession().pipe(map(user => {
    if (!user) return true;
    return isUnverified(user) ? verifyPage(router, user) : router.parseUrl(startPage(user));
  }));
};

/** Where a user lands after signing in. */
export function startPage(user: UserAccount): string {
  return user.role === 'ADMIN' ? '/admin' : '/dashboard';
}

function signedIn(url: string, admin = false): Observable<boolean | UrlTree> {
  const auth = inject(AuthService);
  const router = inject(Router);
  if (!auth.hasValidToken()) {
    auth.logout();
    return of(signInPage(router, url));
  }
  return auth.ensureSession({ fresh: admin }).pipe(map(user => {
    if (!user) return signInPage(router, url);
    if (isUnverified(user)) return verifyPage(router, user);
    return !admin || user.role === 'ADMIN' || router.parseUrl('/dashboard');
  }));
}

function isUnverified(user: UserAccount): boolean {
  return user.accountStatus === 'PENDING_ACTIVATION' || user.emailVerified === false;
}

function signInPage(router: Router, returnUrl: string): UrlTree {
  return router.createUrlTree(['/auth'], {
    queryParams: { mode: 'login', ...(isSafeReturnUrl(returnUrl) ? { returnUrl } : {}) }
  });
}

function verifyPage(router: Router, user: UserAccount): UrlTree {
  return router.createUrlTree(['/auth'], { queryParams: { mode: 'verify', email: user.email } });
}
