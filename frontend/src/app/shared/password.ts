import { AbstractControl, ValidationErrors, ValidatorFn, Validators } from '@angular/forms';

/** What the API asks of a password. It reads 72 characters at most. */
export const PASSWORD_RULES: ReadonlyArray<{ label: string; test: (password: string) => boolean }> = [
  { label: '8 to 72 characters', test: password => password.length >= 8 && password.length <= 72 },
  { label: 'One uppercase letter', test: password => /[A-Z]/.test(password) },
  { label: 'One lowercase letter', test: password => /[a-z]/.test(password) },
  { label: 'One number', test: password => /\d/.test(password) },
  { label: 'One special character (@ $ ! % * ? & # . _ -)', test: password => /[@$!%*?&#._-]/.test(password) }
];

/** Validators of a password that is being chosen. */
export const NEW_PASSWORD: ValidatorFn[] = [
  Validators.required,
  (control: AbstractControl<string>): ValidationErrors | null =>
    PASSWORD_RULES.every(rule => rule.test(control.value)) ? null : { weak: true }
];

/** Validator of a form where a password is typed twice, as "password" and "confirm". */
export function samePasswords(form: AbstractControl): ValidationErrors | null {
  return form.get('password')?.value === form.get('confirm')?.value ? null : { mismatch: true };
}

export const PASSWORD_MESSAGES = {
  required: 'Password is required.',
  weak: 'Password needs 8 to 72 characters with upper, lower, number, and special character.'
};

/** What is wrong with the repeated password, once the user has been there. */
export function confirmError(form: AbstractControl): string {
  const confirm = form.get('confirm');
  if (!confirm?.touched) return '';
  if (confirm.hasError('required')) return 'Please confirm your password.';
  return form.hasError('mismatch') ? 'Passwords do not match.' : '';
}
