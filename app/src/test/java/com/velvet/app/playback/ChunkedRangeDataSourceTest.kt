package com.velvet.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
        // Start
        assertEquals(0L..524_287L, ChunkedRangeMath.nextChunkRange(0L, total))
        // Middle
        assertEquals(524_288L..1_048_575L, ChunkedRangeMath.nextChunkRange(524_288L, total))
        // Last partial piece
        assertEquals(1_048_576L..1_199_999L, ChunkedRangeMath.nextChunkRange(1_048_576L, total))
        // Seek into middle
        assertEquals(900_000L..1_199_999L, ChunkedRangeMath.nextChunkRange(900_000L, total))
        // Past EOF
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
}
