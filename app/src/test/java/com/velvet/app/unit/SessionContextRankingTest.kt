package com.velvet.app.unit

import com.velvet.app.data.Song
import com.velvet.app.recommendation.features.MetadataFeatureExtractor
import com.velvet.app.recommendation.identity.RecordingIdentityResolver
import com.velvet.app.recommendation.model.CandidateSourceEvidence
import com.velvet.app.recommendation.model.CandidateTrack
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.model.RecommendationRequest
import com.velvet.app.recommendation.profile.ExplicitPreferenceSet
import com.velvet.app.recommendation.profile.FeaturePreferenceVector
import com.velvet.app.recommendation.profile.UserTasteSnapshot
import com.velvet.app.recommendation.ranking.DefaultCandidateRanker
import com.velvet.app.recommendation.ranking.SessionFitTier
import com.velvet.app.recommendation.vibe.SessionVibe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionContextRankingTest {

    private val extractor = MetadataFeatureExtractor { 1_000_000L }

    private fun song(
        id: String,
        title: String,
        artist: String,
        album: String? = null,
        durationSec: Long = 280L,
    ) = Song(
        id = id,
        title = title,
        artist = artist,
        album = album,
        durationSec = durationSec,
        isTopicRelease = true,
        isUploaderVerified = true,
        rawUploaderName = "$artist - Topic",
    )

    private fun candidate(song: Song): CandidateTrack = CandidateTrack(
        song = song,
        identity = RecordingIdentityResolver.resolve(song),
        features = extractor.extract(song),
        sourceEvidence = listOf(
            CandidateSourceEvidence("g1_related", rank = 0, evidenceCode = "test", confidence = 0.8),
        ),
        candidateRetrievedAtMillis = 1_000_000L,
    )

    @Test
    fun devotionalSessionBeatsHeavyNonDevotionalTasteAndKeepsDeityPurity() {
        val seed = song(
            "s_han",
            "Shree Hanuman Chalisa",
            "Hariharan Bhakti",
            album = "Shree Hanuman Chalisa (Hanuman Ashtak)",
            durationSec = 580L,
        )
        val sameDeity = song(
            "c_han_bhajan",
            "Hanuman Bhajan",
            "Hariharan Bhakti",
            album = "Shree Hanuman Bhajan",
        )
        val otherDeity = song("c_krishna_bhajan", "Krishna Bhajan", "Anuradha Paudwal")
        val bollywoodParty = song("c_party", "Saturday Night Party Dance", "Hariharan Bhakti")

        val heavyTaste = UserTasteSnapshot(
            longTerm = FeaturePreferenceVector(genreWeights = mapOf("bollywood" to 1.0)),
            explicit = ExplicitPreferenceSet(
                likedRecordingIds = setOf(RecordingIdentityResolver.resolve(bollywoodParty).canonicalRecordingId),
            ),
        )
        val request = RecommendationRequest(
            requestId = "r-dev",
            mode = RecommendationMode.SONG_RADIO,
            seedSongs = listOf(seed),
            sessionVibe = SessionVibe.fromSessionTracks(listOf(seed)),
        )
        val ranked = DefaultCandidateRanker().rank(
            candidates = listOf(bollywoodParty, otherDeity, sameDeity).map(::candidate),
            request = request,
            profile = heavyTaste,
            seedFeatures = extractor.extract(seed),
        )

        assertEquals(sameDeity.id, ranked.first().candidate.song.id)
        assertTrue(
            ranked.first().breakdown.sessionTier in setOf(
                SessionFitTier.T1.name,
                SessionFitTier.T2.name,
            ),
        )
        val other = ranked.first { it.candidate.song.id == otherDeity.id }
        assertEquals(SessionFitTier.OUTSIDE.name, other.breakdown.sessionTier)
        assertTrue(other.breakdown.penalties.containsKey("outside_session_identity"))
        assertTrue(ranked.first().rankScore > other.rankScore)
    }

    @Test
    fun lowConfidenceSessionKeepsLegacyModeOnlyRanking() {
        val seed = song("s_unknown", "Untitled Demo 42", "Unknown Artist", durationSec = -1L)
        val other = song("c_unknown", "Unknown Groove Track", "Indie Artist")
        val request = RecommendationRequest(
            requestId = "r-legacy",
            mode = RecommendationMode.SIMILAR_SONGS,
            seedSongs = listOf(seed),
            sessionVibe = SessionVibe.fromSessionTracks(listOf(seed)),
        )
        val ranked = DefaultCandidateRanker().rank(
            candidates = listOf(candidate(other)),
            request = request,
            profile = UserTasteSnapshot(),
            seedFeatures = extractor.extract(seed),
        )

        assertEquals(SessionFitTier.UNKNOWN.name, ranked.single().breakdown.sessionTier)
    }

    @Test
    fun retroRomanticSameEraOutranksFarEraInsideTheSameCategory() {
        val seed = song("s_retro", "Pehla Nasha", "Lata Mangeshkar", album = "Bollywood Retro 1988 Collection")
        val sameEra = song("c_same_era", "Tere Naam", "Lata Mangeshkar", album = "Bollywood Retro 1985 Hits")
        val farEra = song("c_far_era", "Pyar Ka Safar", "Lata Mangeshkar", album = "Bollywood 2015 Hits")
        val request = RecommendationRequest(
            requestId = "r-retro",
            mode = RecommendationMode.SONG_RADIO,
            seedSongs = listOf(seed),
            sessionVibe = SessionVibe.fromSessionTracks(listOf(seed)),
        )
        val ranked = DefaultCandidateRanker().rank(
            candidates = listOf(farEra, sameEra).map(::candidate),
            request = request,
            profile = UserTasteSnapshot(),
            seedFeatures = extractor.extract(seed),
        )

        val top = ranked.first()
        assertEquals(sameEra.id, top.candidate.song.id)
        assertEquals(SessionFitTier.T1.name, top.breakdown.sessionTier)
        assertEquals(
            SessionFitTier.T2.name,
            ranked.first { it.candidate.song.id == farEra.id }.breakdown.sessionTier,
        )
    }
}
