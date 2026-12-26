import { localTime } from './log-time';

describe('localTime', () => {
  it('shows the time in front of a line in the reader\u2019s time zone', () => {
    const shown = new Date('2026-01-01T12:00:05Z').toLocaleTimeString('en-GB');
    expect(localTime('2026-01-01T12:00:05Z [Queued] Deploy queued')).toBe(`${shown} [Queued] Deploy queued`);
  });

  it('leaves other lines alone', () => {
    expect(localTime('[12:00:05] [Queued] older line')).toBe('[12:00:05] [Queued] older line');
  });
});
