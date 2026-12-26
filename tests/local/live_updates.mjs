// Live updates end to end: STOMP over the API's raw WebSocket, frames exactly as frontend/src/app/core/realtime.service.ts sends them.
// Run on a fresh lab (python tests/local/lab.py start ...).
import { readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
const API = JSON.parse(readFileSync(join(tmpdir(), 'cloudbase-isolated-lab', 'state.json'), 'utf8')).api, WS = API.replace(/^http/, 'ws') + '/ws/websocket';
let pass = 0, fail = 0;
const check = (n, ok, d = '') => { ok ? pass++ : fail++; console.log(`${ok ? 'PASS' : 'FAIL'}  ${n}${ok ? '' : '  -> ' + JSON.stringify(d).slice(0, 300)}`); };
const call = async (method, path, token, body) => {
  const r = await fetch(API + path, { method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}) }, body: body === undefined ? undefined : JSON.stringify(body) });
  const t = await r.text(); let d; try { d = JSON.parse(t); } catch { d = t; } return { status: r.status, data: d };
};
const sleep = ms => new Promise(r => setTimeout(r, ms));

function stomp(token) {
  const ws = new WebSocket(WS);
  const c = { frames: [], closed: false, messages: [] };
  let buf = '';
  c.ready = new Promise((res, rej) => {
    ws.onopen = () => ws.send(`CONNECT\naccept-version:1.2\nhost:localhost:18080\nheart-beat:20000,0\nAuthorization:Bearer ${token}\n\n\0`);
    ws.onmessage = e => {
      buf += e.data; let i;
      while ((i = buf.indexOf('\0')) >= 0) {
        const f = buf.slice(0, i).replace(/^[\r\n]+/, ''); buf = buf.slice(i + 1);
        if (!f) continue;
        const cmd = f.split('\n')[0]; c.frames.push(cmd);
        if (cmd === 'CONNECTED') res();
        if (cmd === 'MESSAGE') { const sub = (f.match(/\nsubscription:([^\n]*)/) || [])[1]; c.messages.push({ sub, body: JSON.parse(f.slice(f.indexOf('\n\n') + 2)) }); }
        if (cmd === 'ERROR') rej(new Error('ERROR frame'));
      }
    };
    ws.onclose = () => { c.closed = true; rej(new Error('closed')); };
  });
  c.ready.catch(() => {});
  c.sub = (id, dest) => ws.send(`SUBSCRIBE\nid:${id}\ndestination:${dest}\n\n\0`);
  c.close = () => ws.close();
  return c;
}

// Accounts: the admin, and an ordinary user made for this test.
const admin = (await call('POST', '/api/auth/login', null, { email: 'admin@cloudbase.test', password: 'Local-Qa-Only!2026' })).data.token;
await call('POST', '/api/auth/register', null, { name: 'Other User', email: 'other@lab.test', password: 'Other-User-Pass!2' });
const other = (await call('GET', '/api/admin/users', admin)).data.find(u => u.email === 'other@lab.test');
await call('POST', `/api/admin/users/${other.id}/verify-email`, admin);
await call('PATCH', `/api/admin/users/${other.id}/deployment-access`, admin, { enabled: true });
const userLogin = (await call('POST', '/api/auth/login', null, { email: 'other@lab.test', password: 'Other-User-Pass!2' })).data;
const userTok = userLogin.token;
check('second user signs in', !!userTok);

const p1 = (await call('POST', '/api/projects', admin, { name: 'live-admin', description: '' })).data;
const p2 = (await call('POST', '/api/projects', userTok, { name: 'live-user', description: '' })).data;

// 1. Bad token never connects.
const bad = stomp('not-a-token');
let refused = false; try { await bad.ready; } catch { refused = true; }
check('connection with a bad token is refused', refused);

// 2. The user can watch their own project, and gets the events.
const u = stomp(userTok);
await u.ready;
check('user connects with their session', u.frames.includes('CONNECTED'));
u.sub('s1', `/topic/services/${p2.id}`);
u.sub('n1', `/topic/users/${userLogin.user.id}`);
await sleep(500);
const svc = (await call('POST', `/api/projects/${p2.id}/services`, userTok, { name: 'web', sourceType: 'DOCKER', sourceDetails: { imageName: 'nginx', imageTag: '1.27-alpine', containerPort: 80 }, quota: { memoryMb: 128, cpuMilli: 100, storageGb: 0 } })).data;
u.sub('d1', `/topic/deployments/${svc.id}`);
await sleep(500);
await call('POST', `/api/projects/services/${svc.id}/deploy`, userTok);
for (let i = 0; i < 40 && !u.messages.some(m => m.sub === 'd1' && ['FAILED', 'SUCCESS'].includes(m.body.status)); i++) await sleep(500);
const statuses = u.messages.filter(m => m.sub === 's1').map(m => m.body.status);
const deploys = u.messages.filter(m => m.sub === 'd1').map(m => m.body.status + '/' + m.body.stage);
console.log('   service status events:', statuses.join(' > '));
console.log('   deployment events:', deploys.join(' > '));
check('service status changes arrive live', statuses.length > 0 && statuses.every(s => typeof s === 'string'), statuses);
check('deployment progress arrives live, to its final state', deploys.some(d => /^(FAILED|SUCCESS)\//.test(d)), deploys);
check('events are about this service only', u.messages.every(m => (m.body.serviceId ?? svc.id) === svc.id), u.messages.slice(0, 3));
check('still connected after the events', !u.closed);
for (let i = 0; i < 20 && !u.messages.some(m => m.sub === 'n1'); i++) await sleep(500);
check('the inbox ping arrives when a notification is created, with no content', u.messages.some(m => m.sub === 'n1' && m.body.inbox === 'changed' && Object.keys(m.body).length === 1), u.messages.filter(m => m.sub === 'n1'));

// 3. The user cannot listen to the admin's project or service.
const spy = stomp(userTok);
await spy.ready;
spy.sub('x', `/topic/services/${p1.id}`);
for (let i = 0; i < 10 && !spy.closed; i++) await sleep(300);
check("someone else's project is refused (connection closed)", spy.frames.includes('ERROR') && spy.closed, spy.frames);
const spyInbox = stomp(userTok);
await spyInbox.ready;
const adminId = (await call('GET', '/api/auth/me', admin)).data.id;
spyInbox.sub('w', `/topic/users/${adminId}`); // a real account, not this user
for (let i = 0; i < 10 && !spyInbox.closed; i++) await sleep(300);
check("another user's inbox channel is refused", spyInbox.frames.includes('ERROR'), spyInbox.frames);
const spy2 = stomp(userTok);
await spy2.ready;
spy2.sub('y', '/topic/services/does-not-exist');
for (let i = 0; i < 10 && !spy2.closed; i++) await sleep(300);
check('an unknown project is refused', spy2.frames.includes('ERROR'), spy2.frames);
const spy3 = stomp(userTok);
await spy3.ready;
spy3.sub('z', '/topic/../services/' + p1.id);
for (let i = 0; i < 10 && !spy3.closed; i++) await sleep(300);
check('a crafted destination is refused', spy3.frames.includes('ERROR'), spy3.frames);

// 4. Signing out everywhere ends the live connection at the next event.
await call('POST', '/api/auth/sign-out-everywhere', userTok);
await call('POST', `/api/projects/services/${svc.id}/deploy`, (await call('POST', '/api/auth/login', null, { email: 'other@lab.test', password: 'Other-User-Pass!2' })).data.token);
for (let i = 0; i < 20 && !u.closed; i++) await sleep(500);
check('a revoked session stops receiving and is disconnected', u.closed, u.frames.slice(-3));

[bad, u, spy, spy2, spy3].forEach(c => { try { c.close(); } catch {} });
console.log(`\n${pass} passed, ${fail} failed`);
process.exit(fail ? 1 : 0);
