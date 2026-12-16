package com.velvet.app.unit

import com.velvet.app.recommendation.ranking.QueueFiller
import com.velvet.app.recommendation.ranking.RankFacts
import com.velvet.app.recommendation.ranking.Scene
import com.velvet.app.recommendation.ranking.SceneRanker
import com.velvet.app.recommendation.ranking.SceneRegistry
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
}
