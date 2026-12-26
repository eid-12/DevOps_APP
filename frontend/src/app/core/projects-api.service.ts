import { HttpClient, HttpResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { environment } from '@env/environment';
import { IdempotencyKeys } from './idempotency-keys';
import {
  Backup,
  CreateProjectRequest,
  CreateServiceRequest,
  DatabaseConnection,
  Deployment,
  EnvironmentVariable,
  HostnameAvailability,
  MetricsRange,
  Project,
  SaveSharedVariableRequest,
  Service,
  ServiceLogLine,
  ServiceMetrics,
  SharedVariable,
  UpdateProjectRequest,
  UpdateServiceRequest,
  VanityStatus
} from './models';
import { ApiProject, ApiService, toProject, toService } from './project-mapper';

const LOG_LINES = 200;

/** The API of projects, their services and deployments. */
@Injectable({ providedIn: 'root' })
export class ProjectsApi {
  private readonly http = inject(HttpClient);
  private readonly projects = `${environment.apiBaseUrl || '/api'}/projects`;
  private readonly services = `${this.projects}/services`;
  private readonly createKeys = new IdempotencyKeys();

  // Projects

  list(): Observable<Project[]> {
    return this.http.get<ApiProject[]>(this.projects).pipe(map(list => list.map(toProject)));
  }

  get(projectId: string): Observable<Project> {
    return this.http.get<ApiProject>(`${this.projects}/${projectId}`).pipe(map(toProject));
  }

  create(request: CreateProjectRequest): Observable<Project> {
    return this.http
      .post<ApiProject>(this.projects, request, { headers: this.createKeys.headers('project', request) })
      .pipe(this.createKeys.settle('project', request), map(toProject));
  }

  update(projectId: string, request: UpdateProjectRequest): Observable<Project> {
    return this.http.put<ApiProject>(`${this.projects}/${projectId}`, request).pipe(map(toProject));
  }

  delete(projectId: string): Observable<void> {
    return this.http.delete<void>(`${this.projects}/${projectId}`);
  }

  listSharedVariables(projectId: string): Observable<SharedVariable[]> {
    return this.http.get<SharedVariable[]>(`${this.projects}/${projectId}/variables`);
  }

  saveSharedVariable(projectId: string, request: SaveSharedVariableRequest): Observable<SharedVariable> {
    return this.http.put<SharedVariable>(`${this.projects}/${projectId}/variables`, request);
  }

  deleteSharedVariable(projectId: string, variableId: string): Observable<void> {
    return this.http.delete<void>(`${this.projects}/${projectId}/variables/${variableId}`);
  }

  // Services

  addService(projectId: string, request: CreateServiceRequest): Observable<Service> {
    return this.http
      .post<ApiService>(`${this.projects}/${projectId}/services`, request, {
        headers: this.createKeys.headers(projectId, request)
      })
      .pipe(this.createKeys.settle(projectId, request), map(toService));
  }

  /** A copy of a GitHub service that runs another branch. */
  createPreview(serviceId: string, branch: string): Observable<Service> {
    const request = { branch };
    return this.http
      .post<ApiService>(this.url(serviceId, 'previews'), request, { headers: this.createKeys.headers(serviceId, request) })
      .pipe(this.createKeys.settle(serviceId, request), map(toService));
  }

  /** Runs the version of a preview on the service it belongs to; returns the deployment there. */
  publishPreview(previewId: string): Observable<Deployment> {
    return this.http.post<Deployment>(this.url(previewId, 'publish'), {});
  }

  getService(serviceId: string): Observable<Service> {
    return this.service(this.http.get<ApiService>(this.url(serviceId)));
  }

  updateService(serviceId: string, request: UpdateServiceRequest): Observable<Service> {
    return this.service(this.http.put<ApiService>(this.url(serviceId), request));
  }

  deleteService(serviceId: string): Observable<void> {
    return this.http.delete<void>(this.url(serviceId));
  }

  stopService(serviceId: string): Observable<Service> {
    return this.service(this.http.post<ApiService>(this.url(serviceId, 'stop'), {}));
  }

  restartService(serviceId: string): Observable<Service> {
    return this.service(this.http.post<ApiService>(this.url(serviceId, 'restart'), {}));
  }

  syncGitHubCi(serviceId: string): Observable<Service> {
    return this.service(this.http.post<ApiService>(this.url(serviceId, 'github/sync-ci'), {}));
  }

  updateVariables(serviceId: string, envVars: EnvironmentVariable[]): Observable<Service> {
    return this.service(this.http.put<ApiService>(this.url(serviceId, 'env'), { envVars }));
  }

  getDatabaseConnection(serviceId: string): Observable<DatabaseConnection> {
    return this.http.get<DatabaseConnection>(this.url(serviceId, 'db-connection'));
  }

  getLogs(serviceId: string): Observable<ServiceLogLine[]> {
    return this.http.get<ServiceLogLine[]>(this.url(serviceId, 'logs'), { params: { tail: LOG_LINES } });
  }

  getMetrics(serviceId: string, range: MetricsRange): Observable<ServiceMetrics> {
    return this.http.get<ServiceMetrics>(this.url(serviceId, 'metrics'), { params: { range } });
  }

  /** Runs one command in the service's container and returns the lines it printed. */
  runCommand(serviceId: string, command: string): Observable<string[]> {
    return this.http.post<{ output: string[] }>(this.url(serviceId, 'exec'), { command }).pipe(map(r => r.output ?? []));
  }

  // Deployments

  deploy(serviceId: string): Observable<Deployment> {
    return this.http.post<Deployment>(this.url(serviceId, 'deploy'), {});
  }

  /** One page of deployments, newest first. */
  getDeployments(serviceId: string, page = 0): Observable<Deployment[]> {
    return this.http.get<Deployment[]>(this.url(serviceId, 'deployments'), { params: { page } });
  }

  cancelDeployment(serviceId: string, deploymentId: string): Observable<Deployment> {
    return this.http.post<Deployment>(this.url(serviceId, `deployments/${deploymentId}/cancel`), {});
  }

  /** Deploys an earlier deployment again; returns the new deployment. */
  rollback(serviceId: string, deploymentId: string): Observable<Deployment> {
    return this.http.post<Deployment>(this.url(serviceId, `deployments/${deploymentId}/rollback`), {});
  }

  // Backups

  /** Newest first. */
  getBackups(serviceId: string): Observable<Backup[]> {
    return this.http.get<Backup[]>(this.url(serviceId, 'backups'));
  }

  createBackup(serviceId: string): Observable<Backup> {
    return this.http.post<Backup>(this.url(serviceId, 'backups'), {});
  }

  restoreBackup(serviceId: string, backupId: string): Observable<Backup> {
    return this.http.post<Backup>(this.url(serviceId, `backups/${backupId}/restore`), {});
  }

  deleteBackup(serviceId: string, backupId: string): Observable<void> {
    return this.http.delete<void>(this.url(serviceId, `backups/${backupId}`));
  }

  downloadBackup(serviceId: string, backupId: string): Observable<HttpResponse<Blob>> {
    return this.http.get(this.url(serviceId, `backups/${backupId}/file`), { observe: 'response', responseType: 'blob' });
  }

  // Addresses

  getVanityStatus(serviceId: string): Observable<VanityStatus> {
    return this.http.get<VanityStatus>(this.url(serviceId, 'vanity-subdomain'));
  }

  checkVanityName(serviceId: string, slug: string): Observable<HostnameAvailability> {
    return this.http.get<HostnameAvailability>(this.url(serviceId, 'vanity-subdomain/check'), { params: { slug } });
  }

  claimVanityName(serviceId: string, slug: string): Observable<Service> {
    return this.service(this.http.put<ApiService>(this.url(serviceId, 'vanity-subdomain'), { slug }));
  }

  releaseVanityName(serviceId: string): Observable<Service> {
    return this.service(this.http.delete<ApiService>(this.url(serviceId, 'vanity-subdomain')));
  }

  checkCustomDomain(serviceId: string, domain: string): Observable<HostnameAvailability> {
    return this.http.get<HostnameAvailability>(this.url(serviceId, 'custom-domain/check'), { params: { domain } });
  }

  /** Requests a custom domain; an empty one removes it. */
  setCustomDomain(serviceId: string, domain: string): Observable<Service> {
    return this.service(this.http.put<ApiService>(this.url(serviceId, 'custom-domain'), { domain }));
  }

  verifyCustomDomain(serviceId: string): Observable<Service> {
    return this.service(this.http.post<ApiService>(this.url(serviceId, 'custom-domain/verify'), {}));
  }

  private url(serviceId: string, path?: string): string {
    return path ? `${this.services}/${serviceId}/${path}` : `${this.services}/${serviceId}`;
  }

  private service(response: Observable<ApiService>): Observable<Service> {
    return response.pipe(map(toService));
  }
}
