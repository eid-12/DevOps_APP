import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { FormControl, ReactiveFormsModule, ValidatorFn, Validators } from '@angular/forms';
import { formError } from '@shared/form-error';

/** Stricter than Angular's own check, which takes an address without a domain ending. */
export const EMAIL: ValidatorFn[] = [Validators.required, Validators.pattern(/^[\w.%+-]+@[a-z0-9.-]+\.[a-z]{2,}$/i)];

const MESSAGES = { required: 'Email is required.', pattern: 'Enter a valid email like name@domain.com.' };

@Component({
  selector: 'app-email-field',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule],
  template: `
    <div class="field">
      <label for="auth-email">Email</label>
      <input id="auth-email" type="email" autocomplete="email" placeholder="you&#64;company.com" [formControl]="control()" [readonly]="locked()" />
      @if (error()) { <small class="auth-error">{{ error() }}</small> }
    </div>
  `
})
export class EmailFieldComponent {
  readonly control = input.required<FormControl<string>>();
  readonly locked = input(false);

  protected error(): string {
    return formError(this.control(), MESSAGES);
  }
}
