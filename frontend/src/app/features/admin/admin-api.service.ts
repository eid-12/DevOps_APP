import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { AccountStatus, UserAccount, UserRole } from '@core/models';
import { environment } from '@env/environment';

export interface InfrastructureOverview {
  portainerStatus: string;
  activeContainers: number;
  totalContainers: number;
  healthyContainers: number;
  unhealthyContainers: number;
  stacks: number;
  images: number;
  volumes: number;
  endpointId: number | null;
  endpointName: string | null;
  hostCpuUsage: string | null;
  hostRamUsage: string | null;
  dockerVersion: string | null;
  error: string | null;
}

export interface AuditLogEntry {
  id: string;
  timestamp: string;
  actorName: string;
  actorEmail: string;
  action: string;
  target: string;
  details: string;
}

/** How the platform reaches its own tools. Secrets are never sent back: only whether they are set, and a hint. */
export interface HostingSettings {
  portainerUrl: string;
  portainerApiKeyConfigured: boolean;
  portainerApiKeyHint: string;
  portainerEndpointId: string;
  npmEnabled: boolean;
  npmUrl: string;
  npmEmail: string;
  npmPasswordConfigured: boolean;
  npmPasswordHint: string;
  npmCertificateId: string;
  npmSslForced: boolean;
  githubClientId: string;
  githubClientSecretConfigured: boolean;
  githubClientSecretHint: string;
  githubRedirectUri: string;
  githubScopes: string;
  githubWebhookSecretConfigured: boolean;
  githubWebhookSecretHint: string;
  dockerHubUsername: string;
  dockerHubTokenConfigured: boolean;
  dockerHubTokenHint: string;
  dockerHubNamespace: string;
  baseDomain: string;
  publicApiUrl: string;
  dockerNetwork: string;
  volumeRoot: string;
  cfAccessClientId: string;
  cfAccessClientSecretConfigured: boolean;
  cfAccessClientSecretHint: string;
}

/** The secrets an administrator can replace but never read. */
export interface HostingSecrets {
  portainerApiKey: string;
  npmPassword: string;
  githubClientSecret: string;
  githubWebhookSecret: string;
  dockerHubToken: string;
  cfAccessClientSecret: string;
}

/** Only what changes; the API keeps the rest. */
export type HostingSettingsUpdate = Partial<HostingSettings & HostingSecrets>;

/** The requests of the admin pages. The API refuses them to anyone else. */
@Injectable({ providedIn: 'root' })
export class AdminApi {
  private readonly http = inject(HttpClient);
  private readonly api = `${environment.apiBaseUrl || '/api'}/admin`;

  infrastructure(): Observable<InfrastructureOverview> {
    return this.http.get<InfrastructureOverview>(`${this.api}/infrastructure`);
  }

  auditLog(): Observable<AuditLogEntry[]> {
    return this.http.get<AuditLogEntry[]>(`${this.api}/audit-logs`);
  }

  hostingSettings(): Observable<HostingSettings> {
    return this.http.get<HostingSettings>(`${this.api}/hosting-settings`);
  }

  updateHostingSettings(changes: HostingSettingsUpdate): Observable<HostingSettings> {
    return this.http.put<HostingSettings>(`${this.api}/hosting-settings`, changes);
  }

  users(): Observable<UserAccount[]> {
    return this.http.get<UserAccount[]>(`${this.api}/users`);
  }

  setDeploymentAccess(userId: string, enabled: boolean): Observable<unknown> {
    return this.http.patch(`${this.api}/users/${userId}/deployment-access`, { enabled });
  }

  setAccountStatus(userId: string, accountStatus: AccountStatus): Observable<unknown> {
    return this.http.patch(`${this.api}/users/${userId}/account-status`, { accountStatus });
  }

  setRole(userId: string, role: UserRole): Observable<unknown> {
    return this.http.patch(`${this.api}/users/${userId}/role`, { role });
  }

  verifyEmail(userId: string): Observable<unknown> {
    return this.http.post(`${this.api}/users/${userId}/verify-email`, {});
  }

  sendPasswordReset(userId: string): Observable<unknown> {
    return this.http.post(`${this.api}/users/${userId}/password-reset`, {});
  }

  /** For someone who lost their phone and their recovery codes; ends their sessions. */
  resetTwoFactor(userId: string): Observable<unknown> {
    return this.http.post(`${this.api}/users/${userId}/two-factor/reset`, {});
  }
}
