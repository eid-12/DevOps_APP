import { EnvironmentVariable } from '@core/models';

const LINE = /^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*?)\s*$/;
const SECRET_NAME = /(^|_)(SECRET|TOKEN|PASSWORD|PASSWD|PASS|PWD|KEY|CREDENTIALS?|DSN)(_|$)/i;
/** An address with a password in it, such as postgresql://app:secret@db:5432/app. */
const ADDRESS_WITH_PASSWORD = /:\/\/[^/\s:@]*:[^/\s@]+@/;

/**
 * The variables of a pasted .env file; empty when the text is not one. What looks like a password or a key is marked
 * as a secret, which the user can still change before saving. Comments and lines without a name are left out.
 */
export function readEnvFile(text: string): EnvironmentVariable[] {
  const found = new Map<string, EnvironmentVariable>();
  for (const line of text.split(/\r?\n/)) {
    const [, key, raw] = LINE.exec(line) ?? [];
    if (!key) continue;
    const value = readValue(raw);
    found.set(key, { key, value, isSecret: SECRET_NAME.test(key) || ADDRESS_WITH_PASSWORD.test(value) });
  }
  return [...found.values()];
}

/** The rows with the new ones put in: a name that is already there gets the new value, empty rows go. */
export function mergeVariables(rows: EnvironmentVariable[], added: EnvironmentVariable[]): EnvironmentVariable[] {
  const byKey = new Map(added.map(variable => [variable.key, variable]));
  const kept = rows.filter(row => row.key || row.value).map(row => {
    const update = byKey.get(row.key);
    byKey.delete(row.key);
    return update ? { ...row, value: update.value, isSecret: row.isSecret || update.isSecret } : row;
  });
  return [...kept, ...byKey.values()];
}

function readValue(raw: string): string {
  const quoted = /^(["'])(.*)\1(?:\s+#.*)?$/.exec(raw);
  if (quoted) return quoted[2];
  return raw.replace(/(^|\s+)#.*$/, '');
}
