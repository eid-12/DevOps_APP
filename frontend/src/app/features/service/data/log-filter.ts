import { LogLevel, ServiceLogLine } from '@core/models';

export type LevelFilter = LogLevel | 'all';

export interface LogFilter {
  level: LevelFilter;
  /** Words the line must contain; upper and lower case are the same. */
  text: string;
  /** Lines up to this time (epoch milliseconds) were cleared from the screen. */
  after: number;
}

export function filterLogs(lines: ServiceLogLine[], { level, text, after }: LogFilter): ServiceLogLine[] {
  const wanted = text.trim().toLowerCase();
  return lines.filter(line =>
    (level === 'all' || line.level === level)
    && (!wanted || line.message.toLowerCase().includes(wanted))
    && !(Date.parse(line.timestamp) <= after));
}

/** The newest time among the lines. That need not be the last line's: a deploy's log ends after the app has started. */
export function newestTime(lines: ServiceLogLine[]): number {
  return Math.max(-Infinity, ...lines.map(line => Date.parse(line.timestamp)).filter(time => !Number.isNaN(time)));
}

/** The lines as a text file, with full times: the reader of the file does not know the day. */
export function logsAsText(lines: ServiceLogLine[]): string {
  return lines.map(line => `${line.timestamp} ${line.level.toUpperCase().padEnd(5)} ${line.message}\n`).join('');
}
