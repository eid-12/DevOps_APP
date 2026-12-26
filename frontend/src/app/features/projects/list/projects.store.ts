import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { distinctUntilChanged, map, merge, switchMap } from 'rxjs';
import { friendlyApiMessage } from '@core/friendly-error';
import { Project, ServiceStatus } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { RealtimeService, ServiceStatusEvent } from '@core/realtime.service';

/** The user's projects, with service states that follow what happens. Provided by the projects page. */
@Injectable()
export class ProjectsStore {
  private readonly api = inject(ProjectsApi);
  private readonly realtime = inject(RealtimeService);
  private readonly destroyRef = inject(DestroyRef);

  readonly projects = signal<Project[]>([]);
  readonly loading = signal(true);
  readonly error = signal('');

  constructor() {
    toObservable(this.projects).pipe(
      map(projects => projects.map(project => project.id).join()),
      distinctUntilChanged(),
      switchMap(ids => merge(...ids.split(',').filter(Boolean).map(id =>
        this.realtime.watch<ServiceStatusEvent>(`/topic/services/${id}`)))),
      takeUntilDestroyed()
    ).subscribe(event => this.projects.update(projects => projects.map(project => ({
      ...project,
      services: project.services.map(service =>
        service.id === event.serviceId ? { ...service, status: event.status as ServiceStatus } : service)
    }))));
  }

  load(): void {
    this.api.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: projects => {
        this.projects.set(projects);
        this.loading.set(false);
      },
      error: error => {
        this.error.set(friendlyApiMessage(error, 'Your projects could not be loaded.'));
        this.loading.set(false);
      }
    });
  }

  setArchived(project: Project, archived: boolean): void {
    this.api.update(project.id, { status: archived ? 'ARCHIVED' : 'ACTIVE' }).subscribe({
      next: updated => this.replace(updated),
      error: error => this.error.set(friendlyApiMessage(error, 'The project could not be changed.'))
    });
  }

  replace(updated: Project): void {
    this.projects.update(projects => projects.map(project => (project.id === updated.id ? updated : project)));
  }

  remove(projectId: string): void {
    this.projects.update(projects => projects.filter(project => project.id !== projectId));
  }
}
