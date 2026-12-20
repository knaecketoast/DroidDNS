import assert from 'node:assert/strict'
import { isIP } from 'node:net'
import tls from 'node:tls'

const [host, pin] = process.argv.slice(2)
const family = isIP(host)
assert.ok((family === 4 && /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(host))
  || (family === 6 && /^f[cd]/i.test(host)), 'Select the private IP shown on the device')
assert.ok(/^([A-F0-9]{2}:){31}[A-F0-9]{2}$/.test(pin || ''), 'Copy the SHA-256 pin from DroidDNS')
const authority = (family === 6 ? '[' + host + ']' : host) + ':8443'

async function request(path, expected, target = authority, extra = '') {
  const socket = tls.connect({
    host, port: 8443, minVersion: 'TLSv1.2', ALPNProtocols: ['http/1.1'],
    // The device generates a self-signed leaf. Pin it before sending any bytes.
    rejectUnauthorized: false
  })
  socket.setTimeout(5000, () => socket.destroy(Error('TLS timeout')))
  try {
    await new Promise((resolve, reject) => {
      socket.once('error', reject)
      socket.once('secureConnect', resolve)
    })
    const cert = socket.getPeerX509Certificate()
    assert.equal(cert.fingerprint256, pin, 'Wrong leaf certificate')
    assert.ok(cert.checkIP(host), 'IP missing from SAN')
    assert.ok(Date.parse(cert.validFrom) <= Date.now() && Date.now() < Date.parse(cert.validTo))
    socket.write('GET ' + path + ' HTTP/1.1\r\nHost: ' + target + '\r\n' + extra + 'Connection: close\r\n\r\n')
    let response = ''
    for await (const chunk of socket) {
      response += chunk.toString('latin1')
      assert.ok(response.length <= 1_048_576)
    }
    const status = Number(response.match(/^HTTP\/1\.1 (\d{3}) /)?.[1])
    assert.equal(status, expected, 'Unexpected HTTP status for ' + path)
    if (path.startsWith('/login.html') && status === 200) assert.match(response, /<html\b/i)
    if (path.startsWith('/assets/licenses-')) {
      const language = path.endsWith('de.html') ? 'de' : 'en'
      assert.ok(response.includes('<html lang="' + language + '">'))
      assert.ok(response.includes(language === 'de' ? 'Lizenzen und Urheberrechte' : 'Licenses and copyright'))
      for (const token of ['DroidDNS contributors', 'AdGuard Home v1.0.2', 'GNU GENERAL PUBLIC LICENSE',
        'Apache License', 'Mozilla Public License Version 2.0', 'SIL OPEN FONT LICENSE', 'UNICODE LICENSE V3']) {
        assert.ok(response.includes(token), 'Missing license text')
      }
      assert.ok(!/<script\b/i.test(response))
    }
    console.log(path, status, socket.getProtocol() ?? 'pin OK')
    if (status === 302) {
      const location = response.split('\r\n\r\n', 1)[0].match(/\r\nLocation: ([^\r\n]+)/i)?.[1]
      assert.ok(location, 'Missing login redirect')
      const url = new URL(location, 'https://' + authority + '/')
      assert.equal(url.origin, 'https://' + authority)
      assert.ok(!url.username && !url.password && !url.hash)
      assert.equal(url.pathname, '/login.html')
      assert.match(url.search, /^(?:\?lang=(de|en))?$/)
      return url.pathname + url.search
    }
  } finally { socket.destroy() }
}
try {
  const login = await request('/', 302)
  if (login !== '/login.html') assert.equal(await request('/login.html', 302), login)
  await request(login, 200)
  await request('/assets/licenses-de.html', 200)
  await request('/assets/licenses-en.html', 200)
  await request('/control/status', 401)
  await request('/control/status', 403, authority, 'Origin: https://untrusted.invalid\r\n')
  await request('/control/status', 403, 'untrusted.invalid:8443')
  await request('/droiddns-proof', 404)
  await request('/control/install/get_addresses', 404)
} catch (error) {
  // Avoid including host addresses, redirect targets or certificate details in reports.
  const code = /^E[A-Z_]{1,28}$/.test(error.code ?? '') ? error.code : 'CHECK_FAILED'
  console.error('HTTPS verification failed', code)
  process.exitCode = 1
}
