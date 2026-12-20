package io.droiddns.app

/** No DNS lookups, shorthand IPv4, guessed interfaces or user-entered routes. */
internal object Port53 {
    private val ifaceName = Regex("[A-Za-z0-9_.-]{1,15}")
    private fun ipv4(value: String): Int? {
        if (value.length !in 7..15) return null
        val octets = value.split('.')
        if (octets.size != 4) return null
        var ip = 0
        for (text in octets) {
            val part = text.toIntOrNull() ?: return null
            if (part !in 0..255 || text != part.toString()) return null
            ip = (ip shl 8) or part
        }
        return ip
    }

    fun eligible(ep: Endpoint): Boolean {
        if (ep.handle == 0L || !ifaceName.matches(ep.iface) || ep.iface in setOf("lo",".","..")) return false
        val ip = ipv4(ep.address) ?: return false
        if ((ip ushr 24) != 10 && (ip ushr 20) != 0xac1 && (ip ushr 16) != 0xc0a8) return false
        val prefix = ep.subnet.substringAfter('/', "")
        val bits = prefix.toIntOrNull() ?: return false
        if (bits !in 16..30 || bits.toString() != prefix) return false
        val net = ipv4(ep.subnet.substringBefore('/')) ?: return false
        val mask = -1 shl (32 - bits)
        return (ip and mask) == net && ip != net && ip != (net or mask.inv())
    }
}
