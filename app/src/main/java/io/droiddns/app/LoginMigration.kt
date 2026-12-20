package io.droiddns.app

/** Match only the single-account template and the two-space Go YAML encoding.
 * The rest of the configuration is preserved byte for byte. */
internal object LoginMigration {
    private val key = Regex("""([a-z_][a-z0-9_]*):(?: .*)?""")
    private val bcrypt = Regex("""\$2a\$10\$[./A-Za-z0-9]{53}""")

    fun replace(yaml: ByteArray, username: String, hash: String): ByteArray {
        require(CredentialPolicy.validName(username) && bcrypt.matches(hash)) { "INVALID_CREDENTIALS" }
        val source = yaml.decodeToString(throwOnInvalidSequence = true)
        check('\r' !in source && '\u0000' !in source && '\t' !in source) { "LOGIN_CONFIG" }
        val lines = source.split('\n').toMutableList()
        val keys = mutableSetOf<String>()
        var users = -1
        lines.forEachIndexed { index, line ->
            if (line.isEmpty() || line.startsWith(' ')) return@forEachIndexed
            val name = checkNotNull(key.matchEntire(line)) { "LOGIN_CONFIG" }.groupValues[1]
            check(keys.add(name)) { "LOGIN_CONFIG" }
            if (name == "users") users = index
        }
        check(users >= 0 && lines[users] == "users:" && users + 2 < lines.size) { "LOGIN_CONFIG" }
        val end = lines.getOrNull(users + 3)
        check(end == null || (end.isEmpty() && users + 3 == lines.lastIndex) || key.matches(end)) { "LOGIN_CONFIG" }
        val name = lines[users + 1]
        check(name == "  - name: admin" || name == "  - name: 'admin'") { "LOGIN_CONFIG" }
        val prefix = "    password: "
        val password = lines[users + 2]
        check(password.startsWith(prefix) && bcrypt.matches(password.removePrefix(prefix).removeSurrounding("'"))) {
            "LOGIN_CONFIG"
        }
        lines[users + 1] = "  - name: '$username'"
        lines[users + 2] = "$prefix'$hash'"
        return lines.joinToString("\n").toByteArray()
    }
}
