import { ChangeDetectionStrategy, Component, OnInit, inject, input, output, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { AuthService } from '@core/auth.service';
import { friendlyApiMessage } from '@core/friendly-error';
import { Project, UpdateProjectRequest } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { ModalComponent } from '@shared/ui/modal.component';

/** Name and description of a project, and the way to archive or delete it. */
@Component({
  selector: 'app-project-settings-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ModalComponent, ReactiveFormsModule],
  template: `
    <app-modal heading="Project Settings" [busy]="busy()" (closed)="cancelled.emit()">
      @if (error()) {
        <div class="pill pill-red notice" role="alert">{{ error() }}</div>
      }
      <form [formGroup]="form" (ngSubmit)="save()">
        <div class="field field-gap">
          <label for="project-name">Project name</label>
          <input id="project-name" formControlName="name" autocomplete="off" cdkFocusInitial />
        </div>
        <div class="field field-gap-lg">
          <label for="project-description">Description</label>
          <input id="project-description" formControlName="description" placeholder="What is this project for?" />
        </div>
        <div class="modal-actions">
          <button type="button" class="btn btn-ghost" (click)="cancelled.emit()" [disabled]="busy()">Cancel</button>
          <button type="submit" class="btn btn-primary" [disabled]="busy() || form.invalid">{{ busy() ? 'Saving…' : 'Save' }}</button>
        </div>
      </form>
      <div class="danger-zone">
        <h4>Archive or delete</h4>
        @if (project().status === 'ACTIVE') {
          <button type="button" class="btn btn-ghost btn-sm" (click)="update({ status: 'ARCHIVED' })" [disabled]="busy()">Archive Project</button>
        } @else {
          <button type="button" class="btn btn-ghost btn-sm" (click)="update({ status: 'ACTIVE' })" [disabled]="busy()">Restore Project</button>
        }
        <button type="button" class="btn btn-danger-soft btn-sm u-ml-8" (click)="deleteRequested.emit()" [disabled]="busy() || !canManage()">
          Delete Project
        </button>
      </div>
    </app-modal>
  `
})
export class ProjectSettingsDialogComponent implements OnInit {
  readonly project = input.required<Project>();
  readonly saved = output<Project>();
  readonly deleteRequested = output<void>();
  readonly cancelled = output<void>();

  private readonly api = inject(ProjectsApi);
  protected readonly canManage = inject(AuthService).hasDeployAccess;
  protected readonly form = inject(NonNullableFormBuilder).group({
    name: ['', [Validators.required, Validators.pattern(/\S/)]],
    description: ''
  });
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  ngOnInit(): void {
    this.form.setValue({ name: this.project().name, description: this.project().description });
  }

  protected save(): void {
    if (this.form.invalid) return;
    const { name, description } = this.form.getRawValue();
    this.update({ name: name.trim(), description: description.trim() });
  }

  protected update(change: UpdateProjectRequest): void {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.api.update(this.project().id, change).subscribe({
      next: project => this.saved.emit(project),
      error: error => {
        this.busy.set(false);
        this.error.set(friendlyApiMessage(error, 'The project could not be saved.'));
      }
    });
  }
}
