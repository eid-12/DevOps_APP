import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { friendlyApiMessage } from '@core/friendly-error';
import { Project } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { ConfirmDeleteDialogComponent } from '@shared/ui/confirm-delete-dialog.component';

/** Deletes a project after its name is typed. Stays open with the reason when something could not be removed. */
@Component({
  selector: 'app-delete-project-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ConfirmDeleteDialogComponent],
  template: `
    <app-confirm-delete-dialog
      heading="Delete project"
      confirmLabel="Delete project permanently"
      warning="Deletes this project with all its services, databases, stored data and history. This cannot be undone. If a service cannot be removed, the project is kept."
      [name]="project().name"
      [busy]="busy()"
      [error]="error()"
      (confirmed)="delete()"
      (cancelled)="cancelled.emit()"
    />
  `
})
export class DeleteProjectDialogComponent {
  readonly project = input.required<Project>();
  readonly deleted = output<void>();
  readonly cancelled = output<void>();

  private readonly api = inject(ProjectsApi);
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  protected delete(): void {
    this.busy.set(true);
    this.error.set('');
    this.api.delete(this.project().id).subscribe({
      next: () => this.deleted.emit(),
      error: error => {
        this.busy.set(false);
        this.error.set(friendlyApiMessage(error, 'The project could not be deleted completely, so it was kept. Try again in a moment.'));
      }
    });
  }
}
