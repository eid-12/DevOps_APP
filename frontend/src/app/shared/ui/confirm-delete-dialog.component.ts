import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ModalComponent } from './modal.component';

/** Asks for the exact name of what is about to be deleted, so it cannot be done by a stray click. */
@Component({
  selector: 'app-confirm-delete-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, ModalComponent],
  template: `
    <app-modal [heading]="heading()" [busy]="busy()" [narrow]="true" (closed)="cancelled.emit()">
      <p class="confirm-delete-warn">{{ warning() }}</p>
      <form (ngSubmit)="confirm()">
        <div class="field">
          <label for="confirm-delete-input">
            Type <strong class="confirm-delete-name">{{ name() }}</strong> to confirm
          </label>
          <input
            id="confirm-delete-input"
            name="name"
            type="text"
            autocomplete="off"
            spellcheck="false"
            cdkFocusInitial
            [(ngModel)]="typed"
            [disabled]="busy()"
            [placeholder]="name()"
          />
        </div>

        @if (error()) {
          <div class="pill pill-red notice u-mt-12" role="alert">{{ error() }}</div>
        }

        <div class="modal-actions u-mt-18">
          <button type="button" class="btn btn-ghost" (click)="cancelled.emit()" [disabled]="busy()">Cancel</button>
          <button type="submit" class="btn btn-danger" [disabled]="busy() || !matches()">
            {{ busy() ? 'Deleting…' : confirmLabel() }}
          </button>
        </div>
      </form>
    </app-modal>
  `
})
export class ConfirmDeleteDialogComponent {
  readonly heading = input.required<string>();
  readonly name = input.required<string>();
  readonly warning = input.required<string>();
  readonly confirmLabel = input.required<string>();
  readonly busy = input(false);
  readonly error = input('');

  readonly confirmed = output<void>();
  readonly cancelled = output<void>();

  protected readonly typed = signal('');
  protected readonly matches = computed(() => this.typed().trim() === this.name().trim());

  protected confirm(): void {
    if (this.matches() && !this.busy()) this.confirmed.emit();
  }
}
