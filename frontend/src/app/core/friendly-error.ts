/**
 * Turn API / HTTP errors into short user-facing text.
 * Hides status codes, enum names, and internal container ids.
 */
export function friendlyApiMessage(err: unknown, fallback = 'Something went wrong'): string {
  if (isConnectionFailure(err)) return CONNECTION_LOST;
  const raw = extractRaw(err);
  if (!raw) return fallback;

  let text = raw
    // 404 NOT_FOUND "…"  or  404 NOT_FOUND …
    .replace(/^\s*\d{3}\s+[A-Z_]+\s*/i, '')
    .replace(/^["']|["']$/g, '')
    .replace(/\bHTTP\s*\d{3}\b/gi, '')
    .replace(/\b(NOT_FOUND|BAD_GATEWAY|BAD_REQUEST|CONFLICT|UNAUTHORIZED|FORBIDDEN)\b/gi, '')
    // internal docker / stack names
    .replace(/\bcb-svc-[a-z0-9]+\b/gi, 'this service')
    .replace(/\bcb-proj-[a-z0-9-]+\b/gi, 'this project')
    .replace(/\bContainer not found for[^.]*\./gi, 'No running container.')
    .replace(/\s{2,}/g, ' ')
    .replace(/^[\s:"'-]+|[\s:"'-]+$/g, '')
    .trim();

  if (!text) return fallback;

  // Known softer rewrites
  const lower = text.toLowerCase();
  if (lower.includes('deploy the service first') || lower.includes('no running container')) {
    return 'Service is not running yet. Click Deploy first.';
  }
  if (lower.includes('must be running')) {
    return 'Start or deploy the service before using this.';
  }
  if (lower.includes('reconnect github') || lower.includes('rejected the token') || lower.includes('not connected with a valid token')) {
    return 'GitHub needs a reconnect from Account, then pick the repo again.';
  }

  return text.slice(0, 200);
}

const CONNECTION_LOST =
  'CloudBase could not be reached. If you were saving a change it may still have applied, so refresh before trying again.';

/** No API answer (network, gateway or Cloudflare page): the outcome of the request is unknown. */
function isConnectionFailure(err: unknown): boolean {
  const e = err as { status?: number; error?: unknown } | null;
  if (typeof e?.status !== 'number') return false;
  if (e.status === 0 || e.status === 502 || e.status === 504 || (e.status >= 520 && e.status <= 530)) return true;
  return e.status === 503 && (typeof e.error === 'string' || !e.error);
}

function extractRaw(err: unknown): string {
  if (!err) return '';
  if (typeof err === 'string') return err;
  const any = err as {
    error?: unknown;
    message?: string;
  };
  const body = any.error;
  if (typeof body === 'string' && body.trim()) return body;
  if (body && typeof body === 'object') {
    const o = body as { message?: string; error?: string; detail?: string; title?: string };
    if (o.message) return String(o.message);
    if (o.detail) return String(o.detail);
    if (o.error && o.error !== 'Not Found') return String(o.error);
  }
  if (any.message && !String(any.message).includes('Http failure')) {
    return String(any.message);
  }
  return '';
}

/** Traces of the platform itself: addresses, ports, API paths, container names. */
const INTERNAL_DETAIL =
  /https?:\/\/|localhost|\b\d{1,3}(\.\d{1,3}){3}\b|\[[0-9a-f:]+\]|:\d{2,5}\b|\/api\/|portainer|getsockopt|exception|cb-proj-/i;

/**
 * Why a deployment failed, in words fit for the service's owner. The API already writes them that way; deployments
 * made before it did may hold raw platform errors, which are replaced by a general message.
 */
export function deployFailureReason(reason: string | null | undefined): string {
  const text = reason?.trim() ?? '';
  return INTERNAL_DETAIL.test(text)
    ? 'The deploy failed while starting your service. Try Redeploy; if it keeps failing, contact support.'
    : text;
}
