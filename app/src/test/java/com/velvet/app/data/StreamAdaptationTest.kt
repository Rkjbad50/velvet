package com.velvet.app.data

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StreamAdaptationTest {

    @Test
    fun albumPlaylistFallbackUrl_handlesBrowseAndPlaylistUrls() {
        // InnerTube-only album browseId must NEVER be handed to NewPipeExtractor
        assertNull(YouTube.albumPlaylistFallbackUrl("https://music.youtube.com/browse/MPREb_abc123"))
        assertNull(YouTube.albumPlaylistFallbackUrl("MPREb_abc123"))

        // Playlist / OLAK / RDCLAK browse URLs convert cleanly to accepted youtube.com/playlist URLs
        assertEquals(
            "https://www.youtube.com/playlist?list=PL12345",
            YouTube.albumPlaylistFallbackUrl("https://music.youtube.com/browse/VLPL12345"),
        )
        assertEquals(
            "https://www.youtube.com/playlist?list=OLAK5uy_xyz",
            YouTube.albumPlaylistFallbackUrl("https://music.youtube.com/browse/OLAK5uy_xyz"),
        )
        assertEquals(
            "https://www.youtube.com/playlist?list=RDCLAK5uy_mix",
            YouTube.albumPlaylistFallbackUrl("https://music.youtube.com/playlist?list=RDCLAK5uy_mix"),
        )
        assertEquals(
            "https://www.youtube.com/playlist?list=PL999",
            YouTube.albumPlaylistFallbackUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL999"),
        )
    }

    @Test
    fun extractEmbeddedPlaylistId_findsOlakFromWatchPlaylistEndpoint() {
        val raw = """
            {
              "header": {
                "musicDetailHeaderRenderer": {
                  "menu": {
                    "topLevelButtons": [
                      {
                        "buttonRenderer": {
                          "navigationEndpoint": {
                            "watchPlaylistEndpoint": { "playlistId": "OLAK5uy_embedded123" }
                          }
                        }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val json = JsonParser.`object`().from(raw)
        assertEquals("OLAK5uy_embedded123", YouTubeMusicInnertube.extractEmbeddedPlaylistId(json))
    }

    @Test
    fun parseMoodAndGenresJson_parsesSectionsAndButtons() {
        val raw = """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "gridRenderer": {
                              "header": {
                                "gridHeaderRenderer": {
                                  "title": { "runs": [{ "text": "Moods & moments" }] }
                                }
                              },
                              "items": [{
                                "musicNavigationButtonRenderer": {
                                  "buttonText": { "runs": [{ "text": "Chill" }] },
                                  "solid": { "leftStripeColor": 4286141768 },
                                  "clickCommand": {
                                    "browseEndpoint": {
                                      "browseId": "FEmusic_moods_and_genres_category",
                                      "params": "ggMPOg1uX1JOQWZFeDByc2Jm"
                                    }
                                  }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()
        val json = JsonParser.`object`().from(raw)
        val sections = YouTubeMusicInnertube.parseMoodAndGenresJson(json)
        assertEquals(1, sections.size)
        assertEquals("Moods & moments", sections[0].title)
        assertEquals(1, sections[0].items.size)
        val item = sections[0].items[0]
        assertEquals("Chill", item.title)
        assertEquals("FEmusic_moods_and_genres_category", item.browseId)
        assertEquals("ggMPOg1uX1JOQWZFeDByc2Jm", item.params)
        assertNotNull(item.stripeColorArgb)
    }
}
