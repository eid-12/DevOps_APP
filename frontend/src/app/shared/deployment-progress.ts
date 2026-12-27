import { Deployment, DeploymentStatus, ServiceSourceType } from '@core/models';

/** After this long the API gives up on a deployment too, so an older unfinished one is only a leftover. */
export const DEPLOY_LIMIT_MS = 20 * 60 * 1000;

const GITHUB_STEPS = ['Queued', 'Building', 'Deploying', 'Verify', 'Success'];
const IMAGE_STEPS = ['Queued', 'Starting', 'Success'];

/** Where each stage of the API's pipeline stands among the steps of a GitHub deploy. */
const GITHUB_STEP_OF: Record<string, number> = {
  queued: 0,
  QUEUED: 0,
  building: 1,
  BUILDING: 1,
  deploying: 2,
  DEPLOYING: 2,
  verify: 3,
  success: 4,
  SUCCESS: 4
};

export interface DeployProgress {
  steps: string[];
  /** Index of the step under way, or of the one that failed. */
  current: number;
  percent: number;
  failed: boolean;
  text: string;
}

export function isFinished(status: DeploymentStatus): boolean {
  return status === 'SUCCESS' || status === 'FAILED' || status === 'CANCELLED';
}

/** The deployment under way, if any. Only the newest can be: a deploy never starts before the previous one ends. */
export function activeDeployment(deployments: Deployment[], now = Date.now()): Deployment | undefined {
  const newest = deployments.at(0);
  if (!newest || newest.finishedAt || isFinished(newest.status)) return undefined;
  return now - Date.parse(newest.startedAt) > DEPLOY_LIMIT_MS ? undefined : newest;
}

/** Newer data first; what was already loaded stays below it. */
export function mergeDeployments(latest: Deployment[], known: Deployment[]): Deployment[] {
  const fresh = new Set(latest.map(d => d.id));
  return [...latest, ...known.filter(d => !fresh.has(d.id))]
    .sort((a, b) => Date.parse(b.startedAt) - Date.parse(a.startedAt));
}

export function deployProgress(
  deployment: Pick<Deployment, 'status' | 'stage'>,
  source: ServiceSourceType
): DeployProgress {
  const fromGitHub = source === 'GITHUB';
  const steps = fromGitHub ? GITHUB_STEPS : IMAGE_STEPS;
  const failed = deployment.status === 'FAILED';
  const done = steps.length - 1;
  // Failed deploys of earlier releases did not keep the step they had reached.
  const unknown = failed && deployment.stage === 'failed';
  const reached = unknown ? 1 : GITHUB_STEP_OF[deployment.stage ?? ''] ?? GITHUB_STEP_OF[deployment.status] ?? 0;
  // A deploy without a build has one step for everything between waiting and running.
  const step = fromGitHub || reached === 0 ? reached : reached === GITHUB_STEPS.length - 1 ? done : 1;
  const current = failed ? Math.min(step, done - 1) : step;
  return {
    steps,
    current,
    percent: current === done ? 100 : ((current + 0.5) / steps.length) * 100,
    failed,
    text: unknown ? 'The deploy failed' : failed ? failureText(reached, fromGitHub) : progressText(reached, fromGitHub)
  };
}

function progressText(step: number, fromGitHub: boolean): string {
  return [
    'Waiting to start',
    fromGitHub ? 'Building the image on GitHub Actions' : 'Preparing the container',
    'Starting the container',
    'Checking the public address',
    'Done'
  ][step];
}

function failureText(step: number, fromGitHub: boolean): string {
  return [
    'The deploy failed before it started',
    fromGitHub ? 'The image could not be built on GitHub Actions' : 'The container could not be started',
    'The container could not be started',
    'The public address did not answer',
    'The deploy failed'
  ][step];
}
