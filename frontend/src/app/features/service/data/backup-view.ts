import { Backup, BackupKind, Service } from '@core/models';

const KIND_LABELS: Record<BackupKind, string> = {
  DAILY: 'Daily',
  MANUAL: 'Made by hand',
  BEFORE_RESTORE: 'Before a restore'
};

const UNITS = ['B', 'KB', 'MB', 'GB'];

/** Only what keeps data has something to back up. */
export function keepsData(service: Service): boolean {
  return service.sourceType === 'DATABASE' || !!service.volume;
}

export function isBusy(backup: Backup): boolean {
  return backup.status === 'RUNNING' || backup.status === 'RESTORING';
}

export function kindLabel(kind: BackupKind): string {
  return KIND_LABELS[kind];
}

export function fileSize(bytes: number): string {
  let value = bytes;
  let unit = 0;
  while (value >= 1024 && unit < UNITS.length - 1) {
    value /= 1024;
    unit++;
  }
  return `${unit === 0 || value >= 100 ? Math.round(value) : value.toFixed(1)} ${UNITS[unit]}`;
}

/** The name the server gave the file, or one that at least says what it is. */
export function downloadName(disposition: string | null, backup: Backup): string {
  return /filename="([\w.-]+)"/.exec(disposition ?? '')?.[1] ?? `${backup.id}.backup`;
}
