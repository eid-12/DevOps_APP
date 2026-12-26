import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '@env/environment';
import { AppConfigService } from './app-config.service';
import { GitHubRepo } from './models';

const STATE_KEY = 'cloudbase.github.oauth.state';

/**
 * Connecting a GitHub account: the browser goes to GitHub, comes back with a code, and the API exchanges it (the
 * client secret never leaves the server). GitHub always uses the account that is signed in to it in this browser, so
 * connecting another one takes signing out of GitHub first.
 */
@Injectable({ providedIn: 'root' })
export class GitHubOAuthService {
  private readonly http = inject(HttpClient);
  private readonly config = inject(AppConfigService);
  private readonly api = `${environment.apiBaseUrl || '/api'}/auth/github`;

  readonly logoutUrl = 'https://github.com/logout';

  isConfigured(): boolean {
    return this.config.githubConfigured();
  }

  /** Where a GitHub user withdraws the access they gave to CloudBase. */
  revokeUrl(): string {
    return `https://github.com/settings/connections/applications/${encodeURIComponent(this.config.githubClientId())}`;
  }

  /** Leaves for GitHub. The random state ties the answer to this browser. */
  startLogin(): void {
    if (!this.isConfigured()) {
      throw new Error('GitHub cannot be connected yet. An administrator has to set it up first.');
    }
    const state = Array.from(crypto.getRandomValues(new Uint8Array(24)), b => b.toString(16).padStart(2, '0')).join('');
    sessionStorage.setItem(STATE_KEY, state);
    const authorize = new URL('https://github.com/login/oauth/authorize');
    authorize.search = new URLSearchParams({
      client_id: this.config.githubClientId(),
      redirect_uri: this.config.githubRedirectUri(),
      scope: this.config.githubScopes(),
      state,
      allow_signup: 'true'
    }).toString();
    window.location.assign(authorize);
  }

  /** The code GitHub sent back, once it is certain that this browser asked for it. */
  readAnswer(answer: { code?: string; state?: string; error?: string }): string {
    const expected = sessionStorage.getItem(STATE_KEY);
    sessionStorage.removeItem(STATE_KEY);
    if (answer.error) throw new Error(answer.error);
    if (!answer.code || !expected || answer.state !== expected) {
      throw new Error('GitHub’s answer does not belong to a request from this browser. Connect GitHub again.');
    }
    return answer.code;
  }

  /** Links the GitHub account to the signed-in user. */
  exchangeCode(code: string): Observable<{ username: string }> {
    return this.http.post<{ username: string }>(`${this.api}/exchange`, { code });
  }

  /** The repositories the connected account can use. */
  listRepositories(): Observable<GitHubRepo[]> {
    return this.http.get<GitHubRepo[]>(`${this.api}/repos`);
  }
}
