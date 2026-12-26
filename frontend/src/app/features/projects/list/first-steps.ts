import { Project } from '@core/models';

export interface FirstStep {
  title: string;
  hint: string;
  done: boolean;
  action: 'connect' | 'create' | 'help';
  actionLabel: string;
}

/** What a new account does to get its first app online, and how far it is. */
export function firstSteps(projects: Project[], githubConnected: boolean): FirstStep[] {
  const running = projects.flatMap(project => project.services).filter(service => service.status === 'RUNNING');
  return [
    {
      title: 'Connect GitHub',
      hint: 'Deploy straight from your repositories',
      done: githubConnected,
      action: 'connect',
      actionLabel: 'Connect'
    },
    {
      title: 'Create a project',
      hint: 'A project groups an app with its databases',
      done: projects.length > 0,
      action: 'create',
      actionLabel: 'Create'
    },
    {
      title: 'Deploy a service',
      hint: 'From GitHub, a Docker image or a database',
      done: running.length > 0,
      action: 'help',
      actionLabel: 'How?'
    },
    {
      title: 'Get a public URL',
      hint: 'Every app gets an HTTPS address',
      done: running.some(service => service.sourceType !== 'DATABASE' && !!(service.customDomain || service.subdomain)),
      action: 'help',
      actionLabel: 'Learn more'
    }
  ];
}
