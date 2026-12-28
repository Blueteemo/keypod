package com.keypod

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class UiLocaleTest {
    @Test fun followsSimplifiedChineseOnly() {
        assertTrue(UiLocale.isChinese(UiLanguage.SYSTEM, Locale.SIMPLIFIED_CHINESE))
        assertTrue(UiLocale.isChinese(UiLanguage.SYSTEM, Locale.forLanguageTag("zh-Hans-SG")))
        assertFalse(UiLocale.isChinese(UiLanguage.SYSTEM, Locale.TRADITIONAL_CHINESE))
        assertFalse(UiLocale.isChinese(UiLanguage.SYSTEM, Locale.ENGLISH))
        assertTrue(UiLocale.isChinese(UiLanguage.CHINESE, Locale.ENGLISH))
        assertFalse(UiLocale.isChinese(UiLanguage.ENGLISH, Locale.SIMPLIFIED_CHINESE))
    }

    @Test fun sourceIsStableAndMissingTranslationsFallBack() {
        val catalog = mapOf("Music" to "音乐")
        assertEquals("Music", UiLocale.translate("Music", catalog, false))
        assertEquals("音乐", UiLocale.translate("Music", catalog, true))
        assertEquals("Unknown phrase", UiLocale.translate("Unknown phrase", catalog, true))
    }

    @Test fun dynamicContentIsNeverTranslatedOrReinterpreted() {
        assertEquals("已加入 Music", formatUiTemplate("已加入 {0}", "Music"))
        assertEquals("已加入 {1}", formatUiTemplate("已加入 {0}", "{1}", "not substituted"))
        assertEquals("第 2 步，共 7 步", formatUiTemplate("第 {0} 步，共 {1} 步", 2, 7))
    }
}
