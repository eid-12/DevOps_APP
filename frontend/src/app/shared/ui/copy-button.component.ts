import { ChangeDetectionStrategy, Component, DestroyRef, inject, input, signal } from '@angular/core';

const FEEDBACK_MS = 1600;

/** Copies a text and says so on the button itself. */
@Component({
  selector: 'app-copy-button',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <button type="button" class="btn btn-sm" [class.btn-primary]="primary()" [class.btn-ghost]="!primary()"
            [attr.aria-label]="label()" (click)="copy()">
      <span aria-live="polite">{{ result() || 'Copy' }}</span>
    </button>
  `
})
export class CopyButtonComponent {
  readonly text = input.required<string>();
  /** What a screen reader says, for example "Copy password". */
  readonly label = input('Copy');
  readonly primary = input(false);

  protected readonly result = signal('');
  private timer?: ReturnType<typeof setTimeout>;

  constructor() {
    inject(DestroyRef).onDestroy(() => clearTimeout(this.timer));
  }

  protected async copy(): Promise<void> {
    try {
      await navigator.clipboard.writeText(this.text());
      this.result.set('Copied');
    } catch {
      this.result.set('Copy failed');
    }
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.result.set(''), FEEDBACK_MS);
  }
}
