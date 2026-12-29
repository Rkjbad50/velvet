package com.velvet.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class LyricsTranslatorTest {

    @Test
    fun defaultTargetLanguage_normalizesLegacyCodes() {
        assertEquals("en", LyricsTranslator.defaultTargetLanguage(Locale.ENGLISH))
        assertEquals("hi", LyricsTranslator.defaultTargetLanguage(Locale.forLanguageTag("hi-IN")))
        assertEquals("id", LyricsTranslator.defaultTargetLanguage(Locale.forLanguageTag("in")))
        assertEquals("he", LyricsTranslator.defaultTargetLanguage(Locale.forLanguageTag("iw")))
    }

    @Test
    fun parseTranslateResponse_concatenatesSegments() {
        val raw = """
            [
              [
                ["Hello world\n", "नमस्ते दुनिया\n", null, null, 10],
                ["How are you", "कैसे हो", null, null, 10]
              ],
              null,
              "hi"
            ]
        """.trimIndent()
        assertEquals("Hello world\nHow are you", LyricsTranslator.parseTranslateResponse(raw))
    }

    @Test
    fun parseTranslateResponse_handlesMalformedJson() {
        assertEquals("", LyricsTranslator.parseTranslateResponse("not-json"))
        assertEquals("", LyricsTranslator.parseTranslateResponse("{}"))
    }

    @Test
    fun chunkLines_respectsMaxCharsAndOrder() {
        val lines = listOf("aaaaa", "bbbbb", "ccccc", "ddddd")
        val chunks = LyricsTranslator.chunkLines(lines, maxChars = 11)
        assertEquals(2, chunks.size)
        assertEquals(listOf("aaaaa", "bbbbb"), chunks[0])
        assertEquals(listOf("ccccc", "ddddd"), chunks[1])
    }

    @Test
    fun alignAndDedupe_preservesBlankIndicesAndDropsUnchanged() {
        val originals = listOf("Hello", "", "तुम ही हो", "♪")
        val nonBlank = listOf(0, 2, 3)
        val translated = listOf("hello", "You are the one", "♪")
        val aligned = LyricsTranslator.alignAndDedupe(originals, nonBlank, translated)
        assertEquals(listOf("", "", "You are the one", ""), aligned)
        assertTrue(aligned.size == originals.size)
    }
}
