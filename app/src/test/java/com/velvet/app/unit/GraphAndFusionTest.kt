package com.velvet.app.unit

import com.grack.nanojson.JsonParser
import com.velvet.app.data.Song
import com.velvet.app.data.YouTubeMusicInnertube
import com.velvet.app.data.YtRadioPager
import com.velvet.app.data.readAutomixBootstrap
import com.velvet.app.data.readSimilarArtists
import com.velvet.app.playback.QueueManager
import com.velvet.app.recommendation.graph.CoPlayGraph
import com.velvet.app.recommendation.graph.GraphEdge
import com.velvet.app.recommendation.graph.MultiSeedRadio
import com.velvet.app.recommendation.graph.RadioSeedTokens
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the co-play graph, InnerTube radio parsing/paging, multi-seed radio merging
 * and queue transition tracking.
 */
class GraphAndFusionTest {

    // ---------------- Co-play graph ----------------

    @Test
    fun radioPanelBecomesWeightedNeighboursThatDecayWithPanelPosition() {
        val graph = CoPlayGraph()
        graph.recordRadioPanel("seed", listOf("a", "b", "c", "d", "e", "f", "g", "h", "i", "j"), atMillis = 1_000_000L)

        val neighbours = graph.neighbours("seed")
        assertTrue(neighbours.containsKey("a"))
        assertTrue(neighbours.containsKey("j"))
        assertTrue(graph.weight("seed", "a") > graph.weight("seed", "j"))
        assertEquals(1.0, neighbours.values.sum(), 1e-6)
    }

    @Test
    fun aTrackThatWasNeverASeedStillHasReverseNeighbours() {
        val graph = CoPlayGraph()
        graph.recordRadioPanel("seed", listOf("a", "b", "c"), atMillis = 1_000_000L)
        assertTrue(graph.weight("a", "seed") > 0.0)
    }

    @Test
    fun realPlaybackStrengthensAnEdgeMoreThanASkip() {
        val graph = CoPlayGraph()
        graph.recordRadioPanel("seed", listOf("played", "skipped"), atMillis = 1_000_000L)
        val playedBefore = graph.weight("seed", "played")
        val skippedBefore = graph.weight("seed", "skipped")

        graph.recordPlayback("seed", "played", completionRatio = 1.0, skipped = false, atMillis = 1_000_000L)
        graph.recordPlayback("seed", "skipped", completionRatio = 0.05, skipped = true, atMillis = 1_000_000L)

        val playedGain = graph.weight("seed", "played") - playedBefore
        val skippedGain = graph.weight("seed", "skipped") - skippedBefore
        assertTrue(playedGain > skippedGain)
        assertEquals(0.0, skippedGain, 0.0001)
    }

    @Test
    fun expansionReachesTheSecondRingAndNeverReturnsTheSeed() {
        val graph = CoPlayGraph()
        graph.recordRadioPanel("seed", listOf("b", "c"), atMillis = 1_000_000L)
        graph.recordRadioPanel("b", listOf("far"), atMillis = 1_000_000L)

        val expanded = graph.expand(mapOf("seed" to 1.0), damping = 0.5, limit = 20)
        assertTrue(expanded.containsKey("far"))
        assertTrue(!expanded.containsKey("seed"))
    }

    @Test
    fun fortyFiveDaysHalvesEveryEdgeWeight() {
        val graph = CoPlayGraph()
        graph.recordRadioPanel("seed", listOf("a"), atMillis = 1_000_000L)
        val before = graph.weight("seed", "a")

        graph.decay(1_000_000L + 45L * 86_400_000L)
        val after = graph.weight("seed", "a")

        assertTrue(after > before * 0.45)
        assertTrue(after < before * 0.55)
    }

    @Test
    fun exportAndImportRoundTripTheWholeGraph() {
        val graph = CoPlayGraph()
        graph.recordRadioPanel("seed", listOf("a", "b", "c"), atMillis = 1_000_000L)
        val edges = graph.export()

        val restored = CoPlayGraph()
        restored.import(edges)

        assertEquals(edges.size, restored.edgeCount())
        assertEquals(graph.weight("seed", "b"), restored.weight("seed", "b"), 1e-9)
    }


    @Test
    fun queueManagerTransitionHookFiresOnlyOnTrackChange() {
        val qm = QueueManager()
        val transitions = mutableListOf<Triple<String, String, Long>>()
        qm.lastKnownPositionProvider = { 42_000L }
        qm.onTrackTransition = { fromId, toId, playedMs, _ ->
            transitions.add(Triple(fromId, toId, playedMs))
        }
        val s1 = Song(id = "v1", title = "One", artist = "A", durationSec = 180)
        val s2 = Song(id = "v2", title = "Two", artist = "B", durationSec = 200)
        qm.start(listOf(s1, s2))
        assertTrue(transitions.isEmpty())
        qm.advance(manual = true)
        assertEquals(listOf(Triple("v1", "v2", 42_000L)), transitions)
    }

    @Test
    fun coPlayGraphJsonRoundTripPreservesEdges() {
        val graph = CoPlayGraph()
        graph.recordRadioPanel("seed", listOf("a", "b"), atMillis = 1_000_000L)
        val json = Json { ignoreUnknownKeys = true }
        val encoded = json.encodeToString(graph.export())
        val decoded: List<GraphEdge> = json.decodeFromString(encoded)
        val restored = CoPlayGraph()
        restored.import(decoded)
        assertEquals(graph.edgeCount(), restored.edgeCount())
        assertEquals(graph.weight("seed", "a"), restored.weight("seed", "a"), 1e-9)
    }

    @Test
    fun innertubeSearchBundleParsesMusicCardShelfTopResultSong() {
        val raw = """
        {
          "contents": {
            "tabbedSearchResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicCardShelfRenderer": {
                          "title": { "runs": [{ "text": "Kesariya" }] },
                          "subtitle": { "runs": [
                            { "text": "Song" }, { "text": " â€¢ " },
                            { "text": "Arijit Singh" }, { "text": " â€¢ " },
                            { "text": "4:28" }
                          ]},
                          "onTap": {
                            "watchEndpoint": {
                              "videoId": "BddP6PYo2gs",
                              "watchEndpointMusicSupportedConfigs": {
                                "watchEndpointMusicConfig": {
                                  "musicVideoType": "MUSIC_VIDEO_TYPE_ATV"
                                }
                              }
                            }
                          },
                          "thumbnail": {
                            "musicThumbnailRenderer": {
                              "thumbnail": {
                                "thumbnails": [{ "url": "https://lh3.googleusercontent.com/kesariya", "width": 544, "height": 544 }]
                              }
                            }
                          }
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
        val root = JsonParser.`object`().from(raw)
        val bundle = YouTubeMusicInnertube.parseSearchBundle(root)
        assertEquals(1, bundle.songs.size)
        assertEquals("BddP6PYo2gs", bundle.songs.first().id)
        assertEquals("Kesariya", bundle.songs.first().title)
        assertTrue(bundle.songs.first().isYouTubeMusicCatalog)
    }

    @Test
    fun innertubeNextRadioPageExtractsAutomixPlaylistId() {
        val raw = """
        {
          "contents": {
            "singleColumnMusicWatchNextResultsRenderer": {
              "tabbedRenderer": {
                "watchNextTabbedResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "title": "Up next",
                      "content": {
                        "musicQueueRenderer": {
                          "content": {
                            "playlistPanelRenderer": {
                              "contents": [{
                                "automixPreviewVideoRenderer": {
                                  "content": {
                                    "automixPlaylistVideoRenderer": {
                                      "navigationEndpoint": {
                                        "watchPlaylistEndpoint": {
                                          "playlistId": "RDAMPLOLAK5uy_test"
                                        }
                                      }
                                    }
                                  }
                                }
                              }]
                            }
                          }
                        }
                      }
                    }
                  }]
                }
              }
            }
          }
        }
        """.trimIndent()
        val root = JsonParser.`object`().from(raw)
        val page = YouTubeMusicInnertube.parseNextRadioPageJson(root, excludeVideoId = "BddP6PYo2gs")
        assertEquals("RDAMPLOLAK5uy_test", page.automixPlaylistId)
    }

    @Test
    fun radioBootstrapAndPagerPreserveServerStateAcrossPages() {
        val raw = """
        {
          "contents": {
            "singleColumnMusicWatchNextResultsRenderer": {
              "tabbedRenderer": {
                "watchNextTabbedResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "title": "Up next",
                      "content": {
                        "musicQueueRenderer": {
                          "content": {
                            "playlistPanelRenderer": {
                              "playlistId": "RDAMVM_srv",
                              "params": "wAEB",
                              "playlistSetVideoId": "SET123",
                              "continuations": [{
                                "nextRadioContinuationData": { "continuation": "CONT_NEXT_1" }
                              }],
                              "contents": [{
                                "automixPreviewVideoRenderer": {
                                  "content": {
                                    "automixPlaylistVideoRenderer": {
                                      "navigationEndpoint": {
                                        "watchPlaylistEndpoint": {
                                          "playlistId": "RDAMVM_auto",
                                          "params": "pAuto"
                                        }
                                      }
                                    }
                                  }
                                }
                              }]
                            }
                          }
                        }
                      }
                    }
                  }]
                }
              }
            }
          }
        }
        """.trimIndent()
        val root = JsonParser.`object`().from(raw)
        val bootstrap = root.readAutomixBootstrap()
        assertEquals("RDAMVM_auto", bootstrap?.playlistId)
        assertEquals("pAuto", bootstrap?.params)

        val pager = YtRadioPager("BddP6PYo2gs")
        assertTrue(pager.onResponse(root))
        assertEquals("RDAMVM_srv", pager.playlistId)
        assertEquals("wAEB", pager.params)
        assertEquals("SET123", pager.playlistSetVideoId)
        assertEquals("CONT_NEXT_1", pager.continuation)
        assertTrue(pager.hasMore)
    }

    @Test
    fun multiSeedRadioAndTokensFuseAgreedTracksFirst() {
        assertTrue(RadioSeedTokens.isRadioId(RadioSeedTokens.song("abc")))
        assertTrue(RadioSeedTokens.isRadioId(RadioSeedTokens.replayMix("abc")))
        assertTrue(RadioSeedTokens.isRadioId(RadioSeedTokens.genre("pop")))
        assertTrue(RadioSeedTokens.isRadioId(RadioSeedTokens.artist("UC123")))

        val merged = MultiSeedRadio.merge(
            seedPages = mapOf(
                "s1" to listOf("x1", "shared", "x2"),
                "s2" to listOf("y1", "shared", "y2"),
            ),
            weights = mapOf("s1" to 1.0, "s2" to 0.5),
        )
        assertEquals("shared", merged.first())
        assertTrue(!merged.contains("s1") && !merged.contains("s2"))
    }

    @Test
    fun readSimilarArtistsExtractsChannelIdsFromCarousel() {
        val raw = """
        {
          "contents": {
            "sectionListRenderer": {
              "contents": [{
                "musicCarouselShelfRenderer": {
                  "header": {
                    "musicCarouselShelfBasicHeaderRenderer": {
                      "title": { "runs": [{ "text": "Similar artists" }] }
                    }
                  },
                  "contents": [{
                    "musicTwoRowItemRenderer": {
                      "navigationEndpoint": {
                        "browseEndpoint": { "browseId": "UCartist123" }
                      }
                    }
                  }]
                }
              }]
            }
          }
        }
        """.trimIndent()
        val root = JsonParser.`object`().from(raw)
        assertEquals(listOf("UCartist123"), root.readSimilarArtists())
    }
}