// After a build: the home page must have been written out in both languages with its own search texts, and the page
// every other address starts from must not present itself as the home page.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const base = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const output = path.join(base, 'dist/cloudbase-frontend/browser');
const locales = JSON.parse(fs.readFileSync(path.join(base, 'src/app/core/public-home.json'), 'utf8'));
const escape = value => value.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;').replace(/>/g, '&gt;');

for (const [seo, file] of [[locales.en, 'index.html'], [locales.ar, 'ar/index.html']]) {
  const html = fs.readFileSync(path.join(output, file), 'utf8');
  const expected = {
    language: new RegExp(`<html[^>]*lang="${seo.lang}"[^>]*dir="${seo.dir}"`),
    title: `<title>${escape(seo.title).replaceAll('&quot;', '"')}</title>`,
    description: `<meta name="description" content="${escape(seo.description)}">`,
    canonical: `<link rel="canonical" href="${seo.url}">`,
    heading: /<h1[^>]*>\s*\S/,
    english: `hreflang="en" href="${locales.en.url}"`,
    arabic: `hreflang="ar" href="${locales.ar.url}"`
  };
  const missing = Object.entries(expected)
    .filter(([, text]) => !(text instanceof RegExp ? text.test(html) : html.includes(text))).map(([name]) => name);
  if (missing.length) throw new Error(`${file} was not prerendered correctly; missing: ${missing.join(', ')}`);
}

const shell = path.join(output, 'index.csr.html');
const page = fs.readFileSync(shell, 'utf8');
fs.writeFileSync(shell, page.replace(/\s*<meta name="robots"[^>]*>/, '')
  .replace('</head>', '  <meta name="robots" content="noindex, follow">\n</head>'));
console.log('The home page is prerendered in English and Arabic.');
