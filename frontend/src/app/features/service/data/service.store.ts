import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import {
  EMPTY,
  Observable,
  Subject,
  Subscription,
  catchError,
  defer,
  finalize,
  first,
  map,
  race,
  repeat,
  retry,
  takeUntil,
  tap,
  timer
} from 'rxjs';
import { AuthService } from '@core/auth.service';
import { deployFailureReason, friendlyApiMessage } from '@core/friendly-error';
import { Deployment, DeploymentStatus, Project, Service, ServiceStatus } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { DeploymentEvent, RealtimeService, ServiceStatusEvent } from '@core/realtime.service';
import { DEPLOY_LIMIT_MS, activeDeployment, isFinished, mergeDeployments } from '@shared/deployment-progress';
import { Notice } from '@shared/ui/notice.component';
import { ServiceTab } from './service-tab';

const DEPLOYMENTS_PAGE_SIZE = 50;
const POLL_MS = 2_000;
/** While the live connection is up it brings the news; asking is only a safety net. */
const POLL_WHEN_LIVE_MS = 10_000;

/**
 * The service a page is about: its state, its deployments and what can be done with it. Provided by the service
 * page, so it lives as long as the page and every tab works on the same copy.
 */
@Injectable()
export class ServiceStore {
  private readonly api = inject(ProjectsApi);
  private readonly auth = inject(AuthService);
  private readonly realtime = inject(RealtimeService);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  readonly project = signal<Project | null>(null);
  readonly service = signal<Service | null>(null);
  readonly deployments = signal<Deployment[]>([]);
  readonly hasOlderDeployments = signal(false);
  readonly loading = signal(true);
  /** A deploy, stop or restart request is on its way. */
  readonly busy = signal(false);
  /** A change of the settings is being saved. */
  readonly saving = signal(false);
  readonly notice = signal<Notice | null>(null);

  readonly canManage = computed(() => this.auth.hasDeployAccess());
  readonly activeDeployment = computed(() => activeDeployment(this.deployments()));
  readonly canDeploy = computed(() => this.canManage() && !this.busy() && !this.activeDeployment());

  private projectId = '';
  private serviceId = '';
  private olderPages = 0;
  private following?: Subscription;
  private readonly finishedLive = new Subject<void>();

  open(projectId: string, serviceId: string): void {
    this.projectId = projectId;
    this.serviceId = serviceId;
    this.api.get(projectId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: project => {
        this.project.set(project);
        this.service.set(project.services.find(service => service.id === serviceId) ?? null);
        this.loading.set(false);
        if (this.service()) this.loadDeployments();
      },
      error: error => {
        this.fail(error, 'The service could not be loaded.');
        this.loading.set(false);
      }
    });
    this.watchLive();
  }

  // What the owner can do

  deploy(): void {
    if (!this.canDeploy()) return;
    this.startDeployment(this.api.deploy(this.serviceId), 'Deploy');
  }

  rollback(deployment: Deployment): void {
    if (!this.canDeploy()) return;
    this.startDeployment(this.api.rollback(this.serviceId, deployment.id), 'Rollback');
  }

  cancel(deployment: Deployment): void {
    this.act(this.api.cancelDeployment(this.serviceId, deployment.id), 'Cancel failed', () => {
      this.succeed('Deployment cancelled');
      this.loadDeployments();
      this.refreshService();
    });
  }

  /** Stops the service, or the deploy that is under way. */
  stop(): void {
    this.act(this.api.stopService(this.serviceId), 'Stop failed', service => {
      this.service.set(service);
      this.succeed('Service stopped');
      this.loadDeployments();
    });
  }

  restart(): void {
    this.act(this.api.restartService(this.serviceId), 'Restart failed', service => {
      this.service.set(service);
      this.succeed('Service restarted');
    });
  }

  /**
   * Saves a change of the service. Emits the changed service on success; a failure is shown to the user and ends the
   * stream, so callers only handle what comes after a success.
   */
  save(change: Observable<Service>, done: string | ((saved: Service) => string), failed: string): Observable<Service> {
    return defer(() => {
      if (!this.canManage() || this.saving()) return EMPTY;
      this.saving.set(true);
      return change.pipe(
        tap(saved => {
          this.service.set(saved);
          this.succeed(typeof done === 'string' ? done : done(saved));
        }),
        catchError(error => {
          this.fail(error, failed);
          return EMPTY;
        }),
        finalize(() => this.saving.set(false))
      );
    });
  }

  loadOlderDeployments(): void {
    this.api.getDeployments(this.serviceId, this.olderPages + 1).subscribe({
      next: page => {
        this.olderPages++;
        this.deployments.update(known => mergeDeployments(known, page));
        this.hasOlderDeployments.set(page.length === DEPLOYMENTS_PAGE_SIZE);
      },
      error: error => this.fail(error, 'Older deployments could not be loaded.')
    });
  }

  /** The open tab is part of the address, so a reload or a shared link shows the same one. */
  openTab(tab: ServiceTab): void {
    void this.router.navigate(['/projects', this.projectId, 'services', this.serviceId], {
      queryParams: { tab },
      replaceUrl: true
    });
  }

  succeed(text: string): void {
    this.notice.set({ text, tone: 'ok' });
  }

  fail(error: unknown, fallback: string): void {
    this.notice.set({ text: friendlyApiMessage(error, fallback), tone: 'error' });
  }

  // Keeping up with what happens

  private act<T>(request: Observable<T>, failed: string, done: (result: T) => void): void {
    if (!this.canManage() || this.busy()) return;
    this.busy.set(true);
    this.notice.set(null);
    request.pipe(finalize(() => this.busy.set(false))).subscribe({
      next: done,
      error: error => {
        this.fail(error, failed);
        this.loadDeployments();
      }
    });
  }

  private startDeployment(request: Observable<Deployment>, what: 'Deploy' | 'Rollback'): void {
    this.act(request, `${what} failed`, started => {
      this.deployments.update(known => mergeDeployments([started], known));
      this.succeed(`${what} started`);
      this.openTab('deployments');
      this.follow(started, finished => this.report(what, finished));
    });
  }

  private report(what: 'Deploy' | 'Rollback', finished: Deployment | null): void {
    switch (finished?.status) {
      case 'SUCCESS':
        return this.succeed(`${what} succeeded`);
      case 'CANCELLED':
        return this.succeed(`${what} cancelled`);
      case 'FAILED': {
        const reason = deployFailureReason(finished.errorMessage) || 'Logs show the step that failed.';
        return this.notice.set({ text: `${what} failed. ${reason}`, tone: 'error' });
      }
      default:
        return this.succeed(`${what} is still running. Its result will appear under Deployments.`);
    }
  }

  /** Asks for the state of a deployment until it is finished, then hands it over (null if it takes too long). */
  private follow(deployment: Deployment, then?: (finished: Deployment | null) => void): void {
    this.following?.unsubscribe();
    this.following = defer(() => this.api.getDeployments(this.serviceId)).pipe(
      tap(latest => {
        this.deployments.update(known => mergeDeployments(latest, known));
        if (!this.realtime.connected()) this.refreshService();
      }),
      repeat({ delay: () => race(this.finishedLive, timer(this.realtime.connected() ? POLL_WHEN_LIVE_MS : POLL_MS)) }),
      retry({ delay: () => timer(POLL_MS) }),
      takeUntil(timer(DEPLOY_LIMIT_MS)),
      map(latest => latest.find(d => d.id === deployment.id) ?? null),
      first(found => !!found && isFinished(found.status), null),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(finished => {
      this.refreshService();
      then?.(finished);
    });
  }

  private watchLive(): void {
    this.realtime.watch<DeploymentEvent>(`/topic/deployments/${this.serviceId}`)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(event => this.onDeploymentEvent(event));
    this.realtime.watch<ServiceStatusEvent>(`/topic/services/${this.projectId}`)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(event => {
        if (event.serviceId !== this.serviceId) return;
        this.service.update(service => service && { ...service, status: event.status as ServiceStatus });
      });
  }

  private onDeploymentEvent(event: DeploymentEvent): void {
    const status = event.status as DeploymentStatus;
    if (!this.deployments().some(d => d.id === event.deploymentId)) {
      this.loadDeployments(); // started somewhere else, by a git push for example
      return;
    }
    this.deployments.update(list => list.map(d => d.id !== event.deploymentId ? d : {
      ...d,
      status,
      stage: event.stage ?? d.stage,
      errorMessage: event.errorMessage ?? d.errorMessage,
      finishedAt: event.finishedAt ?? d.finishedAt
    }));
    // Whoever follows the deployment fetches its full record now instead of at the next look.
    if (isFinished(status)) this.finishedLive.next();
  }

  private loadDeployments(): void {
    this.api.getDeployments(this.serviceId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: latest => {
        this.deployments.update(known => mergeDeployments(latest, known));
        if (!this.olderPages) this.hasOlderDeployments.set(latest.length === DEPLOYMENTS_PAGE_SIZE);
        const active = this.activeDeployment();
        if (active && (this.following?.closed ?? true)) this.follow(active);
      },
      error: error => this.fail(error, 'Deployments could not be loaded.')
    });
  }

  private refreshService(): void {
    this.api.getService(this.serviceId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: service => this.service.set(service),
      error: () => { /* the next event or look catches up */ }
    });
  }
}
