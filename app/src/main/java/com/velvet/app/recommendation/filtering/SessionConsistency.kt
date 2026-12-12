package com.velvet.app.recommendation.filtering

import com.velvet.app.data.Song
import com.velvet.app.playback.PersistedPlaybackState
import com.velvet.app.playback.QueueConsistencyGate
import com.velvet.app.recommendation.features.GenreOntology
import com.velvet.app.recommendation.features.TrackFeatureRepository
import com.velvet.app.recommendation.identity.RecordingIdentityResolver
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.model.SessionContract
import com.velvet.app.recommendation.vibe.ArtistLanguageProfile
import com.velvet.app.recommendation.vibe.SessionIdentity
import com.velvet.app.recommendation.vibe.SessionVibe
import java.util.Locale
import java.util.UUID

/**
 * Builds and enforces the frozen identity of a playback session.
 *
 * Evidence-only: an unknown language/category/deity never invents a lock. When a lock exists it
 * is HARD in Autoplay/Radio — live language settings, skipped songs or widening cannot break it.
 */
object SessionConsistency {

    const val CURRENT_SCHEMA_VERSION = 1

    fun buildContract(
        seed: Song,
        mode: RecommendationMode,
        featureRepository: TrackFeatureRepository,
        artistLanguageMap: Map<String, ArtistLanguageProfile> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
    ): SessionContract {
        val feat = featureRepository.getCachedOrExtract(seed)
        val (languages, languageConfidence) = SessionVibe.resolveSongLanguage(seed, feat, artistLanguageMap)
        val lockedLanguages = if (languageConfidence >= 0.65) {
            languages.map { it.lowercase(Locale.ROOT) }.toSet()
        } else emptySet()

        val topGenre = feat.genreIds.maxByOrNull { it.value }
        val lockedCategory = topGenre?.let { (raw, confidence) ->
            if (confidence >= 0.60) {
                GenreOntology.parentOf(GenreOntology.canonicalize(raw) ?: raw)
            } else null
        }
        val isDevotional = GenreOntology.DEVOTIONAL in feat.genreIds || lockedCategory == GenreOntology.DEVOTIONAL
        val format = if (isDevotional) {
            feat.devotionalFormatIds.maxByOrNull { it.value }?.key
        } else null
        val deities = if (isDevotional) {
            feat.deityIds.filterValues { conf ->
                conf >= SessionIdentity.MIN_SESSION_DEITY_CONFIDENCE
            }.keys.toSet()
        } else emptySet()

        return SessionContract(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            sessionId = UUID.randomUUID().toString(),
            seedId = seed.id,
            seedTitle = seed.title,
            mode = mode.name,
            languageIds = lockedLanguages,
            compositionKey = RecordingIdentityResolver.canonicalCompositionTitleKey(seed),
            category = lockedCategory,
            format = format,
            deityIds = deities,
            eraBucket = feat.eraBucket,
            createdAtMs = nowMs,
        )
    }

    fun contractForSaved(
        saved: PersistedPlaybackState,
        featureRepository: TrackFeatureRepository,
        artistLanguageMap: Map<String, ArtistLanguageProfile> = emptyMap(),
    ): SessionContract? {
        saved.sessionContract?.let { return it }
        if (!saved.isRadio) return null
        val seed = saved.radioSeedSong ?: saved.song
        val mode = if (saved.isArtistRadio) RecommendationMode.ARTIST_RADIO else RecommendationMode.SONG_RADIO
        return buildContract(seed, mode, featureRepository, artistLanguageMap, saved.savedAt)
    }

    /**
     * Old checkpoints get stale generated upNext removed. Radio history is also reset because it
     * seeds fresh recommendations; a playlist's history is kept because it is user context.
     * Explicit playlist/userQueue songs are never purged.
     */
    fun sanitizeRestored(
        saved: PersistedPlaybackState,
        contract: SessionContract?,
        featureRepository: TrackFeatureRepository,
        artistLanguageMap: Map<String, ArtistLanguageProfile> = emptyMap(),
    ): PersistedPlaybackState {
        if (contract == null) return saved
        val manualIds = if (saved.isRadio) {
            emptySet()
        } else {
            (saved.sourceList + saved.userQueue).map { it.id }.toSet()
        }
        val historyWindow = (listOf(saved.song) + saved.history)
            .takeLast(QueueConsistencyGate.ROLLING_WINDOW)
            .toMutableList()
        val cleanUpNext = mutableListOf<Song>()
        for (song in saved.upNext) {
            val keep = song.id in manualIds || (
                QueueConsistencyGate.isAllowed(song, historyWindow) &&
                    matchesContract(
                        song = song,
                        contract = contract,
                        featureRepository = featureRepository,
                        artistLanguageMap = artistLanguageMap,
                    )
                )
            if (keep) {
                cleanUpNext += song
                historyWindow += song
            }
        }
        val cleanHistory = if (saved.isRadio) {
            saved.history.filter { song ->
                matchesContract(
                    song = song,
                    contract = contract,
                    featureRepository = featureRepository,
                    artistLanguageMap = artistLanguageMap,
                )
            }
        } else saved.history
        val changed = cleanUpNext.size != saved.upNext.size ||
            cleanHistory.size != saved.history.size ||
            saved.sessionContract?.schemaVersion != CURRENT_SCHEMA_VERSION
        return if (!changed) saved else saved.copy(
            upNext = cleanUpNext,
            history = cleanHistory,
            sessionContract = contract,
        )
    }

    /**
     * Strict contract check used at commit time and while sanitising an old checkpoint.
     * Unknown evidence is rejected for a locked field: better a smaller coherent queue than drift.
     */
    fun matchesContract(
        song: Song,
        contract: SessionContract,
        featureRepository: TrackFeatureRepository,
        artistLanguageMap: Map<String, ArtistLanguageProfile> = emptyMap(),
    ): Boolean {
        if (song.id.isBlank() || song.title.isBlank()) return false
        val identity = RecordingIdentityResolver.resolve(song)
        if (!identity.releaseClassification.isVerifiedOriginalAudio) return false

        val feat = if (contract.languageIds.isNotEmpty() || contract.category != null) {
            featureRepository.getCachedOrExtract(song)
        } else null

        if (contract.languageIds.isNotEmpty()) {
            val (languages, confidence) = SessionVibe.resolveSongLanguage(song, feat!!, artistLanguageMap)
            if (confidence < 0.65 || languages.isEmpty() || languages.none { it in contract.languageIds }) {
                return false
            }
        }

        if (contract.category == GenreOntology.DEVOTIONAL) {
            if (feat == null || GenreOntology.DEVOTIONAL !in feat.genreIds) return false
            if (contract.deityIds.isNotEmpty()) {
                val songDeities = feat.deityIds.filterValues { conf ->
                    conf >= SessionIdentity.MIN_SESSION_DEITY_CONFIDENCE
                }.keys
                if (songDeities.none { it in contract.deityIds }) return false
            }
        } else if (contract.category != null && feat != null) {
            val topGenre = feat.genreIds.maxByOrNull { it.value }
            val candCategory = topGenre?.let { (raw, confidence) ->
                if (confidence >= 0.60) GenreOntology.parentOf(GenreOntology.canonicalize(raw) ?: raw) else null
            }
            if (candCategory != null &&
                GenreOntology.similarity(contract.category, candCategory) < 0.40
            ) return false
        }
        return true
    }

    fun filter(
        candidates: List<Song>,
        contract: SessionContract,
        featureRepository: TrackFeatureRepository,
        artistLanguageMap: Map<String, ArtistLanguageProfile> = emptyMap(),
    ): List<Song> = candidates.filter { song ->
        matchesContract(song, contract, featureRepository, artistLanguageMap)
    }

    fun allowedLanguages(contract: SessionContract?, fallback: Set<String>): Set<String> =
        if (contract != null && contract.languageIds.isNotEmpty()) contract.languageIds else fallback
}
