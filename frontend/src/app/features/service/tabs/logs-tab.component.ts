import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { EMPTY, Subject, catchError, debounceTime, exhaustMap, filter, merge, switchMap, timer } from 'rxjs';
import { ServiceLogLine } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { RealtimeService } from '@core/realtime.service';
import { StickToBottomDirective } from '@shared/directives/stick-to-bottom.directive';
import { saveFile } from '@shared/save-file';
import { SelectComponent, SelectOption } from '@shared/ui/select.component';
import { LevelFilter, filterLogs, logsAsText, newestTime } from '../data/log-filter';
import { ServiceStore } from '../data/service.store';

const LEVELS: SelectOption<LevelFilter>[] = [
  { value: 'all', label: 'All levels', icon: 'pi pi-list' },
  { value: 'info', label: 'Info', icon: 'pi pi-info-circle' },
  { value: 'warn', label: 'Warn', icon: 'pi pi-exclamation-triangle' },
  { value: 'error', label: 'Error', icon: 'pi pi-times-circle' },
  { value: 'debug', label: 'Debug', icon: 'pi pi-code' }
];
const LIVE_POLL_MS = 6_000;
/** Deploy lines arrive one by one; the merged log is read at most about once a second. */
const SETTLE_MS = 800;

/** The latest deploy's log followed by what the container prints. */
@Component({
  selector: 'app-logs-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, FormsModule, SelectComponent, StickToBottomDirective],
  template: `
    <section class="panel svc-panel logs-panel">
      <div class="svc-panel-head">
        <h3>Logs</h3>
        <div class="logs-toolbar">
          <input type="search" class="logs-search" placeholder="Search logs" aria-label="Search logs" [(ngModel)]="text" />
          <app-select label="Log level" [compact]="true" [options]="levels" [(value)]="level" />
          <label class="toggle-inline"><input type="checkbox" [(ngModel)]="live" /> Live</label>
          <button type="button" class="btn btn-ghost btn-sm" (click)="refresh.next()">Refresh</button>
          <button type="button" class="btn btn-ghost btn-sm" (click)="clear()" [disabled]="!lines().length">Clear</button>
          <button type="button" class="btn btn-ghost btn-sm" title="Save the lines shown here as a text file" (click)="download()" [disabled]="!shown().length">Download</button>
        </div>
      </div>
      @if (hint(); as hint) {
        <div class="pill pill-amber pill-block u-mb-12">{{ hint }}</div>
      }
      <div class="logs-console" tabindex="0" role="log" aria-label="Service logs" [appStickToBottom]="shown()">
        @for (line of shown(); track line.id) {
          <div class="log-line lvl-{{ line.level }}">
            <span class="log-time">{{ line.timestamp | date: 'HH:mm:ss' }}</span>
            <span class="log-level">{{ line.level }}</span>
            <span class="log-msg">{{ line.message }}</span>
          </div>
        } @empty {
          <div class="muted u-p-16">{{ lines().length && (text().trim() || level() !== 'all') ? 'No line matches the search.' : 'No log lines to show.' }}</div>
        }
      </div>
    </section>
  `
})
export class LogsTabComponent {
  private readonly api = inject(ProjectsApi);
  private readonly store = inject(ServiceStore);
  private readonly realtime = inject(RealtimeService);

  protected readonly levels = LEVELS;
  protected readonly level = signal<LevelFilter>('all');
  protected readonly text = signal('');
  /** Time of the newest line (epoch milliseconds) when the screen was cleared; reading the logs again does not bring those back. */
  private readonly clearedAt = signal(-Infinity);
  protected readonly live = signal(true);
  protected readonly lines = signal<ServiceLogLine[]>([]);
  protected readonly refresh = new Subject<void>();

  protected readonly shown = computed(() =>
    filterLogs(this.lines(), { level: this.level(), text: this.text(), after: this.clearedAt() }));
  protected readonly hint = computed(() => {
    switch (this.store.service()?.status) {
      case 'RUNNING':
        return '';
      case 'BUILDING':
        return 'Showing the build. The app’s own logs appear once it is running.';
      case 'DEPLOYING':
        return 'Showing the deploy. The app’s own logs appear once it is running.';
      case 'FAILED':
        return 'Showing the last deploy, which failed before the app was running.';
      default:
        return 'The service is not running. Showing its last deploy.';
    }
  });
  private readonly status = computed(() => this.store.service()?.status);

  constructor() {
    const serviceId = this.store.service()?.id ?? '';
    effect(() => {
      this.status(); // another state means other logs
      this.refresh.next();
    });
    merge(
      this.refresh,
      this.realtime.watch(`/topic/logs/${serviceId}`).pipe(debounceTime(SETTLE_MS)),
      toObservable(this.live).pipe(
        switchMap(live => (live ? timer(0, LIVE_POLL_MS) : EMPTY)),
        filter(() => !document.hidden)
      )
    ).pipe(
      // After a failed read the last lines stay on screen and the next one tries again.
      exhaustMap(() => this.api.getLogs(serviceId).pipe(catchError(() => EMPTY))),
      takeUntilDestroyed()
    ).subscribe(lines => this.lines.set(lines));
  }

  protected clear(): void {
    this.clearedAt.set(newestTime(this.lines()));
  }

  protected download(): void {
    const name = `${this.store.service()?.name ?? 'service'}-logs-${new Date().toISOString().slice(0, 16).replace(':', '')}.txt`;
    saveFile(new Blob([logsAsText(this.shown())], { type: 'text/plain' }), name);
  }
}
