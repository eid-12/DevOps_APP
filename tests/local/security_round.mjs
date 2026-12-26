import { readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import crypto from 'node:crypto';

// Run on a fresh lab (python tests/local/lab.py start ...).
const API = JSON.parse(readFileSync(join(tmpdir(), 'cloudbase-isolated-lab', 'state.json'), 'utf8')).api;
let pass = 0, fail = 0;
const check = (name, ok, detail = '') => { ok ? pass++ : fail++; console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok ? '' : '  -> ' + JSON.stringify(detail).slice(0, 300)}`); };

async function call(method, path, { token, body, headers = {}, raw } = {}) {
  const res = await fetch(API + path, {
    method,
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}), ...headers },
    body: raw ?? (body === undefined ? undefined : JSON.stringify(body)),
  });
  let data = null;
  const text = await res.text();
  try { data = JSON.parse(text); } catch { data = text; }
  return { status: res.status, data, headers: res.headers };
}

// 1. API security headers
const cfg = await call('GET', '/api/public/app-config');
check('API sends a strict CSP', (cfg.headers.get('content-security-policy') || '').includes("default-src 'none'"), cfg.headers.get('content-security-policy'));
check('API sends Referrer-Policy no-referrer', cfg.headers.get('referrer-policy') === 'no-referrer', cfg.headers.get('referrer-policy'));
check('API still sends HSTS', !!cfg.headers.get('strict-transport-security'));

// 2. Two sessions for the same account
const login = () => call('POST', '/api/auth/login', { body: { email: 'admin@cloudbase.test', password: 'Local-Qa-Only!2026' } });
const s1 = await login(); const s2 = await login();
check('admin signs in twice', s1.status === 200 && s2.status === 200, [s1.status, s1.data]);
const t1 = s1.data.token, t2 = s2.data.token;

// 3. Image registries that point inside are refused when a service is saved
const proj = await call('POST', '/api/projects', { token: t1, body: { name: 'lab-sec', description: 'e2e' } });
check('project created', proj.status === 201, proj);
const pid = proj.data?.id;
for (const image of ['127.0.0.1:9000/x', 'localhost:5000/app', 'portainer:9000/x', '192.168.1.1:81/x', '127.1:9000/x', 'box.internal/x']) {
  const r = await call('POST', `/api/projects/${pid}/services`, { token: t1, body: { name: 'bad-' + crypto.randomUUID().slice(0, 4), sourceType: 'DOCKER', sourceDetails: { imageName: image, containerPort: 80 }, quota: { memoryMb: 128, cpuMilli: 100, storageGb: 0 } } });
  check(`registry refused: ${image}`, r.status === 400 && /public registry/i.test(JSON.stringify(r.data)), [r.status, r.data]);
}
const port = await call('POST', `/api/projects/${pid}/services`, { token: t1, body: { name: 'badport', sourceType: 'DOCKER', sourceDetails: { imageName: 'nginx', containerPort: 70000 }, quota: { memoryMb: 128, cpuMilli: 100, storageGb: 0 } } });
check('container port 70000 refused', port.status === 400 && /port/i.test(JSON.stringify(port.data)), [port.status, port.data]);
const good = await call('POST', `/api/projects/${pid}/services`, { token: t1, body: { name: 'web', sourceType: 'DOCKER', sourceDetails: { imageName: 'nginx', imageTag: '1.27-alpine', containerPort: 80 }, quota: { memoryMb: 128, cpuMilli: 100, storageGb: 0 } } });
check('Docker Hub image accepted', good.status === 201, [good.status, good.data]);
const sid = good.data?.id;

// 4. Custom domain checks
if (sid) {
  const q = d => call('GET', `/api/projects/services/${sid}/custom-domain/check?domain=` + encodeURIComponent(d), { token: t1 });
  const spaced = await q('my app.example.com');
  check('domain with a space refused with a reason', spaced.data.available === false && /letters, digits/.test(spaced.data.reason), spaced.data);
  const port2 = await q('app.example.com:8443');
  check('domain with a port refused with a reason', port2.data.available === false && /port/.test(port2.data.reason), port2.data);
  const arabic = await q('https://متجر.السعودية/');
  check('Arabic domain accepted as punycode', arabic.data.available === true && arabic.data.domain.endsWith('.xn--mgberp4a5d4ar'), arabic.data);
}

// 5. Webhook replay guard (signed with the lab secret)
const hook = async (id, updatedAt) => {
  const raw = JSON.stringify({ action: 'completed', repository: { html_url: 'https://github.com/lab/none' },
    workflow_run: { id, run_attempt: 1, updated_at: updatedAt, name: 'CloudBase Deploy', head_branch: 'main', head_sha: 'c'.repeat(40), conclusion: 'success', html_url: 'https://github.com/x' } });
  const sig = 'sha256=' + crypto.createHmac('sha256', 'local-qa-only-webhook').update(raw).digest('hex');
  return call('POST', '/api/webhooks/github', { raw, headers: { 'X-GitHub-Event': 'workflow_run', 'X-Hub-Signature-256': sig } });
};
const now = new Date().toISOString();
const first = await hook(777, now), again = await hook(777, now);
check('fresh signed delivery processed', first.status === 202, [first.status, first.data]);
check('same delivery again ignored as duplicate', again.data?.reason === 'duplicate_event', again.data);
const old = await hook(778, new Date(Date.now() - 2 * 3600e3).toISOString());
check('two-hour-old delivery ignored as stale', old.data?.reason === 'stale_event', old.data);
const unsigned = await call('POST', '/api/webhooks/github', { raw: '{}', headers: { 'X-GitHub-Event': 'workflow_run' } });
check('unsigned delivery refused', unsigned.status === 401, unsigned.status);

// 6. Sign out everywhere ends both sessions
const out = await call('POST', '/api/auth/sign-out-everywhere', { token: t1 });
check('sign-out-everywhere answers 200', out.status === 200, out);
const me1 = await call('GET', '/api/auth/me', { token: t1 }), me2 = await call('GET', '/api/auth/me', { token: t2 });
check('this session is ended', me1.status === 401, me1.status);
check('the other session is ended too', me2.status === 401, me2.status);

// 7. Password change lockout (last: it locks this account from this address for 15 minutes)
const t3 = (await login()).data.token;
const codes = [];
for (let i = 0; i < 9; i++) codes.push((await call('POST', '/api/auth/change-password', { token: t3, body: { currentPassword: 'Wrong-Guess!' + i, newPassword: 'New-Pass-Word!9' } })).status);
check('wrong current passwords: 8 refusals then lockout', codes.slice(0, 8).every(c => c === 400) && codes[8] === 429, codes);

console.log(`\n${pass} passed, ${fail} failed`);
process.exit(fail ? 1 : 0);
