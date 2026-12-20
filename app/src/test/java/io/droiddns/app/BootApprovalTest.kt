package io.droiddns.app

import android.net.wifi.WifiInfo
import java.nio.ByteBuffer
import java.util.Base64
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test

class BootApprovalTest {
    private val now = BootStamp(version = 21, updated = 123456L, boot = 37)
    private val next = now.copy(boot = 38)
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "HmacSHA256")
    private val other = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "HmacSHA256")

    // Synthetic IP, locally administered BSSID and SSID.
    private val ep = Endpoint("10.23.42.7", "10.23.42.0/24", "radio2", 53L)
    private val ap = "02:1a:2b:3c:4d:5e"
    private val name = "Test | Wi-Fi ä"
    private fun pin(
        endpoint: Endpoint = ep, id: Int = 0, ssid: String = name, bssid: String = ap,
        security: Int = WifiInfo.SECURITY_TYPE_PSK, ip: Int = 0x072a170a
    ) = requireNotNull(WifiTrust.pin(endpoint, id, "\"${ssid}\"", bssid, security, ip))

    private fun persisted(grant: BootGrant) = requireNotNull(BootGrant.decode(grant.encode()))

    @Test fun approvingConsumesThisBootAndEachLaterBootCanBeClaimedOnce() {
        for (https in listOf(false, true)) {
            val first = persisted(BootGrant.approve(key, now, pin(), https))
            assertTrue(first.matches(key, now, pin()))
            assertNull(first.claim(key, now, false))
            assertFalse(first.matches(key, next, pin()))
            val started = persisted(requireNotNull(first.claim(key, next, false)))
            assertEquals(https, started.https)
            assertTrue(started.matches(key, next, pin()))
            assertNull(started.claim(key, next, false))
            assertNull(started.claim(key, now, false))
            // A missed boot notification must not permanently disable a later, genuine boot.
            assertNotNull(started.claim(key, now.copy(boot = 41), false))
        }
    }

    @Test fun changedPackageMissingCounterAndForceStopAreNotNewAuthorizations() {
        val grant = BootGrant.approve(key, now, pin(), true)
        for (attempt in listOf(next.copy(version = 22), next.copy(version = 20),
            next.copy(updated = 123457L), next.copy(updated = 0L), next.copy(boot = -1))) {
            assertNull(grant.claim(key, attempt, false))
            assertFalse(grant.matches(key, attempt, pin()))
        }
        assertFalse(grant.matches(key, now.copy(updated = now.updated + 1), pin()))
        assertFalse(grant.matches(key, now.copy(version = now.version + 1), pin()))
        assertNull(grant.claim(key, now, true))
        assertNull(grant.claim(key, next, true))
        assertNull(grant.claim(key, now.copy(boot = Int.MIN_VALUE), false))
        assertNotNull(grant.claim(key, next, false))
    }

    @Test fun postBootIdentityExcludesEphemeralIdentifiersOnly() {
        val before = pin()
        val later = pin(ep.copy(handle = 88L), id = 14, bssid = ap.uppercase())
        assertNotEquals(before, later) // Running sessions still check the saved network number.
        assertArrayEquals(before.bootTag(key), later.bootTag(key))
        val after = requireNotNull(BootGrant.approve(key, now, before, false).claim(key, next, false))
        assertTrue(after.matches(key, next, later))
        for (changed in listOf(
            pin(ssid = name.lowercase()), pin(ssid = name + " "), pin(ssid = "Test | Wi-Fi a\u0308"),
            pin(bssid = "02:1a:2b:3c:4d:5f"), pin(security = WifiInfo.SECURITY_TYPE_SAE),
            pin(ep.copy(iface = "radio3")), pin(ep.copy(subnet = "10.23.42.0/25")),
            pin(ep.copy(address = "10.23.42.8"), ip = 0x082a170a)
        )) assertFalse(after.matches(key, next, changed))
    }

    @Test fun aNewKeyRevokesOldApprovalAndDiskContainsOnlyMetadataAndTags() {
        val saved = BootGrant.approve(key, now, pin(), true)
        val raw = Base64.getDecoder().decode(saved.encode()).toString(Charsets.ISO_8859_1)
        for (field in listOf(name, ap, ep.address, ep.iface, ep.subnet)) assertFalse(raw.contains(field))
        assertFalse(saved.matches(other, now, pin()))
        assertNull(saved.claim(other, next, false))
        assertTrue(BootGrant.approve(other, now, pin(), false).matches(other, now, pin()))
    }

    @Test fun invalidFramingTamperedHttpsAndCounterRollbackCannotAuthorize() {
        val saved = BootGrant.approve(key, now, pin(), true).encode()
        for (broken in listOf("", "disabled", saved.drop(1), saved + "=", "?".repeat(saved.length))) {
            assertNull(BootGrant.decode(broken))
        }
        val original = Base64.getDecoder().decode(saved)
        fun edit(change: (ByteBuffer) -> Unit): BootGrant? {
            val copy = original.copyOf()
            change(ByteBuffer.wrap(copy))
            return BootGrant.decode(Base64.getEncoder().encodeToString(copy))
        }
        assertNull(edit { it.putInt(0, 0) })
        assertNull(edit { it.putInt(16, -1) })
        assertNull(edit { it.put(20, 2.toByte()) })
        val noHttps = requireNotNull(edit { it.put(20, 0.toByte()) })
        assertFalse(noHttps.https)
        assertFalse(noHttps.matches(key, now, pin()))
        assertNull(noHttps.claim(key, next, false))
        val rollback = requireNotNull(edit { it.putInt(16, now.boot - 1) })
        assertNull(rollback.claim(key, now, false))
        // Check every bit, including both tags and metadata with otherwise valid values.
        for (offset in original.indices) for (bit in 0..7) {
            val modified = edit { it.put(offset, (it.get(offset).toInt() xor (1 shl bit)).toByte()) }
                ?: continue
            assertFalse(modified.matches(key, modified.stamp, pin()))
            assertNull(modified.claim(key, modified.stamp.copy(boot = Int.MAX_VALUE), false))
        }
    }
}
