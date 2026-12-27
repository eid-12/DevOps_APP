import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { Observable, map, of, switchMap, tap } from 'rxjs';
import { AuthService } from '@core/auth.service';
import { friendlyApiMessage } from '@core/friendly-error';
import { GitHubOAuthService } from '@core/github-oauth.service';
import { CreateProjectRequest, CreateServiceRequest, Project } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { slugify } from '@shared/slug';
import { ModalComponent } from '@shared/ui/modal.component';
import { CreatePickerComponent, PickedKind } from './create-picker.component';
import { DatabaseFormComponent } from './database-form.component';
import { DockerFormComponent } from './docker-form.component';
import { EmptyProjectFormComponent } from './empty-project-form.component';
import { GitHubFormComponent } from './github-form.component';

const HEADINGS: Record<PickedKind, string> = {
  github: 'Deploy from GitHub',
  docker: 'Deploy Docker Image',
  database: 'Add Database',
  empty: 'Empty Project'
};

/**
 * Adds a service to a project, or starts a new project with or without its first service. First what to run, then the
 * form for it. A failure is shown in the form, which keeps what was typed.
 */
@Component({
  selector: 'app-create-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    CreatePickerComponent,
    DatabaseFormComponent,
    DockerFormComponent,
    EmptyProjectFormComponent,
    GitHubFormComponent,
    ModalComponent
  ],
  host: { '(document:keydown.escape)': 'closePicker()' },
  template: `
    @if (kind(); as kind) {
      <app-modal [heading]="headings[kind]" [busy]="busy()" (closed)="back()">
        @if (error()) {
          <div class="pill pill-red notice" role="alert">{{ error() }}</div>
        }
        @switch (kind) {
          @case ('github') { <app-github-form [prompt]="prompt()" [taken]="taken()" [busy]="busy()" (submitted)="createService($event)" (cancelled)="back()" /> }
          @case ('docker') { <app-docker-form [prompt]="prompt()" [taken]="taken()" [busy]="busy()" (submitted)="createService($event)" (cancelled)="back()" /> }
          @case ('database') { <app-database-form [prompt]="prompt()" [taken]="taken()" [busy]="busy()" (submitted)="createService($event)" (cancelled)="back()" /> }
          @case ('empty') { <app-empty-project-form [prompt]="prompt()" [busy]="busy()" (submitted)="createProject($event)" (cancelled)="back()" /> }
        }
      </app-modal>
    } @else {
      <div class="modal-backdrop modal-backdrop-dots" (click)="onBackdropClick($event)">
        <app-create-picker
          [(prompt)]="prompt"
          [allowEmpty]="!project()"
          [githubConnected]="auth.isGitHubConnected()"
          [error]="error()"
          (picked)="pick($event)"
        />
      </div>
    }
  `
})
export class CreateDialogComponent {
  /** The project to add a service to; none starts a new one. */
  readonly project = input<Project | null>(null);
  /** The project that was created or got a service. */
  readonly created = output<Project>();
  readonly closed = output<void>();

  protected readonly auth = inject(AuthService);
  private readonly api = inject(ProjectsApi);
  private readonly github = inject(GitHubOAuthService);

  protected readonly headings = HEADINGS;
  protected readonly taken = computed(() => this.project()?.services.map(service => service.name) ?? []);
  protected readonly prompt = signal('');
  protected readonly kind = signal<PickedKind | null>(null);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  /** A new project whose first service was refused: the next try goes into it instead of making another. */
  private started: Project | null = null;

  protected pick(kind: PickedKind): void {
    this.error.set('');
    if (kind === 'github' && !this.auth.isGitHubConnected()) {
      this.connectGitHub();
      return;
    }
    this.kind.set(kind);
  }

  protected createProject(request: CreateProjectRequest): void {
    this.run(this.api.create(request), 'The project could not be created.');
  }

  protected createService(request: CreateServiceRequest): void {
    this.run(
      this.projectFor(request).pipe(switchMap(project =>
        this.api.addService(project.id, request).pipe(
          map(service => ({ ...project, services: [...project.services, service] }))
        )
      )),
      'The service could not be added.'
    );
  }

  protected back(): void {
    this.error.set('');
    this.kind.set(null);
  }

  protected closePicker(): void {
    if (this.kind()) return; // the form's own dialog handles the key
    if (this.started) this.created.emit(this.started);
    else this.closed.emit();
  }

  protected onBackdropClick(event: MouseEvent): void {
    if (event.target === event.currentTarget) this.closePicker();
  }

  private projectFor(request: CreateServiceRequest): Observable<Project> {
    const existing = this.project() ?? this.started;
    if (existing) return of(existing);
    return this.api.create({ name: slugify(request.name) || 'project', description: '' })
      .pipe(tap(project => (this.started = project)));
  }

  private run(request: Observable<Project>, failed: string): void {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    request.subscribe({
      next: project => this.created.emit(project),
      error: error => {
        this.busy.set(false);
        this.error.set(friendlyApiMessage(error, failed));
      }
    });
  }

  private connectGitHub(): void {
    try {
      this.github.startLogin();
    } catch (error) {
      this.error.set((error as Error).message);
    }
  }
}
