import { of } from 'rxjs';
import { IdempotencyKeys } from './idempotency-keys';

describe('IdempotencyKeys', () => {
  const keyOf = (keys: IdempotencyKeys, payload: unknown) => keys.headers('project', payload).get('Idempotency-Key');

  it('sends the same key when the same form is submitted again', () => {
    const keys = new IdempotencyKeys();
    expect(keyOf(keys, { name: 'shop' })).toBe(keyOf(keys, { name: 'shop' }));
  });

  it('sends another key for another form', () => {
    const keys = new IdempotencyKeys();
    expect(keyOf(keys, { name: 'shop' })).not.toBe(keyOf(keys, { name: 'blog' }));
  });

  it('starts over once the create has worked', () => {
    const keys = new IdempotencyKeys();
    const first = keyOf(keys, { name: 'shop' });
    of(null).pipe(keys.settle('project', { name: 'shop' })).subscribe();
    expect(keyOf(keys, { name: 'shop' })).not.toBe(first);
  });
});
