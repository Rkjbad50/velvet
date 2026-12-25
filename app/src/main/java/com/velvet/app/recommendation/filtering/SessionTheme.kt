package com.velvet.app.recommendation.filtering

import com.velvet.app.data.Song
import com.velvet.app.recommendation.model.TrackFeatureRecord

enum class SessionTheme { DEVOTIONAL, ROMANTIC, PARTY_ITEM, CONTEMPORARY_FILM, POP, UNKNOWN }

/**
 * Theme of a track, derived from its own text plus its composer/artist cluster.
 *
 * Deliberately keyword-first, not feature-first: genre and mood features are unknown for most
 * regional tracks, so text is always available as a reliable signal.
 */
object SessionThemeClassifier {

    private val devotional = listOf(
        "chalisa", "aarti", "arti", "bhajan", "stotram", "stotra", "mantra", "ashtak", "keertan",
        "kirtan", "namasmaran", "sahib", "om jai", "govind", "govinda", "hanuman", "hanumana",
        "shiv", "durga", "lakshmi", "saraswati", "ganesh", "sai", "krishna", "radha", "ram",
        "ramayan", "mahima", "vandana", "prarthana", "naam simran", "waheguru", "qawwali",
        "bhakti", "sanatana", "shani", "tulsi",
    )

    private val party = listOf(
        "item", "dhinka", "jalwa", "maza", "mazaa", "nakhre", "party", "club", "dj", "remix",
        "nachle", "nach", "bhangra", "dhamaka", "mashup",
    )

    private val romantic = listOf(
        "pyar", "pyaar", "ishq", "mohabbat", "dil", "sanam", "love", "prem", "dilbar",
        "jaan", "arzoo", "khwab", "bewafa", "tanha", "nazar", "sawan",
    )

    private val devotionalRegex = buildWordBoundaryRegex(devotional)
    private val partyRegex = buildWordBoundaryRegex(party)
    private val romanticRegex = buildWordBoundaryRegex(romantic)

    private val contemporaryMarkers = listOf("from \"", "from “", "(from", "trending", "2024", "2025", "2026")

    private fun buildWordBoundaryRegex(terms: List<String>): Regex {
        val pattern = terms.joinToString("|") { Regex.escape(it) }
        return Regex("""(?i)\b(?:$pattern)\b""")
    }

    fun classify(title: String, artist: String, album: String?): SessionTheme {
        val haystack = "${title.lowercase()} ${artist.lowercase()} ${album.orEmpty().lowercase()}"
        // Devotional is checked first and is exclusive: a bhajan with the word "dil" in its title is
        // still a bhajan. Word boundaries prevent substring false positives ("from"/"come"/"drama").
        if (devotionalRegex.containsMatchIn(haystack)) return SessionTheme.DEVOTIONAL
        if (partyRegex.containsMatchIn(haystack)) return SessionTheme.PARTY_ITEM
        if (romanticRegex.containsMatchIn(haystack)) {
            return if (contemporaryMarkers.any { haystack.contains(it) }) {
                SessionTheme.CONTEMPORARY_FILM
            } else {
                SessionTheme.ROMANTIC
            }
        }
        return SessionTheme.UNKNOWN
    }

    fun factsFor(song: Song, features: TrackFeatureRecord?): CoherenceFacts = CoherenceFacts(
        theme = classify(song.title, song.artist, song.album),
        composer = features?.artistDisplayNames?.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: song.artist.takeIf { it.isNotBlank() },
        eraDecade = features?.eraStartYear?.let { (it / 10) * 10 }
            ?: features?.eraBucket?.let { bucket ->
                Regex("""(19\d0|20\d0)""").find(bucket)?.groupValues?.getOrNull(1)?.toIntOrNull()
            },
        language = features?.languageIds?.maxByOrNull { it.value }?.key?.takeIf { it.isNotBlank() },
        compositionFamily = null,
    )

    /**
     * Themes that may follow each other. Asymmetric on purpose: a romantic seed may take a party
     * track (a film soundtrack does that), a devotional seed may take nothing else.
     */
    fun allowedFollowers(seed: SessionTheme): Set<SessionTheme> = when (seed) {
        SessionTheme.DEVOTIONAL -> setOf(SessionTheme.DEVOTIONAL)
        SessionTheme.PARTY_ITEM -> setOf(SessionTheme.PARTY_ITEM, SessionTheme.CONTEMPORARY_FILM, SessionTheme.ROMANTIC)
        SessionTheme.ROMANTIC -> setOf(SessionTheme.ROMANTIC, SessionTheme.CONTEMPORARY_FILM)
        SessionTheme.CONTEMPORARY_FILM -> setOf(SessionTheme.CONTEMPORARY_FILM, SessionTheme.ROMANTIC, SessionTheme.PARTY_ITEM)
        SessionTheme.POP -> setOf(SessionTheme.POP, SessionTheme.CONTEMPORARY_FILM, SessionTheme.PARTY_ITEM)
        SessionTheme.UNKNOWN -> SessionTheme.entries.toSet()
    }
}

data class CoherenceFacts(
    val theme: SessionTheme,
    val composer: String? = null,
    val eraDecade: Int? = null,
    val language: String? = null,
    val compositionFamily: String? = null,
)

/**
 * Decides whether a candidate may enter a queue seeded by [seed].
 *
 * This is a HARD gate, not a score. Returning a shorter queue is the correct behaviour here,
 * matching the project's fail-closed rule.
 */
object QueueCoherenceGate {

    fun isCoherent(seed: CoherenceFacts, candidate: CoherenceFacts): Boolean {
        if (!seed.compositionFamily.isNullOrBlank() &&
            seed.compositionFamily == candidate.compositionFamily
        ) {
            return true
        }
        if (candidate.theme !in SessionThemeClassifier.allowedFollowers(seed.theme)) return false

        // A devotional seed stops here: it must not be carried by composer or era.
        if (seed.theme == SessionTheme.DEVOTIONAL) {
            return candidate.theme == SessionTheme.DEVOTIONAL
        }

        var matches = 0
        if (!seed.composer.isNullOrBlank() && seed.composer.equals(candidate.composer, ignoreCase = true)) matches++
        if (seed.eraDecade != null && seed.eraDecade == candidate.eraDecade) matches++
        if (!seed.language.isNullOrBlank() && seed.language == candidate.language) matches++
        return matches >= 2
    }
}

data class CoherenceScore(
    val theme: Double,
    val composer: Double,
    val era: Double,
    val language: Double,
    val artist: Double,
    val popularity: Double,
) {
    fun total(): Double =
        theme * 0.35 + composer * 0.25 + era * 0.15 + language * 0.10 + artist * 0.10 + popularity * 0.05
}

object CoherenceScorer {

    /** All inputs 0..1. Popularity is deliberately the smallest term. */
    fun score(
        seed: CoherenceFacts,
        candidate: CoherenceFacts,
        artistMatches: Boolean,
        popularityPercentile: Double,
    ): CoherenceScore = CoherenceScore(
        theme = if (candidate.theme == seed.theme) 1.0 else if (candidate.theme in
            SessionThemeClassifier.allowedFollowers(seed.theme)
        ) 0.5 else 0.0,
        composer = if (same(seed.composer, candidate.composer)) 1.0 else 0.0,
        era = if (seed.eraDecade != null && seed.eraDecade == candidate.eraDecade) 1.0 else 0.0,
        language = if (same(seed.language, candidate.language)) 1.0 else 0.0,
        artist = if (artistMatches) 1.0 else 0.0,
        popularity = popularityPercentile.coerceIn(0.0, 1.0),
    )

    private fun same(a: String?, b: String?): Boolean =
        !a.isNullOrBlank() && !b.isNullOrBlank() && a.equals(b, ignoreCase = true)
}
