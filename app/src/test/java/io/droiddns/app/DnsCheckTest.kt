package io.droiddns.app

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsCheckTest {
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    private val rewrite = byteArrayOf(192.toByte(), 0, 2, 42)

    private fun answer(query: ByteArray, ip: ByteArray = rewrite): ByteArray {
        val header = query.copyOf()
        header[2] = 0x81.toByte()
        header[3] = 0x80.toByte()
        header[7] = 1
        return header + byteArrayOf(0xc0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 30, 0, 4) + ip
    }

    // Test only ephemeral loopback sockets. No system resolver or live upstream.
    private fun checkReply(
        domain: String = "ok.test",
        tcp: Boolean = false,
        reply: (ByteArray) -> ByteArray
    ): Boolean {
        val udpServer = if (tcp) null else DatagramSocket(0, loopback)
        val tcpServer = if (tcp) ServerSocket(0, 1, loopback) else null
        try {
            val server = FutureTask<Unit> {
                if (tcpServer != null) {
                    tcpServer.soTimeout = 3000
                    tcpServer.accept().use { socket ->
                        socket.soTimeout = 3000
                        val input = DataInputStream(socket.getInputStream())
                        val request = ByteArray(input.readUnsignedShort())
                        input.readFully(request)
                        val body = reply(request)
                        val output = DataOutputStream(socket.getOutputStream())
                        output.writeShort(body.size)
                        output.write(body)
                    }
                } else {
                    val socket = checkNotNull(udpServer)
                    socket.soTimeout = 3000
                    val packet = DatagramPacket(ByteArray(512), 512)
                    socket.receive(packet)
                    val body = reply(packet.data.copyOf(packet.length))
                    socket.send(DatagramPacket(body, body.size, packet.socketAddress))
                }
            }
            thread(isDaemon = true) { server.run() }
            val port = tcpServer?.localPort ?: checkNotNull(udpServer).localPort
            val result = DnsCheck.test("127.0.0.1", port, tcp, domain)
            server.get(4, TimeUnit.SECONDS)
            return result
        } finally {
            udpServer?.close()
            tcpServer?.close()
        }
    }

    @Test fun recognizesRewriteAndBlockOverBothTransports() {
        for (tcp in listOf(false, true)) {
            assertTrue(checkReply(tcp = tcp) { answer(it) })
            assertTrue(checkReply("blocked.test", tcp) { answer(it, ByteArray(4)) })
            assertFalse(checkReply("blocked.test", tcp) { answer(it) })
            assertFalse(checkReply(tcp = tcp) { answer(it, ByteArray(4)) })
        }
    }

    @Test fun requiresUsableUpstreamAddress() {
        assertTrue(checkReply("example.org", true) { answer(it, byteArrayOf(93, 34, 1, 1)) })
        assertFalse(checkReply("example.org") { answer(it, ByteArray(4)) })
        assertFalse(checkReply("example.org") { answer(it, loopback.address) })
    }

    @Test fun rejectsMismatchedOrInvalidResponses() {
        assertFalse(checkReply { answer(it).apply { this[0] = (this[0].toInt() xor 1).toByte() } })
        assertFalse(checkReply { answer(it).apply { this[2] = 0x83.toByte() } }) // truncated
        assertFalse(checkReply { answer(it).apply { this[3] = 3 } }) // NXDOMAIN
        assertFalse(checkReply { answer(it).apply { this[5] = 2 } })
        assertFalse(checkReply { answer(it).apply { this[13] = 'x'.code.toByte() } })
        assertFalse(checkReply { answer(it).apply { this[it.size + 1] = it.size.toByte() } })
        assertFalse(checkReply { answer(it).apply { this[it.size + 1] = 15 } }) // owner test.
    }

    @Test fun rejectsTruncatedAndOversizedMessages() {
        for (tcp in listOf(false, true)) {
            assertFalse(checkReply(tcp = tcp) { answer(it).dropLast(1).toByteArray() })
            assertFalse(checkReply(tcp = tcp) { answer(it).copyOf(4097) })
        }
    }

    @Test fun rejectsUnknownDomainsAndNonLocalEndpoints() {
        assertFalse(DnsCheck.test("localhost", 53, false, "ok.test"))
        assertFalse(DnsCheck.test("127.0.0.1", 53, false, "arbitrary.test"))
        assertFalse(DnsCheck.test("127.0.0.1", 0, true, "ok.test"))
        assertFalse(DnsCheck.test("192.0.2.1", 53, false, "ok.test"))
    }
}
