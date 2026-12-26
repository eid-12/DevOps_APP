import { ChangeDetectionStrategy, Component, inject, input, output } from '@angular/core';
import { ServiceStore } from '../../data/service.store';

@Component({
  selector: 'app-save-button',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="modal-actions u-mt-16">
      <button type="button" class="btn btn-primary" (click)="save.emit()" [disabled]="invalid() || store.saving() || !store.canManage()">
        {{ store.saving() ? 'Saving…' : 'Save' }}
      </button>
    </div>
    @if (invalid()) {
      <p class="empty-sub" role="status">A value above is missing or out of range.</p>
    }
  `
})
export class SaveButtonComponent {
  readonly invalid = input(false);
  readonly save = output<void>();
  protected readonly store = inject(ServiceStore);
}
