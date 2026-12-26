import { HttpHeaders } from '@angular/common/http';
import { MonoTypeOperatorFunction, tap } from 'rxjs';

/**
 * Keys that make a create request safe to send again. If the answer to a create is lost, submitting the same form
 * once more reuses its key, and the API returns what it already made instead of making a second one.
 */
export class IdempotencyKeys {
  private readonly pending = new Map<string, string>();

  headers(scope: string, payload: unknown): HttpHeaders {
    const request = this.request(scope, payload);
    const key = this.pending.get(request) ?? crypto.randomUUID();
    this.pending.set(request, key);
    return new HttpHeaders({ 'Idempotency-Key': key });
  }

  /** Forgets the key once the create is known to have worked, so an identical later request is a new one. */
  settle<T>(scope: string, payload: unknown): MonoTypeOperatorFunction<T> {
    return tap(() => this.pending.delete(this.request(scope, payload)));
  }

  private request(scope: string, payload: unknown): string {
    return scope + JSON.stringify(payload);
  }
}
