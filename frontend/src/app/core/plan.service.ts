import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, linkedSignal, signal } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '@env/environment';
import { AuthService } from './auth.service';
import { PlanInfo, UsageSummary } from './models';

/** What a new service gets, so what must still be free to add one. */
export const NEW_SERVICE_QUOTA = { memoryMb: 512, cpuMilli: 500 } as const;

/**
 * What the account uses out of its plan. The API enforces the limits; the pages only use this to explain them
 * before a request is refused.
 */
@Injectable({ providedIn: 'root' })
export class PlanService {
  private readonly http = inject(HttpClient);
  private readonly auth = inject(AuthService);
  private readonly api = `${environment.apiBaseUrl || '/api'}/auth`;

  /** Null until it is read; forgotten when someone else signs in. */
  readonly usage = linkedSignal<string | undefined, UsageSummary | null>({
    source: () => this.auth.user()?.id,
    computation: () => null
  });
  readonly failed = signal(false);

  readonly isOverLimits = computed(() => {
    const usage = this.usage();
    return !!usage && !this.auth.isAdmin() && !fits(usage, 0, 0);
  });

  /** Until the usage is known nothing is held back. */
  readonly hasRoomForService = computed(() => {
    const usage = this.usage();
    return !usage || this.auth.isAdmin() || fits(usage, NEW_SERVICE_QUOTA.memoryMb, NEW_SERVICE_QUOTA.cpuMilli);
  });

  getPlan(): Observable<PlanInfo> {
    return this.http.get<PlanInfo>(`${this.api}/plan`);
  }

  refresh(): void {
    this.http.get<UsageSummary>(`${this.api}/usage`).subscribe({
      next: usage => {
        this.usage.set(usage);
        this.failed.set(false);
      },
      // The last known usage stays; the API still enforces the limits.
      error: () => this.failed.set(true)
    });
  }
}

function fits(usage: UsageSummary, extraMemoryMb: number, extraCpuMilli: number): boolean {
  return usage.memoryMbUsed + extraMemoryMb <= usage.memoryMbLimit
    && usage.cpuMilliUsed + extraCpuMilli <= usage.cpuMilliLimit
    && usage.storageGbUsed <= usage.storageGbLimit;
}
