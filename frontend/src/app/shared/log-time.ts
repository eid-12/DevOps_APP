const LEADING_TIME = /^\d{4}-\d{2}-\d{2}T[\d:.]+Z(?= )/;

/** Writes the time in front of a log line in the reader's own time zone. A line without one stays as it is. */
export function localTime(line: string): string {
  return line.replace(LEADING_TIME, time => new Date(time).toLocaleTimeString('en-GB'));
}
