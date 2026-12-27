import { ServiceLogLine } from '@core/models';
import { filterLogs, logsAsText, newestTime } from './log-filter';

const lines: ServiceLogLine[] = [
  { id: '1', timestamp: '2026-12-27T10:00:00Z', level: 'info', message: 'Server started' },
  { id: '2', timestamp: '2026-12-27T10:00:01.5Z', level: 'error', message: 'Database refused the connection' },
  { id: '3', timestamp: '2026-12-27T10:00:02Z', level: 'info', message: 'GET /database 200' }
];
const ids = (filter: Partial<Parameters<typeof filterLogs>[1]>) =>
  filterLogs(lines, { level: 'all', text: '', after: -Infinity, ...filter }).map(line => line.id).join('');

describe('filterLogs', () => {
  it('shows everything without a filter', () => expect(ids({})).toBe('123'));
  it('finds words in any case', () => expect(ids({ text: ' DATABASE ' })).toBe('23'));
  it('combines words and level', () => expect(ids({ text: 'database', level: 'error' })).toBe('2'));
  it('hides what was cleared and shows what came after', () => expect(ids({ after: Date.parse('2026-12-27T10:00:01.5Z') })).toBe('3'));
  it('never hides a line whose time cannot be read', () =>
    expect(filterLogs([{ ...lines[0], timestamp: '' }], { level: 'all', text: '', after: Date.parse('2026-12-27T10:00:00Z') })).toHaveLength(1));
});

it('clears everything shown, also when the newest line is not the last one', () => {
  const mixed = [lines[2], lines[0], { ...lines[1], timestamp: 'unknown' }];
  expect(newestTime(mixed)).toBe(Date.parse(lines[2].timestamp));
  expect(newestTime([])).toBe(-Infinity);
});

it('writes one line of text per log line', () =>
  expect(logsAsText(lines.slice(0, 2))).toBe(
    '2026-12-27T10:00:00Z INFO  Server started\n2026-12-27T10:00:01.5Z ERROR Database refused the connection\n'));
