// SPDX-License-Identifier: GPL-3.0-only
// Verify the reviewed snapshot. This does not inspect a future release APK.
import { createHash } from 'node:crypto';
import { lstatSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import assert from 'node:assert/strict';

const root = fileURLToPath(new URL('../', import.meta.url));
const sha = value => createHash('sha256').update(value).digest('hex');
const read = name => readFileSync(join(root, name), 'utf8').replaceAll('\r\n', '\n');
const list = [
    'LICENSE',
    'THIRD_PARTY_NOTICES.md',
    'engine/DEPENDENCIES.json',
    'engine/THIRD_PARTY.txt',
    'engine/rubik/LICENSE',
    'engine/toggle-selection/LICENSE',
    'licenses/APK-NOTICE.txt',
    'licenses/Apache-2.0.txt',
    'licenses/ORIGINS.md',
    'licenses/SOURCES.json',
    'licenses/android/NOTICES.txt',
    'licenses/android/README.md',
    'licenses/android/inventory.json',
    'licenses/engine/ADDITIONAL-NOTICES.txt',
    'licenses/engine/COMPONENTS.tsv',
    'licenses/engine/MPL-2.0.txt',
    'licenses/gradle/NOTICE.txt',
    'licenses/native/NOTICES.txt',
    'licenses/native/REVIEW.md'
];
const manifest = 'licenses/SHA256SUMS';
const args = process.argv.slice(2);
assert(args.length === 0 || (args.length === 1 && args[0] === '--collect'),
    'Usage: node scripts/Collect-Notices.mjs [--collect]');

const files = new Map([...list, manifest].map(name => [name, read(name)]));
const sums = list.map(name => sha(files.get(name)) + '  ' + name + '\n').join('');
assert.equal(files.get(manifest), sums, 'Notice files changed. Review the texts before updating SHA256SUMS.');
const gradle = read('app/build.gradle');
assert.match(gradle, /^\s*versionName '0\.4\.13-dev'\s*$/m, 'Review notices for this version');
assert.match(gradle, /^\s*versionCode 22\s*$/m, 'Review notices for this version code');
assert.equal(files.get('licenses/APK-NOTICE.txt').split('\n')[0], 'DroidDNS', 'Shared Android and web notice title');
assert.equal(JSON.parse(files.get('licenses/SOURCES.json')).version, '0.4.13-dev', 'Review the source index version');
assert.equal(sha(readFileSync(join(root, 'gradle/wrapper/gradle-wrapper.jar'))),
    '3b8a25775a69158b5ad2b1d17a80a88dc7b40a352a73eb27d06c612a7ce68e98', 'Review wrapper notices');

const engine = JSON.parse(files.get('engine/DEPENDENCIES.json'));
const rows = files.get('licenses/engine/COMPONENTS.tsv').trimEnd().split('\n').slice(1);
const blocks = files.get('engine/THIRD_PARTY.txt').split('='.repeat(72) + '\n').slice(1);
const ids = new Set();
for (const part of blocks) {
    const id = part.split('\n')[0];
    assert.equal(sha(part.slice(part.indexOf('\n\n') + 2).trim()), id, 'Engine notice mismatch');
    ids.add(id);
}
assert.equal(ids.size, 81);
assert.equal(engine.components.length, 178);
assert.equal(rows.length, engine.components.length);
assert.equal(engine.unmatched.length, 0);
for (const [i, component] of engine.components.entries()) {
    const [, name, version, license, references] = rows[i].split('\t');
    assert.equal(name, component.name);
    assert.equal(version, component.version);
    assert(license && component.notices.length && component.notices.every(id => ids.has(id)), name);
    assert.equal(references, component.notices.join(' '), name);
}
for (const source of engine.androidIntegration.sources) {
    assert.equal(sha(read(source.name)), source.sha256LF, source.name);
}
for (const patch of engine.components[0].patches) {
    assert.equal(sha(read('patches/' + patch.name)), patch.sha256, patch.name);
}
const android = JSON.parse(files.get('licenses/android/inventory.json'));
assert.equal(new Set(android.components.map(c => c.gav)).size, 91);
assert.equal(android.components.length, 91);
for (const [type, count] of [['aar', 45], ['jar', 14], ['metadata-only', 32]]) {
    const entries = android.components.filter(c => c.kind === type);
    assert.equal(entries.length, count, type);
    for (const entry of entries) {
        assert.match(entry.pom.sha256, /^[0-9a-f]{64}$/);
        assert.equal(entry.pomLicense, 'Apache-2.0');
        if (type !== 'metadata-only') {
            assert.match(entry.artifact.sha256, /^[0-9a-f]{64}$/);
            assert.match(entry.sourceJar.sha256, /^[0-9a-f]{64}$/);
        }
    }
}
console.log('Verified 178 engine entries, 81 notice blocks and 91 Android entries.');
if (args.length) {
    // Keep the output separate from source inputs and do not overwrite existing files.
    const build = resolve(root, 'build');
    const info = lstatSync(build, { throwIfNoEntry: false });
    if (info) assert(info.isDirectory() && !info.isSymbolicLink(), 'Unsafe build directory');
    else mkdirSync(build);
    const out = join(build, 'notices');
    mkdirSync(out);
    for (const [name, data] of files) {
        const path = join(out, name);
        mkdirSync(dirname(path), { recursive: true });
        writeFileSync(path, data, { flag: 'wx' });
    }
    console.log('Collected ' + files.size + ' files in build/notices.');
}
