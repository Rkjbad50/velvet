package com.velvet.app.data

import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.util.Locale

/**
 * The language/country used for the APP INTERFACE and for the language of metadata shown to the
 * user. This is derived ONLY from the device system locale.
 *
 * It must never be derived from [SearchLanguageState] / `library.musicLanguages`: those are
 * CONTENT languages. They decide which music is discovered and filtered, not what language the
 * app speaks or what language YouTube returns titles, artists and subtitles in.
 */
object AppDisplayLocale {

    fun hl(): String = Locale.getDefault().language.takeIf { it.isNotBlank() } ?: "en"

    fun gl(): String = Locale.getDefault().country.takeIf { it.isNotBlank() } ?: "US"

    val newPipeLocalization: Localization get() = Localization(hl(), gl())

    val newPipeContentCountry: ContentCountry get() = ContentCountry(gl())
}
