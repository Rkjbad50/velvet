package com.velvet.app.data

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale

/**
 * Lightweight, zero-dependency lyrics translator.
 *
 * - Automatically targets the device display language (Spotify / YouTube Music style — no manual setup).
 * - Batches lines into 1–2 HTTP requests per song and caches results by `(songId, targetLang)`.
 * - Suppresses unchanged / duplicate lines so already-target-language lyrics stay clean.
 */
object LyricsTranslator {

    private const val ENDPOINT = "https://translate.googleapis.com/translate_a/single"
    private const val MAX_CHUNK_CHARS = 1_500
    private val cache = BoundedCache<String, List<String>>(100)

    /** Returns the device's ISO-639-1 display language code (fallback: `"en"`). */
    fun defaultTargetLanguage(locale: Locale = Locale.getDefault()): String {
        val code = locale.language.orEmpty().lowercase(Locale.ROOT).trim()
        return when (code) {
            "in" -> "id"
            "iw" -> "he"
            "ji" -> "yi"
            "" -> "en"
            else -> code.take(5)
        }
    }

    /** Human-readable language label for the pill (e.g., `"English"`, `"Hindi"`). */
    fun languageDisplayName(langCode: String): String {
        val locale = Locale.forLanguageTag(langCode)
        return locale.getDisplayLanguage(Locale.ENGLISH).ifBlank { langCode.uppercase(Locale.ROOT) }
    }

    /**
     * Blocking. Translates [lines] into [targetLang], returning a list aligned 1-to-1 with [lines].
     * Entries that are blank, punctuation-only, or unchanged after translation are returned as `""`.
     * Throws [IOException] on network failure so the caller can show an inline retry hint.
     */
    fun translateLines(
        client: OkHttpClient,
        songId: String,
        lines: List<String>,
        targetLang: String = defaultTargetLanguage(),
    ): List<String> {
        if (lines.isEmpty()) return emptyList()
        val key = "$songId:$targetLang"
        cache[key]?.let { if (it.size == lines.size) return it }

        val nonBlankIndices = lines.indices.filter { lines[it].isNotBlank() }
        if (nonBlankIndices.isEmpty()) return List(lines.size) { "" }

        val inputs = nonBlankIndices.map { lines[it].trim() }
        val chunks = chunkLines(inputs, MAX_CHUNK_CHARS)
        val translatedInputs = ArrayList<String>(inputs.size)

        for (chunk in chunks) {
            val joined = chunk.joinToString("\n")
            val raw = fetchTranslation(client, joined, targetLang)
            val parsed = parseTranslateResponse(raw)
            val split = parsed.split('\n')
            for (i in chunk.indices) {
                translatedInputs.add(split.getOrNull(i)?.trim().orEmpty())
            }
        }

        val aligned = alignAndDedupe(lines, nonBlankIndices, translatedInputs)
        cache[key] = aligned
        return aligned
    }

    /** Splits [lines] into batches whose joined length stays within [maxChars]. */
    internal fun chunkLines(lines: List<String>, maxChars: Int = MAX_CHUNK_CHARS): List<List<String>> {
        if (lines.isEmpty()) return emptyList()
        val chunks = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        var currentLen = 0
        for (line in lines) {
            val addLen = line.length + if (current.isEmpty()) 0 else 1
            if (current.isNotEmpty() && currentLen + addLen > maxChars) {
                chunks.add(current)
                current = mutableListOf()
                currentLen = 0
            }
            current.add(line)
            currentLen += line.length + if (current.size == 1) 0 else 1
        }
        if (current.isNotEmpty()) chunks.add(current)
        return chunks
    }

    /** Maps translated non-blank entries back onto the original line indices and blanks unchanged lines. */
    internal fun alignAndDedupe(
        originals: List<String>,
        nonBlankIndices: List<Int>,
        translated: List<String>,
    ): List<String> {
        val out = MutableList(originals.size) { "" }
        for (k in nonBlankIndices.indices) {
            val origIdx = nonBlankIndices[k]
            val orig = originals[origIdx].trim()
            val trans = translated.getOrNull(k)?.trim().orEmpty()
            if (trans.isNotBlank() && !trans.equals(orig, ignoreCase = true)) {
                out[origIdx] = trans
            }
        }
        return out
    }

    /** Extracts concatenated translated text from the `translate_a/single` JSON array response. */
    internal fun parseTranslateResponse(rawJson: String): String {
        val root = runCatching { JsonParser.array().from(rawJson) }.getOrNull() ?: return ""
        val sentences = root.getOrNull(0) as? JsonArray ?: return ""
        val sb = StringBuilder()
        for (i in 0 until sentences.size) {
            val entry = sentences.getOrNull(i) as? JsonArray ?: continue
            val part = entry.getOrNull(0) as? String ?: continue
            sb.append(part)
        }
        return sb.toString()
    }

    private fun fetchTranslation(client: OkHttpClient, text: String, targetLang: String): String {
        val url = ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", "auto")
            .addQueryParameter("tl", targetLang)
            .addQueryParameter("dt", "t")
            .addQueryParameter("q", text)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "VELVET (personal music player)")
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Translate HTTP ${response.code}")
            response.body.string()
        }
    }

    fun clearCache() {
        cache.clear()
    }
}
