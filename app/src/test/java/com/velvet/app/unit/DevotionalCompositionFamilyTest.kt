package com.velvet.app.unit

import com.velvet.app.data.Song
import com.velvet.app.recommendation.filtering.DuplicateFilter
import com.velvet.app.recommendation.identity.RecordingIdentityResolver
import com.velvet.app.recommendation.model.CandidateSourceEvidence
import com.velvet.app.recommendation.model.CandidateTrack
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.model.RecommendationRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevotionalCompositionFamilyTest {

    private fun song(id: String, title: String, artist: String, channel: String = "$artist - Topic") = Song(
        id = id,
        title = title,
        artist = artist,
        durationSec = 580L,
        isTopicRelease = true,
        isUploaderVerified = true,
        rawUploaderName = channel,
    )

    private fun candidate(song: Song): CandidateTrack = CandidateTrack(
        song = song,
        identity = RecordingIdentityResolver.resolve(song),
        features = null,
        sourceEvidence = listOf(
            CandidateSourceEvidence("g1_related", rank = 0, evidenceCode = "test", confidence = 0.9),
        ),
        candidateRetrievedAtMillis = 1_000_000L,
    )

    private val seed = song("seed_hc", "Shree Hanuman Chalisa", "Hariharan", "T-Series Bhakti Sagar - Topic")
    private val chalisaVariants = listOf(
        song("v_latin", "Hanuman Chalisa", "Gulshan Kumar", "T-Series - Topic"),
        song("v_script", "जय श्री हनुमान चालीसा", "Anuradha Paudwal", "Saregama Bhakti - Topic"),
        song("v_fast", "Shri Hanuman Chalisa (Fast)", "Lakhbir Singh Lakkha", "Times Music - Topic"),
        song("v_pipe", "Hanuman Chalisa | Hariharan", "Various", "Bhakti Sagar"),
    )
    private val otherHanumanWorks = listOf(
        song("o_aarti", "Shree Hanuman Aarti", "Hariharan"),
        song("o_ashtak", "Sankat Mochan Hanuman Ashtak", "Hariharan"),
        song("o_bajrang", "Bajrang Baan", "Hariharan"),
    )
    private val otherWork = song("o_shiv", "Shiv Chalisa", "Hariharan")

    @Test
    fun allHanumanChalisaVariantsCollapseToOneCompositionFamily() {
        val familyKey = RecordingIdentityResolver.canonicalCompositionTitleKey(seed)
        assertEquals("family:devotional:hanuman_chalisa", familyKey)

        chalisaVariants.forEach { variant ->
            assertEquals(
                "$variant-title must share the Chalisa family key",
                familyKey,
                RecordingIdentityResolver.canonicalCompositionTitleKey(variant),
            )
            assertTrue(
                "$variant-title must be recognised as the seed composition",
                RecordingIdentityResolver.isSameCompositionTitle(seed, variant),
            )
        }
    }

    @Test
    fun otherDevotionalWorksKeepTheirOwnCompositionFamily() {
        val chalisa = RecordingIdentityResolver.canonicalCompositionTitleKey(seed)
        otherHanumanWorks.forEach { work ->
            val key = RecordingIdentityResolver.canonicalCompositionTitleKey(work)
            assertFalse("$work-title must not collapse into the Chalisa family", key == chalisa)
            assertFalse(RecordingIdentityResolver.isSameCompositionTitle(seed, work))
        }
        assertFalse(RecordingIdentityResolver.isSameCompositionTitle(seed, otherWork))
    }

    @Test
    fun duplicateFilterBlocksEveryAdditionalChalisaAndFillsWithOtherHanumanWorks() {
        val request = RecommendationRequest(
            requestId = "r-family",
            mode = RecommendationMode.SONG_RADIO,
            seedSongs = listOf(seed),
        )
        val kept = DuplicateFilter().filter(
            candidates = (chalisaVariants + otherHanumanWorks + otherWork).map(::candidate),
            request = request,
        ).kept.map { it.song }

        val chalisaCount = kept.count {
            RecordingIdentityResolver.canonicalCompositionTitleKey(it) ==
                RecordingIdentityResolver.canonicalCompositionTitleKey(seed)
        }
        assertEquals("the seed Chalisa already owns the slot; no extra rendition may survive", 0, chalisaCount)
        assertTrue("other Hanuman works must fill the queue", otherHanumanWorks.any { it.id in kept.map { k -> k.id } })
        assertTrue("an unrelated devotional work remains eligible", otherWork.id in kept.map { it.id })
    }

    @Test
    fun previouslyPlayedChalisaStillBlocksLaterRefill() {
        val played = song("played_hc", "जय श्री हनुमान चालीसा", "Anuradha Paudwal")
        val request = RecommendationRequest(
            requestId = "r-refill",
            mode = RecommendationMode.SONG_RADIO,
            seedSongs = listOf(seed),
            recentSongs = listOf(played),
        )
        val kept = DuplicateFilter().filter(
            candidates = chalisaVariants.map(::candidate),
            request = request,
        ).kept

        assertTrue("a Chalisa already played in the session blocks every rendition", kept.isEmpty())
    }

    @Test
    fun explicitUserIntentCanStillPlayASecondRendition() {
        val second = song("explicit_hc", "हनुमान चालीसा", "Gulshan Kumar")
        val request = RecommendationRequest(
            requestId = "r-explicit",
            mode = RecommendationMode.SONG_RADIO,
            seedSongs = listOf(seed),
            allowExplicitUserIntentOverride = true,
        )
        val kept = DuplicateFilter().filter(
            candidates = listOf(candidate(second)),
            request = request,
        ).kept

        assertEquals(1, kept.size)
        assertEquals(second.id, kept.single().song.id)
    }
}
