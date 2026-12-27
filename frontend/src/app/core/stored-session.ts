import { UserAccount } from './models';

const TOKEN_KEY = 'cloudbase.token';
const USER_KEY = 'cloudbase.user';
/** Written by earlier versions; the token says itself when it ends. */
const OLD_EXPIRY_KEY = 'cloudbase.token.exp';
/** A token this close to its end would be refused on the way. */
const EXPIRY_MARGIN_MS = 5_000;

interface TokenClaims {
  /** Set on tokens that are not a session, such as a password-reset link's. */
  purpose?: string;
  /** Seconds since 1970. */
  exp?: number;
}

/**
 * When a session token ends, in epoch milliseconds; null when it is not a usable session token. This only spares
 * requests that would be refused: the API checks the signature and the account on every one.
 */
export function sessionEnd(token: string, now = Date.now()): number | null {
  const claims = readClaims(token);
  if (!claims?.exp || claims.purpose) return null;
  const end = claims.exp * 1000;
  return end > now + EXPIRY_MARGIN_MS ? end : null;
}

function readClaims(token: string): TokenClaims | null {
  try {
    return JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/'))) as TokenClaims;
  } catch {
    return null;
  }
}

/** None while the home page is prerendered, where there is no visitor. */
const storage = () => typeof window === 'undefined' ? null : localStorage;

export function readStoredToken(): string {
  return storage()?.getItem(TOKEN_KEY) ?? '';
}

export function readStoredUser(): UserAccount | null {
  try {
    return JSON.parse(storage()?.getItem(USER_KEY) ?? 'null') as UserAccount | null;
  } catch {
    return null;
  }
}

export function storeToken(token: string): void {
  storage()?.setItem(TOKEN_KEY, token);
}

export function storeUser(user: UserAccount): void {
  storage()?.setItem(USER_KEY, JSON.stringify(user));
}

export function clearStoredSession(): void {
  [TOKEN_KEY, USER_KEY, OLD_EXPIRY_KEY].forEach(key => storage()?.removeItem(key));
}
