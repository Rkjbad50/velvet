package com.velvet.app.unit

import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.data.YouTubeMusicInnertube
import com.velvet.app.data.YtmSearchBundle
import com.velvet.app.recommendation.candidates.CandidatePoolBuilder
import com.velvet.app.recommendation.candidates.CandidateSourceRequest
import com.velvet.app.recommendation.candidates.CandidateSourceResult
import com.velvet.app.recommendation.model.CandidateSourceStatus
import com.velvet.app.recommendation.candidates.RawTrackCandidate
import com.velvet.app.recommendation.candidates.RecommendationCandidateSource
import com.velvet.app.recommendation.engine.DefaultRecommendationEngine
import com.velvet.app.recommendation.features.TrackFeatureRepository
import com.velvet.app.recommendation.identity.RecordingIdentityResolver
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.profile.UserProfileRepository
import com.velvet.app.recommendation.profile.UserTasteSnapshot
import com.velvet.app.search.SearchIndex
import com.velvet.app.search.SearchSectionKind
import com.velvet.app.search.UnifiedSearchEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SearchAndAutoplayVarietyUpgradeTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun hanumanChalisaRanksHighPlayOfficialVersionFirstAndFiltersFakeArtist() = runBlocking {
        assertEquals(7_400_000_000L, YouTubeMusicInnertube.parsePlayCountText("7.4B plays"))
        assertEquals(465_000_000L, YouTubeMusicInnertube.parsePlayCountText("465M plays"))
        assertEquals(120_000L, YouTubeMusicInnertube.parsePlayCountText("120K views"))

        val hariharan = Song(
            id = "hariharan_7b",
            title = "Shree Hanuman Chalisa",
            artist = "Hariharan",
            durationSec = 580,
            viewCount = 7_400_000_000L,
            isYouTubeMusicCatalog = true,
            isTopicRelease = true,
            isUploaderVerified = true,
            hasSquareArtwork = true,
        )
        val shankar = Song(
            id = "shankar_5m",
            title = "Hanuman Chalisa",
            artist = "Shankar Mahadevan",
            durationSec = 310,
            viewCount = 5_000_000L,
            isYouTubeMusicCatalog = true,
        )
        val fakeArtist = ArtistRef(url = "https://music.youtube.com/channel/UCfake", name = "Hanuman Chalisa", subscribers = 250L)
        val realArtist = ArtistRef(url = "https://music.youtube.com/channel/UCreal", name = "Hariharan", subscribers = 5_000_000L)

        // Normalize core treats Shree Hanuman Chalisa and Hanuman Chalisa identically
        assertEquals("hanuman chalisa", SearchIndex.normalizeQueryCore("Shree Hanuman Chalisa"))
        assertEquals(
            SearchIndex.score("hanuman chalisa", hariharan.title, hariharan.artist),
            SearchIndex.score("hanuman chalisa", shankar.title, shankar.artist),
        )

        val engine = UnifiedSearchEngine(
            ytmSearch = {
                YtmSearchBundle(
                    songs = listOf(shankar, hariharan),
                    artists = listOf(fakeArtist, realArtist),
                )
            },
            relatedSongs = { _, _ -> emptyList() },
            fallbackSearch = { YouTube.TopResults(emptyList(), emptyList(), emptyList(), emptyList()) },
        )

        val response = engine.search("hanuman chalisa")
        val topResult = response.sections.first { it.kind == SearchSectionKind.TOP_RESULT }.entities.first()
        val songs = response.sections.first { it.kind == SearchSectionKind.SONGS }.entities
        val artists = response.sections.first { it.kind == SearchSectionKind.ARTISTS }.entities

        assertEquals("hariharan_7b", topResult.song?.id)
        assertEquals("hariharan_7b", songs.first().song?.id)
        assertTrue(artists.any { it.artist?.name == "Hariharan" })
        assertFalse(artists.any { it.artist?.name == "Hanuman Chalisa" })
    }

    @Test
    fun sameCompositionBlockerRejectsAllHanumanChalisaCoversEvenWithVariantTags() {
        val seed = Song(
            id = "seed_hc",
            title = "Shree Hanuman Chalisa",
            artist = "Hariharan",
            durationSec = 580,
            isYouTubeMusicCatalog = true,
        )
        val covers = listOf(
            Song("c1", "Hanuman Chalisa", "Gulshan Kumar", 540),
            Song("c2", "Hanuman Chalisa (Superfast)", "Lakhbir Singh Lakkha", 290),
            Song("c3", "Shri Hanuman Chalisa 108 Times Full Female Version", "Anuradha Paudwal", 600),
            Song("c4", "Om Shree Hanuman Chalisa Lofi Slowed Reverb", "Creator X", 320),
        )
        val distinctDevotional = listOf(
            Song("d1", "Sankatmochan Hanuman Ashtak", "Hariharan", 360),
            Song("d2", "Keejo Kesari Ke Laal", "Lakhbir Singh Lakkha", 410),
            Song("d3", "Hanuman Aarti", "Anuradha Paudwal", 280),
        )

        covers.forEach { cover ->
            assertTrue(
                "Expected cover '${cover.title}' to match seed composition",
                RecordingIdentityResolver.isSameCompositionTitle(seed, cover),
            )
        }
        distinctDevotional.forEach { other ->
            assertFalse(
                "Expected distinct devotional '${other.title}' NOT to be blocked",
                RecordingIdentityResolver.isSameCompositionTitle(seed, other),
            )
        }
    }

    @Test
    fun autoplayThreeConsecutiveRunsProduceVariedSequencesWithoutSameCompositionCovers() = runBlocking {
        val seed = Song(
            id = "seed_hc",
            title = "Shree Hanuman Chalisa",
            artist = "Hariharan",
            durationSec = 580,
            isYouTubeMusicCatalog = true,
            isTopicRelease = true,
            isUploaderVerified = true,
            hasSquareArtwork = true,
        )
        val cover1 = Song("cov_1", "Hanuman Chalisa", "Gulshan Kumar", 540, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true)
        val cover2 = Song("cov_2", "Hanuman Chalisa Superfast", "Artist Z", 300, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true)

        val devotionalPool = listOf(
            Song("dev_01", "Sankatmochan Hanuman Ashtak", "Hariharan", 340, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_02", "Keejo Kesari Ke Laal", "Lakhbir Singh Lakkha", 360, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_03", "Hanuman Aarti", "Anuradha Paudwal", 280, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_04", "Bajrang Baan", "Lakhbir Singh Lakkha", 390, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_05", "Ram Siya Ram", "Sachet Tandon", 230, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_06", "Mangal Bhavan Amangal Hari", "Ravindra Jain", 310, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_07", "Achyutam Keshavam", "Vikram Hazra", 295, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_08", "Shiv Tandav Stotram", "Shankar Mahadevan", 350, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_09", "Gayatri Mantra", "Anuradha Paudwal", 260, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_10", "Om Jai Jagdish Hare", "Lata Mangeshkar", 275, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_11", "Payoji Maine Ram Ratan", "Lata Mangeshkar", 265, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_12", "Shri Krishna Govind Hare", "Jubin Nautiyal", 245, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_13", "Mera Aapki Kripa Se", "Jaya Kishori", 300, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_14", "Raghupati Raghav Raja Ram", "Jagjit Singh", 315, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_15", "Jai Ambe Gauri", "Anuradha Paudwal", 290, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
            Song("dev_16", "Hey Ram Hey Ram", "Jagjit Singh", 330, isYouTubeMusicCatalog = true, isTopicRelease = true, isUploaderVerified = true, hasSquareArtwork = true),
        )

        val allSongs = listOf(cover1, cover2) + devotionalPool
        val fakeSource = object : RecommendationCandidateSource {
            override val sourceId: String = "g1_related"
            override suspend fun fetch(request: CandidateSourceRequest): CandidateSourceResult {
                val cands = allSongs.mapIndexed { idx, s ->
                    RawTrackCandidate(
                        song = s,
                        sourceId = sourceId,
                        sourceRank = idx,
                        retrievalScore = 0.85,
                        evidenceCode = "rdamvm",
                        confidence = 0.85,
                        fetchedAtMillis = 1000L,
                    )
                }
                return CandidateSourceResult(sourceId, cands, 1000L, 5L, CandidateSourceStatus.SUCCESS)
            }
        }

        val featureRepo = TrackFeatureRepository()
        val engine = DefaultRecommendationEngine(
            candidatePoolBuilder = CandidatePoolBuilder(sources = listOf(fakeSource), featureRepository = featureRepo),
            userProfileRepository = object : UserProfileRepository {
                override suspend fun getSnapshot(userScopeId: String, sessionId: String?) = UserTasteSnapshot()
                override suspend fun rebuildIncrementally(userScopeId: String, afterEventId: String?) = UserTasteSnapshot()
                override suspend fun invalidateForNewEvents(userScopeId: String, eventIds: List<String>) {}
                override suspend fun resetLocalProfile(userScopeId: String) {}
            },
            featureRepository = featureRepo,
        )

        val runs = (1..3).map {
            engine.nextSimilar(
                seed = seed,
                mode = RecommendationMode.AUTOPLAY_REFILL,
                limit = 8,
                requestedLanguageIds = setOf("hi"),
            ).candidates.map { it.song }
        }

        runs.forEach { batch ->
            assertEquals(8, batch.size)
            assertFalse("Same-composition cover must never enter queue", batch.any { it.id == "cov_1" || it.id == "cov_2" })
            // No identical primary artist back-to-back
            for (i in 1 until batch.size) {
                assertNotEquals(batch[i - 1].artist, batch[i].artist)
            }
        }

        val order1 = runs[0].map { it.id }
        val order2 = runs[1].map { it.id }
        val order3 = runs[2].map { it.id }
        assertTrue(
            "3 consecutive runs should produce varied track sequences",
            setOf(order1, order2, order3).size >= 2,
        )
    }
}
