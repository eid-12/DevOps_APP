import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { Backup, BackupStatus } from '@core/models';
import { fileSize, isBusy, kindLabel } from '../../data/backup-view';

const STATUS: Record<BackupStatus, { label: string; look: string }> = {
  RUNNING: { label: 'Saving', look: 'dep-building' },
  READY: { label: 'Ready', look: 'dep-success' },
  RESTORING: { label: 'Restoring', look: 'dep-building' },
  FAILED: { label: 'Failed', look: 'dep-failed' }
};

/** One backup: when and why it was made, and what can be done with it. */
@Component({
  selector: 'app-backup-item',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe],
  template: `
    <article class="dep-item">
      <div class="dep-item-main">
        <div class="dep-item-left">
          <span class="dep-status {{ status().look }}">{{ status().label }}</span>
          <span>{{ backup().createdAt | date: 'medium' }}</span>
          <span class="muted">{{ kind() }}{{ size() ? ' · ' + size() : '' }}</span>
          @if (backup().message; as message) {
            <p class="dep-error muted">{{ message }}</p>
          } @else if (backup().restoredAt) {
            <p class="dep-error muted">Restored {{ backup().restoredAt | date: 'medium' }}</p>
          }
        </div>
        <div class="dep-item-actions">
          @if (backup().status === 'READY') {
            <button type="button" class="btn btn-ghost btn-sm" (click)="download.emit()" [disabled]="downloading()">
              {{ downloading() ? 'Downloading…' : 'Download' }}
            </button>
            <button type="button" class="btn btn-ghost btn-sm" (click)="restore.emit()" [disabled]="locked()">Restore</button>
          }
          @if (!busy()) {
            <button type="button" class="btn btn-ghost btn-sm danger" (click)="remove.emit()" [disabled]="locked()">Delete</button>
          }
        </div>
      </div>
    </article>
  `
})
export class BackupItemComponent {
  readonly backup = input.required<Backup>();
  /** Another backup is being worked on, or the account may not change anything. */
  readonly locked = input.required<boolean>();
  readonly downloading = input.required<boolean>();

  readonly download = output<void>();
  readonly restore = output<void>();
  readonly remove = output<void>();

  protected readonly status = computed(() => STATUS[this.backup().status]);
  protected readonly busy = computed(() => isBusy(this.backup()));
  protected readonly kind = computed(() => kindLabel(this.backup().kind));
  protected readonly size = computed(() => this.backup().sizeBytes ? fileSize(this.backup().sizeBytes ?? 0) : '');
}
