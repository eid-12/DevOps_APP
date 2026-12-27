// What a first-time visitor and a search engine get (lab with --nginx): the home page as finished HTML in both
// languages, no blank moment while the application starts, a real "page does not exist", and a title per form.
import { chromium } from 'playwright';
import { readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const lab = JSON.parse(readFileSync(join(tmpdir(), 'cloudbase-isolated-lab', 'state.json'), 'utf8'));
const WEB = lab.web, SHOTS = process.env.SHOTS;
const results = [];
const check = (n, ok, d = '') => { results.push(!!ok); console.log(`${ok ? 'PASS' : 'FAIL'} ${n}${ok || !d ? '' : ' -- ' + d}`); };
const browser = await chromium.launch({ channel: 'msedge', headless: true });

const plain = await (await browser.newContext({ javaScriptEnabled: false })).newPage();
for (const [path, lang, dir, words] of [['/', 'en', 'ltr', 'Deploy your apps on'], ['/ar/', 'ar', 'rtl', 'كلاود بيس']]) {
  await plain.goto(WEB + path);
  check(`${path} has its heading without JavaScript`, (await plain.locator('h1').innerText()).includes(words));
  check(`${path} says its language and direction`, await plain.locator(`html[lang=${lang}][dir=${dir}]`).count() === 1);
  check(`${path} links work without JavaScript`, await plain.locator('a[href="/auth?mode=register"]').count() > 0);
}

const context = await browser.newContext({ viewport: { width: 1280, height: 900 } });
const p = await context.newPage();
const errors = [];
p.on('pageerror', e => errors.push(e.message));
p.on('console', m => { if (m.type() === 'error' && !/404/.test(m.text())) errors.push(m.text()); });
// Looks at every frame from the first one on: the heading must never go away once it was there.
await p.addInitScript(() => {
  window.blank = 0; window.frames_ = 0; let seen = false;
  const look = () => {
    const there = !!document.querySelector('h1');
    if (seen && !there) window.blank++;
    seen ||= there; window.frames_++;
    requestAnimationFrame(look);
  };
  requestAnimationFrame(look);
});
for (const path of ['/', '/ar/']) {
  await p.goto(WEB + path);
  await p.locator('.cmd', { hasText: 'git push' }).waitFor(); // only the running application types this
  const seen = await p.evaluate(() => [window.blank, window.frames_, document.querySelectorAll('h1').length]);
  check(`${path} stays on screen while the application starts`, seen[0] === 0 && seen[1] > 5 && seen[2] === 1, seen.join());
}
await p.goto(WEB + '/');
await p.locator('.readings-state', { hasText: 'operational' }).waitFor();
check('the live status appears', true);
await p.getByRole('link', { name: 'Get started' }).first().click();
await p.waitForURL('**/auth?mode=register');
check('the sign-up form has its own title', (await p.title()) === 'Create account · CloudBase', await p.title());
await p.getByRole('tab', { name: 'Reset' }).click();
await p.waitForURL('**mode=forgot**');
await p.waitForFunction(() => document.title.startsWith('Reset password'), null, { timeout: 5000 }).catch(() => {});
check('so has the reset form', (await p.title()) === 'Reset password · CloudBase', await p.title());

const response = await p.goto(WEB + '/no-such-page?x=1');
await p.getByRole('heading', { name: 'This page does not exist' }).waitFor();
check('an unknown address says so with status 404', response.status() === 404 && (await p.title()).startsWith('Page not found'), `${response.status()} ${await p.title()}`);
check('it names the address and asks search engines to stay away', (await p.locator('main code').innerText()) === '/no-such-page'
  && (await p.locator('meta[name=robots]').getAttribute('content')).startsWith('noindex'));
if (SHOTS) await p.screenshot({ path: join(SHOTS, 'not-found.png') });
await p.getByRole('link', { name: 'Home page' }).click();
await p.locator('h1', { hasText: 'Deploy your apps on' }).waitFor();
check('it leads back home', new URL(p.url()).pathname === '/');
await p.goto(WEB + '/dashboard');
await p.waitForURL('**/auth?mode=login&returnUrl=%2Fdashboard');
check('a private page still asks to sign in', true);
check('no errors in the console', errors.length === 0, errors.join(' | ').slice(0, 300));

await browser.close();
console.log(`${results.filter(Boolean).length}/${results.length} checks passed`);
process.exit(results.every(Boolean) ? 0 : 1);
