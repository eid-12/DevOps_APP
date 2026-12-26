import { ApiService, toProject, toService } from './project-mapper';

const FROM_API: ApiService = {
  id: 's1',
  projectId: 'p1',
  name: 'web',
  sourceType: 'DOCKER',
  status: 'RUNNING',
  createdAt: '2026-01-01T00:00:00Z'
};

describe('toService', () => {
  it('fills in the plan’s defaults', () => {
    expect(toService(FROM_API).quota).toEqual({ memoryMb: 512, cpuMilli: 500, storageGb: 2 });
  });

  it('reads an image stored as one text by older versions', () => {
    const service = toService({ ...FROM_API, sourceDetails: { image: 'ghcr.io/a/b:v2' } });
    expect(service.sourceDetails).toMatchObject({ imageName: 'ghcr.io/a/b', imageTag: 'v2' });
  });

  it('reads variables stored as objects and as bare text', () => {
    const service = toService({ ...FROM_API, envVars: { PORT: '80', KEY: { value: 'x', isSecret: true } } });
    expect(service.envVars).toEqual([
      { key: 'PORT', value: '80', isSecret: false },
      { key: 'KEY', value: 'x', isSecret: true, fromShared: false }
    ]);
  });

  it('treats an unknown runtime as Node', () => {
    const service = toService({ ...FROM_API, sourceType: 'GITHUB', sourceDetails: { runtime: 'cobol' } });
    expect(service.runtime).toBe('node');
  });

  it('has a volume only when one is mounted', () => {
    expect(toService(FROM_API).volume).toBeUndefined();
    expect(toService({ ...FROM_API, volumeMountPath: '/data' }).volume).toEqual({ mountPath: '/data', sizeGb: 2 });
  });
});

describe('toProject', () => {
  it('accepts a project without services', () => {
    const project = toProject({
      id: 'p1', ownerId: 'u1', ownerName: 'Sara', name: 'shop', status: 'ACTIVE', createdAt: '2026-01-01T00:00:00Z'
    });
    expect(project).toMatchObject({ description: '', services: [], sharedVariables: [] });
  });
});
