import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { HostnameAvailability } from '@core/models';

@Component({
  selector: 'app-availability-message',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <p class="muted check-msg" role="status" [class.is-ok]="result().available" [class.is-bad]="!result().available">
      {{ result().available ? '✓' : '✗' }} {{ result().reason }}
      @if (result().domain; as domain) { <code>{{ domain }}</code> }
    </p>
  `
})
export class AvailabilityMessageComponent {
  readonly result = input.required<HostnameAvailability>();
}
