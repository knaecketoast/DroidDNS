// Recreate the dependency and license inventory after the all-ABI build.
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const engine = import.meta.dirname;
const root = join(engine, '..');
const tools = join(root, '.tools');
const upstream = join(root, 'vendor', 'AdGuardHome');
const client = join(upstream, 'client_v2');
const notices = new Map();
const components = [];
const digest = value => createHash('sha256').update(value).digest('hex');
function collect(component, directory) {
    const files = existsSync(directory) ? readdirSync(directory, { withFileTypes: true })
        .filter(f => f.isFile() && /^(licen[cs]e|copying|notice|patents)([.-][\w.-]+)?$/i.test(f.name))
        .map(f => f.name).sort() : [];
    component.notices = [];
    for (const file of files) {
        const text = readFileSync(join(directory, file), 'utf8')
            .replace(/\r\n/g, '\n').replace(/[ \t]+$/gm, '').trim();
        const id = digest(text);
        component.notices.push(id);
        if (!notices.has(id)) notices.set(id, { text, sources: [] });
        notices.get(id).sources.push(component.name + '@' + component.version + '  ' + file);
    }
    components.push(component);
}
collect({ name: 'github.com/AdguardTeam/AdGuardHome', version: 'v1.0.2',
    revision: execFileSync('git', ['rev-parse', 'HEAD'], { cwd: upstream, encoding: 'utf8' }).trim(),
    license: 'GPL-3.0', patches: ['adguardhome-v1.0.2.patch', 'adguardhome-v1.0.2-dependencies.patch', 'adguardhome-v1.0.2-lan.patch']
        .map(name => ({ name, sha256: digest(readFileSync(join(root, 'patches', name))) })) }, upstream);
collect({ name: 'go', version: '1.27.5', license: 'BSD-3-Clause' }, join(tools, 'go'));
collect({ name: 'Rubik', version: '2.101', license: 'OFL-1.1',
    licenseSource: 'https://github.com/google/fonts/blob/096e136d61e4e0cf9aff11d38eb2cc73c07381b1/ofl/rubik/OFL.txt' },
    join(engine, 'rubik'));
const dependencies = new Set();
const binaries = [];
for (const abi of ['arm64-v8a', 'armeabi-v7a', 'x86_64']) {
    const bin = join(engine, 'libs', abi, 'libadguardhome.so');
    const info = execFileSync(join(tools, 'go', 'bin', 'go.exe'), ['version', '-m', bin], {encoding: 'utf8'});
    binaries.push({ abi, sha256: digest(readFileSync(bin)),
        bindSha256: digest(readFileSync(join(engine, 'libs', abi, 'libdgbind.so'))) });
    for (const line of info.split(/\r?\n/)) {
        if (line.startsWith('\tdep\t')) dependencies.add(line.trim());
    }
}
for (const line of [...dependencies].sort()) {
    let [, name, version, integrity] = line.split('\t');
    if (name === 'github.com/AdguardTeam/dnsproxy' && !integrity) {
        const sum = readFileSync(join(upstream, 'go.sum'), 'utf8').split(/\r?\n/)
            .find(row => row.startsWith(name + ' ' + version + ' h1:'));
        if (!sum || version !== 'v0.87.0') throw Error('Review dnsproxy source');
        integrity = sum.split(' ')[2]; // Upstream, before the local Go overlay below.
    }
    const escaped = (name + '@' + version).replace(/[A-Z]/g, c => '!' + c.toLowerCase());
    collect({ ecosystem: 'go', name, version, integrity }, join(tools, 'gopath', 'pkg', 'mod', escaped));
}
const lock = JSON.parse(readFileSync(join(client, 'package-lock.json'), 'utf8'));
for (const [location, pkg] of Object.entries(lock.packages)) {
    if (!location || pkg.dev || pkg.devOptional) continue;
    const name = location.split('node_modules/').pop();
    const component = { ecosystem: 'npm', name, version: pkg.version, integrity: pkg.integrity, license: pkg.license };
    if (name === 'toggle-selection' && pkg.version === '1.0.6') {
        // The MIT package predates the addition of LICENSE to its upstream repo.
        component.licenseSource = 'https://github.com/sudodoki/toggle-selection/blob/538dc4e9de40b8aee41f1e9066a4c5de3f4adc0a/LICENSE';
        collect(component, join(engine, 'toggle-selection'));
    } else {
        collect(component, join(client, location));
    }
}
const unmatched = components.filter(c => !c.notices.length).map(c => c.name);
const androidIntegration = {
    upstreamDnsproxyZipSHA256: '9f3a80e40a5fc34ab50f855741258c93deca3120595580f8f93f334ef0d31f1e',
    sources: ['engine/port53/target.go', 'engine/port53/proxy_android.go', 'engine/port53/bind_android.go',
        'engine/port53/session.go', 'engine/language/language.go', 'engine/language/open_linux.go',
        'engine/language/build-web.mjs', 'engine/language/web-loader.cjs',
        'scripts/Build-Engine.ps1', 'root-helper/bind53.c', 'scripts/Build-BindHelper.ps1']
        .map(name => ({ name, sha256LF: digest(readFileSync(join(root, name), 'utf8').replace(/\r\n/g, '\n')) })),
};
writeFileSync(join(engine, 'DEPENDENCIES.json'), JSON.stringify({ binaries, androidIntegration, components, unmatched }, null, 2) + '\n');
const lines = ['DroidDNS | AdGuard Home dependency notices', '',
    'Go module roots and production npm packages, including transitive dependencies.',
    'See DEPENDENCIES.json for component versions, digests and unresolved attributions.', ''];
for (const [id, entry] of notices) {
    lines.push('='.repeat(72), id, ...entry.sources, '', entry.text, '');
}
writeFileSync(join(engine, 'THIRD_PARTY.txt'), lines.join('\n'));
console.log({ components: components.length, uniqueNotices: notices.size, unmatched });
