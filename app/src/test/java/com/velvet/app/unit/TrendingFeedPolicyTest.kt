package com.velvet.app.unit

import com.velvet.app.data.Song
import com.velvet.app.recommendation.home.TrendingFeedPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class TrendingFeedPolicyTest {

    private fun song(id: String) = Song(id = id, title = id, artist = "Artist")

    @Test
    fun trendingBucketUsesSixHourWindows() {
        val bucketMs = TimeUnit.HOURS.toMillis(6)
        val start = 7L * bucketMs + 1_000L
        val boundary = 7L * bucketMs

        assertEquals(7L, TrendingFeedPolicy.bucket(start))
        assertEquals(7L, TrendingFeedPolicy.bucket(boundary + bucketMs - 1))
        assertEquals(8L, TrendingFeedPolicy.bucket(boundary + bucketMs))
    }

    @Test
    fun signatureChangesWithBucketTasteAndLanguage() {
        val base = TrendingFeedPolicy.signature("en-IN", "tasteA", "hindi|punjabi", 7L)

        assertEquals(base, TrendingFeedPolicy.signature("en-IN", "tasteA", "hindi|punjabi", 7L))
        assertFalse(base == TrendingFeedPolicy.signature("en-IN", "tasteA", "hindi|punjabi", 8L))
        assertFalse(base == TrendingFeedPolicy.signature("en-IN", "tasteB", "hindi|punjabi", 7L))
        assertFalse(base == TrendingFeedPolicy.signature("en-IN", "tasteA", "english", 7L))
    }

    @Test
    fun cacheIsReusedOnlyForMatchingFreshSignature() {
        val signature = "trending|en-IN|hindi|taste|7"
        val now = 10_000L

        assertFalse(
            TrendingFeedPolicy.shouldRefresh(
                expectedSignature = signature,
                cachedSignature = signature,
                fetchedAtMillis = now - 1_000L,
                nowMillis = now,
                maxAgeMillis = 5_000L,
            ),
        )
        assertTrue(
            TrendingFeedPolicy.shouldRefresh(
                expectedSignature = signature,
                cachedSignature = "trending|en-IN|english|taste|7",
                fetchedAtMillis = now - 1_000L,
                nowMillis = now,
                maxAgeMillis = 5_000L,
            ),
        )
        assertTrue(
            TrendingFeedPolicy.shouldRefresh(
                expectedSignature = signature,
                cachedSignature = signature,
                fetchedAtMillis = now - 6_000L,
                nowMillis = now,
                maxAgeMillis = 5_000L,
            ),
        )
    }

    @Test
    fun rotationChangesVisibleChartSliceWithoutInventingSongs() {
        val chart = (1..20).map { song("s$it") }

        assertEquals(chart, TrendingFeedPolicy.rotateTopTracks(chart, seed = 0L, topN = 12))
        val rotated = TrendingFeedPolicy.rotateTopTracks(chart, seed = 3L, topN = 12)

        assertEquals("s4", rotated.first().id)
        assertEquals(chart.map { it.id }.toSet(), rotated.map { it.id }.toSet())
        assertEquals(chart.drop(12).map { it.id }, rotated.drop(12).map { it.id })
    }

    @Test
    fun supplementQueriesStayLanguageScopedAndRotatePerBucket() {
        val first = TrendingFeedPolicy.buildSupplementQueries(
            languages = listOf("Hindi", "Punjabi"),
            genres = listOf("Romance", "Indie"),
            bucket = 10L,
        )
        val next = TrendingFeedPolicy.buildSupplementQueries(
            languages = listOf("Hindi", "Punjabi"),
            genres = listOf("Romance", "Indie"),
            bucket = 11L,
        )

        assertTrue(first.isNotEmpty())
        assertTrue(first.all { it.contains("Hindi") || it.contains("Punjabi") })
        assertTrue(next.isNotEmpty())
        assertTrue(next.all { it.contains("Hindi") || it.contains("Punjabi") })
        assertFalse(first == next)
        assertEquals("Hindi Indie top hit songs", first.first())
        assertEquals("Punjabi Romance top hit songs", next.first())
        assertTrue(TrendingFeedPolicy.buildSupplementQueries(emptyList(), listOf("Romance"), 10L).isEmpty())
    }
}
