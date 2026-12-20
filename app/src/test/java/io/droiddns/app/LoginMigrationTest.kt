package io.droiddns.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LoginMigrationTest {
    private val old = "\$2a\$10\$" + "A".repeat(53)
    private val fresh = "\$2a\$10\$" + "B".repeat(53)
    private val users = "users:\n  - name: admin\n    password: $old\n"
    private val tail = "filters:\n  - name: Grüße\n    enabled: true\ntls:\n  enabled: true\n"

    @Test fun goConfigKeepsEverythingOutsideTheLogin() {
        val header = "http:\n  address: local\n"
        val result = LoginMigration.replace((header + users + tail).toByteArray(), "on", fresh)
        assertEquals(header + "users:\n  - name: 'on'\n    password: '$fresh'\n" + tail, result.decodeToString())
    }

    @Test fun quotedTemplateAllowsRetainingTheName() {
        for (name in listOf("admin", "'admin'")) {
            val template = "users:\n  - name: $name\n    password: '$old'\ndns:\n  port: 8053\n"
            val result = LoginMigration.replace(template.toByteArray(), "admin", fresh)
            assertEquals("users:\n  - name: 'admin'\n    password: '$fresh'\ndns:\n  port: 8053\n", result.decodeToString())
        }
    }

    @Test fun rejectsUnknownOrAmbiguousUserSections() {
        for (bad in listOf(
            tail, users + users, users + "  - name: second\n    password: $old\n",
            users + "    password: $old\n", users.replace("admin", "another"),
            users.replace(old, "plain"), users.replace("users:", "users: &anchor"),
            users + "'users': []\n", users + "    extra: true\n",
            users.replace("  - name", "    - name"), "users: []\n"
        )) {
            assertThrows(IllegalStateException::class.java) {
                LoginMigration.replace(bad.toByteArray(), "updated", fresh)
            }
        }
    }

    @Test fun validatesNewValuesBeforeInterpolation() {
        assertThrows(IllegalArgumentException::class.java) {
            LoginMigration.replace(users.toByteArray(), "x'\nusers:", fresh)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LoginMigration.replace(users.toByteArray(), "admin", "not-a-bcrypt-hash")
        }
    }
}
