import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { finalize } from 'rxjs';
import { friendlyApiMessage } from '@core/friendly-error';
import { Service } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { ModalComponent } from '@shared/ui/modal.component';

@Component({
  selector: 'app-new-preview-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, ModalComponent],
  template: `
    <app-modal heading="New preview" [busy]="busy()" [narrow]="true" (closed)="closed.emit()">
      <p class="modal-desc">
        Runs another branch of the same repository at its own address. It starts by itself when GitHub has built it,
        and is removed 7 days after its last deploy.
      </p>
      <form (ngSubmit)="create()">
        <div class="field">
          <label for="preview-branch">Branch</label>
          <input
            id="preview-branch"
            name="branch"
            placeholder="feature/login"
            autocomplete="off"
            spellcheck="false"
            maxlength="100"
            cdkFocusInitial
            [(ngModel)]="branch"
            [disabled]="busy()"
          />
        </div>
        @if (service().envVars.length) {
          <div class="pill pill-amber notice u-mt-12">
            It gets a copy of this service’s variables, so it also uses the same database. Change them on the preview if
            it should not touch your real data.
          </div>
        }
        @if (error()) { <div class="pill pill-red notice u-mt-12" role="alert">{{ error() }}</div> }
        <div class="modal-actions u-mt-18">
          <button type="button" class="btn btn-ghost" (click)="closed.emit()" [disabled]="busy()">Cancel</button>
          <button type="submit" class="btn btn-primary" [disabled]="busy() || !branch().trim()">
            {{ busy() ? 'Creating…' : 'Create preview' }}
          </button>
        </div>
      </form>
    </app-modal>
  `
})
export class NewPreviewDialogComponent {
  readonly service = input.required<Service>();
  readonly closed = output<void>();

  private readonly api = inject(ProjectsApi);
  private readonly router = inject(Router);

  protected readonly branch = signal('');
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  protected create(): void {
    const branch = this.branch().trim();
    if (!branch || this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.api.createPreview(this.service().id, branch).pipe(finalize(() => this.busy.set(false))).subscribe({
      next: preview => void this.router.navigate(['/projects', preview.projectId, 'services', preview.id]),
      error: error => this.error.set(friendlyApiMessage(error, 'The preview could not be created.'))
    });
  }
}
