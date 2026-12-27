import { ResolveFn, Routes } from '@angular/router';
import { authenticatedGuard, guestGuard } from '@core/auth.guard';

const TITLES: Record<string, string> = {
  register: 'Create account',
  verify: 'Verify email',
  forgot: 'Reset password'
};

/** One page shows several forms; the tab and the history name the open one. */
const formTitle: ResolveFn<string> = route => {
  const page = route.queryParamMap.has('token') ? 'Choose a new password' : TITLES[route.queryParamMap.get('mode') ?? ''];
  return `${page ?? 'Sign in'} · CloudBase`;
};

/** Sign-in / register / reset + GitHub OAuth callback */
export const AUTH_ROUTES: Routes = [
  {
    path: '',
    title: formTitle,
    runGuardsAndResolvers: 'pathParamsOrQueryParamsChange',
    canActivate: [guestGuard],
    loadComponent: () => import('./auth-page.component').then(m => m.AuthPageComponent)
  },
  {
    path: 'github/callback',
    title: 'Connecting GitHub…',
    canActivate: [authenticatedGuard],
    loadComponent: () => import('./github-callback-page.component').then(m => m.GitHubCallbackPageComponent)
  }
];
