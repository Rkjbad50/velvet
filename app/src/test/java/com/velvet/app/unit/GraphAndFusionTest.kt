package com.velvet.app.unit

import com.grack.nanojson.JsonParser
import com.velvet.app.data.Song
import com.velvet.app.data.YouTubeMusicInnertube
import com.velvet.app.data.YtRadioPager
import com.velvet.app.data.readAutomixBootstrap
import com.velvet.app.data.readSimilarArtists
import com.velvet.app.playback.QueueManager
import com.velvet.app.ranking.ReciprocalRankFusion
import com.velvet.app.recommendation.engine.EndlessPlaybackController
import com.velvet.app.recommendation.graph.CoPlayGraph
import com.velvet.app.recommendation.graph.DiversitySequencer
import com.velvet.app.recommendation.graph.GraphEdge
import com.velvet.app.recommendation.graph.GraphRadioEngine
import com.velvet.app.recommendation.graph.MultiSeedRadio
import com.velvet.app.recommendation.graph.RadioSeed
import com.velvet.app.recommendation.graph.RadioSeedTokens
import com.velvet.app.recommendation.graph.SequenceItem
import com.velvet.app.search.FusionDoc
import com.velvet.app.search.SearchFusionRanker
import com.velvet.app.search.SearchIntent
import com.velvet.app.search.SearchPageCache
import com.velvet.app.search.SearchTextModel
import com.velvet.app.search.TextField
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the two ranking engines that replace hand-tuned additive scoring:
 * the co-play graph autoplay path and the reciprocal-rank-fusion search path.
 */
class GraphAndFusionTest {

    // ---------------- Reciprocal rank fusion ----------------

    @Test
    fun fusionPrefersAConsistentRunnerUpOverAOneOffTopHit() {
        val fused = ReciprocalRankFusion.fuse(
            listOf(
                ReciprocalRankFusion.RankedList(listOf("x", "a", "b"), 1.0),
                ReciprocalRankFusion.RankedList(listOf("y", "a"), 1.0),
            ),
        )
        assertTrue((fused["a"] ?: 0.0) > (fused["x"] ?: 0.0))
        assertTrue((fused["a"] ?: 0.0) > (fused["y"] ?: 0.0))
    }

    @Test
    fun fusionIgnoresIdsThatAreAbsentFromAList() {
        val fused = ReciprocalRankFusion.fuse(listOf(ReciprocalRankFusion.RankedList(listOf("a"), 1.0)))
        assertEquals(null, fused["missing"])
    }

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

    // ---------------- Autoplay ranking ----------------

    @Test
    fun autoplayCombinesLiveRadioAndLearnedGraphAndExcludesTheSeed() {
        val graph = CoPlayGraph()
        graph.recordRadioPanel("seed", listOf("b", "c", "d"), atMillis = 1_000_000L)
        graph.recordPlayback("seed", "b", 1.0, false, 1_000_000L)
        graph.recordRadioPanel("b", listOf("far", "far2"), atMillis = 1_000_000L)

        val ranked = GraphRadioEngine(graph).rank(
            seeds = listOf(RadioSeed("seed", 1.0)),
            liveRadioPanel = mapOf("seed" to listOf("live1", "b", "live2")),
            featureSimilarity = mapOf("feat1" to 0.9),
            exclude = setOf("seed"),
        )
        val ids = ranked.map { it.id }

        assertTrue(!ids.contains("seed"))
        assertTrue(ids.contains("live1"))
        assertTrue(ids.contains("c"))
        assertTrue(ids.contains("far"))
        assertTrue(ids.contains("feat1"))
        assertEquals(ranked.map { it.score }.sortedDescending(), ranked.map { it.score })
    }

    @Test
    fun aCandidateAgreedOnByTwoSignalsOutranksASingleSignalHit() {
        val graph = CoPlayGraph()
        graph.recordRadioPanel("seed", listOf("b", "c"), atMillis = 1_000_000L)
        graph.recordPlayback("seed", "b", 1.0, false, 1_000_000L)

        val ranked = GraphRadioEngine(graph).rank(
            seeds = listOf(RadioSeed("seed", 1.0)),
            liveRadioPanel = mapOf("seed" to listOf("live1", "b")),
        )
        val agree = ranked.first { it.id == "b" }
        val liveOnly = ranked.first { it.id == "live1" }

        assertTrue(agree.signals.contains("graph"))
        assertTrue(agree.signals.contains("live_radio"))
        assertTrue(agree.score > liveOnly.score)
    }

    @Test
    fun emptySeedsProduceNoCandidates() {
        assertTrue(GraphRadioEngine(CoPlayGraph()).rank(emptyList()).isEmpty())
    }

    // ---------------- Sequencing / diversity ----------------

    @Test
    fun theSameArtistNeverRepeatsInsideTheGap() {
        val pool = ArrayList<SequenceItem>()
        for (i in 0 until 5) {
            pool.add(SequenceItem("ar$i", 1.0 - i * 0.01, "arijit", "albumA", setOf("romantic", "hindi")))
        }
        for (i in 0 until 5) {
            pool.add(SequenceItem("ot$i", 0.80 - i * 0.01, "other$i", "albumB$i", setOf("party", "hindi")))
        }

        val sequence = DiversitySequencer().sequence(pool, 6)
        assertEquals(6, sequence.size)
        assertEquals("ar0", sequence.first().id)

        for (i in sequence.indices) {
            for (j in i + 1 until sequence.size) {
                val sameArtist = sequence[i].artistKey == sequence[j].artistKey
                assertTrue("artist repeated at $i and $j", !sameArtist || j - i >= 3)
            }
        }
    }

    @Test
    fun impossibleGapsRelaxInsteadOfShorteningTheQueue() {
        val pool = (0 until 6).map { SequenceItem("solo$it", 1.0 - it * 0.01, "oneArtist", "oneAlbum", emptySet()) }
        assertEquals(6, DiversitySequencer().sequence(pool, 6).size)
    }

    // ---------------- Search text relevance ----------------

    @Test
    fun exactTitleBeatsKeywordStuffingAndAlternateVersions() {
        val scores = SearchTextModel.score(
            "Kesariya",
            listOf(
                listOf(TextField("Kesariya", 3.0), TextField("Arijit Singh", 2.0)),
                listOf(TextField("Kesariya Kesariya Kesariya Full Song", 3.0), TextField("Arijit Singh", 2.0)),
                listOf(TextField("Kesariya Lofi Remix", 3.0), TextField("DJ Someone", 2.0)),
                listOf(TextField("Tum Hi Ho", 3.0), TextField("Arijit Singh", 2.0)),
            ),
        )
        assertTrue(scores[0] > scores[1])
        assertTrue(scores[0] > scores[2])
        assertEquals(0.0, scores[3], 0.0)
        assertEquals(1.0, scores.max(), 0.0)
    }

    @Test
    fun artistIntentWeightsPutTheRealArtistTrackFirst() {
        val scores = SearchTextModel.score(
            "Arijit Singh",
            listOf(
                listOf(TextField("Tum Hi Ho", 1.5), TextField("Arijit Singh", 4.0)),
                listOf(TextField("Arijit Singh Mashup", 1.5), TextField("Random DJ", 4.0)),
            ),
        )
        assertTrue(scores[0] > scores[1])
    }

    @Test
    fun partialAndSingleEditTyposStillMatch() {
        assertTrue(SearchTextModel.score("kesariy", listOf(listOf(TextField("Kesariya", 3.0))))[0] > 0.0)
        assertTrue(SearchTextModel.score("kesaria", listOf(listOf(TextField("Kesariya", 3.0))))[0] > 0.0)
        assertEquals(0.0, SearchTextModel.score("kabira", listOf(listOf(TextField("Kesariya", 3.0))))[0], 0.0)
    }

    @Test
    fun devanagariVowelSignsDoNotSplitWords() {
        assertEquals(listOf("श्री", "हनुमान", "चालीसा"), SearchTextModel.tokens("श्री हनुमान चालीसा"))
    }

    // ---------------- Search fusion ----------------

    @Test
    fun providerOrderPlusAuthorityKeepsTheOriginalOnTop() {
        val ordered = SearchFusionRanker().rank(
            listOf(
                FusionDoc("original", textScore = 1.0, providerRank = 1, authorityScore = 1.0, popularityScore = 0.95),
                FusionDoc("reupload", textScore = 0.8, providerRank = 4, authorityScore = 0.2, popularityScore = 1.0),
                FusionDoc("obscure", textScore = 0.2, providerRank = 9, popularityScore = 0.1),
            ),
            SearchIntent.SONG,
        ).map { it.id }

        assertEquals("original", ordered.first())
        assertTrue(ordered.indexOf("obscure") > ordered.indexOf("reupload"))
    }

    @Test
    fun anUnrequestedAlternateVersionIsPushedDown() {
        val ordered = SearchFusionRanker().rank(
            listOf(
                FusionDoc("original", textScore = 1.0, providerRank = 1, authorityScore = 1.0),
                FusionDoc("remix", textScore = 0.7, providerRank = 2, authorityScore = 0.4, variantPenalty = 1.0),
            ),
            SearchIntent.SONG,
        ).map { it.id }
        assertEquals("original", ordered.first())
    }

    @Test
    fun chartMembershipLiftsALowResultButNeverPastAStrongMatch() {
        val documents = listOf(
            FusionDoc("exact", textScore = 1.0, providerRank = 1, authorityScore = 1.0),
            FusionDoc("ringtone", textScore = 0.3, providerRank = 5, authorityScore = 0.15, trendScore = 1.0),
        )
        val ordered = SearchFusionRanker().rank(documents, SearchIntent.SONG).map { it.id }
        assertEquals("exact", ordered.first())
    }

    @Test
    fun fusionWorksWithoutAnyProviderOrder() {
        val ordered = SearchFusionRanker().rank(
            listOf(
                FusionDoc("weak", textScore = 0.2, authorityScore = 0.15),
                FusionDoc("exact", textScore = 1.0, authorityScore = 1.0),
            ),
            SearchIntent.SONG,
        ).map { it.id }
        assertEquals("exact", ordered.first())
    }

    @Test
    fun emptyInputIsSafe() {
        assertTrue(SearchFusionRanker().rank(emptyList()).isEmpty())
        assertTrue(SearchTextModel.score("anything", emptyList()).isEmpty())
        assertTrue(CoPlayGraph().neighbours("nothing").isEmpty())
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
                            { "text": "Song" }, { "text": " • " },
                            { "text": "Arijit Singh" }, { "text": " • " },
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
    fun endlessPlaybackControllerRespectsSuppressionAndEligibility() = runBlocking {
        val appended = mutableListOf<String>()
        val controller = EndlessPlaybackController(
            fetchRecommendations = { _, _ -> listOf("played1", "ok1", "bad1", "ok2", "ok1") },
            isEligible = { it.startsWith("ok") },
            append = { appended.addAll(it) },
        )
        controller.suppressed = true
        controller.onQueueCompleted(listOf("q1"), setOf("played1"))
        assertTrue(appended.isEmpty())

        controller.suppressed = false
        controller.onQueueCompleted(listOf("q1"), setOf("played1"))
        assertEquals(listOf("ok1", "ok2"), appended)
    }

    @Test
    fun searchPageCacheKeysByNormalizedQueryAndTokenAndInvalidates() {
        val cache = SearchPageCache<String>(maxEntries = 10)
        cache.put("  Kesariya ", null, listOf("p1"))
        cache.put("kesariya", "CONT1", listOf("p2"))
        assertEquals(listOf("p1"), cache.get("kesariya", null))
        assertEquals(listOf("p2"), cache.get("KESARIYA", "CONT1"))
        cache.invalidate()
        assertEquals(null, cache.get("kesariya", null))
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
