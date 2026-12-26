import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, throwError } from 'rxjs';
import { AuthService } from './auth.service';
import { isSafeReturnUrl } from './return-url';

/** A 401 of these is about what was typed or about GitHub; of "me", the route guards take care. */
const NOT_ABOUT_THE_SESSION = /\/auth\/(login|register|github|me)(\/|$)/;

/** Goes to the sign-in page when the API no longer accepts the session. Every other failure is the page's to show. */
export const apiErrorInterceptor: HttpInterceptorFn = (request, next) => {
  const auth = inject(AuthService);
  const router = inject(Router);

  return next(request).pipe(catchError((error: unknown) => {
    if (error instanceof HttpErrorResponse && error.status === 401 && !NOT_ABOUT_THE_SESSION.test(request.url)) {
      auth.logout();
      void router.navigate(['/auth'], {
        queryParams: { mode: 'login', ...(isSafeReturnUrl(router.url) ? { returnUrl: router.url } : {}) }
      });
    }
    return throwError(() => error);
  }));
};
