/**
 * Whether an address from the URL may be opened after signing in: only a page of this site, so that a link cannot use
 * CloudBase's sign-in to lead somewhere else.
 */
export function isSafeReturnUrl(url: string): boolean {
  if (!url.startsWith('/') || url.startsWith('//') || url.includes('://')) return false;
  // Browsers read "/\evil.com" as "//evil.com"; control characters can hide either.
  if (/[\\\u0000-\u001f\u007f]/.test(url)) return false;
  return !url.startsWith('/auth');
}
