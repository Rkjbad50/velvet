package com.velvet.app.recommendation.ranking

import com.velvet.app.recommendation.features.GenreOntology
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.vibe.SessionIdentity

/**
 * Calibrated, normalised weights for a single recommendation mode.
 * Direct artist similarity ([selectedArtistWeight]) is strictly 0.0 outside explicit ARTIST_RADIO.
 */
data class RankerWeights(
    val typeFit: Double,
    val genreFit: Double,
    val moodFit: Double,
    val audioFit: Double,
    val tempoEnergyFit: Double,
    val languageFit: Double,
    val eraFit: Double,
    val contextFit: Double,
    val personalTasteFit: Double,
    val searchIntentFit: Double,
    val selectedArtistWeight: Double,
    val artistAffinityFit: Double,
    val qualityFit: Double,
    val noveltyFit: Double,
    /** Session identity priority; 0.0 keeps the legacy mode-only behaviour. */
    val sessionFit: Double = 0.0,
    val penaltyScale: Double = 1.0,
    val modelVersion: String = PHASE5_MODEL_VERSION,
) {
    companion object {
        const val PHASE5_MODEL_VERSION = "v2.7.5-norm-ranker-p5"
    }
}

object ModeRankerConfigs {

    fun forMode(mode: RecommendationMode): RankerWeights = when (mode) {
        RecommendationMode.SIMILAR_SONGS -> RankerWeights(
            typeFit = 0.24,
            genreFit = 0.36,
            moodFit = 0.15,
            audioFit = 0.06,
            tempoEnergyFit = 0.11,
            languageFit = 0.05,
            eraFit = 0.04,
            contextFit = 0.04,
            personalTasteFit = 0.04,
            searchIntentFit = 0.01,
            selectedArtistWeight = 0.0, // Music-first invariant: zero direct artist match bonus
            artistAffinityFit = 0.01,
            qualityFit = 0.05,
            noveltyFit = 0.03,
            penaltyScale = 1.1,
        )

        RecommendationMode.SONG_RADIO -> RankerWeights(
            typeFit = 0.24,
            genreFit = 0.35,
            moodFit = 0.15,
            audioFit = 0.06,
            tempoEnergyFit = 0.11,
            languageFit = 0.05,
            eraFit = 0.04,
            contextFit = 0.05,
            personalTasteFit = 0.06,
            searchIntentFit = 0.02,
            selectedArtistWeight = 0.0, // Music-first invariant
            artistAffinityFit = 0.02,
            qualityFit = 0.05,
            noveltyFit = 0.05,
            penaltyScale = 1.1,
        )

        RecommendationMode.ARTIST_RADIO -> RankerWeights(
            typeFit = 0.18,
            genreFit = 0.16,
            moodFit = 0.08,
            audioFit = 0.08,
            tempoEnergyFit = 0.05,
            languageFit = 0.04,
            eraFit = 0.03,
            contextFit = 0.05,
            personalTasteFit = 0.06,
            searchIntentFit = 0.02,
            selectedArtistWeight = 0.36, // Explicit selected artist intent
            artistAffinityFit = 0.06,
            qualityFit = 0.06,
            noveltyFit = 0.04,
            penaltyScale = 1.0,
        )

        RecommendationMode.NEXT_SONG -> RankerWeights(
            typeFit = 0.24,
            genreFit = 0.35,
            moodFit = 0.15,
            audioFit = 0.06,
            tempoEnergyFit = 0.11,
            languageFit = 0.05,
            eraFit = 0.04,
            contextFit = 0.05,
            personalTasteFit = 0.06,
            searchIntentFit = 0.04,
            selectedArtistWeight = 0.0,
            artistAffinityFit = 0.02,
            qualityFit = 0.05,
            noveltyFit = 0.04,
            penaltyScale = 1.15,
        )

        RecommendationMode.AUTOPLAY_REFILL -> RankerWeights(
            typeFit = 0.24,
            genreFit = 0.35,
            moodFit = 0.15,
            audioFit = 0.06,
            tempoEnergyFit = 0.11,
            languageFit = 0.06,
            eraFit = 0.04,
            contextFit = 0.05,
            personalTasteFit = 0.06,
            searchIntentFit = 0.02,
            selectedArtistWeight = 0.0,
            artistAffinityFit = 0.02,
            qualityFit = 0.05,
            noveltyFit = 0.05,
            penaltyScale = 1.15,
        )

        RecommendationMode.HOME_SONGS,
        RecommendationMode.HOME_RADIOS,
        RecommendationMode.HOME_PLAYLISTS,
        RecommendationMode.PERSONALIZED_PLAYLIST -> RankerWeights(
            typeFit = 0.16,
            genreFit = 0.18,
            moodFit = 0.14,
            audioFit = 0.10,
            tempoEnergyFit = 0.06,
            languageFit = 0.07,
            eraFit = 0.05,
            contextFit = 0.06,
            personalTasteFit = 0.18,
            searchIntentFit = 0.07,
            selectedArtistWeight = 0.0,
            artistAffinityFit = 0.05,
            qualityFit = 0.07,
            noveltyFit = 0.09,
            penaltyScale = 1.0,
        )
    }
}

/** Fit of a candidate to the locked current-session identity. */
enum class SessionFitTier {
    T1,
    T2,
    T3,
    OUTSIDE,
    UNKNOWN,
}

/**
 * Session-category weight profiles layered on top of the calibrated mode weights.
 * Explicit Artist Radio keeps its artist intent; low-confidence sessions keep legacy weights.
 */
object SessionRankerProfiles {

    private data class Profile(
        val sessionFit: Double,
        val genreFit: Double? = null,
        val moodFit: Double? = null,
        val eraFit: Double? = null,
        val typeFit: Double? = null,
        val tempoEnergyFit: Double? = null,
    )

    fun apply(base: RankerWeights, identity: SessionIdentity?, mode: RecommendationMode): RankerWeights {
        if (mode == RecommendationMode.ARTIST_RADIO || identity == null || !identity.isSessionLocked) {
            return base.copy(sessionFit = 0.0)
        }
        val profile = when {
            identity.category == GenreOntology.DEVOTIONAL -> Profile(
                sessionFit = 0.34,
                genreFit = 0.42,
                moodFit = 0.20,
                tempoEnergyFit = 0.16,
            )
            identity.category == GenreOntology.BOLLYWOOD &&
                identity.subcategory in setOf("bollywood_retro", "bollywood_90s", "bollywood_romantic") -> Profile(
                sessionFit = 0.26,
                genreFit = 0.40,
                moodFit = 0.18,
                eraFit = 0.16,
            )
            identity.category == GenreOntology.INDIAN_CLASSICAL -> Profile(
                sessionFit = 0.24,
                typeFit = 0.30,
                genreFit = 0.40,
            )
            identity.subcategory in setOf("punjabi_bhangra", "bollywood_party") ||
                identity.mood == "party_celebratory" -> Profile(
                sessionFit = 0.24,
                tempoEnergyFit = 0.24,
                genreFit = 0.38,
                moodFit = 0.20,
            )
            else -> Profile(sessionFit = 0.12, genreFit = 0.38)
        }
        return base.copy(
            typeFit = profile.typeFit ?: base.typeFit,
            genreFit = profile.genreFit ?: base.genreFit,
            moodFit = profile.moodFit ?: base.moodFit,
            eraFit = profile.eraFit ?: base.eraFit,
            tempoEnergyFit = profile.tempoEnergyFit ?: base.tempoEnergyFit,
            // Long-term taste and artist affinity stay secondary to a confident session identity.
            personalTasteFit = base.personalTasteFit * 0.35,
            artistAffinityFit = base.artistAffinityFit * 0.35,
            noveltyFit = base.noveltyFit * 0.60,
            sessionFit = profile.sessionFit,
        )
    }
}
