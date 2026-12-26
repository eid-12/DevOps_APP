import { aToken } from '../../testing/fixtures';
import { clearStoredSession, readStoredToken, readStoredUser, sessionEnd, storeToken } from './stored-session';

describe('sessionEnd', () => {
  const now = Date.now();
  const inSeconds = (seconds: number) => Math.floor(now / 1000) + seconds;

  it('reads when the token ends', () => {
    expect(sessionEnd(aToken({ exp: inSeconds(60) }), now)).toBe(inSeconds(60) * 1000);
  });

  it.each([
    ['an expired one', () => aToken({ exp: inSeconds(-1) })],
    ['one about to expire', () => aToken({ exp: inSeconds(3) })],
    ['one without an end', () => aToken({ exp: undefined })],
    ['a password-reset link’s', () => aToken({ purpose: 'password_reset' })],
    ['garbage', () => 'not.a.token'],
    ['nothing', () => '']
  ])('takes no session from %s', (_what, token) => {
    expect(sessionEnd(token(), now)).toBeNull();
  });
});

describe('the stored session', () => {
  it('survives a damaged user record', () => {
    localStorage.setItem('cloudbase.user', '{broken');
    expect(readStoredUser()).toBeNull();
  });

  it('leaves nothing behind when it is cleared', () => {
    storeToken('abc');
    localStorage.setItem('cloudbase.token.exp', '1');
    clearStoredSession();
    expect(readStoredToken()).toBe('');
    expect(localStorage.length).toBe(0);
  });
});
