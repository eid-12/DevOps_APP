import { HostingSecrets, HostingSettings, HostingSettingsUpdate } from '../admin-api.service';

type TextKey = { [K in keyof HostingSettings]: HostingSettings[K] extends string ? K : never }[keyof HostingSettings];
type FlagKey = 'npmEnabled' | 'npmSslForced';

export type HostingField =
  | { kind: 'text'; key: TextKey; label: string; placeholder?: string; help?: string }
  | { kind: 'secret'; key: keyof HostingSecrets; label: string }
  | { kind: 'flag'; key: FlagKey; label: string };

export type HostingDraft = Record<string, string | boolean>;

export const HOSTING_GROUPS: ReadonlyArray<{ title: string; fields: HostingField[] }> = [
  {
    title: 'Portainer',
    fields: [
      { kind: 'text', key: 'portainerUrl', label: 'URL' },
      { kind: 'secret', key: 'portainerApiKey', label: 'API key (token)' },
      { kind: 'text', key: 'portainerEndpointId', label: 'Endpoint ID' }
    ]
  },
  {
    title: 'Nginx Proxy Manager',
    fields: [
      { kind: 'flag', key: 'npmEnabled', label: 'Enabled' },
      { kind: 'text', key: 'npmUrl', label: 'URL' },
      { kind: 'text', key: 'npmEmail', label: 'Email' },
      { kind: 'secret', key: 'npmPassword', label: 'Password' },
      { kind: 'text', key: 'npmCertificateId', label: 'Certificate ID' },
      { kind: 'flag', key: 'npmSslForced', label: 'Force SSL' }
    ]
  },
  {
    title: 'GitHub OAuth',
    fields: [
      { kind: 'text', key: 'githubClientId', label: 'Client ID' },
      { kind: 'secret', key: 'githubClientSecret', label: 'Client secret' },
      { kind: 'text', key: 'githubRedirectUri', label: 'Redirect URI' },
      { kind: 'text', key: 'githubScopes', label: 'Scopes' },
      { kind: 'secret', key: 'githubWebhookSecret', label: 'Webhook secret' }
    ]
  },
  {
    title: 'Docker Hub',
    fields: [
      { kind: 'text', key: 'dockerHubUsername', label: 'Username' },
      { kind: 'secret', key: 'dockerHubToken', label: 'Token' },
      { kind: 'text', key: 'dockerHubNamespace', label: 'Namespace' }
    ]
  },
  {
    title: 'Platform',
    fields: [
      { kind: 'text', key: 'baseDomain', label: 'Base domain' },
      { kind: 'text', key: 'publicApiUrl', label: 'Public API URL', placeholder: 'https://api.cloudbase.website' },
      { kind: 'text', key: 'volumeRoot', label: 'Volume root' },
      {
        kind: 'text',
        key: 'cfAccessClientId',
        label: 'Cloudflare Access client ID',
        placeholder: 'xxxxxxxx.access',
        help: 'Service token for Portainer and NPM when they are behind Cloudflare Access. Set it before turning Access on.'
      },
      { kind: 'secret', key: 'cfAccessClientSecret', label: 'Cloudflare Access client secret' }
    ]
  }
];

const FIELDS = HOSTING_GROUPS.flatMap(group => group.fields);

/** What the form starts from. Secrets start empty: the API does not send them. */
export function draftOf(settings: HostingSettings): HostingDraft {
  return Object.fromEntries(FIELDS.map(field => [field.key, field.kind === 'secret' ? '' : settings[field.key] ?? '']));
}

/** Only what differs from the saved settings. An emptied field keeps its value, so nothing is cleared by accident. */
export function changesIn(draft: HostingDraft, saved: HostingSettings): HostingSettingsUpdate {
  const changes: HostingDraft = {};
  for (const field of FIELDS) {
    const value = draft[field.key];
    const next = typeof value === 'string' ? value.trim() : value;
    const current = field.kind === 'secret' ? '' : savedValue(saved, field.key);
    if (next !== '' && next !== current) changes[field.key] = next;
  }
  return changes;
}

function savedValue(saved: HostingSettings, key: TextKey | FlagKey): string | boolean {
  const value = saved[key] ?? '';
  return typeof value === 'string' ? value.trim() : value;
}

/** Whether a secret is set, with its last characters. */
export function secretHint(settings: HostingSettings, key: keyof HostingSecrets): string {
  return settings[`${key}Configured`] ? `set, ${settings[`${key}Hint`]}` : 'not set';
}
