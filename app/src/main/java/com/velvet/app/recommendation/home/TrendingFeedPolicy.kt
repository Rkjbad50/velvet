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

    private fun <T> rotate(items: List<T>, seed: Long): List<T> {
        if (items.size <= 1) return items
        val offset = Math.floorMod(seed, items.size.toLong()).toInt()
        if (offset == 0) return items
        return items.drop(offset) + items.take(offset)
    }
}
