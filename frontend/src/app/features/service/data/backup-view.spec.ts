import { Backup } from '@core/models';
import { aService } from '../../../../testing/fixtures';
import { downloadName, fileSize, isBusy, keepsData } from './backup-view';

const backup: Backup = { id: 'bk-1', kind: 'DAILY', status: 'READY', createdAt: '2026-01-01T00:00:00Z' };

describe('backups', () => {
  it('are offered to databases and to apps with a volume', () => {
    expect(keepsData(aService({ sourceType: 'DATABASE' }))).toBe(true);
    expect(keepsData(aService({ sourceType: 'DOCKER', volume: { mountPath: '/data', sizeGb: 1 } }))).toBe(true);
    expect(keepsData(aService({ sourceType: 'DOCKER', volume: undefined }))).toBe(false);
  });

  it('are busy while made or put back', () => {
    expect(isBusy(backup)).toBe(false);
    expect(isBusy({ ...backup, status: 'RUNNING' })).toBe(true);
    expect(isBusy({ ...backup, status: 'RESTORING' })).toBe(true);
  });

  it('show a size people can read', () => {
    expect(fileSize(900)).toBe('900 B');
    expect(fileSize(1536)).toBe('1.5 KB');
    expect(fileSize(300 * 1024 * 1024)).toBe('300 MB');
  });

  it('keep the file name of the server and never a path', () => {
    expect(downloadName('attachment; filename="bk-1.sql.gz"', backup)).toBe('bk-1.sql.gz');
    expect(downloadName('attachment; filename="../x"', backup)).toBe('bk-1.backup');
    expect(downloadName(null, backup)).toBe('bk-1.backup');
  });
});
