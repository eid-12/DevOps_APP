import { ChangeDetectionStrategy, Component, OnInit, inject, input, output, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { CreateServiceRequest, EnvironmentVariable } from '@core/models';
import { DOCKER_IMAGE_PRESETS, guessContainerPort, parseDockerImageRef } from '@shared/docker-image';
import { SelectComponent, SelectOption } from '@shared/ui/select.component';
import { FormActionsComponent } from './form-actions.component';
import { NEW_SERVICE_QUOTA } from './new-service-quota';
import { NewVariablesComponent, namedVariables } from './new-variables.component';
import { freeName, promptKind, suggestedName } from './source-prompt';

const CUSTOM: SelectOption = {
  value: '',
  label: 'Custom image…',
  hint: 'Any public image, by name',
  icon: 'pi pi-pencil'
};
const PRESETS: SelectOption[] = [
  CUSTOM,
  ...DOCKER_IMAGE_PRESETS.map(preset => ({
    value: `${preset.image}:${preset.tag}`,
    label: preset.label,
    hint: `${preset.image}:${preset.tag}`,
    icon: 'pi pi-box',
    tag: `:${preset.port}`
  }))
];

/** A new service that runs a public Docker image. */
@Component({
  selector: 'app-docker-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormActionsComponent, NewVariablesComponent, ReactiveFormsModule, SelectComponent],
  template: `
    <form class="add-service-form" [formGroup]="form" (ngSubmit)="submit()">
      <div class="field">
        <label for="new-name">Service name</label>
        <input id="new-name" formControlName="name" placeholder="my-service" autocomplete="off" cdkFocusInitial />
      </div>
      <div class="field">
        <span class="field-label">Start from</span>
        <app-select label="Start from" [options]="presets" [value]="preset()" (valueChange)="usePreset($event)" />
      </div>
      <div class="field">
        <label for="new-image">Image</label>
        <input id="new-image" formControlName="imageName" placeholder="nginx or ghcr.io/org/app" (change)="readImage()" autocomplete="off" spellcheck="false" />
      </div>
      <div class="field">
        <label for="new-tag">Tag</label>
        <input id="new-tag" formControlName="imageTag" placeholder="latest" autocomplete="off" />
      </div>
      <div class="field">
        <label for="new-port">Port the container listens on</label>
        <input id="new-port" type="number" formControlName="containerPort" min="1" max="65535" />
        <p class="empty-sub empty-hint">The port inside the container, 80 for Nginx. Several services can use the same one.</p>
      </div>
      <div class="field">
        <label for="new-start">Start command <span class="muted">(optional)</span></label>
        <input id="new-start" class="u-mono-input" formControlName="startCommand" placeholder="Leave empty to use the image’s own" autocomplete="off" spellcheck="false" />
      </div>

      <app-new-variables [(rows)]="variables" />

      <label class="toggle-field"><input type="checkbox" formControlName="useVolume" /><span>Keep files between deploys (volume)</span></label>
      @if (form.controls.useVolume.value) {
        <div class="field">
          <label for="new-mount">Folder to keep</label>
          <input id="new-mount" formControlName="mountPath" placeholder="/data" autocomplete="off" />
          <p class="empty-sub empty-hint">The folder your app writes its files to. It starts empty.</p>
        </div>
        <div class="field">
          <label for="new-storage">Storage (GB)</label>
          <input id="new-storage" type="number" formControlName="storageGb" min="1" max="50" />
        </div>
      }
      <app-form-actions label="Add service" [busy]="busy()" [invalid]="form.invalid" (cancelled)="cancelled.emit()" />
    </form>
  `
})
export class DockerFormComponent implements OnInit {
  readonly prompt = input('');
  /** Names of the project's other services: a suggested name is none of them. */
  readonly taken = input<string[]>([]);
  readonly busy = input.required<boolean>();
  readonly submitted = output<CreateServiceRequest>();
  readonly cancelled = output<void>();

  private readonly fb = inject(NonNullableFormBuilder);
  protected readonly presets = PRESETS;
  protected readonly preset = signal(CUSTOM.value);
  protected readonly variables = signal<EnvironmentVariable[]>([]);
  protected readonly form = this.fb.group({
    name: ['', [Validators.required, Validators.pattern(/\S/)]],
    imageName: ['', [Validators.required, Validators.pattern(/\S/)]],
    imageTag: 'latest',
    containerPort: [80, [Validators.required, Validators.min(1), Validators.max(65535)]],
    startCommand: '',
    useVolume: false,
    mountPath: '/data',
    storageGb: [NEW_SERVICE_QUOTA.storageGb, [Validators.min(1), Validators.max(50)]]
  });

  ngOnInit(): void {
    const prompt = this.prompt().trim();
    this.form.patchValue({ name: freeName(suggestedName(prompt), this.taken()) });
    if (promptKind(prompt) === 'docker') {
      this.form.patchValue({ imageName: prompt });
      this.readImage();
    }
  }

  protected usePreset(value: string): void {
    this.preset.set(value);
    const preset = DOCKER_IMAGE_PRESETS.find(p => `${p.image}:${p.tag}` === value);
    if (!preset) return;
    this.form.patchValue({ imageName: preset.image, imageTag: preset.tag, containerPort: preset.port });
    if (!this.form.controls.name.value.trim()) this.form.patchValue({ name: freeName(suggestedName(value), this.taken()) });
  }

  /** Someone pasting "name:tag" means both; the port follows the image. */
  protected readImage(): void {
    const typed = this.form.controls.imageName.value;
    const { imageName, imageTag } = parseDockerImageRef(typed);
    this.form.patchValue({ containerPort: guessContainerPort(imageName) });
    if (imageName !== typed.trim()) this.form.patchValue({ imageName, imageTag });
    this.preset.set(CUSTOM.value);
  }

  protected submit(): void {
    if (this.form.invalid || this.busy()) return;
    const form = this.form.getRawValue();
    this.submitted.emit({
      name: form.name.trim(),
      sourceType: 'DOCKER',
      sourceDetails: {
        imageName: form.imageName.trim(),
        imageTag: form.imageTag.trim() || 'latest',
        containerPort: form.containerPort,
        ...(form.startCommand.trim() ? { startCommand: form.startCommand.trim() } : {})
      },
      envVars: namedVariables(this.variables()),
      quota: { ...NEW_SERVICE_QUOTA, storageGb: form.storageGb },
      ...(form.useVolume ? { volume: { mountPath: form.mountPath.trim() || '/data', sizeGb: form.storageGb } } : {})
    });
  }
}
