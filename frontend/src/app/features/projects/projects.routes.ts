import { CanDeactivateFn, Routes } from '@angular/router';
import { authenticatedGuard } from '@core/auth.guard';

const askAboutUnsaved: CanDeactivateFn<{ mayLeave(): boolean }> = page => page.mayLeave();

/** The list of projects. */
export const DASHBOARD_ROUTES: Routes = [
  {
    path: '',
    title: 'Dashboard · CloudBase',
    canActivate: [authenticatedGuard],
    data: { preload: true },
    loadComponent: () => import('./list/projects-page.component').then(m => m.ProjectsPageComponent)
  }
];

/** A project and its services. The list of projects is the dashboard. */
export const PROJECTS_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: '/dashboard' },
  // Before :projectId, so that "new" is not taken for an id.
  { path: 'new', pathMatch: 'full', redirectTo: '/dashboard?create=1' },
  {
    path: ':projectId',
    title: 'Project · CloudBase',
    canActivate: [authenticatedGuard],
    data: { preload: true },
    loadComponent: () => import('./project/project-page.component').then(m => m.ProjectPageComponent)
  },
  {
    path: ':projectId/services/:serviceId',
    title: 'Service · CloudBase',
    canActivate: [authenticatedGuard],
    canDeactivate: [askAboutUnsaved],
    data: { preload: true },
    loadComponent: () => import('@features/service/service-page.component').then(m => m.ServicePageComponent)
  }
];
