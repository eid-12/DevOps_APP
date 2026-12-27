import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { DeleteServiceDialogComponent } from '@shared/delete-service-dialog.component';
import { ServiceStore } from '../../data/service.store';
import { VariablesDraft } from '../../data/variables-draft';
import { BuildSettingsComponent } from './build-settings.component';
import { DeploySettingsComponent } from './deploy-settings.component';
import { ScaleSettingsComponent } from './scale-settings.component';
import { SourceSettingsComponent } from './source-settings.component';

type Section = 'Source' | 'Build' | 'Deploy' | 'Scale' | 'Danger';

@Component({
  selector: 'app-settings-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    BuildSettingsComponent,
    DeleteServiceDialogComponent,
    DeploySettingsComponent,
    ScaleSettingsComponent,
    SourceSettingsComponent
  ],
  template: `
    @if (store.service(); as service) {
      <section class="panel svc-panel">
        <div class="settings-layout">
          <nav class="settings-nav" aria-label="Settings sections">
            @for (name of sections(); track name) {
              <button
                type="button"
                class="settings-nav-item"
                [class.active]="section() === name"
                [attr.aria-current]="section() === name ? 'true' : null"
                (click)="section.set(name)"
              >{{ name }}</button>
            }
          </nav>
          <div class="settings-pane">
            @switch (section()) {
              @case ('Source') { <app-source-settings [service]="service" /> }
              @case ('Build') { <app-build-settings /> }
              @case ('Deploy') { <app-deploy-settings /> }
              @case ('Scale') { <app-scale-settings /> }
              @case ('Danger') {
                <div class="danger-zone danger-zone-flush">
                  <h4>Danger zone</h4>
                  <p class="muted">Deletes the service with its stored data, address and history. This cannot be undone.</p>
                  <button type="button" class="btn btn-danger-soft" (click)="deleting.set(true)" [disabled]="!store.canManage()">
                    Delete Service
                  </button>
                </div>
              }
            }
          </div>
        </div>
      </section>

      @if (deleting()) {
        <app-delete-service-dialog [service]="service" (deleted)="leave(service.projectId)" (cancelled)="deleting.set(false)" />
      }
    }
  `
})
export class SettingsTabComponent {
  protected readonly store = inject(ServiceStore);
  private readonly router = inject(Router);
  private readonly draft = inject(VariablesDraft);

  protected readonly section = signal<Section>('Source');
  protected readonly deleting = signal(false);
  /** Only a service built from a repository has build and deploy settings. */
  protected readonly sections = computed<Section[]>(() =>
    this.store.service()?.sourceType === 'GITHUB'
      ? ['Source', 'Build', 'Deploy', 'Scale', 'Danger']
      : ['Source', 'Scale', 'Danger']);

  protected leave(projectId: string): void {
    this.draft.dirty.set(false); // the variables went with the service
    void this.router.navigate(['/projects', projectId]);
  }
}
