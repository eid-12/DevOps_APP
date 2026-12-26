import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterLink } from '@angular/router';
import { HttpClient } from '@angular/common/http';
import { AuthService } from '../core/auth.service';
import { PublicLocaleService } from '../core/public-locale.service';
import { environment } from '../../environments/environment';
import { catchError, of, timeout } from 'rxjs';
interface PlatformStatus { online: boolean; activeContainers: number; totalContainers: number; stacks: number; images: number; volumes: number; }
@Component({
  standalone: true,
  imports: [CommonModule, RouterLink],
  template: `
    <div class="page home">
      <section class="container hero">
        <div>
          <p class="hero-kicker">{{ copy().badge }}</p>
          <h1 class="hero-title">{{ copy().headline }} <span>{{ copy().highlight }}</span></h1>
          <p class="hero-sub">{{ copy().description }}</p>
          <div class="hero-actions">
            <a *ngIf="!auth.isAuthenticated()" routerLink="/auth" [queryParams]="{ mode: 'register' }" class="btn btn-primary btn-lg">{{ copy().register }}</a>
            <a *ngIf="auth.isAuthenticated() && !auth.isAdmin()" routerLink="/dashboard" class="btn btn-primary btn-lg">{{ copy().dashboard }}</a>
            <a *ngIf="auth.isAdmin()" routerLink="/admin" class="btn btn-primary btn-lg">{{ copy().admin }}</a>
            <a *ngIf="!auth.isAuthenticated()" routerLink="/auth" [queryParams]="{ mode: 'login' }" class="btn btn-ghost btn-lg">{{ copy().login }}</a>
          </div>
          <p class="hero-note">{{ copy().note }}</p>
        </div>
        <!-- An example, not live data: what one push does. -->
        <div class="ticket" aria-hidden="true" dir="ltr">
          <div class="ticket-head"><b>portfolio</b><span>main · 3f9c2a1</span></div>
          <ol class="ticket-steps"><li *ngFor="let line of ticket">{{ line }}</li></ol>
          <div class="ticket-result">https://cloudbase8472.cloudbase.website</div>
        </div>
      </section>

      <section class="readings">
        <div class="container readings-inner">
          <div class="readings-state" role="status" aria-live="polite"><strong>{{ liveStatus() }}</strong><span class="muted">{{ connectionLabel() }}</span></div>
          <dl class="reading" *ngFor="let stat of stats()"><dt>{{ stat.label }}</dt><dd>{{ stat.value }}</dd></dl>
          <button type="button" class="btn btn-ghost btn-sm" (click)="loadStatus()" [disabled]="statusLoading()">{{ statusLoading() ? copy().refreshing : copy().refresh }}</button>
        </div>
      </section>

      <section class="container sheet">
        <p class="section-label">{{ copy().how }}</p>
        <div class="sheet-body">
          <h2 class="section-title">{{ copy().flow }}</h2>
          <ol class="home-steps">@for (step of copy().steps; track $index) {<li><h3>{{ step[0] }}</h3><p>{{ step[1] }}</p></li>}</ol>
        </div>
      </section>

      <section class="container sheet">
        <p class="section-label">{{ copy().capabilities }}</p>
        <div class="sheet-body">
          <h2 class="section-title">{{ copy().capabilitiesTitle }}</h2>
          <div class="home-rows">
            @for (feat of copy().features; track $index) {
            <article class="home-row">
              <h3>{{ feat.title }}</h3><p>{{ feat.desc }}</p>
              <ul>@for (tag of feat.tags; track tag) {<li>{{ tag }}</li>}</ul>
            </article>
            }
          </div>
        </div>
      </section>

      <section class="container sheet">
        <p class="section-label">{{ copy().infrastructure }}</p>
        <div class="sheet-body">
          <h2 class="section-title">{{ copy().stackTitle }}</h2>
          <dl class="home-spec"><div *ngFor="let item of stack()"><dt>{{ item.role }}</dt><dd>{{ item.name }}</dd></div></dl>
        </div>
      </section>

      <section class="container sheet">
        <h2 class="section-title sheet-body">{{ copy().projects }}</h2>
        <div class="sheet-body">
          <a class="home-link" [href]="locale.language() === 'ar' ? 'https://mawrid.cloudbase.website/ar/' : 'https://mawrid.cloudbase.website/'">{{ copy().mawrid }}<span aria-hidden="true">{{ copy().arrow }}</span></a>
          <a class="home-link" href="https://maps.cloudbase.website/">{{ copy().maps }}<span aria-hidden="true">{{ copy().arrow }}</span></a>
        </div>
      </section>
    </div>
  `
})
export class LandingPageComponent implements OnInit {
  readonly auth = inject(AuthService);
  readonly locale = inject(PublicLocaleService);
  readonly copy = this.locale.copy;
  private readonly http = inject(HttpClient);
  private readonly metrics = signal<PlatformStatus | null>(null);
  readonly statusLoading = signal(false);
  readonly online = computed(() => this.metrics()?.online ?? false);
  readonly liveStatus = computed(() => !this.metrics() ? this.copy().checking : this.online() ? this.copy().online : this.copy().offline);
  readonly connectionLabel = computed(() => !this.metrics() ? this.copy().moment : this.online() ? this.copy().runningCount.replace('{count}', String(this.metrics()!.activeContainers)) : this.copy().keepRunning);
  readonly stats = computed(() => {
    const m = this.metrics(), c = this.copy().statLabels, ok = m?.online;
    return [{ value: ok ? String(m.activeContainers) + ' / ' + String(m.totalContainers || m.activeContainers) : '— / —', label: c.containers },
      { value: ok ? String(m.stacks) : '—', label: c.stacks }, { value: ok ? String(m.images) : '—', label: c.images }, { value: ok ? String(m.volumes) : '—', label: c.volumes }];
  });
  readonly stack = computed(() => ['Docker', 'Cloudflare', 'GitHub Actions', 'GHCR', 'PostgreSQL · MySQL · MongoDB · Redis', 'Spring Boot · Angular'].map((name, i) => ({ name, role: this.copy().stackRoles[i] })));
  readonly ticket = [
    'git push origin main',
    'GitHub Actions built the image',
    'Published ghcr.io/you/portfolio:3f9c2a1',
    'Container started on an isolated network',
    'HTTPS address answers'
  ];
  ngOnInit() { this.loadStatus(); }
  loadStatus() {
    this.statusLoading.set(true);
    const base = environment.apiBaseUrl || '/api';
    this.http.get<PlatformStatus>(base + '/public/platform-status', { headers: { 'X-Skip-Spinner': '1' } })
      .pipe(timeout(10000), catchError(() => of({online:false,activeContainers:0,totalContainers:0,stacks:0,images:0,volumes:0} satisfies PlatformStatus)))
      .subscribe(m => { this.metrics.set(m); this.statusLoading.set(false); });
  }
}
