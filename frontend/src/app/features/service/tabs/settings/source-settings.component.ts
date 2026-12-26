import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';
import { AuthService } from '@core/auth.service';
import { Service } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { DATABASE_PRESETS } from '@shared/database-presets';
import { RUNTIME_OPTIONS } from '@shared/select-options';
import { SelectComponent } from '@shared/ui/select.component';
import { ServiceStore } from '../../data/service.store';
import { SettingsForm } from '../../data/settings-form';
import { buildMessage } from '../../data/status-advice';
import { SaveButtonComponent } from './save-button.component';

/** The service's name and where it comes from: a repository, an image or a database engine. */
@Component({
  selector: 'app-source-settings',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, SaveButtonComponent, SelectComponent],
  template: `
    <form [formGroup]="settings.source" (ngSubmit)="settings.saveSource()">
      <h3>Source</h3>
      <div class="field field-gap">
        <label for="service-name">Service name</label>
        <input id="service-name" formControlName="name" autocomplete="off" />
      </div>

      @switch (service().sourceType) {
        @case ('GITHUB') {
          <div class="field field-gap">
            <span class="field-label">Language</span>
            <app-select
              label="Language"
              [search]="true"
              [options]="runtimes"
              [value]="settings.source.controls.runtime.value"
              (valueChange)="settings.chooseRuntime($event)"
            />
          </div>
          <div class="field field-gap">
            <label for="service-start">Start command</label>
            <input id="service-start" class="u-mono-input" formControlName="startCommand" placeholder="java -jar /app/app.jar" autocomplete="off" spellcheck="false" />
          </div>
          <div class="field">
            <label for="service-repo">Repository URL</label>
            <input id="service-repo" formControlName="repositoryUrl" [placeholder]="repositoryHint()" />
          </div>
          <div class="field"><label for="service-branch">Branch</label><input id="service-branch" formControlName="branch" /></div>
          <label class="toggle-field"><input type="checkbox" formControlName="autoDeploy" /><span>Deploy on every push</span></label>
          <p class="hint hint-note">A push to this branch builds a new image on GitHub Actions and puts it live here.</p>

          <div class="form-row u-mt-12">
            <button type="button" class="btn btn-ghost btn-sm" (click)="syncGitHub()" [disabled]="store.saving() || !store.canManage()">
              Set up GitHub again
            </button>
            @if (github()?.ciWebhookRegistered) {
              <span class="pill pill-emerald">GitHub is connected</span>
            } @else {
              <span class="pill pill-amber">GitHub does not report pushes yet</span>
            }
          </div>
          @if (buildMessage(); as message) {
            <div class="pill pill-block u-mt-12 u-lh-14" [class.pill-emerald]="github()?.ciBootstrapped" [class.pill-amber]="!github()?.ciBootstrapped">
              <strong>Build:</strong> {{ message }}
            </div>
          }
        }
        @case ('DOCKER') {
          <div class="field">
            <label for="service-image">Image</label>
            <input id="service-image" formControlName="imageName" (change)="settings.suggestPort()" autocomplete="off" spellcheck="false" />
          </div>
          <div class="field"><label for="service-tag">Tag</label><input id="service-tag" formControlName="imageTag" autocomplete="off" /></div>
          <div class="field">
            <label for="service-port">Port the container listens on</label>
            <input id="service-port" type="number" formControlName="containerPort" min="1" max="65535" />
          </div>
          <div class="field">
            <label for="service-start">Start command <span class="muted">(optional)</span></label>
            <input id="service-start" class="u-mono-input" formControlName="startCommand" placeholder="Leave empty to use the image’s own" autocomplete="off" spellcheck="false" />
          </div>
        }
        @case ('DATABASE') {
          <div class="field">
            <span class="field-label">Engine</span>
            <p class="u-m-0">{{ engine()?.label }}, port {{ engine()?.port }}</p>
            <p class="empty-sub empty-hint">{{ engine()?.hint }} The engine and port cannot be changed later.</p>
          </div>
        }
      }
      <app-save-button [invalid]="settings.source.invalid" (save)="settings.saveSource()" />
    </form>
  `
})
export class SourceSettingsComponent {
  readonly service = input.required<Service>();

  protected readonly store = inject(ServiceStore);
  protected readonly settings = inject(SettingsForm);
  private readonly api = inject(ProjectsApi);
  private readonly auth = inject(AuthService);

  protected readonly runtimes = RUNTIME_OPTIONS;
  protected readonly github = computed(() => {
    const service = this.service();
    return service.sourceType === 'GITHUB' ? service.sourceDetails : null;
  });
  protected readonly engine = computed(() => {
    const service = this.service();
    return service.sourceType === 'DATABASE' ? DATABASE_PRESETS[service.sourceDetails.dbType] : null;
  });
  protected readonly buildMessage = computed(() => {
    const github = this.github();
    return github ? buildMessage(github) : '';
  });
  protected readonly repositoryHint = computed(() => `https://github.com/${this.auth.githubUsername() || 'user'}/repo`);

  protected syncGitHub(): void {
    this.store.save(
      this.api.syncGitHubCi(this.service().id),
      'GitHub setup finished. The build state is shown below.',
      'GitHub could not be set up.'
    ).subscribe();
  }
}
