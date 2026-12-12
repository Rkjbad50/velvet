package com.velvet.app.search

import com.velvet.app.data.Song
import com.velvet.app.playback.SongIdentity
import com.velvet.app.playback.SongIdentity.TrackVariantType
import com.velvet.app.recommendation.identity.OfficialSourceRegistry
import com.velvet.app.recommendation.model.SourceTrustTier
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * Pure, deterministic quality & intent signals for Search ordering.
 *
 * Text relevance decides the primary match tier; within and across results, official studio audio
 * outranks third-party re-uploads, unsolicited remixes/slowed/live/cover/shorts/1-hour loops are
 * pushed down unless explicitly requested by the query, and light taste tie-breaking breaks ties.
 */
object SearchRankingPolicy {

    private const val DAY_MS = 86_400_000L

    fun songQualityScore(
        song: Song,
        nowMillis: Long = System.currentTimeMillis(),
        intent: SearchQueryIntent? = null,
        tasteContext: SearchTasteContext? = null,
    ): Int = runCatching {
        var score = 0
        val profile = SongIdentity.extractTrackProfile(song)
        val requestedVariant = intent?.requestedVariant ?: TrackVariantType.STUDIO

        // 1. Official Artist / Topic Audio Authority (+15 boost over unofficial re-uploads)
        val isOfficialSource = OfficialSourceRegistry.tierOf(song) == SourceTrustTier.OFFICIAL ||
            song.isYouTubeMusicCatalog || song.isTopicRelease
        if (isOfficialSource) score += 15
        if (song.isYouTubeMusicCatalog) score += 12
        if (song.isTopicRelease) score += 10
        if (song.isUploaderVerified) score += 6
        if (song.hasSquareArtwork) score += 4

        // 2. Artist Relevance (+25 when query explicitly contains or matches primary performing artist)
        val normQuery = intent?.normalizedQuery.orEmpty()
        if (normQuery.isNotBlank() && profile.primaryArtist.isNotBlank()) {
            val qCompact = normQuery
            val art = profile.primaryArtist
            if (qCompact == art || qCompact.contains(art) || art.contains(qCompact)) {
                score += 25
            }
        }

        // 3. Intent Alignment, Studio Duration Preference & Clutter Penalties
        // Note: Genuine devotional/classical tracks (e.g. 9-12 min Hanuman Chalisa) should not be
        // penalized as LONG_MIX unless duration > 900s (15m) or explicitly tagged mashup/jukebox.
        val isGenuineLongMix = song.durationSec > 900L ||
            (profile.variantType == TrackVariantType.LONG_MIX && song.durationSec > 900L) ||
            (profile.variantType == TrackVariantType.LONG_MIX && song.title.contains(Regex("""\b(?:jukebox|mashup|megamix|nonstop|hour|hrs)\b""", RegexOption.IGNORE_CASE)))
        if (requestedVariant == TrackVariantType.STUDIO) {
            score += when {
                profile.variantType == TrackVariantType.SHORT || song.durationSec in 1L..69L -> -40
                isGenuineLongMix -> -35
                profile.variantType != TrackVariantType.STUDIO && profile.variantType != TrackVariantType.LONG_MIX -> -25
                song.durationSec in 90L..660L -> 12
                song.durationSec in 70L..900L -> 4
                song.durationSec <= 0L -> 0 // covers 0L and -1L (live/shorts/unknown) safely
                else -> -6
            }
        } else {
            if (profile.variantType == requestedVariant) {
                score += 30
            } else {
                score -= 12
            }
            if (song.durationSec in 90L..480L) score += 6
        }

        // 4. Logarithmic Popularity / Play-Count Authority (0 to +45 points) & Freshness
        if (song.viewCount > 0L) {
            score += ((log10(song.viewCount.toDouble() + 1.0) / 10.0) * 45.0).roundToInt().coerceIn(0, 45)
        }

        if (song.uploadedAtMillis in 1L..nowMillis) {
            val ageDays = (nowMillis - song.uploadedAtMillis) / DAY_MS
            score += when {
                ageDays <= 30L -> 10
                ageDays <= 180L -> 5
                else -> 0
            }
        }

        // 5. Light Personalization Tie-Breaker (+5..+12 max so exact matches never get buried)
        if (tasteContext != null) {
            val affinity = tasteContext.artistAffinityScores[profile.primaryArtist] ?: 0.0
            val artistTie = when {
                affinity >= 8.0 -> 12
                affinity >= 3.0 -> 8
                affinity > 0.0 -> 5
                else -> 0
            }
            val langTie = if (
                profile.languageHint != SongIdentity.TrackLanguageHint.UNKNOWN &&
                profile.languageHint in tasteContext.preferredLanguageHints
            ) 5 else 0
            score += (artistTie + langTie).coerceAtMost(12)
        }

        score
    }.getOrDefault(0)

    fun entityQualityScore(
        entity: SearchEntity,
        nowMillis: Long = System.currentTimeMillis(),
        intent: SearchQueryIntent? = null,
        tasteContext: SearchTasteContext? = null,
    ): Int = runCatching {
        entity.song?.let { return@runCatching songQualityScore(it, nowMillis, intent, tasteContext) }

        var score = if (entity.tier == SourceTrustTier.OFFICIAL) 8 else 0
        when (entity.kind) {
            SearchEntityKind.ARTIST -> {
                val subscribers = entity.artist?.subscribers ?: -1L
                if (subscribers > 0L) {
                    score += (log10(subscribers.toDouble() + 1.0) * 3.0).roundToInt().coerceIn(0, 12)
                }
            }
            SearchEntityKind.ALBUM, SearchEntityKind.PLAYLIST -> score += 4
            else -> Unit
        }
        score
    }.getOrDefault(0)
}
