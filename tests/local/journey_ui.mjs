// One new customer from sign-up to leaving, only through the pages, as a person would do it: account, email code,
// approval by an administrator, project, service, live deploy, logs, settings, domain, clean-up.
// Real app + Postgres; mail, registry and Portainer simulated. Run on a fresh lab: lab.py start --nginx --email <labmail>.
import { chromium } from 'playwright';
import { mkdirSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';

const lab = JSON.parse(readFileSync(join(tmpdir(), 'cloudbase-isolated-lab', 'state.json'), 'utf8'));
const WEB = lab.web, PASSWORD = 'Local-Qa-Only!2026', EMAIL = 'journey@cloudbase.test';
const SHOTS = join(tmpdir(), 'cloudbase-isolated-lab', 'journey-shots');
mkdirSync(SHOTS, { recursive: true });

const results = [], appErrors = [];
const check = (name, ok, detail = '') => {
  results.push(!!ok);
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${ok || !detail ? '' : ' - ' + String(detail).replace(/\s+/g, ' ').slice(0, 300)}`);
};
const code = () => execFileSync('docker', ['exec', lab.prefix + '-api', 'cat', '/tmp/lab-mail/' + EMAIL], { encoding: 'utf8' }).trim();
const shows = (page, text, timeout = 10000) => page.getByText(text).first().waitFor({ timeout }).then(() => true, () => false);
const body = page => page.locator('body').innerText();

const browser = await chromium.launch({ channel: 'msedge', headless: true });
let shot = 0;
const visitor = async () => {
  const page = await (await browser.newContext({ viewport: { width: 1280, height: 860 } })).newPage();
  page.on('pageerror', e => appErrors.push(e.message));
  page.on('console', m => { if (m.type() === 'error' && !/Failed to load resource/.test(m.text())) appErrors.push(m.text()); });
  return page;
};
const snap = (page, name) => page.screenshot({ path: join(SHOTS, `${String(++shot).padStart(2, '0')}-${name}.png`), fullPage: true });
const signIn = async (page, email) => {
  await page.goto(WEB + '/auth?mode=login');
  await page.getByRole('textbox', { name: 'Email' }).fill(email);
  await page.getByRole('textbox', { name: 'Password' }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await page.waitForURL(url => !url.pathname.startsWith('/auth'), { timeout: 15000 });
};

let me;
try {
  // Account
  me = await visitor();
  await me.goto(WEB);
  await me.getByRole('link', { name: 'Get started' }).first().click();
  await me.getByLabel('Full name').fill('Journey QA');
  await me.getByRole('textbox', { name: 'Email' }).fill(EMAIL);
  await me.locator('#auth-password').fill(PASSWORD);
  await me.locator('#auth-confirm').fill(PASSWORD);
  await me.getByRole('button', { name: 'Create account', exact: true }).last().click();
  await me.locator('#auth-code').waitFor({ timeout: 10000 });
  await me.locator('#auth-code').fill(code() === '000000' ? '000001' : '000000');
  await me.getByRole('button', { name: 'Verify email' }).click();
  await me.waitForTimeout(1000);
  check('a wrong code does not open the account', await me.locator('#auth-code').isVisible()
    && !(await me.evaluate(() => localStorage.getItem('cloudbase.token'))));
  await snap(me, 'wrong-code');
  await me.locator('#auth-code').fill(code());
  await me.getByRole('button', { name: 'Verify email' }).click();
  await me.waitForTimeout(1500);
  if (/\/auth/.test(me.url())) await signIn(me, EMAIL);
  check('the right code opens the account', /\/dashboard/.test(me.url()), me.url());
  check('the dashboard says an administrator has to approve', /approv|administrator|admin/i.test(await body(me)), await body(me));
  await snap(me, 'waiting-for-approval');

  // Approval
  const admin = await visitor();
  await signIn(admin, 'admin@cloudbase.test');
  await admin.goto(WEB + '/admin');
  await admin.getByText('User Governance', { exact: true }).click();
  await admin.getByPlaceholder('Name or email').fill(EMAIL);
  const row = admin.locator('tr', { hasText: EMAIL });
  await row.waitFor({ timeout: 10000 });
  const activate = row.getByRole('button', { name: 'Activate' });
  if (await activate.isEnabled()) { await activate.click(); await admin.waitForTimeout(1000); }
  await row.getByRole('button', { name: 'Enable Deploy' }).click();
  check('an administrator approves the customer', await row.getByRole('button', { name: 'Disable Deploy' }).waitFor({ timeout: 10000 }).then(() => true, () => false));
  await admin.context().close();

  // Project and service
  await me.goto(WEB + '/dashboard');
  await me.getByRole('button', { name: /New/ }).first().click();
  await me.locator('.create-picker-input').fill('journey');
  await me.getByRole('button', { name: /Empty Project/ }).click();
  await me.getByRole('button', { name: 'Create Project', exact: true }).click();
  await me.waitForURL(/\/projects\/[^/]+$/, { timeout: 15000 });
  check('the approved customer creates a project without signing in again', await shows(me, 'journey'));
  await snap(me, 'project');
  await me.getByRole('button', { name: /Add service/i }).first().click();
  await me.getByRole('button', { name: /Docker Image/ }).click();
  await me.getByPlaceholder('my-service').fill('web');
  await me.locator('p-select').filter({ hasText: /Custom image/ }).click();
  await me.locator('.p-select-overlay .p-select-option').filter({ has: me.getByText('Nginx', { exact: true }) }).click();
  await me.getByRole('button', { name: /^(Deploy|Create|Add service|Deploy service|Create service)$/i }).last().click();
  await me.waitForTimeout(1500);
  if (!/\/services\//.test(me.url())) await me.locator('app-service-row a').first().click();
  await me.waitForURL(/\/services\//, { timeout: 10000 });
  await snap(me, 'deploying');

  // Live deploy: the page is not reloaded
  const header = me.locator('app-service-header');
  if (await header.getByRole('button', { name: 'Deploy', exact: true }).isEnabled().catch(() => false)) {
    await header.getByRole('button', { name: 'Deploy', exact: true }).click();
  }
  const live = await header.getByText(/^(Running|Live|Online)$/i).first().waitFor({ timeout: 120000 }).then(() => true, () => false);
  check('the service goes live on the open page', live, await header.innerText());
  await snap(me, 'live');
  const service = me.url().split('?')[0];
  const tab = async name => { await me.getByRole('button', { name, exact: true }).click(); await me.waitForTimeout(1200); };
  await tab('Deployments');
  check('the deploy is in the history as successful', /success|live|current/i.test(await me.locator('.dep-list article').first().innerText()));
  await snap(me, 'deployments');
  await tab('Logs');
  check('the log shows what happened', await me.locator('.logs-console .log-line').count() > 0);
  await snap(me, 'logs');
  await tab('Metrics'); await snap(me, 'metrics');
  await tab('Network');
  check('the service has a public address', /cloudbase\.test/.test(await body(me)), await body(me));
  await snap(me, 'network');

  // A change
  await tab('Variables');
  await me.getByRole('button', { name: /\+ ?Add/ }).first().click();
  await me.locator('.var-row input[placeholder="KEY"]').last().fill('GREETING');
  await me.locator('.var-row .var-value-wrap input').last().fill('hello');
  await me.getByRole('button', { name: 'Save Variables' }).click();
  await me.waitForTimeout(1200);
  await header.getByRole('button', { name: 'Redeploy' }).click();
  await me.waitForTimeout(1500);
  check('a change is deployed and the service is live again',
    await me.waitForFunction(() => /Redeploy/.test(document.querySelector('app-service-header .btn-primary')?.textContent ?? '')
      && !document.querySelector('app-service-header .btn-primary').disabled, null, { timeout: 120000 }).then(() => true, () => false)
    && /running|live|online/i.test(await header.innerText()), await header.innerText());

  // On a phone
  await me.setViewportSize({ width: 390, height: 844 });
  await me.goto(service); await me.waitForTimeout(1200);
  check('the service page fits a phone', await me.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1));
  await snap(me, 'phone');
  await me.setViewportSize({ width: 1280, height: 860 });

  // Leaving
  await tab('Settings');
  await me.locator('.settings-nav-item', { hasText: 'Danger' }).click();
  await me.getByRole('button', { name: 'Delete Service', exact: true }).click();
  await me.locator('#confirm-delete-input').fill('web');
  await snap(me, 'delete');
  await me.getByRole('button', { name: 'Delete service permanently' }).click();
  await me.waitForURL(url => !url.pathname.includes('/services/'), { timeout: 30000 }).catch(() => {});
  check('the service is deleted and the customer is back in the project', /\/projects\/[^/]+$/.test(new URL(me.url()).pathname), me.url());
  await me.getByRole('button', { name: 'Settings', exact: true }).click();
  await me.getByRole('button', { name: 'Delete Project' }).click();
  await me.locator('#confirm-delete-input').fill('journey');
  await me.getByRole('button', { name: 'Delete project permanently' }).click();
  await me.waitForURL(/\/dashboard/, { timeout: 20000 }).catch(() => {});
  check('the project is deleted', /\/dashboard/.test(me.url()), me.url());
  const left = execFileSync('docker', ['exec', lab.prefix + '-db', 'psql', '-U', 'cloudbase', '-d', 'cloudbase', '-Atc',
    'select (select count(*) from projects) + (select count(*) from services)'], { encoding: 'utf8' }).trim();
  check('nothing of it is left behind', left === '0', left);
  check('no error in any page', appErrors.length === 0, appErrors.join(' | '));
} catch (error) {
  check('the journey finished', false, error.message);
  if (me) { console.log('at', me.url()); await snap(me, 'stopped'); }
} finally {
  await browser.close();
}
console.log(`${results.filter(Boolean).length}/${results.length} journey checks passed (screenshots: ${SHOTS})`);
process.exit(results.every(Boolean) ? 0 : 1);
