// The Backups tab and branch previews in the browser, on the lab (real app and Postgres, simulated Docker and GitHub).
import { chromium } from 'playwright';
import { readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';

const lab = JSON.parse(readFileSync(join(tmpdir(), 'cloudbase-isolated-lab', 'state.json'), 'utf8'));
const WEB = lab.web, PASSWORD = 'Local-Qa-Only!2026', SHOTS = process.env.SHOTS;
const results = [];
const check = (n, ok, d = '') => { results.push(!!ok); console.log(`${ok ? 'PASS' : 'FAIL'} ${n}${ok || !d ? '' : ' -- ' + d}`); };
const api = async (m, p, b, t) => { const r = await fetch(lab.api + p, { method: m, headers: { 'content-type': 'application/json', ...(t ? { authorization: 'Bearer ' + t } : {}) }, body: b === undefined ? undefined : JSON.stringify(b) }); const x = await r.text(); try { return JSON.parse(x); } catch { return x; } };
const docker = (box, ...c) => execFileSync('docker', ['exec', lab.prefix + box, ...c]).toString();
const sql = q => docker('-db', 'psql', '-U', 'cloudbase', '-d', 'cloudbase', '-Atc', q);

docker('-mock', 'touch', '/tmp/github-writable');
const u = await api('POST', '/api/auth/register', { name: 'Data', email: `data-${Date.now().toString(36)}@cloudbase.test`, password: PASSWORD });
const admin = (await api('POST', '/api/auth/login', { email: 'admin@cloudbase.test', password: PASSWORD })).token;
await api('PATCH', `/api/admin/users/${u.user.id}/deployment-access`, { enabled: true }, admin);
sql("update users set github_access_token='synthetic-token', github_username='local-qa', github_scopes='repo read:packages' where role='USER'");
const project = await api('POST', '/api/projects', { name: 'shop' }, u.token);
const make = body => api('POST', `/api/projects/${project.id}/services`, { quota: { memoryMb: 128, cpuMilli: 100, storageGb: 0 }, ...body }, u.token);
const db = await make({ name: 'orders', sourceType: 'DATABASE', sourceDetails: { dbType: 'POSTGRESQL' } });
const web = await make({ name: 'website', sourceType: 'GITHUB', sourceDetails: { repositoryUrl: 'https://github.com/local-qa/website', branch: 'main', runtime: 'node' }, envVars: [{ key: 'DB', value: 'x', isSecret: false }] });
const plain = await make({ name: 'plain', sourceType: 'DOCKER', sourceDetails: { imageName: 'nginx', imageTag: 'alpine', containerPort: 80 } });
for (let i = 0; i < 40 && (await api('GET', `/api/projects/services/${db.id}`, undefined, u.token)).status !== 'RUNNING'; i++) await new Promise(r => setTimeout(r, 500));

const browser = await chromium.launch({ channel: 'msedge', headless: true });
const context = await browser.newContext({ viewport: { width: 1280, height: 900 }, acceptDownloads: true });
const p = await context.newPage();
const errors = [];
p.on('pageerror', e => errors.push(e.message));
p.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
const shot = async n => { if (SHOTS) await p.screenshot({ path: join(SHOTS, n + '.png'), fullPage: true }); };
const open = async (id, tab) => { await p.goto(`${WEB}/projects/${project.id}/services/${id}${tab ? '?tab=' + tab : ''}`); await p.locator('.svc-tabs').waitFor(); };
const seen = (locator, ms = 15000) => locator.first().waitFor({ timeout: ms }).then(() => true, () => false);
const button = name => p.getByRole('button', { name, exact: true });

await p.goto(WEB + '/auth?mode=login');
await p.getByRole('textbox', { name: 'Email' }).fill(u.user.email); await p.getByRole('textbox', { name: 'Password' }).fill(PASSWORD);
await button('Sign in').click();
await p.waitForURL(l => !l.pathname.startsWith('/auth'));

await open(plain.id, 'backups');
check('a service without data says why there is nothing to back up', await seen(p.getByText('This service keeps no files.')));
await open(db.id);
await button('Backups').click();
check('a database starts with an empty list', await seen(p.getByText('No backups yet.')));
await button('Back up now').click();
check('a new backup appears and becomes ready', await seen(p.locator('app-backup-item', { hasText: 'Ready' })));
await shot('backups');
const [file] = await Promise.all([p.waitForEvent('download', { timeout: 15000 }), button('Download').click()]);
check('it downloads under its own name', /^bk-[\w-]+\.dump$/.test(file.suggestedFilename()), file.suggestedFilename());
await button('Restore').click();
check('a restore asks first and says the current data is saved', await seen(p.getByRole('dialog').getByText('is saved as a backup first')));
await shot('restore-dialog');
await p.keyboard.press('Escape');
check('Escape changes nothing', await p.getByRole('dialog').count() === 0 && await p.locator('app-backup-item').count() === 1);
await button('Restore').click();
await p.getByRole('dialog').getByRole('button', { name: 'Restore', exact: true }).click();
check('after the restore the safety copy is listed', await seen(p.locator('app-backup-item', { hasText: 'Before a restore' })) && await seen(p.getByText(/^\s*Restored /)));
await button('Delete').first().click();
await p.getByRole('dialog').getByRole('button', { name: 'Delete backup' }).click();
check('a deleted backup leaves the list', await p.waitForFunction(() => document.querySelectorAll('app-backup-item').length === 1, null, { timeout: 15000 }).then(() => true, () => false));

await open(web.id);
check('a GitHub service offers previews', await seen(p.getByRole('heading', { name: 'Previews' })));
await button('New preview').click();
check('the dialog warns that the variables are shared', await seen(p.getByRole('dialog').getByText('also uses the same database')));
await p.getByLabel('Branch').fill('missing');
await button('Create preview').click();
check('a branch that does not exist is explained in the dialog', await seen(p.getByRole('alert')), await p.getByRole('dialog').innerText().catch(() => ''));
errors.length = 0; // the refused request above is logged by the browser
await p.getByLabel('Branch').fill('feature/checkout');
await shot('preview-dialog');
await button('Create preview').click();
check('it opens the new preview', await seen(p.getByRole('heading', { name: 'Preview of website' })) && await seen(p.getByRole('heading', { name: 'website-feature-checkout' })));
check('which waits for GitHub instead of offering a deploy', await seen(p.getByText('Waiting for GitHub to build the branch')) && await button('Publish').isDisabled());
const preview = (await api('GET', `/api/projects/${project.id}`, undefined, u.token)).services.find(s => s.previewOf === web.id);
// As if the build had deployed it.
sql(`insert into deployments(id, service_id, project_id, status, triggered_by, image_tag, commit_sha, started_at, finished_at) values ('dep-tried','${preview.id}','${project.id}','SUCCESS','github-workflow','abc1234','abc1234','now','now'); update services set status='RUNNING', latest_deployment_id='dep-tried' where id='${preview.id}'`);
await open(preview.id);
await button('Publish').click();
check('publishing asks first', await seen(p.getByRole('dialog').getByText('will run exactly the version you see here')));
await shot('publish-dialog');
await p.getByRole('dialog').getByRole('button', { name: 'Publish', exact: true }).click();
check('and opens the deploy of the live service', await p.waitForURL(l => l.pathname.endsWith(web.id) && l.search.includes('deployments'), { timeout: 15000 }).then(() => true, () => false)
  && await seen(p.locator('app-deployment-item', { hasText: 'abc1234' })));
await open(web.id);
check('the live service lists its preview', await seen(p.locator('app-previews-panel', { hasText: 'feature/checkout' })));
await shot('previews');
await p.goto(`${WEB}/projects/${project.id}`);
check('the project marks it as a preview', await seen(p.locator('app-service-row', { hasText: 'Preview' })));
await p.setViewportSize({ width: 375, height: 800 });
for (const [id, tab] of [[db.id, 'backups'], [web.id, 'overview']]) {
  await open(id, tab); await p.waitForTimeout(600);
  check(`${tab} fits a phone`, await p.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
}
await shot('backups-phone');
check('no errors in the console', errors.length === 0, errors.join(' | ').slice(0, 400));
await browser.close();
docker('-mock', 'rm', '-f', '/tmp/github-writable');
console.log(`${results.filter(Boolean).length}/${results.length} backup and preview UI checks passed`);
process.exit(results.every(Boolean) ? 0 : 1);
