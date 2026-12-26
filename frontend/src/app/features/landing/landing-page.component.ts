import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthService } from '@core/auth.service';
import { PublicLocaleService } from '@core/public-locale.service';
import { PlatformStatusComponent } from './platform-status.component';
import { TerminalDemoComponent } from './terminal-demo.component';

/** In the order of the roles in the page's texts. */
const STACK = ['Docker', 'Cloudflare', 'GitHub Actions', 'GHCR', 'PostgreSQL · MySQL · MongoDB · Redis', 'Spring Boot · Angular'];

/** The public home page, in English and Arabic; its texts come from {@link PublicLocaleService}. */
@Component({
  selector: 'app-landing-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [PlatformStatusComponent, RouterLink, TerminalDemoComponent],
  template: `
    <div class="page home">
      <section class="container hero">
        <div>
          <p class="hero-kicker">{{ copy().badge }}</p>
          <h1 class="hero-title">{{ copy().headline }} <span>{{ copy().highlight }}</span></h1>
          <p class="hero-sub">{{ copy().description }}</p>
          <div class="hero-actions">
            @if (auth.isAdmin()) {
              <a routerLink="/admin" class="btn btn-primary btn-lg">{{ copy().admin }}</a>
            } @else if (auth.isAuthenticated()) {
              <a routerLink="/dashboard" class="btn btn-primary btn-lg">{{ copy().dashboard }}</a>
            } @else {
              <a routerLink="/auth" [queryParams]="{ mode: 'register' }" class="btn btn-primary btn-lg">{{ copy().register }}</a>
              <a routerLink="/auth" [queryParams]="{ mode: 'login' }" class="btn btn-ghost btn-lg">{{ copy().login }}</a>
            }
          </div>
          <p class="hero-note">{{ copy().note }}</p>
        </div>
        <app-terminal-demo />
      </section>

      <app-platform-status />

      <section class="container sheet">
        <p class="section-label">{{ copy().how }}</p>
        <div class="sheet-body">
          <h2 class="section-title">{{ copy().flow }}</h2>
          <ol class="home-steps">
            @for (step of copy().steps; track $index) { <li><h3>{{ step[0] }}</h3><p>{{ step[1] }}</p></li> }
          </ol>
        </div>
      </section>

      <section class="container sheet">
        <p class="section-label">{{ copy().capabilities }}</p>
        <div class="sheet-body">
          <h2 class="section-title">{{ copy().capabilitiesTitle }}</h2>
          <div class="home-rows">
            @for (feature of copy().features; track $index) {
              <article class="home-row">
                <h3>{{ feature.title }}</h3>
                <p>{{ feature.desc }}</p>
                <ul>@for (tag of feature.tags; track tag) { <li>{{ tag }}</li> }</ul>
              </article>
            }
          </div>
        </div>
      </section>

      <section class="container sheet">
        <p class="section-label">{{ copy().infrastructure }}</p>
        <div class="sheet-body">
          <h2 class="section-title">{{ copy().stackTitle }}</h2>
          <dl class="home-spec">
            @for (name of stack; track name) { <div><dt>{{ copy().stackRoles[$index] }}</dt><dd>{{ name }}</dd></div> }
          </dl>
        </div>
      </section>

      <section class="container sheet">
        <h2 class="section-title sheet-body">{{ copy().projects }}</h2>
        <div class="sheet-body">
          <a class="home-link" [href]="mawrid()">{{ copy().mawrid }}<span aria-hidden="true">{{ copy().arrow }}</span></a>
          <a class="home-link" href="https://maps.cloudbase.website/">{{ copy().maps }}<span aria-hidden="true">{{ copy().arrow }}</span></a>
        </div>
      </section>
    </div>
  `
})
export class LandingPageComponent {
  protected readonly auth = inject(AuthService);
  private readonly locale = inject(PublicLocaleService);
  protected readonly copy = this.locale.copy;
  protected readonly stack = STACK;
  protected readonly mawrid = computed(() =>
    this.locale.language() === 'ar' ? 'https://mawrid.cloudbase.website/ar/' : 'https://mawrid.cloudbase.website/');
}
