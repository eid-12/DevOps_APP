import { Service, ServiceSourceType, ServiceStatus } from '@core/models';
import { DATABASE_PRESETS } from './database-presets';
import { guessContainerPort } from './docker-image';

export const STATUS_LABELS: Record<ServiceStatus, string> = {
  PENDING: 'Not deployed',
  BUILDING: 'Building',
  DEPLOYING: 'Deploying',
  RUNNING: 'Live',
  STOPPED: 'Stopped',
  FAILED: 'Failed',
  CRASHED: 'Crashed'
};

export const SOURCE_LABELS: Record<ServiceSourceType, string> = {
  GITHUB: 'GitHub repository',
  DOCKER: 'Docker image',
  DATABASE: 'Database'
};

/** One line on what the service runs. */
export function sourceSummary(service: Service): string {
  switch (service.sourceType) {
    case 'GITHUB':
      return `${service.sourceDetails.repositoryUrl} @ ${service.sourceDetails.branch || 'main'}`;
    case 'DOCKER':
      return `${service.sourceDetails.imageName}:${service.sourceDetails.imageTag}`;
    case 'DATABASE':
      return DATABASE_PRESETS[service.sourceDetails.dbType].label;
  }
}

/** The port the service's container listens on. */
export function containerPort(service: Service): number {
  const known = service.containerPort || service.sourceDetails.containerPort;
  if (known) return known;
  switch (service.sourceType) {
    case 'DATABASE':
      return DATABASE_PRESETS[service.sourceDetails.dbType].port;
    case 'DOCKER':
      return guessContainerPort(service.sourceDetails.imageName);
    case 'GITHUB':
      return 8080;
  }
}

/** Its name on the project's private network. */
export function containerHost(service: Service): string {
  return service.containerName || `cb-${service.id}`;
}

/** The public hostname: the owner's own domain when there is one. Databases have none. */
export function publicHost(service: Service): string | undefined {
  if (service.sourceType === 'DATABASE') return undefined;
  return service.customDomain || service.subdomain || undefined;
}
