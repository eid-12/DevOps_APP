import { Injectable, computed, effect, inject, signal } from '@angular/core';
import { NavigationEnd, Router } from '@angular/router';
import { MessageService } from 'primeng/api';
import { Subscription, filter } from 'rxjs';
import { AuthService } from './auth.service';
import { ProjectsApi } from './projects-api.service';
import { RealtimeService, ServiceStatusEvent } from './realtime.service';

const IN_PROGRESS = new Set(['PENDING', 'BUILDING', 'DEPLOYING']);
const REFRESH_MS = 60_000;

/**
 * Site-wide notices when one of the user's services goes live or fails, wherever they are in the app (as hosting
 * dashboards do after a git push). Watches the status topic of each of the user's projects; the project list is
 * re-read on navigation at most once a minute so new projects are picked up.
 */
@Injectable({ providedIn: 'root' })
export class DeployNotifierService {
  private readonly auth = inject(AuthService);
  private readonly projects = inject(ProjectsApi);
  private readonly realtime = inject(RealtimeService);
  private readonly messages = inject(MessageService);
  private readonly router = inject(Router);

  private readonly watched = new Map<string, Subscription>();
  private readonly lastStatus = new Map<string, string>();
  private lastRefresh = 0;
  private readonly started = signal(false);
  /** Changes when someone signs in or out, not whenever the user is read again. */
  private readonly userId = computed(() => (this.auth.isAuthenticated() ? this.auth.user()?.id : undefined));

  constructor() {
    effect(() => {
      if (!this.started()) return;
      this.stopAll();
      if (this.userId()) this.refresh(true);
    });
    this.router.events.pipe(filter(e => e instanceof NavigationEnd)).subscribe(() => {
      if (this.started()) this.refresh(false);
    });
  }

  /** Called once by the page frame. */
  start(): void {
    this.started.set(true);
  }

  private refresh(force: boolean): void {
    if (!this.userId() || (!force && Date.now() - this.lastRefresh < REFRESH_MS)) return;
    this.lastRefresh = Date.now();
    this.projects.list().subscribe({
      next: list => {
        const ids = new Set(list.map(p => p.id));
        for (const p of list) for (const s of p.services ?? []) {
          if (!this.lastStatus.has(s.id)) this.lastStatus.set(s.id, s.status);
        }
        for (const [id, sub] of this.watched) {
          if (!ids.has(id)) {
            sub.unsubscribe();
            this.watched.delete(id);
          }
        }
        for (const id of ids) {
          if (!this.watched.has(id)) {
            this.watched.set(id, this.realtime.watch<ServiceStatusEvent>(`/topic/services/${id}`)
              .subscribe(e => this.onStatus(id, e)));
          }
        }
      },
      error: () => { /* notices are a convenience; pages still show status */ }
    });
  }

  private onStatus(projectId: string, e: ServiceStatusEvent): void {
    const before = this.lastStatus.get(e.serviceId);
    this.lastStatus.set(e.serviceId, e.status);
    if (before === e.status) return;
    const name = e.name || 'Service';
    const link = `/projects/${projectId}/services/${e.serviceId}`;
    const onThatPage = this.router.url.startsWith(link); // the service page reports it itself
    if (e.status === 'RUNNING' && before && IN_PROGRESS.has(before) && !onThatPage) {
      this.messages.add({ severity: 'success', summary: `${name} is live`, detail: 'The new deployment is running.', life: 6000 });
    } else if ((e.status === 'FAILED' || e.status === 'CRASHED') && !onThatPage) {
      this.messages.add({
        severity: 'error',
        summary: e.status === 'FAILED' ? `${name}: deploy failed` : `${name} stopped unexpectedly`,
        detail: 'Open the service and check Logs for the reason.',
        life: 9000
      });
    }
  }

  private stopAll(): void {
    this.watched.forEach(s => s.unsubscribe());
    this.watched.clear();
    this.lastStatus.clear();
    this.lastRefresh = 0;
  }
}
