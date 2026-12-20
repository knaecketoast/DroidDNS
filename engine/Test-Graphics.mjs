// SPDX-License-Identifier: GPL-3.0-only
// Inspect the executable itself. Hiding an icon in the DOM is insufficient.
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join, resolve } from 'node:path';

const root = resolve(import.meta.dirname, '..');
const upstream = join(root, 'vendor/AdGuardHome');
const read = name => readFileSync(join(upstream, name));
const binary = readFileSync(process.argv[2]);
const original = read('internal/filtering/servicelist.go').toString();
const overlay = readFileSync(join(root, '.tools/engine-port53/servicelist.go'), 'utf8');
const icon = /^\tIconSVG: \[\]byte\(("<svg[^\r\n]+<\/svg>")\),$/gm;
const badge = /^\tIconSVG: \[\]byte\(`(<svg[^\r\n]+<\/svg>)`\),$/gm;
const originals = [...original.matchAll(icon)].map(m => JSON.parse(m[1]));
const replacements = [...overlay.matchAll(badge)].map(m => m[1]);
assert.equal(originals.length, 142);
assert.equal(replacements.length, originals.length);
assert(original.replace(icon, '') === overlay.slice(overlay.indexOf('\n') + 1).replace(badge, ''),
    'Service names, identifiers, groups or filtering rules changed');
for (const svg of originals) assert(!binary.includes(svg), 'Upstream service graphic still embedded');
for (const svg of replacements) {
    assert(/<text [^>]+>[A-Z0-9]{2}<\/text><\/svg>$/.test(svg));
    assert(binary.includes(svg), 'Missing neutral service badge');
}

const ui = 'client_v2/src/common/ui/';
const symbols = read(ui + 'Icons/Icons.tsx').toString();
const graphics = [read(ui + 'Sidebar/Logo.tsx').toString()];
for (const id of ['windows', 'mac', 'android', 'ios']) {
    const block = symbols.split('<symbol id="' + id + '"')[1];
    assert(block, 'Missing upstream symbol ' + id);
    graphics.push(block.split('</symbol>')[0]);
}
for (const svg of graphics) {
    const paths = [...svg.matchAll(/\bd="([^"]+)"/g)];
    assert(paths.length > 0, 'Review upstream brand graphics');
    for (const [, path] of paths) assert(!binary.includes(path), 'Original mark in bundled JavaScript');
}
for (const file of ['public/assets/favicon.ico', 'public/assets/favicon.svg',
    'public/assets/apple-touch-icon.png', 'src/img/router.svg']) {
    assert(!binary.includes(read('client_v2/' + file)), 'Original asset still embedded: ' + file);
}
const files = readdirSync(join(upstream, 'build/static'), { recursive: true, withFileTypes: true })
    .filter(file => file.isFile());
for (const file of files) {
    assert(binary.includes(readFileSync(join(file.parentPath, file.name))), 'Missing web asset: ' + file.name);
}
console.log(`Verified ${files.length} web assets, 142 service badges, unchanged records and no original logo matches.`);
