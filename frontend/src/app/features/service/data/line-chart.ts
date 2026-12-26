export interface ChartPoint {
  t: number;
  value: number;
}

export interface LineChart {
  /** SVG points of the line and path of the area under it; both empty without data. */
  line: string;
  area: string;
  current: number;
  peak: number;
  /** Start, middle and end of the time shown, in epoch milliseconds. */
  ticks: number[];
}

export const CHART_WIDTH = 360;
export const CHART_HEIGHT = 140;
const PADDING = 6;
const MINUTE = 60_000;

/** Places the points in the chart's box, from 0 to at least {@link scale} (more when a point is higher). */
export function lineChart(points: ChartPoint[], scale: number): LineChart {
  if (!points.length) return { line: '', area: '', current: 0, peak: 0, ticks: [] };
  // One reading is no line: show it as if it had been the same a minute before.
  const shown = points.length === 1 ? [{ ...points[0], t: points[0].t - MINUTE }, points[0]] : points;
  const peak = Math.max(...shown.map(p => p.value));
  const top = Math.max(scale, peak, 1);
  const innerWidth = CHART_WIDTH - PADDING * 2;
  const innerHeight = CHART_HEIGHT - PADDING * 2;
  const bottom = CHART_HEIGHT - PADDING;
  const line = shown.map((point, i) => {
    const x = PADDING + (i / (shown.length - 1)) * innerWidth;
    const y = bottom - (point.value / top) * innerHeight;
    return `${x.toFixed(1)},${y.toFixed(1)}`;
  });
  return {
    line: line.join(' '),
    area: `M ${PADDING},${bottom} L ${line.join(' L ')} L ${CHART_WIDTH - PADDING},${bottom} Z`,
    current: shown[shown.length - 1].value,
    peak,
    ticks: [shown[0], shown[Math.floor((shown.length - 1) / 2)], shown[shown.length - 1]].map(p => p.t)
  };
}
