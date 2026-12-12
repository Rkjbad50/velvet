package com.velvet.app.unit

import com.velvet.app.data.charts.ChartRepository
import com.velvet.app.data.charts.ChartResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChartRepositoryTest {

    @JvmField
    @Rule
    val tmp = TemporaryFolder()

    private fun fixture(): String =
        requireNotNull(javaClass.classLoader?.getResourceAsStream("chart_songs_probe_IN.json"))
            .bufferedReader()
            .use { it.readText() }

    @Test
    fun successfulFetchIsCachedAndFreshCallSkipsNetwork() = runBlocking {
        var calls = 0
        var now = 1_000_000L
        val repo = ChartRepository(
            filesDir = tmp.root,
            fetcher = { calls++; fixture() },
            nowMs = { now },
        )

        val first = repo.getTrending("in") as ChartResult.Ready
        val second = repo.getTrending("IN") as ChartResult.Ready

        assertEquals(20, first.tracks.size)
        assertFalse(first.isStale)
        assertFalse(second.isStale)
        assertEquals(1, calls)
        assertTrue(File(tmp.root, "charts/trending_IN.json").exists())
    }

    @Test
    fun expiredCacheIsRefreshedFromTheNetwork() = runBlocking {
        var calls = 0
        var now = 1_000_000L
        val repo = ChartRepository(
            filesDir = tmp.root,
            fetcher = { calls++; fixture() },
            nowMs = { now },
        )

        repo.getTrending("IN")
        now += 7L * 60 * 60 * 1000
        val refreshed = repo.getTrending("IN") as ChartResult.Ready

        assertEquals(2, calls)
        assertFalse(refreshed.isStale)
        assertEquals(20, refreshed.tracks.size)
    }

    @Test
    fun failedFetchAfterCacheExpiryReturnsStaleTracks() = runBlocking {
        var now = 1_000_000L
        var online = true
        val repo = ChartRepository(
            filesDir = tmp.root,
            fetcher = { if (online) fixture() else error("offline") },
            nowMs = { now },
        )

        repo.getTrending("IN")
        online = false
        now += 7L * 60 * 60 * 1000
        val stale = repo.getTrending("IN") as ChartResult.Ready

        assertTrue(stale.isStale)
        assertEquals(20, stale.tracks.size)
        assertEquals("2pIRdpQhvpU", stale.tracks.first().videoId)
    }

    @Test
    fun noCacheAndFailedFetchReturnsErrorInsteadOfEmptyReady() = runBlocking {
        val repo = ChartRepository(
            filesDir = tmp.root,
            fetcher = { error("offline") },
            nowMs = { 1_000_000L },
        )

        val result = repo.getTrending("IN")

        assertTrue(result is ChartResult.Error)
        assertEquals("Couldn't load trending. Tap to retry.", (result as ChartResult.Error).message)
    }

    @Test
    fun brokenCacheIsIgnoredAndFetchStillWorks() = runBlocking {
        val cacheDir = File(tmp.root, "charts")
        cacheDir.mkdirs()
        File(cacheDir, "trending_IN.json").writeText("{ broken")
        val repo = ChartRepository(
            filesDir = tmp.root,
            fetcher = { fixture() },
            nowMs = { 1_000_000L },
        )

        val result = repo.getTrending("IN") as ChartResult.Ready

        assertEquals(20, result.tracks.size)
        assertFalse(result.isStale)
    }
}
