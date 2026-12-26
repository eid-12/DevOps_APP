import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { EMPTY, Subject, catchError, debounceTime, exhaustMap, filter, merge, switchMap, timer } from 'rxjs';
import { LogLevel, ServiceLogLine } from '@core/models';
import { ProjectsApi } from '@core/projects-api.service';
import { RealtimeService } from '@core/realtime.service';
import { StickToBottomDirective } from '@shared/directives/stick-to-bottom.directive';
import { SelectComponent, SelectOption } from '@shared/ui/select.component';
import { ServiceStore } from '../data/service.store';

type LevelFilter = LogLevel | 'all';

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
          <app-select label="Log level" [compact]="true" [options]="levels" [(value)]="level" />
          <label class="toggle-inline"><input type="checkbox" [(ngModel)]="live" /> Live</label>
          <button type="button" class="btn btn-ghost btn-sm" (click)="refresh.next()">Refresh</button>
          <button type="button" class="btn btn-ghost btn-sm" (click)="lines.set([])">Clear</button>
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
          <div class="muted u-p-16">No log lines to show.</div>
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
  protected readonly live = signal(false);
  protected readonly lines = signal<ServiceLogLine[]>([]);
  protected readonly refresh = new Subject<void>();

  protected readonly shown = computed(() => {
    const level = this.level();
    return level === 'all' ? this.lines() : this.lines().filter(line => line.level === level);
  });
  protected readonly hint = computed(() => {
    switch (this.store.service()?.status) {
      case 'RUNNING':
        return '';
      case 'BUILDING':
        return 'Showing the build. The app’s own logs appear once it is running.';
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
}
