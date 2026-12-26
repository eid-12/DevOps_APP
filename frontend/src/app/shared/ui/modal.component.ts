import { A11yModule } from '@angular/cdk/a11y';
import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';

let nextId = 0;

/**
 * A dialog over the page. Keeps the keyboard inside while it is open, gives the focus back when it closes, and asks
 * to be closed on ✕, Escape or a click beside it (not while {@link busy}: the answer would be lost).
 */
@Component({
  selector: 'app-modal',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [A11yModule],
  host: { '(document:keydown.escape)': 'close()' },
  template: `
    <div class="modal-backdrop" (click)="onBackdropClick($event)">
      <div
        class="modal-panel panel"
        [class.create-form-panel]="!narrow()"
        [class.confirm-delete-panel]="narrow()"
        role="dialog"
        aria-modal="true"
        [attr.aria-labelledby]="titleId"
        cdkTrapFocus
        cdkTrapFocusAutoCapture
      >
        <div class="modal-header">
          <h2 [id]="titleId">{{ heading() }}</h2>
          <button type="button" class="modal-close" aria-label="Close" (click)="close()" [disabled]="busy()">✕</button>
        </div>
        <ng-content />
      </div>
    </div>
  `
})
export class ModalComponent {
  readonly heading = input.required<string>();
  readonly busy = input(false);
  readonly narrow = input(false);
  readonly closed = output<void>();

  protected readonly titleId = `modal-title-${nextId++}`;

  protected onBackdropClick(event: MouseEvent): void {
    if (event.target === event.currentTarget) this.close();
  }

  protected close(): void {
    if (!this.busy()) this.closed.emit();
  }
}
