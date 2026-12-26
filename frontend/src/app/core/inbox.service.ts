import { HttpClient } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { environment } from '@env/environment';
import { InAppNotification } from './models';

const ITEMS_SHOWN = 12;

/** The user's notifications inside CloudBase. */
@Injectable({ providedIn: 'root' })
export class InboxService {
  private readonly http = inject(HttpClient);
  private readonly api = `${environment.apiBaseUrl || '/api'}/notifications`;

  readonly items = signal<InAppNotification[]>([]);
  readonly unread = signal(0);

  /** Notifications are a convenience: when they cannot be read, the last ones stay. */
  refresh(): void {
    this.http.get<{ count: number }>(`${this.api}/unread-count`)
      .subscribe({ next: ({ count }) => this.unread.set(count), error: ignore });
    this.http.get<InAppNotification[]>(this.api)
      .subscribe({ next: items => this.items.set(items.slice(0, ITEMS_SHOWN)), error: ignore });
  }

  markRead(id: string): void {
    this.http.post(`${this.api}/${id}/read`, {}).subscribe({ next: () => this.refresh(), error: ignore });
  }

  markAllRead(): void {
    this.http.post(`${this.api}/read-all`, {}).subscribe({ next: () => this.refresh(), error: ignore });
  }
}

const ignore = (): void => undefined;
