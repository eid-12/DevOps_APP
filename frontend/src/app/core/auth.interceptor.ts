import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { environment } from '@env/environment';
import { AuthService } from './auth.service';

const API = environment.apiBaseUrl || '/api';

/** Signs requests to CloudBase's API, and only those, with the session token. */
export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const auth = inject(AuthService);
  if (!request.url.startsWith(`${API}/`) || !auth.hasValidToken()) return next(request);
  return next(request.clone({ setHeaders: { Authorization: `Bearer ${auth.token()}` } }));
};
