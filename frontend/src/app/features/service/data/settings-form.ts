import { Injectable, effect, inject } from '@angular/core';
import { NonNullableFormBuilder, Validators } from '@angular/forms';
import { Service, ServiceRuntime, ServiceSourceDetails } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { guessContainerPort } from '@shared/docker-image';
import { DATABASE_PRESETS } from '@shared/database-presets';
import { RUNTIMES } from '@shared/runtimes';
import { ServiceStore } from './service.store';

const DEFAULT_RETRIES = 10;
const DEFAULT_MOUNT_PATH = '/data';

/**
 * The service's settings while they are being edited: where it comes from and how it starts, and what it may use.
 * Kept by the page, so unsaved edits survive a look at another tab; the API's data only replaces an untouched form.
 */
@Injectable()
export class SettingsForm {
  private readonly api = inject(ProjectsApi);
  private readonly store = inject(ServiceStore);
  private readonly fb = inject(NonNullableFormBuilder);

  readonly source = this.fb.group({
    name: ['', Validators.required],
    repositoryUrl: '',
    branch: '',
    autoDeploy: true,
    runtime: this.fb.control<ServiceRuntime>('node'),
    startCommand: '',
    rootDirectory: '',
    buildCommand: '',
    healthcheckPath: '',
    restartPolicy: this.fb.control<'unless-stopped' | 'on-failure'>('unless-stopped'),
    restartRetries: [DEFAULT_RETRIES, [Validators.min(1), Validators.max(50)]],
    imageName: '',
    imageTag: '',
    containerPort: [80, [Validators.min(1), Validators.max(65535)]]
  });

  readonly scale = this.fb.group({
    memoryMb: [512, [Validators.required, Validators.min(128)]],
    cpuMilli: [500, [Validators.required, Validators.min(100)]],
    storageGb: [2, [Validators.required, Validators.min(0)]],
    useVolume: false,
    volumePath: DEFAULT_MOUNT_PATH,
    volumeSizeGb: [2, Validators.min(1)]
  });

  constructor() {
    effect(() => {
      const service = this.store.service();
      if (!service) return;
      if (this.source.pristine) this.source.reset(sourceValues(service));
      if (this.scale.pristine) this.scale.reset(scaleValues(service));
    });
  }

  /** Suggests the runtime's usual command, unless the owner wrote one of their own. */
  chooseRuntime(runtime: ServiceRuntime): void {
    const { runtime: before, startCommand } = this.source.getRawValue();
    const suggested = !startCommand || startCommand === RUNTIMES[before].startCommand;
    this.source.patchValue({ runtime, ...(suggested ? { startCommand: RUNTIMES[runtime].startCommand } : {}) });
    this.source.markAsDirty();
  }

  suggestPort(): void {
    this.source.patchValue({ containerPort: guessContainerPort(this.source.controls.imageName.value) });
  }

  saveSource(): void {
    const service = this.store.service();
    if (!service || this.source.invalid) return;
    const change = this.api.updateService(service.id, {
      name: this.source.controls.name.value.trim(),
      sourceDetails: this.sourceDetails(service)
    });
    this.store.save(change, 'Service updated', 'The settings could not be saved.')
      .subscribe(saved => this.source.reset(sourceValues(saved)));
  }

  saveScale(): void {
    const service = this.store.service();
    if (!service || this.scale.invalid) return;
    const { useVolume, volumePath, volumeSizeGb, ...quota } = this.scale.getRawValue();
    const change = this.api.updateService(service.id, {
      quota,
      ...(useVolume
        ? { volume: { mountPath: volumePath.trim() || DEFAULT_MOUNT_PATH, sizeGb: volumeSizeGb } }
        : { removeVolume: true })
    });
    this.store.save(change, 'Settings saved', 'The settings could not be saved.')
      .subscribe(saved => this.scale.reset(scaleValues(saved)));
  }

  private sourceDetails(service: Service): ServiceSourceDetails {
    const form = this.source.getRawValue();
    switch (service.sourceType) {
      case 'GITHUB':
        return {
          repositoryUrl: form.repositoryUrl.trim(),
          branch: form.branch.trim() || 'main',
          autoDeploy: form.autoDeploy,
          runtime: form.runtime,
          startCommand: form.startCommand.trim() || RUNTIMES[form.runtime].startCommand,
          rootDirectory: form.rootDirectory.trim(),
          buildCommand: form.buildCommand.trim(),
          healthcheckPath: form.healthcheckPath.trim(),
          restartPolicy: form.restartPolicy,
          restartRetries: form.restartRetries || DEFAULT_RETRIES
        };
      case 'DOCKER':
        return {
          imageName: form.imageName.trim(),
          imageTag: form.imageTag.trim() || 'latest',
          containerPort: form.containerPort || guessContainerPort(form.imageName),
          startCommand: form.startCommand.trim()
        };
      case 'DATABASE':
        // The engine and its port are fixed once the database exists; only its name can change.
        return {
          ...service.sourceDetails,
          serviceName: form.name.trim(),
          containerPort: DATABASE_PRESETS[service.sourceDetails.dbType].port
        };
    }
  }
}

function sourceValues(service: Service) {
  const github = service.sourceType === 'GITHUB' ? service.sourceDetails : null;
  const docker = service.sourceType === 'DOCKER' ? service.sourceDetails : null;
  return {
    name: service.name,
    repositoryUrl: github?.repositoryUrl ?? '',
    branch: github?.branch ?? 'main',
    autoDeploy: github?.autoDeploy !== false,
    runtime: service.runtime,
    startCommand: (github ?? docker)?.startCommand ?? (github ? RUNTIMES[service.runtime].startCommand : ''),
    rootDirectory: github?.rootDirectory ?? '',
    buildCommand: github?.buildCommand ?? '',
    healthcheckPath: github?.healthcheckPath ?? '',
    restartPolicy: github?.restartPolicy ?? 'unless-stopped',
    restartRetries: github?.restartRetries ?? DEFAULT_RETRIES,
    imageName: docker?.imageName ?? '',
    imageTag: docker?.imageTag ?? 'latest',
    containerPort: docker?.containerPort ?? service.containerPort ?? 80
  };
}

function scaleValues(service: Service) {
  return {
    ...service.quota,
    useVolume: !!service.volume,
    volumePath: service.volume?.mountPath ?? DEFAULT_MOUNT_PATH,
    volumeSizeGb: service.volume?.sizeGb ?? 2
  };
}
