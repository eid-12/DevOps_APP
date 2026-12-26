import { HostingSettings } from '../admin-api.service';
import { changesIn, draftOf } from './hosting-fields';

const SAVED = {
  portainerUrl: 'https://portainer.test',
  portainerApiKeyConfigured: true,
  portainerApiKeyHint: '…1234',
  npmEnabled: true,
  dockerHubNamespace: 'shop'
} as HostingSettings;

describe('changesIn', () => {
  it('is empty for an untouched form', () => {
    expect(changesIn(draftOf(SAVED), SAVED)).toEqual({});
  });

  it('holds only what was changed', () => {
    const draft = { ...draftOf(SAVED), dockerHubNamespace: ' blog ', npmEnabled: false };
    expect(changesIn(draft, SAVED)).toEqual({ dockerHubNamespace: 'blog', npmEnabled: false });
  });

  it('never clears a value that was emptied by accident', () => {
    expect(changesIn({ ...draftOf(SAVED), portainerUrl: '' }, SAVED)).toEqual({});
  });

  it('sends a secret only when one was typed', () => {
    expect(draftOf(SAVED)['portainerApiKey']).toBe('');
    expect(changesIn({ ...draftOf(SAVED), portainerApiKey: 'new' }, SAVED)).toEqual({ portainerApiKey: 'new' });
  });
});
