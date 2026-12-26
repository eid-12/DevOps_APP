import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { NEVER, Subject, defer, of, throwError } from 'rxjs';
import { AuthService } from '@core/auth.service';
import { Deployment, Project } from '@core/models';
import { PlanService } from '@core/plan.service';
import { ProjectsApi } from '@core/projects-api.service';
import { RealtimeService, ServiceStatusEvent } from '@core/realtime.service';
import { aProject, aService } from '../../../../testing/fixtures';
import { ProjectStore } from './project.store';

describe('ProjectStore', () => {
  const live = new Subject<ServiceStatusEvent>();
  const room = signal(true);
  const allowed = signal(true);
  const api = { get: vi.fn(), deploy: vi.fn(), stopService: vi.fn() };

  function open(project: Project = aProject({ services: [aService({ status: 'STOPPED' })] })): ProjectStore {
    api.get.mockReturnValue(of(project));
    TestBed.configureTestingModule({
      providers: [
        ProjectStore,
        { provide: ProjectsApi, useValue: api },
        { provide: AuthService, useValue: { hasDeployAccess: allowed } },
        { provide: PlanService, useValue: { refresh: vi.fn(), hasRoomForService: room } },
        { provide: RealtimeService, useValue: { connected: signal(true), watch: () => live } }
      ]
    });
    const store = TestBed.inject(ProjectStore);
    store.open('p1');
    return store;
  }

  const first = (store: ProjectStore) => store.project()!.services[0];

  beforeEach(() => {
    vi.resetAllMocks();
    room.set(true);
    allowed.set(true);
  });

  it('shows a deploy as under way as soon as the API accepted it', () => {
    api.deploy.mockReturnValue(of({} as Deployment));
    const store = open();
    store.deploy(first(store));
    expect(first(store).status).toBe('DEPLOYING');
  });

  it('sends one request for a double click', () => {
    let sent = 0;
    api.deploy.mockReturnValue(defer(() => (sent++, NEVER)));
    const store = open();
    store.deploy(first(store));
    store.deploy(first(store));
    expect(sent).toBe(1);
  });

  it('keeps the state and says why when the API refuses', () => {
    api.deploy.mockReturnValue(throwError(() => ({ status: 409, error: { message: 'A deploy is already running.' } })));
    const store = open();
    store.deploy(first(store));
    expect(first(store).status).toBe('STOPPED');
    expect(store.notice()).toEqual({ text: 'A deploy is already running.', tone: 'error' });
    expect(store.isBusy(first(store))).toBe(false);
  });

  it('follows what happens on the server', () => {
    const store = open();
    live.next({ serviceId: 's1', status: 'RUNNING' } as ServiceStatusEvent);
    expect(first(store).status).toBe('RUNNING');
  });

  it('does nothing for an account that may not deploy', () => {
    allowed.set(false);
    api.deploy.mockReturnValue(of({} as Deployment));
    const store = open();
    store.deploy(first(store));
    expect(first(store).status).toBe('STOPPED');
  });

  it('explains why no service can be added', () => {
    room.set(false);
    expect(open().addBlockedReason()).toMatch(/Free plan limit/);
  });

  it('explains it for an archived project too', () => {
    expect(open(aProject({ status: 'ARCHIVED' })).addBlockedReason()).toMatch(/Archived/);
  });
});
