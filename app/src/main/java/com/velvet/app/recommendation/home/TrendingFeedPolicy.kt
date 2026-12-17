package com.velvet.app.recommendation.home

import com.velvet.app.data.Song
import java.util.concurrent.TimeUnit

/**
 * Pure policy for the Home Trending shelf.
 *
 * Trending songs still come from real YouTube Music charts; this policy only rotates the verified
 * top slice and scopes supplement queries to the selected languages so the visible first page
 * cannot freeze on the same two or three entries.
 */
object TrendingFeedPolicy {

    private val BUCKET_MS = TimeUnit.HOURS.toMillis(6)

    fun bucket(nowMillis: Long): Long = Math.floorDiv(nowMillis, BUCKET_MS)

    fun signature(
        locale: String,
        tasteKey: String,
        languageKey: String,
        bucket: Long,
    ): String = "trending|$locale|$languageKey|$tasteKey|$bucket"

    fun shouldRefresh(
        expectedSignature: String,
        cachedSignature: String?,
        fetchedAtMillis: Long,
        nowMillis: Long,
        maxAgeMillis: Long,
    ): Boolean = cachedSignature != expectedSignature || nowMillis - fetchedAtMillis !in 0 until maxAgeMillis

    /**
     * Rotates only inside the verified chart slice. Every returned song came from the real chart;
     * outside the top slice the original chart order is preserved.
     */
    fun rotateTopTracks(songs: List<Song>, seed: Long, topN: Int = 12): List<Song> {
        if (songs.size <= 1 || topN <= 1) return songs
        val window = minOf(topN, songs.size)
        val offset = Math.floorMod(seed, window.toLong()).toInt()
        if (offset == 0) return songs
        val head = songs.take(window)
        return head.drop(offset) + head.take(offset) + songs.drop(window)
    }

    /** Supplement queries always carry a selected language and rotate deterministically per bucket. */
    fun buildSupplementQueries(
        languages: List<String>,
        genres: List<String>,
        bucket: Long,
    ): List<String> {
        val langPool = languages.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (langPool.isEmpty()) return emptyList()
        val rotatedLangs = rotate(langPool, bucket)
        val rotatedGenres = rotate(genres.map { it.trim() }.filter { it.isNotBlank() }.distinct(), bucket + 1)
        val primary = rotatedLangs.first()
        return buildList {
            rotatedGenres.take(2).forEach { add("$primary $it top hit songs") }
            rotatedLangs.take(2).forEach { add("$it top hit songs") }
        }.distinct().take(3)
    }

    /**
     * Filters out tracks written in foreign scripts (Hangul/Korean, Kana/Japanese, CJK/Chinese,
     * Cyrillic, Arabic, Thai) unless that language is explicitly selected in [preferredLanguageIds].
     */
    fun filterAllowedLanguages(
        songs: List<Song>,
        preferredLanguageIds: Set<String>,
    ): List<Song> {
        if (preferredLanguageIds.isEmpty()) return songs
        val normalized = preferredLanguageIds.mapTo(mutableSetOf()) { it.trim().lowercase() }
        return songs.filter { isAllowedForPreferredLanguages(it, normalized) }
    }

    fun isAllowedForPreferredLanguages(
        song: Song,
        normalizedPreferredLanguageIds: Set<String>,
    ): Boolean {
        if (normalizedPreferredLanguageIds.isEmpty()) return true
        val text = "${song.title} ${song.artist}"
        for (ch in text) {
            val code = ch.code
            val isHangul = code in 0xAC00..0xD7AF || code in 0x1100..0x11FF || code in 0x3130..0x318F
            if (isHangul && "ko" !in normalizedPreferredLanguageIds) return false

            val isKana = code in 0x3040..0x30FF
            if (isKana && "ja" !in normalizedPreferredLanguageIds) return false

            val isCjk = code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF
            if (isCjk && "zh" !in normalizedPreferredLanguageIds && "ja" !in normalizedPreferredLanguageIds) return false

            val isCyrillic = code in 0x0400..0x04FF
            if (isCyrillic &&
                "ru" !in normalizedPreferredLanguageIds &&
                "uk" !in normalizedPreferredLanguageIds &&
                "bg" !in normalizedPreferredLanguageIds &&
                "sr" !in normalizedPreferredLanguageIds
            ) return false

            val isArabic = code in 0x0600..0x06FF
            if (isArabic &&
                "ar" !in normalizedPreferredLanguageIds &&
                "fa" !in normalizedPreferredLanguageIds &&
                "ur" !in normalizedPreferredLanguageIds
            ) return false

            val isThai = code in 0x0E00..0x0E7F
            if (isThai && "th" !in normalizedPreferredLanguageIds) return false
        }
        return true
    }

    private fun <T> rotate(items: List<T>, seed: Long): List<T> {
        if (items.size <= 1) return items
        val offset = Math.floorMod(seed, items.size.toLong()).toInt()
        if (offset == 0) return items
        return items.drop(offset) + items.take(offset)
    }
}
