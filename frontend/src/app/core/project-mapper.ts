import { parseDockerImageRef } from '@shared/docker-image';
import {
  DockerSourceDetails,
  EnvironmentVariable,
  Project,
  Service,
  ServiceRuntime,
  ServiceStatus,
  SharedVariable
} from './models';

/** Projects and services as the API sends them. */
export interface ApiProject extends Omit<Project, 'description' | 'services' | 'sharedVariables'> {
  description?: string;
  services?: ApiService[];
  sharedVariables?: SharedVariable[];
}

export interface ApiService {
  id: string;
  projectId: string;
  name: string;
  sourceType: Service['sourceType'];
  sourceDetails?: Record<string, unknown>;
  status: ServiceStatus;
  subdomain?: string;
  customDomain?: string;
  customDomainPending?: string;
  customDomainToken?: string;
  customDomainRequestedAt?: string;
  containerName?: string;
  containerPort?: number;
  envVars?: Record<string, unknown>;
  envPendingDeploy?: boolean;
  quarantined?: boolean;
  quotaMemoryMb?: number;
  quotaCpuMilli?: number;
  quotaStorageGb?: number;
  volumeMountPath?: string;
  volumeSizeGb?: number;
  latestDeploymentId?: string;
  previewOf?: string | null;
  createdAt: string;
}

const RUNTIMES: readonly ServiceRuntime[] = ['node', 'java', 'python', 'go', 'dotnet', 'php', 'rust', 'other'];

export function toProject(api: ApiProject): Project {
  return {
    ...api,
    description: api.description ?? '',
    services: (api.services ?? []).map(service => toService({ ...service, projectId: service.projectId ?? api.id })),
    sharedVariables: api.sharedVariables ?? []
  };
}

export function toService(api: ApiService): Service {
  const { sourceDetails, envVars, quotaMemoryMb, quotaCpuMilli, quotaStorageGb, volumeMountPath, volumeSizeGb, ...same } = api;
  return {
    ...same,
    // The API validates the details against the source type; this is the one place that takes its word for it.
    sourceDetails: api.sourceType === 'DOCKER' ? dockerDetails(sourceDetails) : sourceDetails ?? {},
    runtime: runtimeOf(api),
    envVars: Object.entries(envVars ?? {}).map(([key, value]) => toVariable(key, value)),
    quota: { memoryMb: quotaMemoryMb ?? 512, cpuMilli: quotaCpuMilli ?? 500, storageGb: quotaStorageGb ?? 2 },
    volume: volumeMountPath ? { mountPath: volumeMountPath, sizeGb: volumeSizeGb ?? 2 } : undefined
  } as Service;
}

/** Older services hold the image as one "name:tag" text. */
function dockerDetails(details: Record<string, unknown> = {}): DockerSourceDetails {
  const image = details['imageName']
    ? { imageName: String(details['imageName']), imageTag: String(details['imageTag'] || 'latest') }
    : parseDockerImageRef(String(details['image'] ?? ''));
  return { ...details, ...image };
}

function runtimeOf(api: ApiService): ServiceRuntime {
  if (api.sourceType !== 'GITHUB') return 'other';
  return RUNTIMES.find(runtime => runtime === api.sourceDetails?.['runtime']) ?? 'node';
}

/** A variable is stored as an object, or as bare text by older versions. */
function toVariable(key: string, stored: unknown): EnvironmentVariable {
  if (stored && typeof stored === 'object') {
    const { value, isSecret, fromShared } = stored as Partial<EnvironmentVariable>;
    return { key, value: value ?? '', isSecret: !!isSecret, fromShared: !!fromShared };
  }
  return { key, value: String(stored ?? ''), isSecret: false };
}
