import { Deployment, Project, Service, UserAccount } from '@core/models';

/** Complete objects for the tests; each test states only what it is about. */

export function aUser(change: Partial<UserAccount> = {}): UserAccount {
  return {
    id: 'u1',
    name: 'Sara Ali',
    email: 'sara@example.test',
    role: 'USER',
    accountStatus: 'ACTIVE',
    deploymentEnabled: true,
    emailVerified: true,
    ...change
  };
}

export function aService(change: Partial<Service> = {}): Service {
  return {
    id: 's1',
    projectId: 'p1',
    name: 'web',
    sourceType: 'DOCKER',
    sourceDetails: { imageName: 'nginx', imageTag: 'alpine' },
    runtime: 'other',
    status: 'RUNNING',
    envVars: [],
    quota: { memoryMb: 512, cpuMilli: 500, storageGb: 2 },
    createdAt: '2026-01-01T00:00:00Z',
    ...change
  } as Service;
}

export function aProject(change: Partial<Project> = {}): Project {
  return {
    id: 'p1',
    ownerId: 'u1',
    ownerName: 'Sara Ali',
    name: 'shop',
    description: '',
    status: 'ACTIVE',
    createdAt: '2026-01-01T00:00:00Z',
    services: [],
    sharedVariables: [],
    ...change
  };
}

export function aDeployment(change: Partial<Deployment> = {}): Deployment {
  return { id: 'd1', serviceId: 's1', status: 'SUCCESS', startedAt: '2026-01-01T10:00:00Z', ...change } as Deployment;
}

/** A session token as the API writes them; the signature is not checked in the browser. */
export function aToken(claims: Record<string, unknown> = {}): string {
  const part = (value: unknown) => btoa(JSON.stringify(value)).replace(/=+$/, '');
  return `${part({ alg: 'HS512' })}.${part({ sub: 'u1', exp: Math.floor(Date.now() / 1000) + 3600, ...claims })}.signature`;
}
