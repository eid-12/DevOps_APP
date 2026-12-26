import { deployFailureReason, friendlyApiMessage } from './friendly-error';

describe('friendlyApiMessage', () => {
  it('shows the message of the API', () => {
    expect(friendlyApiMessage({ status: 409, error: { message: 'The name is taken.' } })).toBe('The name is taken.');
  });

  it.each([
    { status: 0 },
    { status: 502, error: '<html>Bad gateway</html>' },
    { status: 503 }
  ])('warns that a change may have applied when no answer came: %j', error => {
    expect(friendlyApiMessage(error)).toMatch(/may still have applied/);
  });

  it('passes on what the API says about its own outage', () => {
    expect(friendlyApiMessage({ status: 503, error: { message: 'Try again shortly.' } })).toBe('Try again shortly.');
  });

  it('hides internal names and status codes', () => {
    const text = friendlyApiMessage({ status: 404, error: { message: '404 NOT_FOUND "cb-svc-12ab has no volume"' } });
    expect(text).toBe('this service has no volume');
  });

  it('falls back when there is nothing to say', () => {
    expect(friendlyApiMessage({ status: 500, error: {} }, 'It failed.')).toBe('It failed.');
  });
});

describe('deployFailureReason', () => {
  it('passes on a reason written for people', () => {
    expect(deployFailureReason(' The app never answered. ')).toBe('The app never answered.');
  });

  it.each(['connect to 10.0.0.5:9443 failed', 'POST /api/stacks', 'Portainer said no'])('hides the platform: %s', raw => {
    expect(deployFailureReason(raw)).toMatch(/^The deploy failed while starting/);
  });

  it('is empty without a reason', () => {
    expect(deployFailureReason(null)).toBe('');
  });
});
