package com.velvet.app.unit

import com.velvet.app.data.Song
import com.velvet.app.recommendation.candidates.CandidatePoolBuilder
import com.velvet.app.recommendation.candidates.CandidateSourceRequest
import com.velvet.app.recommendation.candidates.CandidateSourceResult
import com.velvet.app.recommendation.candidates.RawTrackCandidate
import com.velvet.app.recommendation.candidates.RecommendationCandidateSource
import com.velvet.app.recommendation.engine.DefaultRecommendationEngine
import com.velvet.app.recommendation.features.TrackFeatureRepository
import com.velvet.app.recommendation.graph.CoPlayGraph
import com.velvet.app.recommendation.model.CandidateSourceStatus
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.model.RecommendationRequest
import com.velvet.app.recommendation.model.TrackFeatureRecord
import com.velvet.app.recommendation.profile.UserProfileRepository
import com.velvet.app.recommendation.profile.UserTasteSnapshot
import com.velvet.app.recommendation.ranking.QueueFiller
import com.velvet.app.recommendation.ranking.RankFacts
import com.velvet.app.recommendation.ranking.Scene
import com.velvet.app.recommendation.ranking.SceneRanker
import com.velvet.app.recommendation.ranking.SceneRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoplaySceneRankingTest {

    // ---------- registry ----------

    @Test
    fun regionalPopArtistsAreNotUnknown() {
        assertEquals(Scene.REGIONAL_HARYANVI, SceneRegistry.sceneOf("R Maan", "System Pe System"))
        assertEquals(Scene.REGIONAL_HARYANVI, SceneRegistry.sceneOf("Raju Punjabi", "Tu Cheez Lajwab"))
        assertEquals(Scene.REGIONAL_BHOJPURI, SceneRegistry.sceneOf("Pawan Singh", "Dhamaka"))
    }

    @Test
    fun aDevotionalTitleIsDevotionalWhateverTheArtist() {
        assertEquals(Scene.DEVOTIONAL, SceneRegistry.sceneOf("Someone New", "Shree Hanuman Chalisa"))
    }

    // ---------- scene mate ----------

    @Test
    fun twoHaryanviArtistsAreSceneMates() {
        val seed = RankFacts("R Maan", scene = Scene.REGIONAL_HARYANVI)
        val raju = RankFacts("Raju Punjabi", scene = Scene.REGIONAL_HARYANVI)
        assertTrue(SceneRanker.isSceneMate(seed, raju))
    }

    @Test
    fun kishoreKumarIsNotASceneMateOfAHaryanviTrack() {
        val seed = RankFacts("R Maan", scene = Scene.REGIONAL_HARYANVI)
        val kishore = RankFacts("Kishore Kumar", scene = Scene.UNKNOWN)
        assertFalse(SceneRanker.isSceneMate(seed, kishore))
    }

    @Test
    fun sameComposerIsASceneMate() {
        val seed = RankFacts("Ajay-Atul", composer = "Ajay-Atul", scene = Scene.UNKNOWN)
        val other = RankFacts("Shreya Ghoshal", composer = "Ajay-Atul", scene = Scene.UNKNOWN)
        assertTrue(SceneRanker.isSceneMate(seed, other))
    }

    // ---------- the actual screenshot ----------

    @Test
    fun aSceneMateWithLowPopularityBeatsAGenericHitWithHighPopularity() {
        val seed = RankFacts("R Maan", scene = Scene.REGIONAL_HARYANVI)
        val rajuPunjabi = RankFacts("Raju Punjabi", scene = Scene.REGIONAL_HARYANVI)
        val kishoreKumar = RankFacts("Kishore Kumar", scene = Scene.UNKNOWN)

        val rajuScore = SceneRanker.score(relevance = 0.60, seed = seed, candidate = rajuPunjabi, popularityPercentile = 0.10)
        val kishoreScore = SceneRanker.score(relevance = 0.70, seed = seed, candidate = kishoreKumar, popularityPercentile = 1.00)

        assertTrue("Raju Punjabi must outrank Kishore Kumar for an R Maan seed", rajuScore > kishoreScore)
    }

    @Test
    fun theAjayAtulQueueStaysCoherent() {
        val seed = RankFacts("Ajay-Atul", composer = "Ajay-Atul", scene = Scene.UNKNOWN)
        val candidates = listOf(
            RankFacts("Ajay-Atul", composer = "Ajay-Atul", scene = Scene.UNKNOWN) to 0.55,
            RankFacts("Pritam", composer = "Pritam", scene = Scene.UNKNOWN) to 0.95,
        )
        val winner = candidates.maxByOrNull { SceneRanker.score(it.second, seed, it.first, 0.5) }?.first
        assertEquals("Ajay-Atul", winner?.artist)
    }

    // ---------- filler ----------

    @Test
    fun aRichLocalPoolIsNotToppedUpWithGenericTracks() {
        val seed = RankFacts("R Maan", scene = Scene.REGIONAL_HARYANVI)
        val local = (1..15).map { "haryanvi$it" to RankFacts("Raju Punjabi", scene = Scene.REGIONAL_HARYANVI) }
        val general = listOf("kishore1" to RankFacts("Kishore Kumar", scene = Scene.UNKNOWN))

        val queue = QueueFiller.fill(seed, local, general, target = 20)

        assertEquals(15, queue.size)
        assertFalse(queue.contains("kishore1"))
    }

    @Test
    fun aShortLocalPoolStaysShortInsteadOfTurningGeneric() {
        val seed = RankFacts("R Maan", scene = Scene.REGIONAL_HARYANVI)
        val local = (1..3).map { "haryanvi$it" to RankFacts("Raju Punjabi", scene = Scene.REGIONAL_HARYANVI) }
        val general = (1..30).map { "bollywood$it" to RankFacts("Pritam", composer = "Pritam", scene = Scene.UNKNOWN) }

        val queue = QueueFiller.fill(seed, local, general, target = 20)

        assertEquals(3, queue.size)
    }

    @Test
    fun unlistedArtistResolvesSceneDynamicallyFromFeaturesAndAlbum() {
        val haryanviSong = Song(
            id = "dyn_hr_1",
            title = "Desi Vibe",
            artist = "Unknown Indie HR",
            durationSec = 190,
        )
        val haryanviFeatures = TrackFeatureRecord(
            canonicalRecordingId = "dyn_hr_1",
            providerItemId = "dyn_hr_1",
            title = "Desi Vibe",
            durationMs = 190_000L,
            regionIds = setOf("haryanvi"),
        )
        assertEquals(
            Scene.REGIONAL_HARYANVI,
            SceneRegistry.factsFor(haryanviSong, haryanviFeatures).scene,
        )

        val classicalSong = Song(
            id = "dyn_cl_1",
            title = "Evening Raag",
            artist = "Unlisted Pandit",
            durationSec = 240,
        )
        val classicalFeatures = TrackFeatureRecord(
            canonicalRecordingId = "dyn_cl_1",
            providerItemId = "dyn_cl_1",
            title = "Evening Raag",
            durationMs = 240_000L,
            genreIds = mapOf("hindustani classical" to 0.9),
        )
        assertEquals(
            Scene.CLASSICAL,
            SceneRegistry.factsFor(classicalSong, classicalFeatures).scene,
        )

        val bollywoodSong = Song(
            id = "dyn_bw_1",
            title = "Safar",
            artist = "New Playback Singer",
            durationSec = 210,
            album = "Safar (Original Motion Picture Soundtrack)",
        )
        assertEquals(
            Scene.BOLLYWOOD_PLAYBACK,
            SceneRegistry.factsFor(bollywoodSong, null).scene,
        )
    }

    @Test
    fun engineInfersSceneFromG1RelatedConsensusAndAppliesCoPlayGraphBoost() = runBlocking {
        val seedSong = Song(
            id = "seed_unlisted",
            title = "Night Drive",
            artist = "Unlisted New Artist",
            durationSec = 200,
            isTopicRelease = true,
            rawUploaderName = "Unlisted New Artist - Topic",
            preferredMusicSource = true,
        )
        val coPlayedTarget = Song(
            id = "co_played_punjabi",
            title = "Midnight Groove",
            artist = "Fresh Punjabi Artist",
            durationSec = 195,
            album = "Punjabi Hits 2025",
            isTopicRelease = true,
            rawUploaderName = "Fresh Punjabi Artist - Topic",
            preferredMusicSource = true,
            isYouTubeMusicCatalog = true,
        )
        val relatedTitles = listOf(
            "Punjabi Beat Alpha",
            "Midnight Bhangra",
            "Desi Bassline",
            "Chan Sitare",
            "Sheraan Di Gang",
            "Tere Naal Nachna",
            "Lahore Nights",
            "Patiala Peg",
        )
        val relatedSongs = relatedTitles.mapIndexed { i, trackTitle ->
            val idx = i + 1
            Song(
                id = "rel_pa_$idx",
                title = trackTitle,
                artist = "Punjabi Artist $idx",
                durationSec = 190L + idx,
                album = "Punjabi Club Vol $idx",
                isTopicRelease = true,
                rawUploaderName = "Punjabi Artist $idx - Topic",
                preferredMusicSource = true,
                isYouTubeMusicCatalog = true,
            )
        }
        val bollywoodSong = Song(
            id = "bw_other",
            title = "Filmi Melody",
            artist = "Some Playback",
            durationSec = 220,
            album = "Film (Original Motion Picture Soundtrack)",
            isTopicRelease = true,
            rawUploaderName = "Some Playback - Topic",
            preferredMusicSource = true,
            isYouTubeMusicCatalog = true,
        )

        val g1Source = object : RecommendationCandidateSource {
            override val sourceId: String = "g1_related"
            override suspend fun fetch(request: CandidateSourceRequest): CandidateSourceResult {
                val all = listOf(coPlayedTarget) + relatedSongs + listOf(bollywoodSong)
                return CandidateSourceResult(
                    sourceId = sourceId,
                    candidates = all.mapIndexed { index, song ->
                        RawTrackCandidate(
                            song = song,
                            sourceId = sourceId,
                            sourceRank = index + 1,
                            retrievalScore = 0.8 - (index * 0.02),
                            evidenceCode = "g1_test",
                            confidence = 0.8,
                        )
                    },
                    fetchedAtMillis = 1_000L,
                    latencyMillis = 5L,
                    status = CandidateSourceStatus.SUCCESS,
                )
            }
        }

        val fakeProfileRepo = object : UserProfileRepository {
            override suspend fun getSnapshot(userScopeId: String, sessionId: String?) =
                UserTasteSnapshot(generatedAtMillis = 1_000L)
            override suspend fun rebuildIncrementally(userScopeId: String, afterEventId: String?) =
                UserTasteSnapshot(generatedAtMillis = 1_000L)
            override suspend fun invalidateForNewEvents(userScopeId: String, eventIds: List<String>) {}
            override suspend fun resetLocalProfile(userScopeId: String) {}
        }

        val graph = CoPlayGraph().apply {
            recordPlayback(seedSong.id, coPlayedTarget.id, completionRatio = 1.0)
            recordPlayback(seedSong.id, coPlayedTarget.id, completionRatio = 1.0)
        }

        val engine = DefaultRecommendationEngine(
            candidatePoolBuilder = CandidatePoolBuilder(
                sources = listOf(g1Source),
                featureRepository = TrackFeatureRepository(),
            ),
            userProfileRepository = fakeProfileRepo,
            featureRepository = TrackFeatureRepository(),
            coPlayGraphProvider = { graph },
        )

        val result = engine.recommend(
            RecommendationRequest(
                requestId = "test_dynamic_scene_1",
                mode = RecommendationMode.AUTOPLAY_REFILL,
                seedSongs = listOf(seedSong),
                limit = 8,
            ),
        )

        assertTrue(result.candidates.isNotEmpty())
        assertTrue(
            "CoPlayGraph-boosted track should appear in recommendations",
            result.candidates.any { it.song.id == coPlayedTarget.id },
        )
        val firstFewArtists = result.candidates.take(4).map { it.song.artist }.distinct()
        assertTrue(
            "Queue should preserve artist variety, got=${result.candidates.map { "${it.song.id}:${it.song.artist}" }}",
            firstFewArtists.size >= 3,
        )
    }
}
