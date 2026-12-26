import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { Observable, finalize } from 'rxjs';
import { Project, SaveSharedVariableRequest, SharedVariable } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { ProjectStore } from './project.store';
import { SharedVariableFormComponent } from './shared-variable-form.component';

/** Variables of the project that several services can use. */
@Component({
  selector: 'app-shared-variables',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [SharedVariableFormComponent],
  template: `
    @if (store.project(); as project) {
      <section class="panel svc-panel shared-vars-panel">
        <div class="svc-panel-head">
          <div>
            <h3>Shared variables</h3>
            <p class="muted u-text-13 u-mt-4">Set a value once and use it in several services. Services get changes on their next deploy.</p>
          </div>
          <button type="button" class="btn btn-primary btn-sm" (click)="edited.set('new')" [disabled]="locked() || !!edited()">+ Add Variable</button>
        </div>

        @if (edited(); as edited) {
          <app-shared-variable-form
            [variable]="edited === 'new' ? null : edited"
            [services]="project.services"
            [busy]="saving()"
            (submitted)="save(project, $event)"
            (cancelled)="stopEditing()"
          />
        }

        <div class="shared-var-list">
          @for (variable of project.sharedVariables; track variable.id) {
            <article class="shared-var-row">
              <div class="shared-var-main">
                <div class="shared-var-key-row">
                  <code class="mono">{{ variable.key }}</code>
                  @if (variable.isSecret) { <span class="pill pill-amber">Secret</span> }
                </div>
                <div class="shared-var-value mono">
                  {{ variable.isSecret && revealed() !== variable.id ? '••••••••••••' : variable.value }}
                  @if (variable.isSecret) {
                    <button type="button" class="btn btn-ghost btn-sm" (click)="revealed.set(revealed() === variable.id ? '' : variable.id)">
                      {{ revealed() === variable.id ? 'Hide' : 'Reveal' }}
                    </button>
                  }
                </div>
                <div class="shared-var-refs">
                  <span class="muted">Used by</span>
                  @for (id of variable.serviceIds; track id) {
                    <span class="pill pill-indigo">{{ names().get(id) ?? 'Deleted service' }}</span>
                  } @empty {
                    <span class="pill">No services</span>
                  }
                </div>
              </div>
              <div class="shared-var-actions">
                <button type="button" class="btn btn-ghost btn-sm" (click)="edited.set(variable)" [disabled]="locked() || !!edited()">Edit</button>
                <button type="button" class="btn btn-danger-soft btn-sm" (click)="remove(project, variable)" [disabled]="locked()">Delete</button>
              </div>
            </article>
          } @empty {
            @if (!edited()) {
              <div class="empty u-pad-empty">
                <p>No shared variables yet</p>
                <p class="empty-sub">Add keys once, then attach them to any service in this project.</p>
              </div>
            }
          }
        </div>
      </section>
    }
  `
})
export class SharedVariablesComponent {
  protected readonly store = inject(ProjectStore);
  private readonly api = inject(ProjectsApi);

  protected readonly edited = signal<SharedVariable | 'new' | null>(null);
  protected readonly saving = signal(false);
  protected readonly revealed = signal('');
  protected readonly locked = computed(() => !this.store.canManage() || this.store.archived() || this.saving());
  protected readonly names = computed(() =>
    new Map(this.store.project()?.services.map(service => [service.id, service.name])));

  protected save(project: Project, request: SaveSharedVariableRequest): void {
    this.run(this.api.saveSharedVariable(project.id, request), 'Shared variable saved', 'The variable could not be saved.');
  }

  protected remove(project: Project, variable: SharedVariable): void {
    if (!confirm(`Delete shared variable ${variable.key}?`)) return;
    this.run(this.api.deleteSharedVariable(project.id, variable.id), `${variable.key} deleted`, 'The variable could not be deleted.');
  }

  protected stopEditing(): void {
    this.edited.set(null);
  }

  private run(request: Observable<unknown>, done: string, failed: string): void {
    this.saving.set(true);
    request.pipe(finalize(() => this.saving.set(false))).subscribe({
      next: () => {
        this.stopEditing();
        this.store.succeed(done);
        this.store.reload();
      },
      error: error => this.store.fail(error, failed)
    });
  }
}
