import { ChangeDetectionStrategy, Component, model } from '@angular/core';

export interface Notice {
  text: string;
  tone: 'ok' | 'error';
}

/** The result of the last action, until it is dismissed or replaced. Errors are read out at once. */
@Component({
  selector: 'app-notice',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (notice(); as notice) {
      <div
        class="pill svc-flash"
        [class.pill-red]="notice.tone === 'error'"
        [class.pill-green]="notice.tone === 'ok'"
        [attr.role]="notice.tone === 'error' ? 'alert' : 'status'"
      >
        <span>{{ notice.text }}</span>
        <button type="button" class="svc-flash-dismiss" aria-label="Dismiss" (click)="clear()">✕</button>
      </div>
    }
  `
})
export class NoticeComponent {
  readonly notice = model.required<Notice | null>();

  protected clear(): void {
    this.notice.set(null);
  }
}
