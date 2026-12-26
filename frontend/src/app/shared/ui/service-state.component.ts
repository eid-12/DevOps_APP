import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { Service } from '@core/models';
import { STATUS_LABELS } from '../service-info';

/** A service's state as a coloured word. */
@Component({
  selector: 'app-service-state',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (service().quarantined) {
      <span class="state badge-stopped" title="Stopped until its network isolation is confirmed; it starts again by itself">
        Paused for safety
      </span>
    } @else {
      <span class="state badge-{{ service().status.toLowerCase() }}">{{ labels[service().status] }}</span>
    }
  `
})
export class ServiceStateComponent {
  readonly service = input.required<Service>();
  protected readonly labels = STATUS_LABELS;
}
