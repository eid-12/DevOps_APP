import { Project } from '@core/models';

export interface VariableReference {
  /** The text to put in a variable's value; replaced by the real value on deploy. */
  template: string;
  hint: string;
}

/** Values of the project and its other services that a service's variables can refer to. */
export function variableReferences(project: Project, serviceId: string): VariableReference[] {
  const shared = project.sharedVariables.map(variable => ({
    template: reference('Project', variable.key),
    hint: variable.isSecret ? 'Shared secret' : 'Shared variable'
  }));
  const others = project.services
    .filter(service => service.id !== serviceId)
    .flatMap(service => service.envVars.map(variable => ({
      template: reference(service.name, variable.key),
      hint: `Variable of ${service.name}`
    })));
  return [...shared, ...others];
}

function reference(owner: string, key: string): string {
  return '${{' + owner + '.' + key + '}}';
}
