import { LogLevel, ServiceLogLine } from '@core/models';

export type LevelFilter = LogLevel | 'all';

export interface LogFilter {
  level: LevelFilter;
  /** Words the line must contain; upper and lower case are the same. */
  text: string;
  /** Lines up to this time were cleared from the screen. */
  after: string;
}

export function filterLogs(lines: ServiceLogLine[], { level, text, after }: LogFilter): ServiceLogLine[] {
  const wanted = text.trim().toLowerCase();
  const since = after ? Date.parse(after) : -Infinity;
  return lines.filter(line =>
    (level === 'all' || line.level === level)
    && (!wanted || line.message.toLowerCase().includes(wanted))
    && !(Date.parse(line.timestamp) <= since));
}

/** The lines as a text file, with full times: the reader of the file does not know the day. */
export function logsAsText(lines: ServiceLogLine[]): string {
  return lines.map(line => `${line.timestamp} ${line.level.toUpperCase().padEnd(5)} ${line.message}\n`).join('');
}
