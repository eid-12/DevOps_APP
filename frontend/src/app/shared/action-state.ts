import { signal } from '@angular/core';
import { Observable, finalize } from 'rxjs';
import { friendlyApiMessage } from '@core/friendly-error';
import { Notice } from './ui/notice.component';

/** One action of a page at a time: whether it is under way, and what came of the last one. */
export class ActionState {
  readonly busy = signal(false);
  readonly notice = signal<Notice | null>(null);

  /** Runs a request. `done` returns the message to show, if any; a failure shows the API's reason or `failure`. */
  run<T>(request: Observable<T>, failure: string, done: (answer: T) => string | void): void {
    if (this.busy()) return;
    this.busy.set(true);
    this.notice.set(null);
    request.pipe(finalize(() => this.busy.set(false))).subscribe({
      next: answer => {
        const text = done(answer);
        if (text) this.notice.set({ text, tone: 'ok' });
      },
      error: error => this.notice.set({ text: friendlyApiMessage(error, failure), tone: 'error' })
    });
  }
}
