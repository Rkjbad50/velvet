package com.velvet.app.playback

import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class ChunkedRangeDataSourceTest {

    @Test
    fun `matches only googlevideo hosts`() {
        assertTrue(ChunkedRangeMath.isYouTubeGoogleVideo("rr1---sn-abc.googlevideo.com"))
        assertTrue(ChunkedRangeMath.isYouTubeGoogleVideo("googlevideo.com"))
        assertFalse(ChunkedRangeMath.isYouTubeGoogleVideo("aac.saavncdn.com"))
        assertFalse(ChunkedRangeMath.isYouTubeGoogleVideo("notgooglevideo.com"))
        assertFalse(ChunkedRangeMath.isYouTubeGoogleVideo(null))
    }

    @Test
    fun `extracts clen query parameter safely`() {
        assertEquals(2_000_000L, ChunkedRangeMath.extractClen("itag=251&clen=2000000&lmt=123"))
        assertNull(ChunkedRangeMath.extractClen("itag=251&lmt=123"))
        assertNull(ChunkedRangeMath.extractClen("clen=0"))
        assertNull(ChunkedRangeMath.extractClen(null))
    }

    @Test
    fun `computes start, middle, last, and seek ranges accurately`() {
        val total = 1_200_000L
        assertEquals(0L..524_287L, ChunkedRangeMath.nextChunkRange(0L, total))
        assertEquals(524_288L..1_048_575L, ChunkedRangeMath.nextChunkRange(524_288L, total))
        assertEquals(1_048_576L..1_199_999L, ChunkedRangeMath.nextChunkRange(1_048_576L, total))
        assertEquals(900_000L..1_199_999L, ChunkedRangeMath.nextChunkRange(900_000L, total))
        assertNull(ChunkedRangeMath.nextChunkRange(1_200_000L, total))
    }

    @Test
    fun `replaceRangeParam updates existing range without duplicating`() {
        val u1 = "https://rr1.googlevideo.com/videoplayback?itag=251&clen=1000000"
        assertEquals("$u1&range=0-524287", ChunkedRangeMath.replaceRangeParam(u1, 0L, 524_287L))

        val u2 = "https://rr1.googlevideo.com/videoplayback?range=0-99&itag=251&clen=1000000"
        assertEquals(
            "https://rr1.googlevideo.com/videoplayback?itag=251&clen=1000000&range=524288-999999",
            ChunkedRangeMath.replaceRangeParam(u2, 524_288L, 999_999L),
        )
    }

    @Test
    fun `close always closes upstream for googlevideo url without clen`() {
        var openCount = 0
        var closeCount = 0
        val ctrl = ChunkedRangeController(
            openUpstream = { _, _, _, _ ->
                openCount++
                100L
            },
            readUpstream = { _, _, _ -> 0 },
            closeUpstream = { closeCount++ },
            sleepMs = {},
        )
        ctrl.open(
            url = "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=251",
            host = "rr1---sn-abc.googlevideo.com",
            query = "itag=251",
            position = 0L,
            length = -1L,
        )
        ctrl.close()
        assertEquals(1, openCount)
        assertEquals(1, closeCount)
    }

    @Test
    fun `read retries are capped at MAX_ATTEMPTS per piece not multiplied`() {
        var openCount = 0
        val ctrl = ChunkedRangeController(
            openUpstream = { _, _, _, _ ->
                openCount++
                if (openCount == 1) 524_288L else throw IOException("transient failure")
            },
            readUpstream = { _, _, _ -> throw IOException("read dropped") },
            closeUpstream = {},
            sleepMs = {},
        )
        ctrl.open(
            url = "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=251&clen=1000000",
            host = "rr1---sn-abc.googlevideo.com",
            query = "itag=251&clen=1000000",
            position = 0L,
            length = -1L,
        )
        try {
            ctrl.read(ByteArray(16), 0, 16)
            fail("Expected IOException")
        } catch (_: IOException) {
            // expected
        }
        // 1 initial open in open() + 5 retries in read() = strictly 6 opens total, never 36!
        assertEquals(ChunkedRangeMath.MAX_ATTEMPTS, openCount)
    }

    @Test
    fun `open propagates 403 immediately without retrying`() {
        var openCount = 0
        val forbidden = IOException("HTTP 403")
        val ctrl = ChunkedRangeController(
            openUpstream = { _, _, _, _ ->
                openCount++
                throw forbidden
            },
            readUpstream = { _, _, _ -> 0 },
            closeUpstream = {},
            sleepMs = {},
            httpCodeOf = { e -> if (e === forbidden) 403 else null },
        )
        try {
            ctrl.open(
                url = "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=251&clen=1000000",
                host = "rr1---sn-abc.googlevideo.com",
                query = "itag=251&clen=1000000",
                position = 0L,
                length = -1L,
            )
            fail("Expected 403")
        } catch (e: IOException) {
            assertTrue(e === forbidden)
        }
        assertEquals(1, openCount)
    }
}
