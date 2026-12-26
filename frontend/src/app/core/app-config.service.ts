import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { catchError, firstValueFrom, of } from 'rxjs';
import { environment } from '@env/environment';

interface PublicAppConfig {
  githubClientId: string;
  githubRedirectUri: string;
  githubScopes: string;
  githubConfigured: boolean;
  emailEnabled: boolean;
}

/** What the platform's administrator set up, read when the site starts, so changing it needs no new build. */
@Injectable({ providedIn: 'root' })
export class AppConfigService {
  private readonly http = inject(HttpClient);
  private readonly config = signal<PublicAppConfig | null>(null);

  readonly githubClientId = computed(() => this.config()?.githubClientId?.trim() ?? '');
  readonly githubRedirectUri = computed(() =>
    this.config()?.githubRedirectUri?.trim() || `${window.location.origin}/auth/github/callback`);
  readonly githubScopes = computed(() => this.config()?.githubScopes?.trim() || 'read:user repo user:email workflow');
  readonly githubConfigured = computed(() => !!this.config()?.githubConfigured && !!this.githubClientId());
  readonly emailEnabled = computed(() => !!this.config()?.emailEnabled);

  /** Without an answer the site still starts, with GitHub and email shown as not set up. */
  async load(): Promise<void> {
    const url = `${environment.apiBaseUrl || '/api'}/public/app-config`;
    this.config.set(await firstValueFrom(this.http.get<PublicAppConfig>(url).pipe(catchError(() => of(null)))));
  }
}
