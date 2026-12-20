package io.droiddns.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.system.Os
import android.system.OsConstants
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/** Blocking adapter. The foreground service owns start/stop and health checks. */
class Engine(context: Context) {
    private val app = context.applicationContext
    private val executable = File(app.applicationInfo.nativeLibraryDir, "libadguardhome.so")
    private val dir = File(app.noBackupFilesDir, "engine")
    private val config = File(dir, "AdGuardHome.yaml")
    private val credential = AtomicFile(File(dir, "admin.gcm"))
    private val pendingLogin = File(dir, "login.pending")

    private class Instance(val process: Process, val proofKey: String) {
        @Volatile var failure = ""
        @Volatile var bindStage = BindStage.PENDING
        val acknowledgments = java.util.concurrent.LinkedBlockingQueue<String>(2)
    }

    private companion object {
        const val KEY_ALIAS = "io.droiddns.app.admin.v1"
        const val LOCAL = "127.0.0.1"
        const val WEB = "127.0.0.1:8080"
        const val BASE64URL = Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING
        val lock = Any()
        val random = SecureRandom()
        @Volatile var running: Instance? = null
    }

    fun start(host: String, subnet: String, port: Int, lanAdmin: Boolean = false,
              bindInterface: String? = null, autoResume: Boolean = false,
              language: String? = null) = synchronized(lock) {
        check(!isAlive()) { "ENGINE_ALREADY_RUNNING" }
        require(port == 53 || port == 8053) { "DNS_PORT" }
        require(!lanAdmin || host != LOCAL) { "LAN_ADDRESS_REQUIRED" }
        require(!autoResume || port == 53 && bindInterface != null) { "WIFI_UNVERIFIED" }
        check(executable.canExecute()) { "ENGINE_ABI" }
        check(dir.isDirectory || dir.mkdirs()) { "ENGINE_STORAGE" }
        val access = login()
        if (bindInterface != null) {
            check(port == 53 && !access.legacy && host != LOCAL &&
                File(app.applicationInfo.nativeLibraryDir, "libdgbind.so").canExecute()) { "BIND_UNAVAILABLE" }
        }
        val username = access.username
        if (!AtomicFile(config).present()) {
            val hash = bcrypt(access.secret)
            // Only the initial template is written here. AGH owns all subsequent
            // writes. The network fields are replaced after YAML decoding in Go.
            val yaml = """
                schema_version: 35
                http:
                  address: '$WEB'
                users:
                  - name: '$username'
                    password: '$hash'
                dns:
                  bind_hosts: ['$LOCAL']
                  port: 8053
                  allowed_clients: ['$LOCAL/32']
                  upstream_dns: ['9.9.9.9']
                  bootstrap_dns: ['9.9.9.9']
                  use_private_ptr_resolvers: false
                  hostsfile_enabled: false
                  ratelimit: 20
                dhcp:
                  enabled: false
                clients:
                  runtime_sources: {whois: false, arp: false, rdns: false, dhcp: false, hosts: false}
                querylog: {enabled: false, file_enabled: false}
                filters: []
                user_rules:
                  - '||blocked.test^'
                  - '||ok.test^${'$'}dnsrewrite=NOERROR;A;192.0.2.42'
            """.trimIndent() + "\n"
            AtomicFile(config).save(yaml.toByteArray())
        }
        val listen = verifyNetwork(host, subnet, port)
        val key = randomString()
        val process = ProcessBuilder(
            executable.absolutePath, "-w", dir.absolutePath, "-c", config.absolutePath, "--no-check-update"
        ).directory(dir).redirectErrorStream(true).apply {
            environment().remove("DROIDDNS_LANGUAGE")
            if (language != null) {
                require(language == "de" || language == "en")
                environment()["DROIDDNS_LANGUAGE"] = language
            }
            environment().remove("DROIDDNS_BIND_IFACE")
            environment().remove("DROIDDNS_RESUME")
            if (autoResume) environment()["DROIDDNS_RESUME"] = "1"
            if (bindInterface != null) environment()["DROIDDNS_BIND_IFACE"] = bindInterface
            environment()["DROIDDNS_LISTEN"] = listen
            environment()["DROIDDNS_SUBNET"] = subnet
            environment()["DROIDDNS_PROOF_KEY"] = key
            environment()["DROIDDNS_LAN_ADMIN"] = if (lanAdmin) "1" else "0"
        }.start()
        val instance = Instance(process, key)
        running = instance
        // Keep stdin open. The Android engine shuts itself down on parent EOF.
        thread(name = "AGH-output", isDaemon = true) {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (bindInterface != null) instance.bindStage = instance.bindStage.next(line)
                        if (autoResume && (line == "DROIDDNS_PAUSED" || line == "DROIDDNS_RESUMED")) {
                            if (!instance.acknowledgments.offer(line)) process.destroyForcibly()
                        }
                        val category = when {
                            "address already in use" in line -> "EADDRINUSE"
                            "cannot assign requested address" in line -> "EADDRNOTAVAIL"
                            "permission denied" in line -> "EACCES"
                            "operation not permitted" in line -> "EPERM"
                            "failed to parse configuration" in line -> "CONFIG"
                            "CANNOT LINK EXECUTABLE" in line -> "LINKER"
                            "panic:" in line -> "PANIC"
                            "fatal error" in line -> "FATAL"
                            else -> null
                        }
                        if (category != null && instance.failure.isEmpty()) instance.failure = category
                    }
                }
            }
        }
        Unit
    }

    @Suppress("DEPRECATION")
    private fun verifyNetwork(host: String, subnet: String, port: Int): String {
        if (host == LOCAL) {
            require(subnet == "$LOCAL/32") { "LOOPBACK_CIDR" }
            return "$LOCAL:$port"
        }
        val family = if (':' in host) OsConstants.AF_INET6 else OsConstants.AF_INET
        val address = requireNotNull(Os.inet_pton(family, host)) { "DNS_IP" }
        require(address.isSiteLocalAddress || (address is Inet6Address &&
            (address.address[0].toInt() and 0xfe) == 0xfc)) { "DNS_NOT_PRIVATE" }
        val prefix = requireNotNull(subnet.substringAfter('/').toIntOrNull()) { "DNS_CIDR" }
        // Go additionally checks CIDR containment, family and private ranges.
        val cm = app.getSystemService(ConnectivityManager::class.java)!!
        check(cm.allNetworks.any { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@any false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
                cm.getLinkProperties(network)?.linkAddresses?.any {
                    it.address == address && prefix >= it.prefixLength
                } == true
        }) { "DNS_NETWORK_CHANGED" }
        return if (address is Inet6Address) "[$host]:$port" else "$host:$port"
    }

    fun stop() = synchronized(lock) {
        val process = running?.process ?: return@synchronized
        runCatching { process.outputStream.close() }
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            check(process.waitFor(2, TimeUnit.SECONDS)) { "ENGINE_STOP_TIMEOUT" }
        }
        running = null
    }

    fun isAlive(): Boolean = running?.process?.isAlive == true
    internal fun bindStage(): BindStage = running?.bindStage ?: BindStage.FAILED

    // Called only on the serial service worker. Never trust a stale or missing ACK.
    internal fun pauseTraffic(pause: Boolean) {
        val instance = checkNotNull(running) { "RESUME_FAILED" }
        val expected = if (pause) "DROIDDNS_PAUSED" else "DROIDDNS_RESUMED"
        val stage = if (pause) "PAUSE" else "RESUME"
        var outcome = "STATE"
        val success = runCatching {
            check(instance.process.isAlive && instance.bindStage == BindStage.OK)
            check(instance.acknowledgments.isEmpty())
            outcome = "PIPE"
            instance.process.outputStream.apply {
                write(if (pause) 'P'.code else 'R'.code)
                flush()
            }
            outcome = "TIMEOUT"
            val reply = instance.acknowledgments.poll(2500, TimeUnit.MILLISECONDS)
            if (reply != null) outcome = "INVALID"
            reply == expected && running === instance && instance.process.isAlive
        }.getOrDefault(false)
        if (!success) {
            if (!instance.process.isAlive) outcome = "EXIT_" + instance.process.exitValue()
            instance.process.destroyForcibly()
            error("WIFI_${stage}_$outcome")
        }
    }

    fun diagnostic(): String {
        val instance = running ?: return "STOPPED"
        if (instance.process.isAlive) return "PROCESS_ALIVE"
        return "EXIT_${instance.process.exitValue()} ${instance.failure}".trim()
    }

    private fun randomString() = Base64.encodeToString(ByteArray(24).also(random::nextBytes), BASE64URL)

    // Both checks also cover Android's legacy AtomicFile backup on API 26+.
    private fun AtomicFile.present(): Boolean = try {
        openRead().use { true }
    } catch (_: java.io.FileNotFoundException) {
        baseFile.exists() || File(baseFile.path + ".bak").exists()
    }

    internal fun needsSetup() = synchronized(lock) {
        recoverLogin()
        !credential.present() && !AtomicFile(config).present()
    }

    /** Existing installs keep their credentials, configuration and filter lists. */
    internal fun login(): WebLogin = synchronized(lock) {
        recoverLogin()
        decodeLogin(credential.readFully())
    }

    private fun decodeLogin(saved: ByteArray): WebLogin {
        check(saved.size in 47..134) { "ENGINE_CREDENTIAL" }
        val plain = decrypt(saved)
        return try { CredentialPolicy.decode(plain) } finally { plain.fill(0) }
    }

    private fun decrypt(saved: ByteArray): ByteArray {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = checkNotNull(store.getKey(KEY_ALIAS, null) as? SecretKey) { "ENGINE_CREDENTIAL" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, existing, GCMParameterSpec(128, saved, 0, 12))
        return cipher.doFinal(saved, 12, saved.size - 12)
    }

    internal fun provision(username: String, secret: String) = synchronized(lock) {
        check(!isAlive() && needsSetup()) { "ALREADY_CONFIGURED" }
        check(dir.isDirectory || dir.mkdirs()) { "ENGINE_STORAGE" }
        credential.save(encrypt(CredentialPolicy.encode(username, secret)))
        val stored = login()
        check(stored.username == username && stored.secret == secret && !stored.legacy) { "ENGINE_STORAGE" }
        Unit
    }

    private fun encrypt(plain: ByteArray): ByteArray = try {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val previous = store.getKey(KEY_ALIAS, null) as? SecretKey
        val key = previous ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(
                KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
        cipher.init(Cipher.ENCRYPT_MODE, key)
        check(cipher.iv.size == 12) { "ENGINE_IV" }
        cipher.iv + cipher.doFinal(plain)
    } finally { plain.fill(0) }

    /** Publish the authenticated recovery record before touching either live file.
     * The engine cannot restart until both files and session revocation agree. */
    internal fun replaceLegacyLogin(username: String, secret: String) = synchronized(lock) {
        check(!isAlive() && login().legacy) { "NOT_LEGACY" }
        val current = credential.readFully()
        check(decodeLogin(current).legacy) { "NOT_LEGACY" }
        val original = AtomicFile(config).readFully()
        val next = encrypt(CredentialPolicy.encode(username, secret))
        val hash = bcrypt(secret)
        val updated = LoginMigration.replace(original, username, hash)
        val record = encrypt(digest(current) + digest(original) + digest(updated) + hash.toByteArray() + next)
        val temp = File(dir, "login.pending.tmp")
        temp.outputStream().use { out -> out.write(record); out.fd.sync() }
        Os.rename(temp.path, pendingLogin.path)
        syncDirectory(dir)
        recoverLogin()
        val stored = login()
        check(stored.username == username && stored.secret == secret && !stored.legacy) { "ENGINE_STORAGE" }
        Unit
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun syncDirectory(directory: File) {
        val fd = Os.open(directory.path, OsConstants.O_RDONLY, 0)
        try { Os.fsync(fd) } finally { Os.close(fd) }
    }

    /** Idempotent roll-forward under the same lock as start, stop and login. */
    private fun recoverLogin() {
        if (!pendingLogin.exists()) return
        check(!isAlive() && pendingLogin.length() in 231L..318L) { "LOGIN_PENDING" }
        // Three SHA-256 digests, a 60-byte bcrypt hash, then the new GCM credential.
        val record = decrypt(pendingLogin.readBytes())
        val next = record.copyOfRange(156, record.size)
        val access = decodeLogin(next)
        check(!access.legacy) { "LOGIN_PENDING" }
        val old = credential.readFully()
        check(old.contentEquals(next) || digest(old).contentEquals(record.copyOfRange(0, 32))) { "LOGIN_CHANGED" }
        val yaml = AtomicFile(config)
        val current = yaml.readFully()
        val target = record.copyOfRange(64, 96)
        val updated = if (digest(current).contentEquals(target)) current else {
            check(digest(current).contentEquals(record.copyOfRange(32, 64))) { "LOGIN_CONFIG_CHANGED" }
            val hash = record.decodeToString(96, 156)
            LoginMigration.replace(current, access.username, hash).also {
                check(digest(it).contentEquals(target)) { "LOGIN_CONFIG_CHANGED" }
            }
        }
        val sessions = File(dir, "data/sessions.db")
        if (sessions.exists()) {
            check(sessions.isFile && sessions.delete()) { "LOGIN_SESSIONS" }
            syncDirectory(checkNotNull(sessions.parentFile))
        }
        if (current !== updated) yaml.save(updated)
        if (!old.contentEquals(next)) credential.save(next)
        syncDirectory(dir)
        check(pendingLogin.delete()) { "LOGIN_PENDING" }
        syncDirectory(dir)
    }

    private fun AtomicFile.save(bytes: ByteArray) {
        val output = startWrite()
        try {
            output.write(bytes)
            finishWrite(output)
        } catch (e: Throwable) {
            failWrite(output)
            throw e
        }
        check(readFully().contentEquals(bytes)) { "ENGINE_STORAGE" }
    }

    private fun bcrypt(password: String): String {
        val helper = ProcessBuilder(executable.absolutePath, "--droiddns-hash-stdin")
            .directory(dir).redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).start()
        try {
            helper.outputStream.use { it.write((password + "\n").toByteArray()) }
            check(helper.waitFor(15, TimeUnit.SECONDS) && helper.exitValue() == 0) { "BCRYPT_FAILED" }
            val result = helper.inputStream.bufferedReader().use { it.readLine() }.orEmpty()
            check(result.length == 60 && result.startsWith("\$2a\$10\$") && '\'' !in result) { "BCRYPT_FORMAT" }
            return result
        } finally {
            if (helper.isAlive) helper.destroyForcibly()
        }
    }

    /** Same-socket proof prevents sending the password to a different local app
     * that acquired the port. No proxy, redirects, cookies or HTTP retries. */
    fun api(path: String): JSONObject {
        require(path.matches(Regex("/control/[a-zA-Z0-9_/-]+"))) { "API_PATH" }
        val owner = checkNotNull(running) { "ENGINE_STOPPED" }
        check(owner.process.isAlive) { diagnostic() }
        val access = login()
        return Socket(Proxy.NO_PROXY).use { socket ->
            socket.soTimeout = 3500
            socket.connect(InetSocketAddress(LOCAL, 8080), 1200)
            val output = socket.getOutputStream()
            val input = socket.getInputStream().buffered()
            val nonce = randomString()
            output.write(("HEAD /droiddns-proof HTTP/1.1\r\nHost: $WEB\r\n" +
                "X-DroidDNS-Nonce: $nonce\r\n\r\n").toByteArray())
            val proof = input.headers(204)["x-droiddns-proof"] ?: error("API_IDENTITY")
            val mac = Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec(owner.proofKey.toByteArray(), "HmacSHA256"))
            }
            check(MessageDigest.isEqual(mac.doFinal(nonce.toByteArray()), Base64.decode(proof, BASE64URL))
                && owner === running && owner.process.isAlive) { "API_IDENTITY" }
            val auth = Base64.encodeToString("${access.username}:${access.secret}".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            // HTTP/1.0 with Connection: close avoids chunked transfer coding.
            output.write(("GET $path HTTP/1.0\r\nHost: $WEB\r\nAuthorization: Basic $auth\r\n" +
                "Connection: close\r\nAccept: application/json\r\n\r\n").toByteArray())
            val headers = input.headers(200)
            check("transfer-encoding" !in headers) { "API_ENCODING" }
            val body = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                check(body.size() + count <= 2 * 1024 * 1024) { "API_LIMIT" }
                body.write(buffer, 0, count)
            }
            headers["content-length"]?.let { check(it.toInt() == body.size()) { "API_TRUNCATED" } }
            JSONObject(body.toString("UTF-8"))
        }
    }

    private fun InputStream.headers(expected: Int): Map<String, String> {
        var budget = 16384
        fun line(): String {
            val text = StringBuilder()
            while (--budget >= 0) {
                val ch = read()
                check(ch >= 0) { "API_EOF" }
                if (ch == 10) return text.toString().removeSuffix("\r")
                text.append(ch.toChar())
            }
            error("API_HEADERS")
        }
        val code = line().split(' ').getOrNull(1)?.toIntOrNull()
        check(code == expected) { "HTTP_${code ?: 0}" }
        val fields = mutableMapOf<String, String>()
        while (true) {
            val line = line()
            if (line.isEmpty()) return fields
            fields[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
        }
    }
}
