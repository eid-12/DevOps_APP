import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { interval } from 'rxjs';
import { AuthService } from '@core/auth.service';
import { InboxService } from '@core/inbox.service';
import { InAppNotification } from '@core/models';
import { RealtimeService } from '@core/realtime.service';
import { TimeAgoPipe } from '@shared/pipes/time-ago.pipe';

const CHECK_MS = 30_000;
/** While the live connection is up, only every fourth check asks the API. */
const CHECKS_WHEN_LIVE = 4;

@Component({
  selector: 'app-notification-bell',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, TimeAgoPipe],
  host: {
    class: 'notif-bell',
    '(document:click)': 'closeOnOutsideClick($event)',
    '(keydown.escape)': 'open.set(false)'
  },
  template: `
    <button type="button" class="btn btn-ghost btn-sm notif-bell-btn" aria-label="Notifications" [attr.aria-expanded]="open()" (click)="toggle()">
      <i class="pi pi-bell" aria-hidden="true"></i>
      <span class="notif-bell-label" aria-hidden="true">Notifications</span>
      @if (inbox.unread() > 0) { <span class="notif-badge">{{ inbox.unread() > 9 ? '9+' : inbox.unread() }}</span> }
    </button>
    @if (open()) {
      <div class="notif-panel panel">
        <div class="notif-panel-head">
          <strong>Notifications</strong>
          <button type="button" class="btn btn-ghost btn-sm" (click)="inbox.markAllRead()">Mark all read</button>
        </div>
        <div class="notif-list">
          @for (item of inbox.items(); track item.id) {
            <button type="button" class="notif-item" [class.unread]="!item.read" (click)="openItem(item)">
              <strong>{{ item.title }}</strong>
              <span>{{ item.body }}</span>
              <time [title]="item.createdAt | date: 'medium'">{{ item.createdAt | timeAgo }}</time>
            </button>
          } @empty {
            <p class="muted u-p-12">Deployments and service alerts appear here.</p>
          }
        </div>
      </div>
    }
  `
})
export class NotificationBellComponent {
  protected readonly inbox = inject(InboxService);
  private readonly router = inject(Router);
  private readonly element = inject<ElementRef<HTMLElement>>(ElementRef);
  protected readonly open = signal(false);

  constructor() {
    const destroyed = inject(DestroyRef);
    const realtime = inject(RealtimeService);
    this.inbox.refresh();
    // New notifications are announced on the user's own channel; asking now and then covers a lost connection.
    realtime.watch<unknown>(`/topic/users/${inject(AuthService).user()?.id}`)
      .pipe(takeUntilDestroyed(destroyed))
      .subscribe(() => this.inbox.refresh());
    interval(CHECK_MS).pipe(takeUntilDestroyed(destroyed)).subscribe(check => {
      if (!realtime.connected() || (check + 1) % CHECKS_WHEN_LIVE === 0) this.inbox.refresh();
    });
  }

  protected toggle(): void {
    this.open.update(open => !open);
    if (this.open()) this.inbox.refresh();
  }

  protected closeOnOutsideClick(event: Event): void {
    if (!this.element.nativeElement.contains(event.target as Node)) this.open.set(false);
  }

  protected openItem(item: InAppNotification): void {
    this.open.set(false);
    this.inbox.markRead(item.id);
    if (item.href?.startsWith('/')) void this.router.navigateByUrl(item.href);
  }
}
