import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

/** The end of a form in a dialog: go back or submit. Put it inside the form. */
@Component({
  selector: 'app-form-actions',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="modal-actions">
      <button type="button" class="btn btn-ghost" (click)="cancelled.emit()" [disabled]="busy()">Cancel</button>
      <button type="submit" class="btn btn-primary" [disabled]="busy() || invalid()">{{ busy() ? busyLabel() : label() }}</button>
    </div>
  `
})
export class FormActionsComponent {
  readonly label = input.required<string>();
  readonly busyLabel = input('Creating…');
  readonly busy = input.required<boolean>();
  readonly invalid = input(false);
  readonly cancelled = output<void>();
}
