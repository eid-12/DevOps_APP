import { FormControl, FormGroup, Validators } from '@angular/forms';
import { NEW_PASSWORD, confirmError, samePasswords } from './password';

describe('NEW_PASSWORD', () => {
  const accepts = (password: string) => new FormControl(password, NEW_PASSWORD).valid;

  it('accepts a password that meets every rule', () => {
    expect(accepts('Correct-1horse')).toBe(true);
  });

  it.each(['', 'Sh0rt!', 'nouppercase1!', 'NOLOWERCASE1!', 'NoDigits!!', 'NoSpecial11', 'Aa1!' + 'x'.repeat(69)])(
    'refuses %j', password => expect(accepts(password)).toBe(false));
});

describe('confirmError', () => {
  const form = (password: string, confirm: string) => new FormGroup({
    password: new FormControl(password),
    confirm: new FormControl(confirm, Validators.required)
  }, samePasswords);

  it('waits until the user has been in the field', () => {
    const passwords = form('one', 'two');
    expect(confirmError(passwords)).toBe('');
    passwords.markAllAsTouched();
    expect(confirmError(passwords)).toMatch(/do not match/);
  });

  it('is empty when both are the same', () => {
    const passwords = form('one', 'one');
    passwords.markAllAsTouched();
    expect(confirmError(passwords)).toBe('');
  });
});
