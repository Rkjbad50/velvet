package com.velvet.app.unit

import com.velvet.app.data.charts.ChartParser
import com.velvet.app.data.charts.asSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartParserTest {

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResourceAsStream(name)) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    @Test
    fun parsesRealTrendingPlaylistInYouTubeOrder() {
        val tracks = ChartParser.parse(fixture("chart_songs_probe_IN.json"))

        assertEquals(20, tracks.size)
        assertEquals(1, tracks.first().rank)
        assertEquals(20, tracks.last().rank)
        assertTrue(tracks.all { it.videoId.isNotBlank() })
        assertTrue(tracks.all { it.title.isNotBlank() })
        assertTrue(tracks.first().thumbnailUrl?.startsWith("http") == true)
        assertEquals("2pIRdpQhvpU", tracks.first().videoId)
        assertEquals((1..20).toList(), tracks.map { it.rank })
    }

    @Test
    fun chartTracksConvertToNormalSongsForPlayback() {
        val track = ChartParser.parse(fixture("chart_songs_probe_IN.json")).first()

        val song = track.asSong()

        assertEquals(track.videoId, song.id)
        assertEquals(track.title, song.title)
        assertEquals(track.artist, song.artist)
        assertEquals(track.thumbnailUrl, song.thumb)
    }

    @Test
    fun chartLandingPageHasNoSongShelfButHasTheTrendingPlaylistId() {
        val raw = fixture("chart_probe_IN.json")

        assertTrue(ChartParser.parse(raw).isEmpty())
        assertEquals("VLOLAK5uy_lSTp1DIuzZBUyee3kDsXwPgP25WdfwB40", ChartParser.chartPlaylistId(raw))
    }

    @Test
    fun emptyBrokenOrMissingJsonReturnsEmptyList() {
        assertTrue(ChartParser.parse(null).isEmpty())
        assertTrue(ChartParser.parse("").isEmpty())
        assertTrue(ChartParser.parse("not json at all").isEmpty())
        assertTrue(ChartParser.parse("{\"contents\":").isEmpty())
    }

    @Test
    fun capsAtFiftyTracksAndSkipsMissingVideoIds() {
        val raw = buildString {
            append("{\"contents\":{\"musicPlaylistShelfRenderer\":{\"contents\":[")
            append((1..51).joinToString(",") { index ->
                val id = if (index == 2) "" else "video$index"
                "{\"musicResponsiveListItemRenderer\":{\"playlistItemData\":{\"videoId\":\"$id\"}," +
                    "\"flexColumns\":[{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"Title $index\"}]}}}]}}"
            })
            append("]}}}")
        }

        val tracks = ChartParser.parse(raw)

        assertEquals(50, tracks.size)
        assertTrue(tracks.none { it.videoId.isBlank() })
        assertEquals("video1", tracks.first().videoId)
        assertEquals("video51", tracks.last().videoId)
    }
}
