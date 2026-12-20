package io.droiddns.app

import java.io.File
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LanguageTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun supportsExactlyTheTwoExplicitChoices() {
        assertEquals(listOf("de", "en"), AppLanguage.entries.map { it.tag })
        assertEquals(AppLanguage.ENGLISH, AppLanguage.parse("en"))
        assertEquals(AppLanguage.GERMAN, AppLanguage.parse("de"))
        for (invalid in listOf(null, "de-DE", "fr", "EN", " en", "")) assertNull(AppLanguage.parse(invalid))
    }

    @Test fun missingOrCorruptPreferenceRequestsSelection() {
        val store = LanguageFile(folder.root)
        assertNull(store.read())
        val file = folder.newFile("droiddns-language")
        for (invalid in listOf("fr", "en\n", "", "ö", "de".repeat(8192))) {
            file.writeText(invalid)
            assertNull(store.read())
        }
        store.save(AppLanguage.GERMAN)
        assertEquals(AppLanguage.GERMAN, store.read())
    }

    @Test fun switchSurvivesReopeningWithoutChangingAccountOrEngineData() {
        val dir = folder.newFolder("engine")
        val kept = listOf("AdGuardHome.yaml", "admin.gcm", "filters.txt")
        kept.forEach { File(dir, it).writeText(it) }
        for (language in AppLanguage.entries) {
            LanguageFile(dir).save(language)
            assertEquals(language, LanguageFile(dir).read())
            assertEquals(language.tag, File(dir, "droiddns-language").readText())
            kept.forEach { assertEquals(it, File(dir, it).readText()) }
            assertEquals(kept.size + 1, dir.listFiles()!!.size)
        }
    }

    @Test fun failedSaveDoesNotClaimSuccess() {
        val unavailable = folder.newFile("engine")
        assertThrows(IOException::class.java) { LanguageFile(unavailable).save(AppLanguage.ENGLISH) }
        assertNull(LanguageFile(unavailable).read())
    }

    @Test fun internalErrorsAlwaysResolveToUserMessages() {
        assertEquals(R.string.session_api, sessionMessage("API_REJECTED"))
        assertEquals(R.string.session_port_busy, sessionMessage("DNS_EADDRINUSE"))
        assertEquals(R.string.session_unexpected, sessionMessage("opaque detail"))
    }

    @Test fun bothTranslationsHaveTheSameKeysAndFormatArguments() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val builder = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder()
        val argument = Regex("""%[0-9]+[$][a-zA-Z]""")
        fun strings(name: String): Map<String, List<String>> {
            val result = mutableMapOf<String, List<String>>()
            for (file in File(res, name).listFiles()!!.filter { it.extension == "xml" }) {
                val strings = builder.parse(file).getElementsByTagName("string")
                for (i in 0 until strings.length) {
                    val node = strings.item(i)
                    val key = node.attributes.getNamedItem("name").nodeValue
                    assertTrue(key, node.textContent.isNotBlank())
                    assertNull(key, result.put(key, argument.findAll(node.textContent).map { it.value }.sorted().toList()))
                }
            }
            return result
        }
        val english = strings("values")
        assertTrue("language_prompt" in english)
        assertEquals(english, strings("values-de"))
    }
}
