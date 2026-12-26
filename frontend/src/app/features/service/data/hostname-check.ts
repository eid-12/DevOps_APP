import { DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Observable, Subject, catchError, debounceTime, map, merge, of, switchMap, tap } from 'rxjs';
import { friendlyApiMessage } from '@core/friendly-error';
import { HostnameAvailability } from '@core/models';

const TYPING_PAUSE_MS = 450;

/**
 * Whether the name in a field can be used, looked up when the user pauses typing or asks. Only the answer to the
 * latest name counts: a slow earlier one is dropped. Create it where injection is possible (a field initializer).
 */
export class HostnameCheck {
  readonly checking = signal(false);
  readonly result = signal<HostnameAvailability | null>(null);

  private readonly typed = new Subject<string>();
  private readonly asked = new Subject<string>();

  constructor(lookup: (name: string) => Observable<HostnameAvailability>) {
    merge(this.typed.pipe(debounceTime(TYPING_PAUSE_MS)), this.asked).pipe(
      map(name => name.trim()),
      tap(name => {
        this.result.set(null);
        this.checking.set(!!name);
      }),
      switchMap(name => name ? lookup(name).pipe(catchError(error => of(failure(name, error)))) : of(null)),
      takeUntilDestroyed(inject(DestroyRef))
    ).subscribe(result => {
      this.checking.set(false);
      this.result.set(result);
    });
  }

  /** The user is typing: an earlier answer no longer applies. */
  type(name: string): void {
    this.result.set(null);
    this.typed.next(name);
  }

  ask(name: string): void {
    this.asked.next(name);
  }
}

function failure(domain: string, error: unknown): HostnameAvailability {
  return { domain, available: false, reason: friendlyApiMessage(error, 'The name could not be checked.') };
}
