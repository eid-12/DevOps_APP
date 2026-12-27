import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { filter } from 'rxjs';
import { AuthService } from '@core/auth.service';
import { DeployNotifierService } from '@core/deploy-notifier.service';
import { PublicLocaleService } from '@core/public-locale.service';
import { NotificationBellComponent } from './notification-bell.component';

/** The frame of every page: the bar at the top, the open page and the footer. */
@Component({
  selector: 'app-main-layout',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [NotificationBellComponent, RouterLink, RouterLinkActive, RouterOutlet],
  template: `
    <div [class.app-shell-footer-hidden]="auth.isAuthenticated()">
      <header class="navbar" [class.public-home-header]="locale.isHome()">
        <div class="container navbar-inner">
          <a class="navbar-brand" [routerLink]="auth.isAuthenticated() ? '/dashboard' : '/'" [attr.aria-label]="copy().homeLabel">CloudBase</a>
          <button
            type="button"
            class="navbar-toggle"
            [attr.aria-expanded]="menuOpen()"
            [attr.aria-label]="copy().menuLabel"
            (click)="menuOpen.set(!menuOpen())"
          >
            <span class="navbar-toggle-bar"></span>
            <span class="navbar-toggle-bar"></span>
            <span class="navbar-toggle-bar"></span>
          </button>

          <div class="navbar-menu" [class.is-open]="menuOpen()">
            <nav class="navbar-links" [attr.aria-label]="copy().nav">
              @for (link of links(); track link.url) {
                <a class="nav-link" [routerLink]="link.url" [class.active]="section() === link.url" [attr.aria-current]="section() === link.url ? 'page' : null">{{ link.label }}</a>
              }
            </nav>
            <div class="navbar-actions">
              @if (auth.user(); as user) {
                @if (!auth.isAdmin()) { <app-notification-bell /> }
                <a routerLink="/account" routerLinkActive="active" class="navbar-user" [attr.aria-label]="'Account settings for ' + user.name">
                  <span class="navbar-avatar" aria-hidden="true">{{ initials() }}</span>
                  <span class="navbar-user-name">{{ user.name }}</span>
                </a>
                <button type="button" class="btn btn-ghost btn-sm" (click)="signOut()">Sign out</button>
              } @else {
                <a routerLink="/auth" [queryParams]="{ mode: 'login' }" class="btn btn-ghost btn-sm">{{ copy().login }}</a>
                <a routerLink="/auth" [queryParams]="{ mode: 'register' }" class="btn btn-primary btn-sm">{{ copy().register }}</a>
              }
            </div>
          </div>
        </div>
      </header>

      <main class="app-main"><router-outlet /></main>

      <footer class="footer">
        <div class="container footer-inner">
          <span class="footer-copy">{{ copyright() }}</span>
          <div id="contact" class="footer-contact">
            <a class="footer-contact-link" href="mailto:eid.rawwaf@gmail.com">eid.rawwaf&#64;gmail.com</a>
            <a class="footer-contact-link" href="https://www.linkedin.com/in/eid-rawaf-alrashidi-09b260256" target="_blank" rel="noopener noreferrer">Eid Rawaf</a>
          </div>
        </div>
      </footer>
    </div>
  `
})
export class MainLayoutComponent {
  protected readonly auth = inject(AuthService);
  protected readonly locale = inject(PublicLocaleService);
  protected readonly copy = this.locale.copy;
  /** The texts name the year they were written in; visitors see the current one. */
  protected readonly copyright = computed(() => this.copy().footer.replace(/\d{4}/, String(new Date().getFullYear())));
  private readonly router = inject(Router);

  /** The open part of the site. A project and its services belong to the list of projects. */
  protected readonly section = signal(sectionOf(this.router.url));

  protected readonly menuOpen = signal(false);
  protected readonly links = computed(() => {
    if (!this.auth.isAuthenticated()) return [];
    return [
      { url: '/dashboard', label: 'Projects' },
      { url: '/billing', label: 'Usage' },
      { url: '/help', label: 'Help' },
      ...(this.auth.isAdmin() ? [{ url: '/admin', label: 'Admin' }] : [])
    ];
  });
  /** One letter of the first and one of the last name. */
  protected readonly initials = computed(() => {
    const names = (this.auth.user()?.name ?? '').trim().split(/\s+/);
    const letters = names.length > 1 ? names[0][0] + names[names.length - 1][0] : names[0].slice(0, 2);
    return letters.toUpperCase() || '?';
  });

  constructor() {
    this.router.events
      .pipe(filter(event => event instanceof NavigationEnd), takeUntilDestroyed())
      .subscribe(() => {
        this.menuOpen.set(false);
        this.section.set(sectionOf(this.router.url));
      });
    // The "is live" and "deploy failed" messages appear on every page.
    inject(DeployNotifierService).start();
  }

  protected signOut(): void {
    this.auth.logout();
    void this.router.navigateByUrl('/');
  }
}

function sectionOf(url: string): string {
  const first = '/' + url.split(/[/?#]/)[1];
  return first === '/projects' ? '/dashboard' : first;
}
