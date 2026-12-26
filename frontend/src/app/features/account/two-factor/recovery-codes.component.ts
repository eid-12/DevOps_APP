import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { CopyButtonComponent } from '@shared/ui/copy-button.component';

/** The only time the recovery codes are shown: the API keeps no readable copy. */
@Component({
  selector: 'app-recovery-codes',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [CopyButtonComponent],
  host: { class: 'account-2fa-codes', role: 'region', 'aria-label': 'Recovery codes' },
  template: `
    <p class="muted-hint">
      <strong>Save these recovery codes now.</strong> Each one signs you in once if you lose your phone. They will not be shown again.
    </p>
    <ul class="account-2fa-code-list">
      @for (code of codes(); track code) { <li><code>{{ code }}</code></li> }
    </ul>
    <div class="modal-actions">
      <app-copy-button [text]="codes().join('\n')" label="Copy recovery codes" />
      <button type="button" class="btn btn-primary btn-sm" (click)="saved.emit()">I saved them</button>
    </div>
  `
})
export class RecoveryCodesComponent {
  readonly codes = input.required<string[]>();
  readonly saved = output();
}
