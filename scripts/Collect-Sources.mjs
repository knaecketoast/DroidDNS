// SPDX-License-Identifier: GPL-3.0-only
// Source index checker and optional retrieval of immutable build inputs.
// Run from a reviewed checkout. Nothing is unpacked, built or published.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { lstatSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../', import.meta.url));
const read = name => readFileSync(join(root, name), 'utf8').replaceAll('\r\n', '\n');
const digest = data => createHash('sha256').update(data).digest('hex');
const args = process.argv.slice(2);
assert(args.length === 0 || (args.length === 1 && ['--download', '--offline'].includes(args[0])),
    'Usage: node scripts/Collect-Sources.mjs [--download|--offline]');
const text = read('licenses/SOURCES.json');
assert(read('licenses/SHA256SUMS').split('\n').includes(digest(text) + '  licenses/SOURCES.json'),
    'Unreviewed source manifest');
const { files, version } = JSON.parse(text);
const appVersion = read('app/build.gradle').match(/^\s*versionName '([^']+)'\s*$/m)?.[1];
assert.equal(version, appVersion, 'Source index must match the app version');
const engine = JSON.parse(read('engine/DEPENDENCIES.json'));
const android = JSON.parse(read('licenses/android/inventory.json'));
const check = (v, k) => assert(v, 'Review source reference for ' + k);
const targets = { android: 59, go: 45, npm: 130, data: 1, engine: 1, runtime: 1 };
const hosts = {
    android: ['dl.google.com', 'repo.maven.apache.org'], go: ['proxy.golang.org'],
    npm: ['registry.npmjs.org'], data: ['raw.githubusercontent.com'],
    engine: ['codeload.github.com'], runtime: ['go.dev']
};
const extension = { android: '.jar', go: '.zip', npm: '.tgz', data: '.dat', engine: '.tar.gz', runtime: '.tar.gz' };
const web = new Set();
const numbered = new Map();
for (const [type, count] of Object.entries(targets)) {
    assert.equal(files.filter(f => f.type === type).length, count, type);
}
assert.equal(files.length, 237);
assert.equal(new Set(files.map(x => x.sha256)).size, files.length);
for (const f of files) {
    const url = new URL(f.url);
    check(url.protocol === 'https:' && hosts[f.type].includes(url.hostname) &&
        !url.username && !url.password && !url.port && !url.search && !url.hash, f.name);
    check(/^[0-9a-f]{64}$/.test(f.sha256) && Number.isSafeInteger(f.bytes) && f.bytes > 0, f.name);
    const key = f.type + '/' + f.name;
    check(!numbered.has(key), key);
    numbered.set(key, f);
    if (f.type === 'npm') {
        check(/^https:\/\/github\.com\/[\w.-]+\/[\w.-]+\/tree\/[a-f0-9]{40}$/.test(f.source), key);
        web.add(f.source);
    }
}
for (const c of engine.components.filter(c => c.ecosystem === 'go' || c.ecosystem === 'npm')) {
    check(numbered.has(c.ecosystem + '/' + c.name + '@' + c.version), c.name);
}
for (const c of android.components.filter(c => c.sourceJar)) {
    const f = numbered.get('android/' + c.gav);
    check(f?.sha256 === c.sourceJar.sha256 && f?.url === c.sourceJar.url, c.gav);
}
check(files.find(f => f.type === 'engine').url.endsWith('/' + engine.components[0].revision), 'engine');
check(files.find(f => f.type === 'runtime').url.endsWith('/go' + engine.components[1].version + '.src.tar.gz'), 'go');
assert.equal(web.size, 52, 'Review the web source revisions');
console.log('Index verified:', files.length, 'external inputs and', web.size, 'web source revisions.');
if (!args.length) process.exit(0);

const offline = args[0] === '--offline';
const ensureDirectory = path => {
    const info = lstatSync(path, { throwIfNoEntry: false });
    if (info) assert(info.isDirectory() && !info.isSymbolicLink(), 'Unsafe cache directory');
    else if (!offline) mkdirSync(path);
    else throw Error('Missing local sources. Use --download first.');
};
const out = join(root, 'build', 'sources');
ensureDirectory(join(root, 'build'));
ensureDirectory(out);
for (const type of Object.keys(targets)) ensureDirectory(join(out, type));
const tasks = [...files];
let reused = 0;
async function worker() {
    while (tasks.length) {
        const f = tasks.shift();
        const path = join(out, f.type, f.sha256 + extension[f.type]);
        const info = lstatSync(path, { throwIfNoEntry: false });
        if (info) {
            check(info.isFile() && info.size === f.bytes && digest(readFileSync(path)) === f.sha256, f.name);
            reused++;
            continue;
        }
        check(!offline, f.name);
        const res = await fetch(f.url, { signal: AbortSignal.timeout(90000) });
        check(res.ok && res.url.startsWith('https://'), f.name);
        const chunks = [];
        let size = 0;
        for await (const chunk of res.body) {
            size += chunk.length;
            check(size <= f.bytes, f.name);
            chunks.push(chunk);
        }
        const data = Buffer.concat(chunks);
        check(size === f.bytes && digest(data) === f.sha256, f.name);
        writeFileSync(path, data, { flag: 'wx' });
    }
}
await Promise.all(Array.from({ length: 4 }, worker));
console.log('Verified', files.length, 'files in build/sources (' + reused + ' from disk).');
console.log('This cache is for local review. See docs/SOURCES.md before distributing any files.');
