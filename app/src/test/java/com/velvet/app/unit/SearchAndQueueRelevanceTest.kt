package com.velvet.app.unit

import com.velvet.app.recommendation.filtering.CoherenceFacts
import com.velvet.app.recommendation.filtering.CoherenceScorer
import com.velvet.app.recommendation.filtering.QueueCoherenceGate
import com.velvet.app.recommendation.filtering.SessionTheme
import com.velvet.app.recommendation.filtering.SessionThemeClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchAndQueueRelevanceTest {

    // ---------- B1: theme ----------

    @Test
    fun devotionalAndPartyAreDifferentThemes() {
        assertEquals(SessionTheme.DEVOTIONAL, SessionThemeClassifier.classify("Shree Hanuman Chalisa", "Hariharan", null))
        assertEquals(SessionTheme.PARTY_ITEM, SessionThemeClassifier.classify("Dhinka Chika", "Amrita Kak", null))
    }

    @Test
    fun aDevotionalSeedOnlyAllowsDevotionalFollowers() {
        assertEquals(setOf(SessionTheme.DEVOTIONAL), SessionThemeClassifier.allowedFollowers(SessionTheme.DEVOTIONAL))
    }

    // ---------- B2: the gate ----------

    @Test
    fun aPartyTrackCannotFollowADevotionalSeed() {
        val seed = CoherenceFacts(SessionTheme.DEVOTIONAL, language = "hi")
        val party = CoherenceFacts(SessionTheme.PARTY_ITEM, language = "hi")
        assertFalse(QueueCoherenceGate.isCoherent(seed, party))
    }

    @Test
    fun aRomantic90sTrackCanFollowARomanticSeed() {
        val seed = CoherenceFacts(SessionTheme.ROMANTIC, composer = "Nadeem-Shravan", eraDecade = 1990, language = "hi")
        val next = CoherenceFacts(SessionTheme.ROMANTIC, composer = "Nadeem-Shravan", eraDecade = 1990, language = "hi")
        assertTrue(QueueCoherenceGate.isCoherent(seed, next))
    }

    @Test
    fun theSameCompositionAlwaysQualifies() {
        val seed = CoherenceFacts(SessionTheme.DEVOTIONAL, compositionFamily = "hanuman-chalisa")
        val other = CoherenceFacts(SessionTheme.UNKNOWN, compositionFamily = "hanuman-chalisa")
        assertTrue(QueueCoherenceGate.isCoherent(seed, other))
    }

    // ---------- B3: popularity cannot dominate ----------

    @Test
    fun popularityIsTheSmallestTermInTheScore() {
        val seed = CoherenceFacts(SessionTheme.ROMANTIC, composer = "Nadeem-Shravan", eraDecade = 1990, language = "hi")
        val coherent = CoherenceScorer.score(seed, CoherenceFacts(SessionTheme.ROMANTIC, "Nadeem-Shravan", 1990, "hi"), artistMatches = true, popularityPercentile = 0.1)
        val viralButWrong = CoherenceScorer.score(seed, CoherenceFacts(SessionTheme.PARTY_ITEM, "Someone", 2024, "hi"), artistMatches = false, popularityPercentile = 1.0)
        assertTrue(coherent.total() > viralButWrong.total())
    }
}
