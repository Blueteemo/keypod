package com.keypod

import android.content.Context
import java.util.Locale

/** Only call [uiText] on built-in UI text, never on music metadata, book titles, or user input.
 * English source text is the fallback and stable semantic identifier. */
internal enum class UiLanguage(val code: String) {
    SYSTEM("system"), ENGLISH("en"), CHINESE("zh-CN");
    fun label(): String = when (this) {
        SYSTEM -> uiText("System default")
        ENGLISH -> "English"
        CHINESE -> "简体中文"
    }
}

internal object UiLocale {
    private const val KEY = "ui_language"
    @Volatile private var current = UiLanguage.SYSTEM
    @Volatile private var chinese: Map<String, String> = emptyMap()
    val choice: UiLanguage get() = current

    fun init(context: Context) {
        val prefs = context.getSharedPreferences("keypod", Context.MODE_PRIVATE)
        current = UiLanguage.entries.firstOrNull { it.code == prefs.getString(KEY, "system") } ?: UiLanguage.SYSTEM
        if (chinese.isEmpty()) chinese = context.assets.open("i18n/zh-CN.tsv").bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith('#') && '\t' in it }
                .associate { it.substringBefore('\t') to it.substringAfter('\t') }
        }
    }

    fun set(context: Context, language: UiLanguage) {
        context.getSharedPreferences("keypod", Context.MODE_PRIVATE).edit().putString(KEY, language.code).apply()
        current = language
    }

    fun isChinese(language: UiLanguage = current, system: Locale = Locale.getDefault()): Boolean =
        language == UiLanguage.CHINESE || (language == UiLanguage.SYSTEM && system.language == "zh" && system.script != "Hant" && system.country !in setOf("HK", "TW", "MO"))

    fun text(source: String): String = translate(source, chinese, isChinese())

    internal fun translate(source: String, catalog: Map<String, String>, chinese: Boolean): String =
        if (chinese) catalog[source] ?: source else source
}

internal fun uiText(source: String): String = UiLocale.text(source)

/** Format only a known UI template. Replacement values are never passed through the catalog. */
internal fun uiFormat(source: String, vararg args: Any?): String =
    formatUiTemplate(uiText(source), *args)

private val uiPlaceholder = Regex("\\{(\\d+)\\}")

internal fun formatUiTemplate(template: String, vararg args: Any?): String =
    uiPlaceholder.replace(template) { match ->
        match.groupValues[1].toIntOrNull()?.let { args.getOrNull(it) }?.toString() ?: match.value
    }
