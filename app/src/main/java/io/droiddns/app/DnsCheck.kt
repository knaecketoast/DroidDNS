package io.droiddns.app

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/** Synchronous local IN/A health check. Call from an I/O worker. */
object DnsCheck {
    private const val LIMIT = 4096
    private const val TIMEOUT_MS = 2000
    private val random = SecureRandom()

    fun test(host: String, port: Int, tcp: Boolean, domain: String): Boolean {
        if (port !in 1..65535 || domain !in setOf("ok.test", "blocked.test", "example.org")) return false
        return try {
            val target = InetSocketAddress(localAddress(host), port)
            val query = ByteBuffer.allocate(12 + domain.length + 2 + 4).apply {
                putShort(random.nextInt(65536).toShort())
                putShort(0x0100) // Standard query, recursion desired.
                putShort(1)
                position(12)
                domain.split('.').forEach { put(it.length.toByte()).put(it.toByteArray(Charsets.US_ASCII)) }
                put(0).putShort(1).putShort(1)
            }.array()
            val answer = if (tcp) exchangeTcp(target, query) else exchangeUdp(target, query)
            verify(answer, query, domain)
        } catch (_: Exception) {
            false
        }
    }

    // Never use the system DNS resolver to look up the resolver we're checking.
    private fun localAddress(host: String): InetAddress {
        require(host.length in 2..39)
        val ip = if (':' in host) {
            require(host.matches(Regex("[a-fA-F0-9:]+")))
            InetAddress.getByName(host)
        } else {
            val octets = host.split('.')
            require(octets.size == 4)
            InetAddress.getByAddress(ByteArray(4) { octets[it].toUByte().toByte() })
        }
        require(ip.isLoopbackAddress || ip.isSiteLocalAddress ||
            (ip is Inet6Address && (ip.address[0].toInt() and 0xfe) == 0xfc))
        return ip
    }

    private fun exchangeUdp(target: InetSocketAddress, query: ByteArray): ByteArray =
        DatagramSocket().use { socket ->
            socket.soTimeout = TIMEOUT_MS
            socket.connect(target)
            socket.send(DatagramPacket(query, query.size, target))
            val packet = DatagramPacket(ByteArray(LIMIT + 1), LIMIT + 1)
            socket.receive(packet)
            require(packet.length <= LIMIT)
            packet.data.copyOf(packet.length)
        }

    private fun exchangeTcp(target: InetSocketAddress, query: ByteArray): ByteArray =
        Socket(Proxy.NO_PROXY).use { socket ->
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS.toLong())
            socket.connect(target, TIMEOUT_MS)
            socket.getOutputStream().write(byteArrayOf(0, query.size.toByte()) + query)
            val input = socket.getInputStream()
            fun read(size: Int): ByteArray {
                val data = ByteArray(size)
                var offset = 0
                while (offset < size) {
                    val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                    require(remaining > 0)
                    socket.soTimeout = remaining.toInt()
                    val n = input.read(data, offset, size - offset)
                    require(n > 0)
                    offset += n
                }
                return data
            }
            val length = ByteBuffer.wrap(read(2)).u16()
            require(length in query.size..LIMIT)
            read(length)
        }

    private fun ByteBuffer.u16() = short.toInt() and 0xffff

    private fun verify(answer: ByteArray, query: ByteArray, domain: String): Boolean {
        val input = ByteBuffer.wrap(answer)
        if (input.short != ByteBuffer.wrap(query).short) return false
        val flags = input.u16()
        // Require a standard response, no truncation, reserved Z bit or RCODE.
        if ((flags and 0xfa4f) != 0x8000 || input.u16() != 1) return false
        val answers = input.u16()
        val records = answers + input.u16() + input.u16()
        if (answers == 0 || records > 64) return false
        for (i in 12 until query.size) if (input.get() != query[i]) return false

        var found = false
        repeat(records) { index ->
            val owner = input.readName()
            val type = input.u16()
            val clazz = input.u16()
            input.int // TTL
            val length = input.u16()
            if (index < answers && type == 1 && clazz == 1 && owner == domain) {
                if (length != 4) return false
                val address = InetAddress.getByAddress(ByteArray(4).also { input.get(it) })
                val matches = when (domain) {
                    "ok.test" -> address.hostAddress == "192.0.2.42"
                    "blocked.test" -> address.isAnyLocalAddress
                    else -> !address.isAnyLocalAddress && !address.isLoopbackAddress &&
                        !address.isSiteLocalAddress && !address.isLinkLocalAddress && !address.isMulticastAddress
                }
                if (!matches) return false
                found = true
            } else input.position(input.position() + length)
        }
        return found && !input.hasRemaining()
    }

    // Follow only backwards DNS compression pointers, with a finite hop budget.
    private fun ByteBuffer.readName(): String {
        val name = StringBuilder()
        var resume = -1
        var hops = 0
        while (true) {
            val n = get().toInt() and 0xff
            if (n == 0) break
            if (n >= 0xc0) {
                val target = ((n and 0x3f) shl 8) or (get().toInt() and 0xff)
                require(++hops <= 16 && target in 12 until position() - 2)
                if (resume == -1) resume = position()
                position(target)
            } else {
                require(n <= 63)
                if (name.isNotEmpty()) name.append('.')
                repeat(n) {
                    val char = (get().toInt() and 0xff).toChar()
                    require(char != '.')
                    name.append(char)
                }
                require(name.length <= 253)
            }
        }
        if (resume >= 0) position(resume)
        return name.toString()
    }
}
