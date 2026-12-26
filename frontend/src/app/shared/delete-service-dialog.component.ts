import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { friendlyApiMessage } from '@core/friendly-error';
import { Service } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { ConfirmDeleteDialogComponent } from './ui/confirm-delete-dialog.component';

/** Deletes a service after its name is typed. Stays open with the reason when it could not be removed. */
@Component({
  selector: 'app-delete-service-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ConfirmDeleteDialogComponent],
  template: `
    <app-confirm-delete-dialog
      heading="Delete service"
      confirmLabel="Delete service permanently"
      warning="Deletes this service, its stored data, its address and its history. This cannot be undone. If it cannot be removed completely, it is kept."
      [name]="service().name"
      [busy]="busy()"
      [error]="error()"
      (confirmed)="delete()"
      (cancelled)="cancelled.emit()"
    />
  `
})
export class DeleteServiceDialogComponent {
  readonly service = input.required<Service>();
  readonly deleted = output<void>();
  readonly cancelled = output<void>();

  private readonly api = inject(ProjectsApi);
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  protected delete(): void {
    this.busy.set(true);
    this.error.set('');
    this.api.deleteService(this.service().id).subscribe({
      next: () => this.deleted.emit(),
      error: error => {
        this.busy.set(false);
        this.error.set(friendlyApiMessage(error, 'The service could not be removed completely, so it was kept. Try again in a moment.'));
      }
    });
  }
}
