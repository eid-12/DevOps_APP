export const SERVICE_TABS = [
  { id: 'overview', label: 'Overview' },
  { id: 'deployments', label: 'Deployments' },
  { id: 'metrics', label: 'Metrics' },
  { id: 'logs', label: 'Logs' },
  { id: 'terminal', label: 'Terminal' },
  { id: 'variables', label: 'Variables' },
  { id: 'backups', label: 'Backups' },
  { id: 'network', label: 'Network' },
  { id: 'settings', label: 'Settings' }
] as const;

export type ServiceTab = (typeof SERVICE_TABS)[number]['id'];
