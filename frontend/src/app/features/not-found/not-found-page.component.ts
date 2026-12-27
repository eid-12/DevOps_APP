import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { AuthService } from '@core/auth.service';

/** An address that leads nowhere, such as a mistyped or an old link. */
@Component({
  selector: 'app-not-found-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink],
  template: `
    <div class="page">
      <div class="container not-found">
        <p class="section-label">404</p>
        <h1 class="page-title">This page does not exist</h1>
        <p class="muted">Nothing is at <code>{{ path }}</code>. The link may be old or mistyped.</p>
        <div class="hero-actions">
          @if (auth.isAuthenticated()) {
            <a routerLink="/dashboard" class="btn btn-primary">Open projects</a>
            <a routerLink="/help" class="btn btn-ghost">Help</a>
          } @else {
            <a routerLink="/" class="btn btn-primary">Home page</a>
            <a routerLink="/auth" [queryParams]="{ mode: 'login' }" class="btn btn-ghost">Sign in</a>
          }
        </div>
      </div>
    </div>
  `,
  styles: `
    .not-found { max-width: 40rem; padding-block: 4rem; }
    code { overflow-wrap: anywhere; }
  `
})
export class NotFoundPageComponent {
  protected readonly auth = inject(AuthService);
  protected readonly path = inject(Router).url.split(/[?#]/)[0].slice(0, 120);
}
