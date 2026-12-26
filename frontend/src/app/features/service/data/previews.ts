import { Project, Service } from '@core/models';

export function branchOf(service: Service): string {
  return service.sourceType === 'GITHUB' ? service.sourceDetails.branch || 'main' : '';
}

export function previewsOf(service: Service, project: Project | null): Service[] {
  return project?.services.filter(other => other.previewOf === service.id) ?? [];
}
