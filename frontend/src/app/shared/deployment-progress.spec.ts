import { aDeployment } from '../../testing/fixtures';
import { DEPLOY_LIMIT_MS, activeDeployment, deployProgress, mergeDeployments } from './deployment-progress';

describe('activeDeployment', () => {
  const start = Date.parse('2026-01-01T10:00:00Z');
  const running = aDeployment({ status: 'BUILDING' });

  it('is the newest one while it runs', () => {
    expect(activeDeployment([running, aDeployment({ id: 'd0' })], start + 1000)).toBe(running);
  });

  it('is none once the newest has ended, whatever older ones say', () => {
    expect(activeDeployment([aDeployment({ id: 'd2' }), running], start + 1000)).toBeUndefined();
  });

  it('is none when it was left unfinished long ago', () => {
    expect(activeDeployment([running], start + DEPLOY_LIMIT_MS + 1)).toBeUndefined();
  });
});

describe('mergeDeployments', () => {
  it('prefers fresh data, keeps older pages and sorts by start', () => {
    const old = aDeployment({ id: 'a', startedAt: '2026-01-01T08:00:00Z' });
    const stale = aDeployment({ id: 'b', status: 'BUILDING' });
    const fresh = aDeployment({ id: 'b', status: 'SUCCESS' });
    const newest = aDeployment({ id: 'c', startedAt: '2026-01-01T12:00:00Z' });
    expect(mergeDeployments([fresh, newest], [stale, old])).toEqual([newest, fresh, old]);
  });
});

describe('deployProgress', () => {
  it('follows the stages of a GitHub deploy', () => {
    const progress = deployProgress({ status: 'DEPLOYING', stage: 'verify' }, 'GITHUB');
    expect(progress.steps[progress.current]).toBe('Verify');
    expect(progress.failed).toBe(false);
  });

  it('is complete only when the deploy succeeded', () => {
    expect(deployProgress({ status: 'SUCCESS' }, 'DOCKER').percent).toBe(100);
    expect(deployProgress({ status: 'DEPLOYING' }, 'DOCKER').percent).toBeLessThan(100);
  });

  it('says at which step a deploy failed', () => {
    const progress = deployProgress({ status: 'FAILED', stage: 'deploying' }, 'DOCKER');
    expect(progress.steps[progress.current]).toBe('Starting');
    expect(progress.text).toBe('The container could not be started');
    expect(deployProgress({ status: 'FAILED', stage: 'queued' }, 'DOCKER').text).toBe('The deploy failed before it started');
    expect(deployProgress({ status: 'FAILED', stage: 'failed' }, 'DOCKER').text).toBe('The deploy failed');
  });

  it('never shows a failed deploy at the last step', () => {
    const progress = deployProgress({ status: 'FAILED', stage: 'success' }, 'GITHUB');
    expect(progress.failed).toBe(true);
    expect(progress.steps[progress.current]).not.toBe('Success');
  });
});
