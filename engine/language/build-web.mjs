// Build the pinned upstream web app without editing vendor sources or npm metadata.
import { createRequire } from 'node:module';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import { readdirSync, readFileSync, writeFileSync } from 'node:fs';
import assert from 'node:assert/strict';

const root = resolve(import.meta.dirname, '../..');
const vendor = join(root, 'vendor/AdGuardHome');
const out = join(vendor, 'build/static');
const client = join(vendor, 'client_v2');
const prod = join(client, 'webpack.prod.js');
const checkOnly = process.argv.includes('--check');
const favicon = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32">' +
    '<rect width="32" height="32" rx="8" fill="#17684c"/>' +
    '<path d="M8 9h16M8 16h10M8 23h16" stroke="white" stroke-width="3" stroke-linecap="round"/></svg>\n';
const pages = ['index', 'login', 'forgot_password', 'install'];

// Only reviewed public text files. No directory glob, APK or binary inventory.
// Both documents are usable offline, even before login, without JavaScript.
const files = [
    ['licenses/APK-NOTICE.txt', 'DroidDNS und AdGuard Home', 'DroidDNS and AdGuard Home'],
    ['LICENSE', 'GNU GPL Version 3', 'GNU GPL version 3'],
    ['engine/THIRD_PARTY.txt', 'Bibliotheken und Schriften', 'Libraries and fonts'],
    ['licenses/engine/ADDITIONAL-NOTICES.txt', 'Weitere Urheberhinweise', 'Additional notices'],
    ['licenses/Apache-2.0.txt', 'Apache-Lizenz 2.0', 'Apache License 2.0'],
    ['licenses/engine/MPL-2.0.txt', 'Mozilla Public License 2.0', 'Mozilla Public License 2.0'],
];
const texts = files.map(([name]) => {
    const text = new TextDecoder('utf-8', { fatal: true }).decode(readFileSync(join(root, name)));
    assert(text.trim() && !text.includes('\0'), `Invalid notice: ${name}`);
    return text.replace(/\r\n?/g, '\n').replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;');
});

// Keep the APK's attribution and matching introduction. Its source-package
// paths are not browser links. The full license texts follow directly below.
function introduction(lang) {
    const parts = texts[0].trim().split(/\n{2,}/);
    const english = parts.indexOf('English');
    const filesHeading = parts.indexOf('Lizenztexte und Quellenhinweise / License texts and source information');
    assert(parts[1] === 'Deutsch' && english > 2 && filesHeading > english + 1 &&
        parts[0].includes('©') && parts[0].includes('AdGuard Home'), 'Review APK-NOTICE.txt structure');
    const paragraphs = lang === 'de' ? parts.slice(2, english) : parts.slice(english + 1, filesHeading);
    return [`<p>${parts[0].replaceAll('\n', '<br>')}</p>`,
        ...paragraphs.map(p => `<p>${p.replaceAll('\n', ' ')}</p>`)].join('\n');
}

function licensePage(lang) {
    const de = lang === 'de';
    const title = de ? 'Lizenzen und Urheberrechte' : 'Licenses and copyright';
    const sections = files.map((labels, i) => `<details${i === 0 ? ' open' : ''}>
<summary>${labels[de ? 1 : 2]}</summary>
${i === 0 ? introduction(lang) : `<pre>\n${texts[i]}</pre>`}
</details>`).join('\n');
    return `<!doctype html>
<html lang="${lang}">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">
<title>${title} · DroidDNS</title>
<style>
:root { color-scheme: light dark; font: 100%/1.5 system-ui, sans-serif }
body { max-width: 52rem; margin: auto; padding: 1rem; overflow-wrap: anywhere }
nav { display: flex; justify-content: space-between; gap: 1rem; flex-wrap: wrap }
a, summary { padding: .8rem 0; color: #17684c; font-weight: 600 }
@media (prefers-color-scheme: dark) { a, summary { color: #86ddb4 } }
h1 { font-size: 1.65rem; line-height: 1.25 }
details { border-top: 1px solid #87918c80 }
summary { cursor: pointer }
p { max-width: 68ch; margin: 0 0 1rem }
pre { white-space: pre-wrap; font: .9375rem/1.55 ui-monospace, monospace }
</style>
<nav><a href="/">← ${de ? 'Zurück zu AdGuard Home' : 'Back to AdGuard Home'}</a>
<a href="/assets/licenses-${de ? 'en' : 'de'}.html" lang="${de ? 'en' : 'de'}">${de ? 'English' : 'Deutsch'}</a></nav>
<main><h1>${title}</h1>
${sections}
</main></html>\n`;
}

if (!checkOnly) {
    process.chdir(client);
    process.env.BUILD_ENV = 'prod';
    const require = createRequire(prod);
    const webpack = require('webpack');
    const CopyPlugin = require('copy-webpack-plugin');
    const config = (await import(pathToFileURL(prod))).default;
    assert.equal(config.mode, 'production');
    assert.equal(config.output.path, out);
    // The pinned copy step contains only the three upstream brand icons.
    // Refuse to drop other assets unnoticed if the upstream layout changes.
    assert.deepEqual(readdirSync(join(client, 'public/assets')).sort(),
        ['apple-touch-icon.png', 'favicon.ico', 'favicon.svg']);
    assert.equal(config.plugins.filter(p => p instanceof CopyPlugin).length, 1);
    config.plugins = config.plugins.filter(p => !(p instanceof CopyPlugin));
    config.module.rules.unshift({
        test: [
            /[\\/]common[\\/](intl[\\/](index|locales\.generated)\.ts|ui[\\/](LanguageDropdown|Footer|AuthLayout|Icons)[\\/]\3\.tsx)$/,
            /[\\/]common[\\/]ui[\\/]Sidebar[\\/]Logo\.tsx$/,
            /[\\/]img[\\/]router\.svg$/,
        ],
        enforce: 'pre',
        loader: join(import.meta.dirname, 'web-loader.cjs'),
    });
    await new Promise((ok, fail) => webpack(config, (error, stats) => {
        if (error) return fail(error);
        if (stats.hasErrors()) return fail(Error(stats.toString({ all: false, errors: true })));
        console.log(stats.toString('minimal'));
        ok();
    }));
    writeFileSync(join(out, 'assets/favicon.svg'), favicon);
    for (const page of pages) {
        const path = join(out, page + '.html');
        const html = readFileSync(path, 'utf8')
            .replace(/<link\b[^>]*href="assets\/(?:apple-touch-icon\.png|favicon\.ico)"[^>]*>/g, '')
            .replace(/<title>(?:Setup )?AdGuard Home<\/title>/, '<title>DroidDNS</title>');
        writeFileSync(path, html);
    }
}
assert.equal(readFileSync(join(out, 'assets/favicon.svg'), 'utf8'), favicon);
assert(!readdirSync(join(out, 'assets')).some(n => /\.(ico|png)$/i.test(n)));
for (const page of pages) {
    const html = readFileSync(join(out, page + '.html'), 'utf8');
    assert(html.includes('assets/favicon.svg') && !/apple-touch-icon|favicon\.ico|<title>[^<]*AdGuard/.test(html));
}
for (const lang of ['de', 'en']) {
    const name = join(out, 'assets', `licenses-${lang}.html`);
    const expected = licensePage(lang);
    if (!checkOnly) writeFileSync(name, expected);
    assert(readFileSync(name, 'utf8') === expected, `Stale ${lang} notices. Rebuild the web interface.`);
}
const languageChunks = readdirSync(join(out, 'assets')).filter(n => /^(services-)?locale\./.test(n));
assert.equal(languageChunks.length, 2);
for (const prefix of ['locale.de.', 'services-locale.de.']) {
    assert.ok(languageChunks.some(n => n.startsWith(prefix) && n.endsWith('.js')));
}
for (const page of ['login', 'forgot_password', 'main']) {
    const names = readdirSync(out).filter(n => n.startsWith(page + '.') && n.endsWith('.js'));
    assert.equal(names.length, 1);
    const html = readFileSync(join(out, (page === 'main' ? 'index' : page) + '.html'), 'utf8');
    assert.ok(html.includes(names[0]));
    const bundle = readFileSync(join(out, names[0]), 'utf8');
    for (const token of ['data-droiddns-name', 'data-droiddns-language', 'data-droiddns-licenses', '/assets/licenses-de.html',
        '/assets/licenses-en.html', 'AdGuard Home', 'Lizenzen', 'Licenses']) {
        assert.ok(bundle.includes(token), `Missing ${token} in ${page}`);
    }
}
console.log('Verified English and German web assets, login, dashboard and local license notices.');
