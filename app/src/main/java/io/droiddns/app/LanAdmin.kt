package io.droiddns.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory

internal object LanAdminCheck {
    private const val PORT = 8443
    // Match Go netip and browsers, including leftmost longest zero compression.
    fun authority(ep: Endpoint): String {
        if (':' !in ep.address) return ep.address + ":" + PORT
        val bytes = InetAddress.getByName(ep.address).address
        require(bytes.size == 16)
        val words = List(8) { i ->
            (((bytes[i * 2].toInt() and 255) shl 8) or (bytes[i * 2 + 1].toInt() and 255)).toString(16)
        }
        var start = -1
        var longest = 1
        var current = 0
        for ((i, word) in words.withIndex()) {
            current = if (word == "0") current + 1 else 0
            if (current > longest) { start = i - current + 1; longest = current }
        }
        val host = if (start < 0) words.joinToString(":") else
            words.take(start).joinToString(":") + "::" + words.drop(start + longest).joinToString(":")
        return "[$host]:$PORT"
    }

    /** Validate the live TLS peer against the private local certificate, then ensure
     * an anonymous client cannot read the API. Never send credentials in this probe. */
    fun verify(context: Context, ep: Endpoint): String {
        require(ep != Endpoint.local && ep in Networks.list(context))
        val certFile = File(context.noBackupFilesDir, "engine/lan-admin.crt")
        require(certFile.length() in 1..16384)
        val leaf = certFile.inputStream().use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        leaf.checkValidity()
        val address = InetAddress.getByName(ep.address)
        check(leaf.subjectAlternativeNames?.any { alt ->
            alt.size == 2 && alt[0] == 7 && InetAddress.getByName(alt[1] as String) == address
        } == true)
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("lan", leaf)
        }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(store)
        }
        val tls = SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }
        Socket(Proxy.NO_PROXY).use { raw ->
            raw.connect(InetSocketAddress(address, PORT), 1500)
            raw.soTimeout = 2400
            (tls.socketFactory.createSocket(raw, ep.address, PORT, true) as SSLSocket).use { sock ->
                sock.soTimeout = 2400
                sock.startHandshake()
                check(MessageDigest.isEqual(leaf.encoded, sock.session.peerCertificates[0].encoded))
                val request = "GET /control/status HTTP/1.1\r\nHost: " + authority(ep) +
                    "\r\nConnection: close\r\n\r\n"
                sock.outputStream.write(request.toByteArray(Charsets.US_ASCII))
                val input = sock.inputStream
                val status = ByteArray(13)
                for (i in status.indices) status[i] = input.read().also { check(it >= 0) }.toByte()
                check(status.toString(Charsets.US_ASCII) == "HTTP/1.1 401 ")
            }
        }
        return MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
            .joinToString(":") { "%02X".format(it.toInt() and 255) }
    }
}

@Composable
internal fun LanAdminOption(snapshot: Snapshot, ep: Endpoint, enabled: Boolean, onChange: (Boolean) -> Unit) {
    if (ep == Endpoint.local) return
    if (!snapshot.active) {
        Row(
            Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch, onValueChange = onChange),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(appString(R.string.lan_admin_title),Modifier.weight(1f).padding(end = 10.dp))
            Switch(checked = enabled, onCheckedChange = null)
        }
        Text(appString(R.string.lan_admin_scope), style = MaterialTheme.typography.bodySmall)
    } else if (snapshot.lanAdmin) {
        Text(appString(R.string.lan_admin_title), style = MaterialTheme.typography.titleMedium)
        val fingerprint = snapshot.lanFingerprint
        if (fingerprint == null) {
            Text(appString(R.string.lan_admin_unconfirmed))
        } else {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("https://" + LanAdminCheck.authority(ep) + "/",color = MaterialTheme.colorScheme.primary)
                    Text(appString(R.string.lan_admin_verify),style = MaterialTheme.typography.bodySmall)
                    Text("SHA-256\n" + fingerprint,style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
