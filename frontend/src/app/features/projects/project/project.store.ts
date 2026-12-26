import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { EMPTY, Observable, catchError, distinctUntilChanged, finalize, switchMap, timer } from 'rxjs';
import { AuthService } from '@core/auth.service';
import { friendlyApiMessage } from '@core/friendly-error';
import { Project, Service, ServiceStatus } from '@core/models';
import { PlanService } from '@core/plan.service';
import { ProjectsApi } from '@core/projects-api.service';
import { RealtimeService, ServiceStatusEvent } from '@core/realtime.service';
import { Notice } from '@shared/ui/notice.component';

const POLL_MS = 2_500;
/** While the live connection is up it brings the news; asking is only a safety net. */
const POLL_WHEN_LIVE_MS = 10_000;

/** The project a page is about and what can be done with its services. Provided by the project page. */
@Injectable()
export class ProjectStore {
  private readonly api = inject(ProjectsApi);
  private readonly auth = inject(AuthService);
  private readonly plan = inject(PlanService);
  private readonly realtime = inject(RealtimeService);
  private readonly destroyRef = inject(DestroyRef);

  readonly project = signal<Project | null>(null);
  readonly loading = signal(true);
  readonly notice = signal<Notice | null>(null);
  /** Services with a request on its way. */
  private readonly busy = signal<ReadonlySet<string>>(new Set());

  readonly canManage = computed(() => this.auth.hasDeployAccess());
  readonly archived = computed(() => this.project()?.status === 'ARCHIVED');
  /** Why no service can be added now; empty when one can. */
  readonly addBlockedReason = computed(() => {
    if (this.archived()) return 'Archived projects cannot get new services.';
    return this.plan.hasRoomForService() ? '' : 'Free plan limit reached. Delete a service or see Billing.';
  });
  private readonly deploying = computed(() =>
    this.project()?.services.some(isDeploying) ?? false);

  constructor() {
    toObservable(this.deploying).pipe(
      distinctUntilChanged(),
      switchMap(deploying => {
        const pause = this.realtime.connected() ? POLL_WHEN_LIVE_MS : POLL_MS;
        return deploying ? timer(pause, pause) : EMPTY;
      }),
      switchMap(() => this.api.get(this.project()?.id ?? '').pipe(catchError(() => EMPTY))),
      takeUntilDestroyed()
    ).subscribe(project => this.project.set(project));
  }

  open(projectId: string): void {
    this.plan.refresh();
    this.api.get(projectId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: project => {
        this.project.set(project);
        this.loading.set(false);
      },
      error: error => {
        this.fail(error, 'This project does not exist, or you no longer have access to it.');
        this.loading.set(false);
      }
    });
    this.realtime.watch<ServiceStatusEvent>(`/topic/services/${projectId}`)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(event => {
        this.change(event.serviceId, service => ({ ...service, status: event.status as ServiceStatus }));
      });
  }

  isBusy(service: Service): boolean {
    return this.busy().has(service.id);
  }

  deploy(service: Service): void {
    this.act(service, this.api.deploy(service.id), 'Deploy failed', () => {
      this.change(service.id, current => ({ ...current, status: current.sourceType === 'GITHUB' ? 'BUILDING' : 'DEPLOYING' }));
      this.plan.refresh();
    });
  }

  stop(service: Service): void {
    this.act(service, this.api.stopService(service.id), 'Stop failed', stopped => {
      this.change(service.id, () => stopped);
    });
  }

  remove(serviceId: string): void {
    this.project.update(project => project && {
      ...project,
      services: project.services.filter(service => service.id !== serviceId)
    });
    this.plan.refresh();
  }

  reload(): void {
    const id = this.project()?.id;
    if (id) this.api.get(id).subscribe({ next: project => this.project.set(project), error: () => { /* keeps what it has */ } });
  }

  succeed(text: string): void {
    this.notice.set({ text, tone: 'ok' });
  }

  fail(error: unknown, fallback: string): void {
    this.notice.set({ text: friendlyApiMessage(error, fallback), tone: 'error' });
  }

  private act<T>(service: Service, request: Observable<T>, failed: string, done: (result: T) => void): void {
    if (!this.canManage() || this.isBusy(service)) return;
    this.notice.set(null);
    this.busy.update(ids => new Set(ids).add(service.id));
    request.pipe(finalize(() => this.release(service.id))).subscribe({
      next: done,
      error: error => this.fail(error, `${service.name}: ${failed}`)
    });
  }

  private release(serviceId: string): void {
    this.busy.update(ids => new Set([...ids].filter(id => id !== serviceId)));
  }

  private change(serviceId: string, edit: (service: Service) => Service): void {
    this.project.update(project => project && {
      ...project,
      services: project.services.map(service => (service.id === serviceId ? edit(service) : service))
    });
  }
}

export function isDeploying(service: Service): boolean {
  return service.status === 'BUILDING' || service.status === 'DEPLOYING';
}
