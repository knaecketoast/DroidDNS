// Local integration tests for the patched engine built from the same Go tree.
// No ADB, router access, external DNS queries or persistent login credentials.
import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { createHmac, randomBytes } from 'node:crypto';
import { createSocket } from 'node:dgram';
import { Resolver } from 'node:dns/promises';
import { mkdtempSync, rmSync, readFileSync, writeFileSync } from 'node:fs';
import { createServer as createHTTPServer } from 'node:http';
import { connect, createServer } from 'node:net';
import { once } from 'node:events';
import { basename, dirname, join, resolve } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';

const root = join(import.meta.dirname, '..');
const tools = join(root, '.tools');
const exe = join(tools, 'engine-windows.exe');
const work = mkdtempSync(join(tools, 'engine-smoke-'));
// Remove only the new, dedicated fixture directory after the test process exits.
process.once('exit', () => {
    if (dirname(resolve(work)) === resolve(tools) && /^engine-smoke-[A-Za-z0-9]{6}$/.test(basename(work))) {
        rmSync(work, { recursive: true, maxRetries: 3 });
    }
});
const cfg = join(work, 'AdGuardHome.yaml');
const args = ['-w', work, '-c', cfg, '--no-check-update'];
const local = '127.0.0.1';
const secret = () => randomBytes(24).toString('base64url');
const password = secret();
const proofKey = secret();
const basic = (name, value) => 'Basic ' + Buffer.from(name + ':' + value, 'utf8').toString('base64');
const auth = basic('admin', password);
const server = createServer();
server.listen(0, local);
await once(server, 'listening');
const port = server.address().port;
server.close();
await once(server, 'close');
const host = local + ':' + port;
// Isolated upstream fixture. Echo a single IN A question with a 120s TTL
// and count requests, so actual cache hits can be distinguished from DNS success.
let upstreamHits = 0;
const fixture = createSocket('udp4');
fixture.bind(0, local);
await once(fixture, 'listening');
fixture.unref();
fixture.on('message', (message, peer) => {
    let end = 12;
    while (end < message.length && message[end]) end += 1 + message[end];
    if (peer.address !== local || end + 5 > message.length || message.readUInt16BE(end+1) !== 1) return;
    if (message.includes(Buffer.from('cacheprobe'))) upstreamHits++;
    const header = Buffer.from('000081800001000100000000', 'hex');
    header.writeUInt16BE(message.readUInt16BE(0));
    const answer = Buffer.from('c00c00010001000000780004c000024d', 'hex');
    fixture.send(Buffer.concat([header, message.subarray(12, end+5), answer]), peer.port, local);
});
const env = { ...process.env, DROIDDNS_PROOF_KEY: proofKey, DROIDDNS_LISTEN: local + ':8053',
    DROIDDNS_LAN_ADMIN: '0' };
const run = (argv, input, overrides = {}) => spawnSync(exe, argv, {
    cwd: work, windowsHide: true, timeout: 10000, encoding: 'utf8', env: { ...env, ...overrides }, input,
});
function hashPassword(value) {
    const result = run(['--droiddns-hash-stdin'], value + '\n');
    assert.equal(result.status, 0, 'Password helper failed');
    assert.ok(/^\$2a\$10\$[a-zA-Z0-9./]{53}\r?\n$/.test(result.stdout), 'Unexpected helper output');
    return result.stdout.trimEnd();
}
assert.equal(run(['--droiddns-hash-stdin'], 'short\n').status, 2);
assert.equal(run(['--droiddns-hash-stdin'], 'ü'.repeat(36) + '!\n').status, 2);
assert.equal(run(['--update']).status, 1);
const androidYaml = readFileSync(join(root, 'app/src/main/java/io/droiddns/app/Engine.kt'), 'utf8')
    .split('val yaml = """')[1].split('""".trimIndent()')[0].replace(/^ {16}/gm, '')
    .replaceAll('$LOCAL', local).replace('$WEB', host)
    .replace("$" + "{'$'}", '$').replaceAll('9.9.9.9', local + ':' + fixture.address().port);
assert.ok(androidYaml.includes("- name: '$username'") && androidYaml.includes("password: '$hash'"),
    'Android credentials template changed');
function configFor(name, value) {
    const hash = hashPassword(value);
    const yaml = androidYaml.replace('$username', () => name).replace('$hash', () => hash);
    assert.ok(!yaml.includes(value), 'Plaintext password in YAML');
    return yaml;
}
const template = configFor('admin', password);
function validate(yaml, expected, override) {
    writeFileSync(cfg, yaml);
    const result = run([...args, '--check-config'], undefined, override);
    assert.equal(result.status, expected, 'Unexpected --check-config result');
}
validate(template.replace(/dhcp:\s+enabled: false/, 'dhcp: {enabled: true}'), 1);
validate(template.replace(host, '0.0.0.0:8080'), 1);
validate(template.replace('users:', 'users: []\nignored:'), 1);
validate(template, 1, { DROIDDNS_LISTEN: '192.168.10.2:53', DROIDDNS_SUBNET: '192.168.0.0/0' });
validate(template, 1, { DROIDDNS_LISTEN: '192.168.10.2:53', DROIDDNS_SUBNET: '192.168.11.0/24' });
validate(template, 0, { DROIDDNS_LISTEN: '[fd10::2]:53', DROIDDNS_SUBNET: 'fd10::/64' });
validate(template.replace('port: 8053', 'port: 18053'), 0);

async function statusOverVerifiedSocket(authorization) {
    const socket = connect(port, local);
    socket.setTimeout(4000, () => socket.destroy(new Error('API timeout')));
    const nonce = secret();
    try {
        await once(socket, 'connect');
        socket.write('HEAD /droiddns-proof HTTP/1.1\r\nHost: ' + host +
            '\r\nX-DroidDNS-Nonce: ' + nonce + '\r\n\r\n');
        let response = '';
        let verified = false;
        for await (const chunk of socket) {
            response += chunk.toString('latin1');
            if (!verified && response.includes('\r\n\r\n')) {
                assert.match(response, /^HTTP\/1\.1 204 /);
                const expected = createHmac('sha256', proofKey).update(nonce).digest('base64url');
                assert.equal(/^X-DroidDNS-Proof: (\S+)/im.exec(response)?.[1], expected);
                response = '';
                verified = true;
                socket.write('GET /control/status HTTP/1.0\r\nHost: ' + host +
                    '\r\nAuthorization: ' + authorization + '\r\nConnection: close\r\nAccept: application/json\r\n\r\n');
            }
        }
        assert(verified);
        assert.match(response, /^HTTP\/1\.[01] 200 /);
        const status = JSON.parse(response.split('\r\n\r\n')[1]);
        assert.equal(status.version, 'v1.0.2');
        assert.equal(status.dhcp_available, false);
        assert.equal(status.dns_port, 8053);
    } finally { socket.destroy(); }
}

async function queryTCP() {
    const socket = connect(8053, local);
    socket.setTimeout(3000, () => socket.destroy(new Error('TCP DNS timeout')));
    try {
        await once(socket, 'connect');
        socket.write(Buffer.from('0019424201000001000000000000026f6b04746573740000010001', 'hex'));
        let response = Buffer.alloc(0);
        for await (const data of socket) {
            response = Buffer.concat([response, data]);
            if (response.length < 2 || response.length < response.readUInt16BE() + 2) continue;
            assert.equal(response.readUInt16BE(2), 0x4242);
            assert.equal(response.readUInt16BE(8), 1);
            assert.equal(response.subarray(-4).toString('hex'), 'c000022a');
            return;
        }
        assert.fail('Missing DNS TCP answer');
    } finally { socket.destroy(); }
}

let child;
async function launch(authorization = auth) {
    child = spawn(exe, args, { cwd: work, env, windowsHide: true, stdio: ['pipe', 'pipe', 'pipe'] });
    child.stdout.resume();
    child.stderr.resume();
    for (let attempt = 0; ; attempt++) {
        assert.equal(child.exitCode, null, 'Engine unexpectedly exited');
        try { await statusOverVerifiedSocket(authorization); break; }
        catch (e) {
            if (e.code !== 'ECONNREFUSED' || attempt >= 60) throw e;
            await sleep(100);
        }
    }
}
async function terminate() {
    if (child.exitCode === null && child.signalCode === null) {
        const closed = once(child, 'close');
        child.kill();
        await closed;
    }
}

// Use a single loopback download. After the first GET the list cannot be
// fetched again, so a successful restart must use AGH's persisted copy.
async function checkFilterList(request, resolver) {
    const hostsName = 'hosts-filter.test';
    const adblockName = 'child.ads-filter.test';
    const allowed = 'safe-ads-filter.test';
    const list = '0.0.0.0 ' + hostsName + '\n||ads-filter.test^\n';
    let downloads = 0;
    const source = createHTTPServer((req, res) => {
        if (req.socket.remoteAddress !== local || req.method !== 'GET' || req.url !== '/rules.txt') {
            res.writeHead(404).end();
            return;
        }
        if (++downloads > 1) {
            res.writeHead(503).end();
            return;
        }
        res.writeHead(200, { 'content-type': 'text/plain; charset=utf-8', connection: 'close' }).end(list);
    });
    source.listen(0, local);
    await once(source, 'listening');
    const url = 'http://' + local + ':' + source.address().port + '/rules.txt';
    const entry = { name: 'Offline filter fixture', url, whitelist: false };
    const status = async () => {
        const reply = await request('/control/filtering/status');
        assert.equal(reply.status, 200);
        const { filters } = await reply.json();
        // AGH serializes an empty list as null after its final entry is removed.
        assert.ok(filters === null || Array.isArray(filters));
        return filters?.find(f => f.url === url);
    };
    async function checkRules(id) {
        for (const name of [hostsName, adblockName]) {
            // AGH reloads lists asynchronously. Check the actual rule's list
            // ID first, then verify the DNS response independently.
            for (let attempt = 0; ; attempt++) {
                const reply = await request('/control/filtering/check_host?name=' + name);
                assert.equal(reply.status, 200);
                const rules = (await reply.json()).rules ?? [];
                if (id === undefined ? !rules.length : rules.some(r => r.filter_list_id === id)) break;
                assert.ok(attempt < 30, 'Filter reload timeout for ' + name);
                await sleep(100);
            }
            assert.deepEqual(await resolver.resolve4(name), [id === undefined ? '192.0.2.77' : '0.0.0.0']);
        }
        assert.deepEqual(await resolver.resolve4(allowed), ['192.0.2.77']);
    }
    try {
        await checkRules();
        assert.equal((await request('/control/filtering/add_url', entry)).status, 200);
        assert.equal(downloads, 1);
        const added = await status();
        assert.ok(added?.enabled && added.name === entry.name && added.rules_count === 2);
        assert.ok(added.id != null);
        await checkRules(added.id);
        await terminate();
        await launch();
        const restored = await status();
        assert.ok(restored?.enabled && restored.id === added.id && restored.rules_count === 2);
        await checkRules(added.id);
        assert.equal(downloads, 1);
        assert.equal((await request('/control/filtering/remove_url', { url, whitelist: false })).status, 200);
        assert.equal(await status(), undefined);
        await checkRules();
    } finally {
        source.close();
        source.closeAllConnections();
    }
}

try {
    await launch();
    const request = (path, body, login = true, cookie) => fetch('http://' + host + path, {
        method: body === undefined ? 'GET' : 'POST',
        headers: { ...(login && { authorization: auth }), ...(cookie && { cookie }),
            'content-type': 'application/json', connection: 'close' },
        redirect: 'manual', body: JSON.stringify(body), signal: AbortSignal.timeout(3000),
    });
    async function checkWebLogin(name, value) {
        const login = await request('/control/login', { name, password: value }, false);
        assert.equal(login.status, 200);
        const cookie = login.headers.get('set-cookie')?.split(';', 1)[0];
        assert.ok(/^agh_session=[a-f0-9]+$/.test(cookie), 'Missing AGH session');
        const sessionGet = path => request(path, undefined, false, cookie);
        const profile = await sessionGet('/control/profile');
        assert.equal(profile.status, 200);
        assert.equal((await profile.json()).name, name);
        assert.equal((await sessionGet('/control/logout')).status, 302);
        assert.equal((await sessionGet('/control/profile')).status, 401);
    }
    assert.equal((await request('/control/status', undefined, false)).status, 401);
    assert.equal((await request('/login.html', undefined, false)).status, 200);
    await checkWebLogin('admin', password);
    assert.equal((await request('/control/version.json', {})).status, 200);
    assert.equal((await request('/control/version.json', {}).then(r => r.json())).disabled, true);
    for (const path of ['/control/dhcp/set_config', '/control/update']) {
        assert([404, 405].includes((await request(path, {})).status), path);
    }
    for (const acl of [[], ['192.168.0.1/0'], ['::/0'], ['2001:db8::1']]) {
        assert.equal((await request('/control/access/set', { allowed_clients: acl })).status, 400);
    }
    const resolver = new Resolver({ timeout: 1500, tries: 1 });
    resolver.setServers([local + ':8053']);
    assert.deepEqual(await resolver.resolve4('ok.test'), ['192.0.2.42']);
    assert.deepEqual(await resolver.resolve4('blocked.test'), ['0.0.0.0']);
    await queryTCP();
    assert.deepEqual(await resolver.resolve4('cacheprobe.test'), ['192.0.2.77']);
    assert.equal(upstreamHits, 1);
    assert.deepEqual(await resolver.resolve4('cacheprobe.test'), ['192.0.2.77']);
    assert.equal(upstreamHits, 1);
    assert.equal((await request('/control/cache_clear', {})).status, 200);
    assert.deepEqual(await resolver.resolve4('cacheprobe.test'), ['192.0.2.77']);
    assert.equal(upstreamHits, 2);
    assert.equal((await request('/control/rewrite/add', {
        domain: 'rewrite.test', answer: '192.0.2.17', enabled: true,
    })).status, 200);
    assert.deepEqual(await resolver.resolve4('rewrite.test'), ['192.0.2.17']);
    assert.equal((await request('/control/clients/add', {
        name: 'testclient', ids: ['192.168.10.77'], use_global_settings: true, use_global_blocked_services: true,
    })).status, 200);
    const rules = await request('/control/filtering/status').then(r => r.json());
    assert.equal((await request('/control/filtering/set_rules', {
        rules: [...rules.user_rules, '||new-rule.test^'],
    })).status, 200);
    assert.equal((await request('/control/stats')).status, 200);
    await checkFilterList(request, resolver);
    assert.deepEqual(await resolver.resolve4('rewrite.test'), ['192.0.2.17']);
    assert.deepEqual(await resolver.resolve4('new-rule.test'), ['0.0.0.0']);
    const clients = await request('/control/clients').then(r => r.json());
    assert(clients.clients.some(c => c.name === 'testclient'));
    fixture.close();
    await assert.rejects(resolver.resolve4('outage.test'), e => ['ESERVFAIL', 'ETIMEOUT'].includes(e.code));
    assert.deepEqual(await resolver.resolve4('ok.test'), ['192.0.2.42']);
    await terminate();

    // Test a second Android template with a single custom account. The same
    // UTF-8 bytes must work through stdin, Basic auth and the web login API.
    const name = 'Lab.Operator_7-qa';
    const chosen = secret() + " äÖü: #!$&'[]\\\"";
    validate(configFor(name, chosen), 0);
    await launch(basic(name, chosen));
    assert.equal((await request('/control/status')).status, 401, 'Previous admin still accepted');
    assert.equal((await request('/control/login', { name, password: chosen.replace(' ', '') }, false)).status, 403);
    await checkWebLogin(name, chosen);
    assert.ok(!readFileSync(cfg, 'utf8').includes(chosen), 'Plaintext password persisted');
    console.log('PASS host: bcrypt, config, loopback auth, admin and custom UTF-8 web login, logout, web UI, ACL, DHCP, update, DNS UDP/TCP, local hosts/Adblock list add, restart and removal, cache, rewrites, clients, crash, restart, upstream outage');
} finally {
    await terminate();
}
