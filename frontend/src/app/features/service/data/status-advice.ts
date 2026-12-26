import { deployFailureReason } from '@core/friendly-error';
import { Deployment, GitHubSourceDetails, Service } from '@core/models';

/** What the owner of a service that is not running should know and can do next. */
export interface StatusAdvice {
  tone: 'info' | 'wait' | 'warn' | 'error';
  title: string;
  body: string;
  detail?: string;
  /** Label of the deploy button; absent when deploying would not help. */
  deployLabel?: string;
  connectGitHub?: boolean;
  seeAlso: 'logs' | 'deployments';
}

const DETAIL_LENGTH = 180;

export function statusAdvice(
  service: Service,
  latest: Deployment | undefined,
  gitHubConnected: boolean
): StatusAdvice | null {
  switch (service.status) {
    case 'RUNNING':
      return null;
    case 'BUILDING':
      return buildingAdvice(service, gitHubConnected);
    case 'DEPLOYING':
      return {
        tone: 'wait',
        title: 'Starting your service',
        body: 'CloudBase is creating the container and connecting its network. Almost done.',
        seeAlso: 'deployments'
      };
    case 'PENDING':
      if (service.previewOf) {
        return {
          tone: 'wait',
          title: 'Waiting for GitHub to build the branch',
          body: 'The preview starts by itself when the build is done, usually within three minutes.',
          detail: service.sourceType === 'GITHUB' ? buildMessage(service.sourceDetails) : undefined,
          seeAlso: 'deployments'
        };
      }
      return {
        tone: 'wait',
        title: 'Ready when you are',
        body: 'Deploy to fetch or build the image and start the service.',
        deployLabel: 'Deploy now',
        seeAlso: 'deployments'
      };
    case 'STOPPED':
      return {
        tone: 'info',
        title: 'Service is stopped',
        body: 'Nothing is running right now. Deploy again when you want it online.',
        deployLabel: 'Deploy',
        seeAlso: 'deployments'
      };
    case 'CRASHED':
      return {
        tone: 'error',
        title: 'The service stopped unexpectedly',
        body: 'It started and then stopped by itself. Its last log lines usually say why.',
        deployLabel: 'Redeploy',
        seeAlso: 'logs'
      };
    case 'FAILED':
      return {
        tone: 'error',
        title: 'Deploy didn’t finish',
        body: deployFailureReason(latest?.errorMessage)
          || 'Something went wrong while starting this service. Fix the problem, then deploy again.',
        deployLabel: 'Redeploy',
        seeAlso: 'logs'
      };
  }
}

function buildingAdvice(service: Service, gitHubConnected: boolean): StatusAdvice {
  const github = service.sourceType === 'GITHUB' ? service.sourceDetails : null;
  if (github && (!gitHubConnected || !github.ciBootstrapped)) {
    return {
      tone: 'warn',
      title: 'Connect GitHub to build',
      body: 'The image of your app is not ready yet. Connect GitHub so CloudBase can build it, then deploy again.',
      detail: buildMessage(github),
      connectGitHub: true,
      seeAlso: 'deployments'
    };
  }
  return {
    tone: 'wait',
    title: 'Building your image',
    body: 'GitHub Actions is building the image. This usually takes one to three minutes; this page follows it.',
    detail: github ? buildMessage(github) : undefined,
    seeAlso: 'deployments'
  };
}

/** What the build setup last reported, without the platform's own names in it. */
export function buildMessage(details: GitHubSourceDetails): string {
  const text = (details.ciMessage ?? '')
    .replace(/\bHTTP\s*\d{3}\b/gi, '')
    .replace(/\bcb-svc-[a-z0-9]+\b/gi, '')
    .replace(/Failed to write \.github\/workflows\/\S+/gi, 'Could not set up the build workflow')
    .replace(/Setup failed:\s*/gi, '')
    .replace(/\s{2,}/g, ' ')
    .trim();
  return text.length > DETAIL_LENGTH ? `${text.slice(0, DETAIL_LENGTH - 1)}…` : text;
}
