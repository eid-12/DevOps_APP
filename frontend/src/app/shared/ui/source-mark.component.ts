import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { ServiceSourceType } from '@core/models';

const MARKS: Record<ServiceSourceType, string> = { GITHUB: 'Git', DOCKER: 'Img', DATABASE: 'DB' };

/** The small mark that tells apps, images and databases apart in a list. */
@Component({
  selector: 'app-source-mark',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span class="kind">{{ marks[type()] }}</span>`
})
export class SourceMarkComponent {
  readonly type = input.required<ServiceSourceType>();
  protected readonly marks = MARKS;
}
