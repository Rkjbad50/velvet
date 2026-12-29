package com.velvet.app.search

import com.grack.nanojson.JsonParser
import com.velvet.app.data.AlbumRef
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeaturedForYouTest {

    @Test
    fun parseNewReleases_extractsAlbumsFromGridRenderer() {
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
                              "items": [
                                {
                                  "musicTwoRowItemRenderer": {
                                    "title": { "runs": [{ "text": "Aashiqui 2" }] },
                                    "subtitle": { "runs": [{ "text": "Album • Mithoon • 2013" }] },
                                    "navigationEndpoint": {
                                      "browseEndpoint": {
                                        "browseId": "MPREb_aashiqui2",
                                        "browseEndpointContextSupportedConfigs": {
                                          "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                        }
                                      }
                                    },
                                    "thumbnailRenderer": {
                                      "musicThumbnailRenderer": {
                                        "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/a=w544-h544", "width": 544, "height": 544 }] }
                                      }
                                    }
                                  }
                                }
                              ]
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

        val cards = VelvetBrowse.parseNewReleases(JsonParser.`object`().from(raw))
        assertEquals(1, cards.size)
        assertEquals("Aashiqui 2", cards[0].title)
        assertTrue(cards[0].target is BrowseTarget.AlbumTarget)
    }

    @Test
    fun rankActiveArtists_prioritizesRecentAndLikedActivity() {
        val recent = listOf(
            Song(id = "1", title = "Song A", artist = "Arijit Singh, Pritam"),
            Song(id = "2", title = "Song B", artist = "Arijit Singh"),
            Song(id = "3", title = "Song C", artist = "Pawan Singh"),
        )
        val liked = listOf(
            Song(id = "4", title = "Song D", artist = "Shreya Ghoshal"),
            Song(id = "5", title = "Song E", artist = "Pawan Singh"),
        )
        val followed = listOf(ArtistRef(url = "https://music.youtube.com/channel/UC1", name = "Sonu Nigam"))

        val ranked = FeaturedForYou.rankActiveArtists(
            recent = recent,
            liked = liked,
            followedArtists = followed,
            preferredArtists = listOf("Kishore Kumar"),
            limit = 4,
        )
        assertEquals("Arijit Singh", ranked.first())
        assertTrue(ranked.contains("Pawan Singh"))
    }

    @Test
    fun buildAlbumQueries_adaptsToLanguageRegionGenresAndArtists() {
        val queries = FeaturedForYou.buildAlbumQueries(
            regionCode = "IN",
            languages = listOf("Hindi", "Bhojpuri"),
            activeArtists = listOf("Arijit Singh", "Pawan Singh"),
            genres = listOf("Romantic"),
            seed = 0L,
        )
        assertTrue(queries.contains("Arijit Singh album"))
        assertTrue(queries.contains("Pawan Singh album"))
        assertTrue(queries.contains("Hindi new albums India"))
        assertTrue(queries.contains("Bhojpuri hit albums"))
    }

    @Test
    fun isAlbumAllowedForLanguages_filtersUnselectedForeignScripts() {
        val korean = AlbumRef(url = "MPREb_k", title = "사랑 노래", subtitle = "Album • BTS", isAlbum = true)
        val hindi = AlbumRef(url = "MPREb_h", title = "Animal", subtitle = "Album • Pritam", isAlbum = true)

        assertFalse(FeaturedForYou.isAlbumAllowedForLanguages(korean, setOf("hi", "en")))
        assertTrue(FeaturedForYou.isAlbumAllowedForLanguages(korean, setOf("ko", "en")))
        assertTrue(FeaturedForYou.isAlbumAllowedForLanguages(hindi, setOf("hi")))
    }

    @Test
    fun mergeAndInterleave_deduplicatesAndRoundRobins() {
        val a1 = AlbumRef(url = "https://music.youtube.com/browse/MPREb_1", title = "One", subtitle = "Artist A", isAlbum = true)
        val a2 = AlbumRef(url = "https://music.youtube.com/browse/MPREb_2", title = "Two", subtitle = "Artist A", isAlbum = true)
        val b1 = AlbumRef(url = "https://music.youtube.com/browse/MPREb_1", title = "One", subtitle = "Artist A", isAlbum = true)
        val b2 = AlbumRef(url = "https://music.youtube.com/browse/MPREb_3", title = "Three", subtitle = "Artist B", isAlbum = true)

        val merged = FeaturedForYou.mergeAndInterleave(listOf(listOf(a1, a2), listOf(b1, b2)))
        assertEquals(listOf("One", "Three", "Two"), merged.map { it.title })
    }
}
