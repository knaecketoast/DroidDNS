package io.droiddns.app

import org.junit.Assert.*
import org.junit.Test

class CredentialPolicyTest {
    @Test fun safeNameForYamlAndBasicAuth() {
        for (name in listOf("desk.user_1-A","null","0","a".repeat(32))) assertTrue(CredentialPolicy.validName(name))
        for (name in listOf("",".desk"," user","name:pass","user'","user\n","x".repeat(33))) assertFalse(CredentialPolicy.validName(name))
    }

    @Test fun codePointsAndBcryptBytes() {
        assertFalse(CredentialPolicy.validPassword("a".repeat(15)))
        assertTrue(CredentialPolicy.validPassword("a".repeat(16)))
        assertTrue(CredentialPolicy.validPassword("ü".repeat(36)))
        assertFalse(CredentialPolicy.validPassword("ü".repeat(37)))
        assertFalse(CredentialPolicy.validPassword("🚲".repeat(15)))
        assertTrue(CredentialPolicy.validPassword("🚲".repeat(18)))
    }

    @Test fun inputUsesExactlyOneLine() {
        for (ch in listOf("\u0000","\r","\n","\t","\u2028","\u2029","\uD800")) {
            assertFalse(CredentialPolicy.validPassword("first part" + ch + "second part"))
        }
        assertFalse(CredentialPolicy.validPassword(" a long enough phrase "))
    }

    @Test fun customPasswordPreservedVerbatim() {
        val secret = java.util.UUID.randomUUID().toString() + "  Äö: 7'\"€"
        val result = CredentialPolicy.decode(CredentialPolicy.encode("owner",secret))
        assertEquals("owner",result.username)
        assertFalse(result.legacy)
        assertEquals(secret,result.secret)
        assertFalse(result.toString().contains(secret))
    }

    @Test fun customAndLegacySameSize() {
        val original = "A_2-".repeat(8)
        assertTrue(CredentialPolicy.decode(original.toByteArray()).legacy)
        assertEquals(original,CredentialPolicy.decode(original.toByteArray()).secret)
        val sameLength = CredentialPolicy.encode("owner","z".repeat(25))
        assertEquals(32,sameLength.size)
        assertFalse(CredentialPolicy.decode(sameLength).legacy)
    }

    @Test fun malformedDataFailsClosed() {
        for (bytes in listOf(byteArrayOf(), ByteArray(32), byteArrayOf(2, 0), ByteArray(72) { 0xff.toByte() })) {
            assertThrows(IllegalStateException::class.java) { CredentialPolicy.decode(bytes) }
        }
    }
}
