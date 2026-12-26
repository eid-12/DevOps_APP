import { HttpResponse } from '@angular/common/http';
import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Observable, Subscription, finalize, switchMap, timer } from 'rxjs';
import { Backup } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { downloadName, isBusy } from './backup-view';
import { ServiceStore } from './service.store';

const POLL_MS = 2_000;

/** The backups of the open service. Provided by the backups tab, so it stops asking when the tab closes. */
@Injectable()
export class BackupsStore {
  private readonly api = inject(ProjectsApi);
  private readonly page = inject(ServiceStore);
  private readonly destroyRef = inject(DestroyRef);

  /** null until they are loaded. */
  readonly backups = signal<Backup[] | null>(null);
  readonly failed = signal(false);
  readonly sending = signal(false);
  /** The id of the one being downloaded. */
  readonly downloading = signal<string | null>(null);
  readonly working = computed(() => this.sending() || !!this.backups()?.some(isBusy));

  private asking?: Subscription;

  load(): void {
    this.failed.set(false);
    this.ask(0);
  }

  create(): void {
    this.change(this.api.createBackup(this.serviceId()), 'Backup started', 'The backup could not be started.');
  }

  restore(backup: Backup): void {
    this.change(this.api.restoreBackup(this.serviceId(), backup.id),
      'Restore started. The current data is saved first.', 'The restore could not be started.');
  }

  delete(backup: Backup): void {
    this.change(this.api.deleteBackup(this.serviceId(), backup.id), 'Backup deleted', 'The backup could not be deleted.');
  }

  download(backup: Backup): void {
    if (this.downloading()) return;
    this.downloading.set(backup.id);
    this.api.downloadBackup(this.serviceId(), backup.id).pipe(
      finalize(() => this.downloading.set(null)),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: response => save(response, backup),
      error: error => this.page.fail(error, 'The backup could not be downloaded.')
    });
  }

  private change(request: Observable<unknown>, done: string, failed: string): void {
    if (this.working()) return;
    this.sending.set(true);
    request.pipe(finalize(() => this.sending.set(false))).subscribe({
      next: () => {
        this.page.succeed(done);
        this.ask(0);
      },
      error: error => {
        this.page.fail(error, failed);
        this.ask(0);
      }
    });
  }

  /** Looks once, and again for as long as one is being made or put back. */
  private ask(after: number): void {
    this.asking?.unsubscribe();
    this.asking = timer(after).pipe(
      switchMap(() => this.api.getBackups(this.serviceId())),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: backups => {
        this.backups.set(backups);
        this.failed.set(false);
        if (backups.some(isBusy)) this.ask(POLL_MS);
      },
      error: () => {
        this.failed.set(true);
        if (this.backups()?.some(isBusy)) this.ask(POLL_MS);
      }
    });
  }

  private serviceId(): string {
    return this.page.service()?.id ?? '';
  }
}

function save(response: HttpResponse<Blob>, backup: Backup): void {
  if (!response.body) return;
  const url = URL.createObjectURL(response.body);
  const link = document.createElement('a');
  link.href = url;
  link.download = downloadName(response.headers.get('Content-Disposition'), backup);
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}
