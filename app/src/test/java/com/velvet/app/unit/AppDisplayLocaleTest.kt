package com.velvet.app.unit

import com.velvet.app.data.AppDisplayLocale
import com.velvet.app.data.LanguageLocaleConfig
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class AppDisplayLocaleTest {

    @Test
    fun displayLocaleFollowsSystemLocaleAndIgnoresMusicContentLanguages() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.Builder().setLanguage("en").setRegion("US").build())
            val hindiContent = LanguageLocaleConfig.fromSelectedLanguages(listOf("Hindi"))
            assertEquals("hi", hindiContent.hl)
            assertEquals("IN", hindiContent.gl)
            assertEquals("en", AppDisplayLocale.hl())
            assertEquals("US", AppDisplayLocale.gl())

            Locale.setDefault(Locale.Builder().setLanguage("hi").setRegion("IN").build())
            val englishContent = LanguageLocaleConfig.fromSelectedLanguages(listOf("English"))
            assertEquals("en", englishContent.hl)
            assertEquals("hi", AppDisplayLocale.hl())
            assertEquals("IN", AppDisplayLocale.gl())
        } finally {
            Locale.setDefault(original)
        }
    }
}
