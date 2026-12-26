import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';
import { AuthFlow } from '../auth-flow';

/** The end of every form of the sign-in page: the message about it and the submit button. Put it inside the form. */
@Component({
  selector: 'app-auth-submit',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'auth-form' },
  template: `
    @if (flow.message(); as message) {
      <div class="pill" role="status" [class.pill-emerald]="message.tone === 'ok'" [class.pill-red]="message.tone === 'error'">
        {{ message.text }}
      </div>
    }
    <button type="submit" class="btn btn-primary auth-submit" [disabled]="flow.loading() || disabled()">
      {{ flow.loading() ? 'Please wait…' : label() }}
    </button>
  `
})
export class AuthSubmitComponent {
  readonly label = input.required<string>();
  readonly disabled = input(false);
  protected readonly flow = inject(AuthFlow);
}
