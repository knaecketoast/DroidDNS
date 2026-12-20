package io.droiddns.app

// Never use a data class here. Generated toString() would expose both fields.
internal class WebLogin(val username: String, val secret: String, val legacy: Boolean = false)

internal object CredentialPolicy {
    private val name = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,31}")
    private val legacy = Regex("[A-Za-z0-9_-]{32}")

    fun validName(value: String) = name.matches(value)

    // One UTF-8 line over stdin. bcrypt consumes at most 72 bytes.
    fun validPassword(value: String): Boolean {
        if (value.length !in 16..72 || value.trim() != value) return false
        if (value.codePointCount(0, value.length) < 16 || value.any {
                it.isISOControl() || it == '\u2028' || it == '\u2029'
            }) return false
        val bytes = value.toByteArray(Charsets.UTF_8)
        return try {
            bytes.size <= 72 && bytes.toString(Charsets.UTF_8) == value
        } finally { bytes.fill(0) }
    }

    // A version marker inside the authenticated plaintext separates chosen
    // credentials from v1's printable 32-byte random password, regardless of size.
    fun encode(username: String, secret: String): ByteArray {
        require(validName(username) && validPassword(secret)) { "INVALID_CREDENTIALS" }
        return ("\u0002" + username + "\u0000" + secret).toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): WebLogin {
        val value = bytes.toString(Charsets.UTF_8)
        if (legacy.matches(value)) return WebLogin("admin",value,true)
        val separator = value.indexOf('\u0000')
        check(value.startsWith('\u0002') && separator in 2..33) { "ENGINE_CREDENTIAL" }
        val username = value.substring(1,separator)
        val password = value.substring(separator + 1)
        check(validName(username) && validPassword(password) &&
            value.toByteArray(Charsets.UTF_8).contentEquals(bytes)) { "ENGINE_CREDENTIAL" }
        return WebLogin(username,password)
    }
}
