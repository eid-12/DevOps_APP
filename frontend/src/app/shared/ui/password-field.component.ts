import { ChangeDetectionStrategy, Component, input, signal } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { PASSWORD_RULES } from '../password';

/** A password input that can be shown, with its error and, for a new password, the rules it still misses. */
@Component({
  selector: 'app-password-field',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule],
  template: `
    <div class="field">
      <div class="auth-label-row">
        <label [for]="fieldId()">{{ label() }}</label>
        <ng-content />
      </div>
      <div class="password-wrap">
        <input
          [id]="fieldId()"
          [type]="visible() ? 'text' : 'password'"
          [formControl]="control()"
          [attr.autocomplete]="autocomplete()"
          [placeholder]="placeholder()"
        />
        <button
          type="button"
          class="password-toggle"
          [attr.aria-label]="(visible() ? 'Hide ' : 'Show ') + label().toLowerCase()"
          (click)="visible.set(!visible())"
        >
          <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8">
            <path d="M1.5 12C3.2 8.1 7.5 5 12 5s8.8 3.1 10.5 7c-1.7 3.9-6 7-10.5 7S3.2 15.9 1.5 12z" />
            <circle cx="12" cy="12" r="3" />
            @if (visible()) { <path d="M3 3l18 18" /> }
          </svg>
        </button>
      </div>
      @if (error()) { <small class="auth-error">{{ error() }}</small> }
      @if (showRules()) {
        <ul class="password-rules" aria-label="Password requirements">
          @for (rule of rules; track rule.label) { <li [class.ok]="rule.test(control().value)">{{ rule.label }}</li> }
        </ul>
      }
    </div>
  `
})
export class PasswordFieldComponent {
  readonly control = input.required<FormControl<string>>();
  readonly fieldId = input.required<string>();
  readonly label = input.required<string>();
  readonly autocomplete = input.required<'current-password' | 'new-password'>();
  readonly placeholder = input('');
  readonly error = input('');
  readonly showRules = input(false);

  protected readonly rules = PASSWORD_RULES;
  protected readonly visible = signal(false);
}
