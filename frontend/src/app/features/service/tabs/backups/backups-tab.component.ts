import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { Backup } from '@core/models';
import { ModalComponent } from '@shared/ui/modal.component';
import { keepsData } from '../../data/backup-view';
import { BackupsStore } from '../../data/backups.store';
import { ServiceStore } from '../../data/service.store';
import { BackupItemComponent } from './backup-item.component';

@Component({
  selector: 'app-backups-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [BackupsStore],
  imports: [BackupItemComponent, DatePipe, ModalComponent],
  template: `
    <section class="panel svc-panel">
      <div class="svc-panel-head">
        <div>
          <h3>Backups</h3>
          @if (hasData()) {
            <p class="muted u-text-12 u-mt-4">
              Made every day while the service runs; the last 7 are kept, and the last 5 of the others, up to 5 GB together. They are on the
              same server as your data: download one now and then to have a copy elsewhere.
            </p>
          }
        </div>
        @if (hasData()) {
          <button type="button" class="btn btn-primary btn-sm" (click)="store.create()" [disabled]="locked()">Back up now</button>
        }
      </div>

      @if (!hasData()) {
        <div class="empty u-pad-empty-sm">
          <p>This service keeps no files.</p>
          <p class="empty-sub">Turn on a volume under Settings → Scale to keep files between deploys. They are backed up from then on.</p>
        </div>
      } @else if (store.backups(); as backups) {
        <div class="dep-list">
          @for (backup of backups; track backup.id) {
            <app-backup-item
              [backup]="backup"
              [locked]="locked()"
              [downloading]="store.downloading() === backup.id"
              (download)="store.download(backup)"
              (restore)="asking.set({ what: 'restore', backup })"
              (remove)="asking.set({ what: 'delete', backup })"
            />
          } @empty {
            <div class="empty u-pad-empty-sm">
              <p>No backups yet.</p>
              <p class="empty-sub">The first daily one is made by itself. You can also make one now.</p>
            </div>
          }
        </div>
      } @else if (store.failed()) {
        <div class="empty u-pad-empty-sm">
          <p>Backups could not be loaded.</p>
          <button type="button" class="btn btn-ghost btn-sm u-mt-10" (click)="store.load()">Try again</button>
        </div>
      } @else {
        <div class="skeleton skeleton-line w-70" aria-hidden="true"></div>
      }
    </section>

    @if (asking(); as question) {
      @if (question.what === 'restore') {
        <app-modal heading="Restore this backup?" [narrow]="true" (closed)="asking.set(null)">
          <p class="modal-desc">
            The data of <strong>{{ page.service()?.name }}</strong> goes back to how it was on
            <strong>{{ question.backup.createdAt | date: 'medium' }}</strong>. Anything newer is replaced. The current data
            is saved as a backup first, so you can go back. The service may be unreachable for a short time.
          </p>
          <div class="modal-actions u-mt-16">
            <button type="button" class="btn btn-ghost" (click)="asking.set(null)">Cancel</button>
            <button type="button" class="btn btn-primary" (click)="confirm()">Restore</button>
          </div>
        </app-modal>
      } @else {
        <app-modal heading="Delete this backup?" [narrow]="true" (closed)="asking.set(null)">
          <p class="modal-desc">
            The backup of <strong>{{ question.backup.createdAt | date: 'medium' }}</strong> is deleted for good. The
            service and its data stay as they are.
          </p>
          <div class="modal-actions u-mt-16">
            <button type="button" class="btn btn-ghost" (click)="asking.set(null)">Cancel</button>
            <button type="button" class="btn btn-danger" (click)="confirm()">Delete backup</button>
          </div>
        </app-modal>
      }
    }
  `
})
export class BackupsTabComponent implements OnInit {
  protected readonly page = inject(ServiceStore);
  protected readonly store = inject(BackupsStore);
  protected readonly asking = signal<{ what: 'restore' | 'delete'; backup: Backup } | null>(null);

  protected readonly hasData = computed(() => {
    const service = this.page.service();
    return !!service && keepsData(service);
  });
  protected readonly locked = computed(() => !this.page.canManage() || this.store.working());

  ngOnInit(): void {
    if (this.hasData()) this.store.load();
  }

  protected confirm(): void {
    const question = this.asking();
    this.asking.set(null);
    if (question?.what === 'restore') this.store.restore(question.backup);
    if (question?.what === 'delete') this.store.delete(question.backup);
  }
}
