import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { CHART_HEIGHT, CHART_WIDTH, ChartPoint, lineChart } from '../data/line-chart';

const GRID_LINES = [0.25, 0.5, 0.75].map(share => share * CHART_HEIGHT);
const DAY_MS = 24 * 60 * 60 * 1000;

/** One reading of a service over time. */
@Component({
  selector: 'app-metric-chart',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe],
  template: `
    <article class="panel metrics-card">
      <div class="metrics-card-head">
        <h3>{{ heading() }}</h3>
        <strong>{{ format()(chart().current) }}</strong>
      </div>
      <svg class="metrics-chart" [attr.viewBox]="viewBox" preserveAspectRatio="none" aria-hidden="true">
        @for (y of gridLines; track y) {
          <line class="metrics-gridline" x1="0" [attr.y1]="y" [attr.x2]="width" [attr.y2]="y" />
        }
        <path class="metrics-area metrics-area-{{ tone() }}" [attr.d]="chart().area" />
        <polyline class="metrics-line metrics-line-{{ tone() }}" fill="none" [attr.points]="chart().line" />
      </svg>
      <div class="metrics-axis">
        @for (tick of chart().ticks; track $index) { <span>{{ tick | date: tickFormat() }}</span> }
      </div>
      <div class="metrics-legend">
        <span><i class="dot dot-{{ tone() }}"></i> Usage</span>
        <span class="muted">{{ format()(chart().peak) }} peak</span>
      </div>
    </article>
  `
})
export class MetricChartComponent {
  readonly heading = input.required<string>();
  readonly tone = input.required<'cpu' | 'mem'>();
  readonly points = input.required<ChartPoint[]>();
  /** Height of the chart in the unit of the points, usually the limit. */
  readonly scale = input.required<number>();
  readonly format = input.required<(value: number) => string>();

  protected readonly width = CHART_WIDTH;
  protected readonly viewBox = `0 0 ${CHART_WIDTH} ${CHART_HEIGHT}`;
  protected readonly gridLines = GRID_LINES;
  protected readonly chart = computed(() => lineChart(this.points(), this.scale()));
  protected readonly tickFormat = computed(() => {
    const [from, , to] = this.chart().ticks;
    return to - from > DAY_MS ? 'd MMM' : 'shortTime';
  });
}
