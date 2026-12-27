// Small things inside an account that are easy to break (lab): pasting a .env file, leaving unsaved variables,
// the open tab on a phone, the marked section in the top bar, and the users as cards on a phone.
import { chromium } from 'playwright';
import { readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const lab = JSON.parse(readFileSync(join(tmpdir(), 'cloudbase-isolated-lab', 'state.json'), 'utf8'));
const WEB = lab.web, PASSWORD = 'Local-Qa-Only!2026', ADMIN = 'admin@cloudbase.test';
const results = [];
const check = (n, ok, d = '') => { results.push(!!ok); console.log(`${ok ? 'PASS' : 'FAIL'} ${n}${ok || !d ? '' : ' -- ' + d}`); };
const api = async (m, p, b, t) => (await fetch(lab.api + p, { method: m, headers: { 'content-type': 'application/json', ...(t ? { authorization: 'Bearer ' + t } : {}) }, body: b && JSON.stringify(b) })).json();
const u = await api('POST', '/api/auth/register', { name: 'Paste', email: `paste-${Date.now().toString(36)}@cloudbase.test`, password: PASSWORD });
const admin = (await api('POST', '/api/auth/login', { email: ADMIN, password: PASSWORD })).token;
await api('PATCH', `/api/admin/users/${u.user.id}/deployment-access`, { enabled: true }, admin);
const project = await api('POST', '/api/projects', { name: 'shop' }, u.token);
const service = await api('POST', `/api/projects/${project.id}/services`, { name: 'plain', quota: { memoryMb: 128, cpuMilli: 100, storageGb: 0 }, sourceType: 'DOCKER', sourceDetails: { imageName: 'nginx', imageTag: 'alpine', containerPort: 80 }, envVars: [{ key: 'PORT', value: '80', isSecret: false }] }, u.token);
const at = tab => `${WEB}/projects/${project.id}/services/${service.id}?tab=${tab}`;

const browser = await chromium.launch({ channel: 'msedge', headless: true });
const errors = [];
async function session(mail, viewport) {
  const p = await (await browser.newContext({ viewport })).newPage();
  p.on('pageerror', e => errors.push(e.message));
  p.on('console', m => m.type() === 'error' && errors.push(m.text()));
  await p.goto(WEB + '/auth?mode=login');
  await p.getByRole('textbox', { name: 'Email' }).fill(mail); await p.getByRole('textbox', { name: 'Password' }).fill(PASSWORD);
  await p.getByRole('button', { name: 'Sign in', exact: true }).click();
  await p.waitForURL(l => !l.pathname.startsWith('/auth'));
  return p;
}
const fits = p => p.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1);

const p = await session(u.user.email, { width: 1280, height: 860 });
const current = () => p.locator('.navbar-links [aria-current=page]').allInnerTexts();
await p.locator('.navbar-links').waitFor();
check('the list of projects is marked in the top bar', (await current()).join() === 'Projects', await current());
await p.goto(at('variables'));
const names = p.getByRole('textbox', { name: 'Variable name' }), values = p.locator('.var-value-wrap input');
await names.first().waitFor();
check('so it is on a service of a project', (await current()).join() === 'Projects', await current());
const paste = (field, text) => field.evaluate((e, t) => { const d = new DataTransfer(); d.setData('text', t); e.dispatchEvent(new ClipboardEvent('paste', { clipboardData: d, bubbles: true, cancelable: true })); }, text);
await p.getByRole('button', { name: '+ Add' }).click();
await paste(names.nth(1), '# my settings\nPORT=8080\nGREETING="Hello there"\nAPI_KEY=abc123\n');
check('a pasted .env file fills the rows and updates known names', (await names.evaluateAll(a => a.map(e => e.value))).join() === 'PORT,GREETING,API_KEY'
  && (await values.evaluateAll(a => a.map(e => e.value))).join() === '8080,Hello there,abc123');
check('what looks like a key is hidden as a secret', await values.nth(2).getAttribute('type') === 'password' && await values.nth(1).getAttribute('type') === 'text');
const lefts = await p.locator('.var-value-wrap').evaluateAll(a => a.map(e => Math.round(e.getBoundingClientRect().left)));
check('the columns of all rows line up', new Set(lefts).size === 1, lefts.join());

let asked = 0, answer = false;
p.on('dialog', d => { asked++; return answer ? d.accept() : d.dismiss(); });
await p.locator('.svc-tab', { hasText: 'Logs' }).click(); await p.waitForURL('**tab=logs');
await p.locator('.svc-tab', { hasText: 'Variables' }).click(); await names.nth(2).waitFor();
check('another tab keeps the unsaved edits without a question', asked === 0);
await p.getByRole('link', { name: 'Usage' }).click(); await p.waitForTimeout(400);
check('leaving with unsaved variables asks, and "Cancel" stays', asked === 1 && p.url().includes('tab=variables') && await names.count() === 3, p.url());
await p.getByRole('button', { name: 'Save Variables' }).click();
await p.getByText('Variables saved').first().waitFor();
const saved = (await api('GET', `/api/projects/services/${service.id}`, undefined, u.token)).envVars;
check('they are saved', Object.keys(saved).length === 3 && saved.API_KEY?.isSecret === true && saved.GREETING?.value === 'Hello there', JSON.stringify(saved));
await p.getByRole('link', { name: 'Usage' }).click(); await p.waitForURL('**/billing');
check('after saving there is no question', asked === 1);

// Logs
for (let i = 0; i < 40 && (await api('GET', `/api/projects/services/${service.id}`, undefined, u.token)).status !== 'RUNNING'; i++) await new Promise(r => setTimeout(r, 500));
await p.goto(at('logs'));
const lines = p.locator('.log-line');
await lines.nth(3).waitFor();
const all = await lines.count();
await p.getByLabel('Search logs').fill('QUEUED');
check('a search shows only the matching lines', await lines.count() >= 1 && await lines.count() < all && (await lines.allInnerTexts()).every(t => /queued/i.test(t)));
const [file] = await Promise.all([p.waitForEvent('download'), p.getByRole('button', { name: 'Download' }).click()]);
const text = readFileSync(await file.path(), 'utf8');
check('the lines shown can be downloaded', /^plain-logs-.*\.txt$/.test(file.suggestedFilename()) && /^2\d{3}-.*queued/im.test(text) && text.trim().split('\n').length === await lines.count(), file.suggestedFilename());
await p.getByLabel('Search logs').fill('no such words');
check('a search without a result says so', await p.getByText('No line matches the search.').isVisible());
await p.getByLabel('Search logs').fill('');
await p.getByRole('button', { name: 'Clear' }).click();
await Promise.all([p.waitForResponse(r => r.url().includes('/logs')), p.getByRole('button', { name: 'Refresh' }).click()]);
await p.waitForTimeout(300);
check('cleared lines do not come back', await p.getByText('Deploy queued').count() === 0 && await p.getByText('── Container logs ──').count() === 0);
await p.getByRole('navigation', { name: 'Service' }).getByRole('button', { name: 'Metrics' }).click(); await p.waitForURL(/tab=metrics/); await p.waitForTimeout(300);
check('the browser tab keeps the name of the service on its other tabs', /plain/.test(await p.title()), await p.title());

// Variables of a new service
await p.goto(`${WEB}/projects/${project.id}`);
await p.getByRole('button', { name: /Add service/ }).first().click();
await p.locator('.create-picker-input').fill('nginx:alpine'); await p.keyboard.press('Enter');
await p.locator('#new-image').waitFor();
await p.waitForTimeout(400);
check('Enter opens the filled form and does not send it', await p.locator('#new-image').inputValue() === 'nginx' && (await api('GET', '/api/projects', undefined, u.token)).find(x => x.id === project.id).services.length === 1);
const submit = p.getByRole('dialog').getByRole('button', { name: 'Add service' });
const place = await submit.boundingBox();
check('the button of a long form is in sight', place.y + place.height <= 834, JSON.stringify(place));
await p.locator('#new-name').fill('second');
await p.getByRole('dialog').getByRole('button', { name: '+ Add' }).click();
await paste(p.getByRole('dialog').getByLabel('Variable name'), 'MODE=fast\nDB_PASSWORD=pw1');
await submit.click();
await p.getByRole('dialog').waitFor({ state: 'detached' });
const second = (await api('GET', '/api/projects', undefined, u.token)).find(x => x.id === project.id).services.find(s => s.name === 'second');
const made = (await api('GET', `/api/projects/services/${second.id}`, undefined, u.token)).envVars;
check('a new service starts with its pasted variables, the password as a secret', made.MODE?.value === 'fast' && made.MODE.isSecret === false && made.DB_PASSWORD?.isSecret === true, JSON.stringify(made));

const m = await session(u.user.email, { width: 390, height: 844 });
for (const tab of ['variables', 'settings']) {
  await m.goto(at(tab)); await m.locator('.svc-tab.active').waitFor(); await m.waitForTimeout(500);
  const box = await m.locator('.svc-tab.active').boundingBox();
  check(`on a phone the open tab (${tab}) is in view`, box.x >= 0 && box.x + box.width <= 390, JSON.stringify(box));
}
await m.goto(at('variables')); await m.locator('.var-row').first().waitFor();
const tick = await m.locator('.var-row input[type=checkbox]').first().boundingBox();
check('its switches have their normal size', tick.width <= 24 && tick.height <= 24, JSON.stringify(tick));
check('nothing is wider than the phone', await fits(m) && await m.locator('.svc-panel button').evaluateAll(a => a.every(e => e.getBoundingClientRect().right <= 376)));
await m.goto(at('overview'));
const copy = await m.getByRole('button', { name: 'Copy public URL' }).boundingBox();
check('Copy stays on one line', copy.height < 40, JSON.stringify(copy));

const a = await session(ADMIN, { width: 390, height: 844 });
await a.goto(WEB + '/admin?tab=governance');
const card = a.locator('tr[app-user-row]', { hasText: u.user.email });
await card.waitFor();
const wide = await card.evaluate(e => [...e.querySelectorAll('button, .pill')].every(x => { const r = x.getBoundingClientRect(); return r.left >= 0 && r.right <= innerWidth; }));
check('an administrator reaches every button of a user on a phone', wide && await fits(a));
check('an active user is offered Suspend, not Activate', await card.getByRole('button', { name: 'Suspend' }).count() === 1 && await card.getByRole('button', { name: 'Activate' }).count() === 0);
check('no errors in the console', errors.length === 0, errors.join(' | ').slice(0, 300));

await browser.close();
console.log(`${results.filter(Boolean).length}/${results.length} checks passed`);
process.exit(results.every(Boolean) ? 0 : 1);
