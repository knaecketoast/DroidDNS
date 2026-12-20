package io.droiddns.app

import android.content.Context
import android.content.res.Configuration
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class AppLanguage(val tag: String, val label: Int) {
    GERMAN("de", R.string.language_de),
    ENGLISH("en", R.string.language_en);

    fun configuration(base: Configuration) = Configuration(base).apply {
        setLocale(Locale.forLanguageTag(tag))
    }

    companion object {
        fun parse(tag: String?) = entries.firstOrNull { it.tag == tag }
    }
}

/** Share just the two-byte preference with the private, unprivileged engine.
 * Never read or edit the server's YAML or account when choosing a language. */
internal class LanguageFile(private val dir: File) {
    private val file = File(dir, "droiddns-language")

    fun read(): AppLanguage? {
        if (!file.isFile || file.length() != 2L) return null
        return file.inputStream().use { stream ->
            val first = stream.read()
            val second = stream.read()
            if (first < 0 || second < 0 || stream.read() != -1) return null
            AppLanguage.parse("${first.toChar()}${second.toChar()}")
        }
    }

    fun save(language: AppLanguage) {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Storage unavailable")
        val temp = File.createTempFile("language-", ".tmp", dir)
        try {
            temp.outputStream().use {
                it.write(language.tag.toByteArray(Charsets.US_ASCII))
                it.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
}

internal object LanguageStore {
    private val selection = MutableStateFlow<AppLanguage?>(null)
    val current = selection.asStateFlow()

    private fun file(context: Context) = LanguageFile(File(context.noBackupFilesDir, "engine"))

    // Only called from Dispatchers.IO. A concurrent activity recreation cannot
    // replace a more recent selection with the result of an earlier read.
    @Synchronized fun load(context: Context) {
        if (selection.value == null) selection.value = runCatching { file(context).read() }.getOrNull()
    }

    @Synchronized fun choose(context: Context, language: AppLanguage) {
        file(context).save(language)
        selection.value = language
    }

    fun localized(context: Context): Context {
        val language = current.value ?: return context
        return context.createConfigurationContext(language.configuration(context.resources.configuration))
    }
}
