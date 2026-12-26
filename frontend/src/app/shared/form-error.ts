import { AbstractControl } from '@angular/forms';

/** The message for what is wrong with a field, once the user has left it or tried to submit. */
export function formError(control: AbstractControl, messages: Record<string, string>): string {
  if (!control.touched || control.valid) return '';
  return Object.entries(messages).find(([error]) => control.hasError(error))?.[1] ?? '';
}
