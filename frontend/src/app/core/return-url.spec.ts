import { isSafeReturnUrl } from './return-url';

describe('isSafeReturnUrl', () => {
  it.each(['/dashboard', '/projects/1?tab=logs'])('allows a page of this site: %s', url => {
    expect(isSafeReturnUrl(url)).toBe(true);
  });

  it.each([
    'https://evil.test',
    '//evil.test',
    '/\\evil.test',
    '/\t/evil.test',
    '/go?to=https://evil.test',
    'javascript:alert(1)',
    'dashboard',
    ''
  ])('refuses a way out of it: %j', url => {
    expect(isSafeReturnUrl(url)).toBe(false);
  });

  it('refuses the sign-in page, which would lead back to itself', () => {
    expect(isSafeReturnUrl('/auth?mode=login')).toBe(false);
  });
});
