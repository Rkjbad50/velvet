package com.velvet.app.recommendation.vibe

import com.velvet.app.data.Song
import com.velvet.app.recommendation.features.GenreOntology
import com.velvet.app.recommendation.features.TrackFeatureRepository
import com.velvet.app.recommendation.model.MusicType
import com.velvet.app.recommendation.model.RecommendationRequest
import com.velvet.app.recommendation.model.TempoBucket
import com.velvet.app.recommendation.model.TrackFeatureRecord
import java.util.Locale

/**
 * Confidence-bearing identity of the CURRENT session. Every field stays null/empty
 * when the evidence is missing; no deity, format, era or mood is ever guessed.
 */
data class SessionIdentity(
    val category: String? = null,
    val categoryConfidence: Double = 0.0,
    val subcategory: String? = null,
    val subcategoryConfidence: Double = 0.0,
    val format: String? = null,
    val formatConfidence: Double = 0.0,
    val languageIds: Set<String> = emptySet(),
    val languageConfidence: Double = 0.0,
    val deityIds: Set<String> = emptySet(),
    val deityConfidence: Double = 0.0,
    val eraBucket: String? = null,
    val eraConfidence: Double = 0.0,
    val mood: String? = null,
    val moodConfidence: Double = 0.0,
    val tempo: TempoBucket = TempoBucket.UNKNOWN,
    val tempoConfidence: Double = 0.0,
) {
    /** Low-confidence or missing identity keeps the legacy language/genre-only behaviour. */
    val isSessionLocked: Boolean
        get() = category != null && categoryConfidence >= MIN_SESSION_IDENTITY_CONFIDENCE

    companion object {
        const val MIN_SESSION_IDENTITY_CONFIDENCE = 0.60
        const val MIN_SESSION_DEITY_CONFIDENCE = 0.70
    }
}

/**
 * Active session vibe lock built from up to 5 anchor + positive tracks using
 * RadioSessionManager-style decaying weights (C3).
 * Prevents cross-language, cross-genre, and tonal drift across endless queues.
 */
data class SessionVibe(
    val languages: Set<String> = emptySet(),
    val allowMixedLanguages: Boolean = false,
    val allowedUserLanguageIds: Set<String> = emptySet(),
    val genreWeights: Map<String, Double> = emptyMap(),
    val typeWeights: Map<MusicType, Double> = emptyMap(),
    val moodWeights: Map<String, Double> = emptyMap(),
    val eraBuckets: Map<String, Double> = emptyMap(),
    val tempoBuckets: Map<TempoBucket, Double> = emptyMap(),
    val artists: Set<String> = emptySet(),
    val anchorTitle: String = "",
    val identity: SessionIdentity = SessionIdentity(),
) {
    /**
     * Normalized set of allowed languages under the current lock state.
     * - When [allowMixedLanguages] is false: locks tightly to [languages] (the current vibe).
     * - When [allowMixedLanguages] is true: permits user's allowed languages + session languages (unrestricted if empty).
     */
    val effectiveAllowedLanguages: Set<String>
        get() = if (allowMixedLanguages) {
            (allowedUserLanguageIds + languages).map { it.lowercase(Locale.ROOT) }.toSet()
        } else {
            languages.map { it.lowercase(Locale.ROOT) }.toSet()
        }

    fun topMoodLabel(): String = moodWeights.maxByOrNull { it.value }?.key ?: "unknown"

    companion object {
        val TRUSTED_LINEAGE_SOURCES = setOf(
            "g1_related",
            "g2_same_release",
            "g3_primary_artist",
            "g4_collaborators",
            "g5_genre_neighbours",
        )

        const val MIN_GENRE_SIMILARITY = 0.40
        const val MIN_TYPE_COMPATIBILITY = 0.40
        const val MIN_UNKNOWN_LANG_GENRE_SIMILARITY = 0.45
        const val MIN_UNKNOWN_LANG_TYPE_COMPATIBILITY = 0.50

        private val DECAY_WEIGHTS = listOf(0.45, 0.25, 0.15, 0.09, 0.06)
        private val DEVOTIONAL_FORMATS = setOf("bhajan", "aarti", "chalisa", "mantra", "kirtan", "stotra")
        private const val DEITY_TAG_PREFIX = "deity:"
        private const val FORMAT_TAG_PREFIX = "format:"
        private const val EXPLICIT_TAG_CONFIDENCE = 0.85

        /** Confidence is the evidence-weighted tag confidence, never a fabricated default. */
        private fun addIdentitySignal(
            score: MutableMap<String, Double>,
            evidenceWeight: MutableMap<String, Double>,
            key: String,
            weight: Double,
            confidence: Double,
        ) {
            if (key.isBlank() || confidence <= 0.0 || weight <= 0.0) return
            score[key] = (score[key] ?: 0.0) + weight * confidence
            evidenceWeight[key] = (evidenceWeight[key] ?: 0.0) + weight
        }

        private fun topIdentitySignal(
            score: Map<String, Double>,
            evidenceWeight: Map<String, Double>,
        ): Pair<String?, Double> {
            val best = score.maxByOrNull { it.value } ?: return null to 0.0
            val denom = evidenceWeight[best.key] ?: return best.key to 0.0
            return best.key to (if (denom > 0.0) (best.value / denom).coerceIn(0.0, 1.0) else 0.0)
        }

        private fun skipFactor(
            genreIds: Collection<String>,
            artistKeys: Collection<String>,
            skippedGenreCounts: Map<String, Int>,
            skippedArtistCounts: Map<String, Int>,
        ): Double {
            val penalty = skippedGenreCounts.entries.sumOf { (key, count) ->
                if (key in genreIds) count.coerceIn(0, 3) * 0.12 else 0.0
            } + skippedArtistCounts.entries.sumOf { (key, count) ->
                if (key in artistKeys) count.coerceIn(0, 3) * 0.08 else 0.0
            }
            return (1.0 - penalty.coerceAtMost(0.60)).coerceIn(0.40, 1.0)
        }

        fun resolveSongLanguage(
            song: Song,
            features: TrackFeatureRecord,
            artistLanguageMap: Map<String, ArtistLanguageProfile> = emptyMap(),
        ): Pair<Set<String>, Double> {
            // Signal 3 explicit script / enrichment / high-confidence token beats generic priors
            if (features.languageIds.isNotEmpty() && features.languageConfidence >= 0.84) {
                return features.languageIds.keys.map { it.lowercase(Locale.ROOT) }.toSet() to features.languageConfidence
            }
            // Signal 1: ArtistLanguageMap (on-device learned + curated artist language priors)
            val artistInf = ArtistLanguageMap.inferArtistLanguage(song.artist, artistLanguageMap)
            if (artistInf != null && artistInf.second >= 0.72) {
                return setOf(artistInf.first.lowercase(Locale.ROOT)) to artistInf.second
            }
            // Remaining Signal 3 metadata extraction
            if (features.languageIds.isNotEmpty() && features.languageConfidence >= 0.65) {
                return features.languageIds.keys.map { it.lowercase(Locale.ROOT) }.toSet() to features.languageConfidence
            }
            return emptySet<String>() to 0.0
        }

        fun fromSessionTracks(
            tracks: List<Song>,
            featureRepository: TrackFeatureRepository = TrackFeatureRepository(),
            artistLanguageMap: Map<String, ArtistLanguageProfile> = emptyMap(),
            requestedLanguageIds: Set<String> = emptySet(),
            allowMixedLanguages: Boolean = false,
            skippedGenreCounts: Map<String, Int> = emptyMap(),
            skippedArtistCounts: Map<String, Int> = emptyMap(),
            featureProvider: ((Song) -> TrackFeatureRecord)? = null,
        ): SessionVibe {
            fun featuresFor(song: Song): TrackFeatureRecord =
                featureProvider?.invoke(song) ?: featureRepository.getCachedOrExtract(song)

            val window = tracks.distinctBy { it.id }.take(5)
            if (window.isEmpty()) {
                return SessionVibe(
                    languages = requestedLanguageIds.map { it.lowercase(Locale.ROOT) }.toSet(),
                    allowMixedLanguages = allowMixedLanguages,
                    allowedUserLanguageIds = requestedLanguageIds.map { it.lowercase(Locale.ROOT) }.toSet(),
                )
            }

            val anchor = window.first()
            val weights = DECAY_WEIGHTS.take(window.size)
            val normSum = weights.sum().coerceAtLeast(1e-6)

            val langScores = linkedMapOf<String, Double>()
            val langEvidence = linkedMapOf<String, Double>()
            val genreWeights = linkedMapOf<String, Double>()
            val typeWeights = linkedMapOf<MusicType, Double>()
            val moodWeights = linkedMapOf<String, Double>()
            val eraBuckets = linkedMapOf<String, Double>()
            val tempoBuckets = linkedMapOf<TempoBucket, Double>()
            val artists = linkedSetOf<String>()

            // Session identity signals: score = weight * tag confidence; denominator = weight only.
            val categoryScore = linkedMapOf<String, Double>()
            val categoryEvidence = linkedMapOf<String, Double>()
            val subcategoryScore = linkedMapOf<String, Double>()
            val subcategoryEvidence = linkedMapOf<String, Double>()
            val subcategoryParent = linkedMapOf<String, String>()
            val formatScore = linkedMapOf<String, Double>()
            val formatEvidence = linkedMapOf<String, Double>()
            val deityScore = linkedMapOf<String, Double>()
            val deityEvidence = linkedMapOf<String, Double>()
            val moodScore = linkedMapOf<String, Double>()
            val moodEvidence = linkedMapOf<String, Double>()
            val eraScore = linkedMapOf<String, Double>()
            val eraEvidence = linkedMapOf<String, Double>()
            val tempoScore = linkedMapOf<String, Double>()
            val tempoEvidence = linkedMapOf<String, Double>()

            window.forEachIndexed { idx, song ->
                val w = weights[idx] / normSum
                val feat = featuresFor(song)
                val (langs, langConf) = resolveSongLanguage(song, feat, artistLanguageMap)
                if (langs.isNotEmpty() && langConf >= 0.65) {
                    langs.forEach { l ->
                        langScores[l] = (langScores[l] ?: 0.0) + w * langConf
                        langEvidence[l] = (langEvidence[l] ?: 0.0) + w
                    }
                }
                feat.genreIds.forEach { (g, v) -> genreWeights[g] = (genreWeights[g] ?: 0.0) + w * v }
                feat.musicTypes.forEach { (t, v) ->
                    if (t != MusicType.UNKNOWN) typeWeights[t] = (typeWeights[t] ?: 0.0) + w * v
                }
                feat.moodIds.forEach { (m, v) -> moodWeights[m] = (moodWeights[m] ?: 0.0) + w * v }
                feat.eraBucket?.let { era -> eraBuckets[era] = (eraBuckets[era] ?: 0.0) + w }
                if (feat.tempoBucket != TempoBucket.UNKNOWN) {
                    tempoBuckets[feat.tempoBucket] = (tempoBuckets[feat.tempoBucket] ?: 0.0) + w
                }
                val artistKeys = ArtistLanguageMap.allArtistKeys(song.artist)
                artistKeys.forEach { artists.add(it) }

                // The first seed has the highest say in the current session; skips only reduce it.
                val idWeight = w * (if (idx == 0) 1.5 else 1.0) *
                    skipFactor((feat.genreIds.keys + feat.subgenreIds.keys).toSet(), artistKeys, skippedGenreCounts, skippedArtistCounts)
                feat.genreIds.forEach { (rawGenre, conf) ->
                    val canon = GenreOntology.canonicalize(rawGenre) ?: rawGenre
                    val parent = GenreOntology.parentOf(canon)
                    addIdentitySignal(categoryScore, categoryEvidence, parent, idWeight, conf)
                    if (canon != parent) {
                        addIdentitySignal(subcategoryScore, subcategoryEvidence, canon, idWeight, conf)
                        subcategoryParent[canon] = parent
                    }
                }
                feat.subgenreIds.forEach { (rawSub, conf) ->
                    val canon = GenreOntology.canonicalize(rawSub) ?: rawSub
                    val parent = GenreOntology.parentOf(canon)
                    addIdentitySignal(subcategoryScore, subcategoryEvidence, canon, idWeight, conf)
                    subcategoryParent[canon] = parent
                    if (canon in DEVOTIONAL_FORMATS) {
                        addIdentitySignal(formatScore, formatEvidence, canon, idWeight, conf)
                    }
                }
                feat.devotionalFormatIds.forEach { (format, conf) ->
                    addIdentitySignal(formatScore, formatEvidence, format, idWeight, conf)
                }
                feat.deityIds.forEach { (deity, conf) ->
                    addIdentitySignal(deityScore, deityEvidence, deity, idWeight, conf)
                }
                feat.tags.forEach { tag ->
                    when {
                        tag.startsWith(DEITY_TAG_PREFIX) && feat.deityIds.isEmpty() -> addIdentitySignal(
                            deityScore,
                            deityEvidence,
                            tag.removePrefix(DEITY_TAG_PREFIX),
                            idWeight,
                            EXPLICIT_TAG_CONFIDENCE,
                        )
                        tag.startsWith(FORMAT_TAG_PREFIX) && feat.devotionalFormatIds.isEmpty() -> addIdentitySignal(
                            formatScore,
                            formatEvidence,
                            tag.removePrefix(FORMAT_TAG_PREFIX),
                            idWeight,
                            EXPLICIT_TAG_CONFIDENCE,
                        )
                    }
                }
                feat.moodIds.forEach { (mood, conf) ->
                    addIdentitySignal(moodScore, moodEvidence, mood, idWeight, conf)
                }
                feat.eraBucket?.let { era ->
                    if (feat.eraConfidence > 0.25) {
                        addIdentitySignal(eraScore, eraEvidence, era, idWeight, feat.eraConfidence)
                    }
                }
                if (feat.tempoBucket != TempoBucket.UNKNOWN && feat.tempoConfidence > 0.0) {
                    addIdentitySignal(
                        tempoScore,
                        tempoEvidence,
                        feat.tempoBucket.name,
                        idWeight,
                        feat.tempoConfidence,
                    )
                }
            }

            val (category, categoryConfidence) = topIdentitySignal(categoryScore, categoryEvidence)
            val (rawSubcategory, subcategoryConfidence) = topIdentitySignal(
                subcategoryScore.filterKeys { subcategoryParent[it] == category },
                subcategoryEvidence,
            )
            val (language, languageConfidence) = topIdentitySignal(langScores, langEvidence)
            val sessionLanguages = if (language == null) {
                emptySet()
            } else {
                val topScore = langScores[language] ?: 0.0
                langScores.filterValues { it >= topScore * 0.55 }.keys.toSet()
            }
            val (format, formatConfidence) = if (category == GenreOntology.DEVOTIONAL) {
                topIdentitySignal(formatScore, formatEvidence)
            } else null to 0.0
            val (primaryDeity, deityConfidence) = if (category == GenreOntology.DEVOTIONAL) {
                topIdentitySignal(deityScore, deityEvidence)
            } else null to 0.0
            val sessionDeities = if (primaryDeity == null || deityConfidence < SessionIdentity.MIN_SESSION_DEITY_CONFIDENCE) {
                emptySet()
            } else {
                val topScore = deityScore[primaryDeity] ?: 0.0
                deityScore.filterValues { it >= topScore * 0.80 }.keys.toSet()
            }
            val (mood, moodConfidence) = topIdentitySignal(moodScore, moodEvidence)
            val (era, eraConfidence) = topIdentitySignal(eraScore, eraEvidence)
            val (tempoName, tempoConfidence) = topIdentitySignal(tempoScore, tempoEvidence)
            val identity = SessionIdentity(
                category = category,
                categoryConfidence = categoryConfidence,
                subcategory = rawSubcategory,
                subcategoryConfidence = subcategoryConfidence,
                format = format,
                formatConfidence = formatConfidence,
                languageIds = sessionLanguages,
                languageConfidence = languageConfidence,
                deityIds = sessionDeities,
                deityConfidence = deityConfidence,
                eraBucket = era,
                eraConfidence = eraConfidence,
                mood = mood,
                moodConfidence = moodConfidence,
                tempo = tempoName?.let { runCatching { TempoBucket.valueOf(it) }.getOrNull() } ?: TempoBucket.UNKNOWN,
                tempoConfidence = tempoConfidence,
            )

            val anchorFeat = featuresFor(anchor)
            val (anchorLangs, anchorLangConf) = resolveSongLanguage(anchor, anchorFeat, artistLanguageMap)

            val lockedLanguages: Set<String> = when {
                // Anchor itself has clear detected language & mixed mode is OFF: lock tightly to anchor language(s)
                !allowMixedLanguages && anchorLangs.isNotEmpty() && anchorLangConf >= 0.72 -> anchorLangs
                langScores.isNotEmpty() -> {
                    val topScore = langScores.values.maxOrNull() ?: 0.0
                    langScores.filterValues { it >= topScore * 0.55 }.keys.toSet()
                }
                requestedLanguageIds.isNotEmpty() -> requestedLanguageIds.map { it.lowercase(Locale.ROOT) }.toSet()
                else -> emptySet()
            }

            return SessionVibe(
                languages = lockedLanguages,
                allowMixedLanguages = allowMixedLanguages,
                allowedUserLanguageIds = requestedLanguageIds.map { it.lowercase(Locale.ROOT) }.toSet(),
                genreWeights = genreWeights,
                typeWeights = typeWeights,
                moodWeights = moodWeights,
                eraBuckets = eraBuckets,
                tempoBuckets = tempoBuckets,
                artists = artists,
                anchorTitle = anchor.title,
                identity = identity,
            )
        }

        fun fromRequest(
            request: RecommendationRequest,
            featureRepository: TrackFeatureRepository = TrackFeatureRepository(),
            artistLanguageMap: Map<String, ArtistLanguageProfile> = request.artistLanguageMap,
        ): SessionVibe {
            val tracks = (request.seedSongs + listOfNotNull(request.currentSong) + request.recentSongs.takeLast(4).reversed())
                .distinctBy { it.id }
            val requestedLangs = request.requestedLanguageIds
                .map { it.lowercase(Locale.ROOT) }
                .filter { it.isNotBlank() }
                .toSet()
            return fromSessionTracks(
                tracks = tracks,
                featureRepository = featureRepository,
                artistLanguageMap = artistLanguageMap,
                requestedLanguageIds = requestedLangs,
                allowMixedLanguages = request.allowMixedLanguages,
                skippedGenreCounts = request.sessionSkippedGenreCounts,
                skippedArtistCounts = request.sessionSkippedArtistCounts,
            )
        }

        fun maxGenreSimilarity(
            seedGenres: Set<String>,
            candGenres: Set<String>,
        ): Double {
            if (seedGenres.isEmpty() || candGenres.isEmpty()) return 1.0
            return seedGenres.maxOfOrNull { sg ->
                candGenres.maxOfOrNull { cg -> GenreOntology.similarity(sg, cg) } ?: 0.0
            } ?: 0.0
        }

        /**
         * Shared strict SessionVibe gate used by local/library sources (`g6_library`, `g0_instant_catalog`)
         * so off-vibe, wrong-language, wrong-category, or unknown-language library tracks never leak into pools.
         */
        fun matchesLocalLibraryOrInstantGate(
            song: Song,
            features: com.velvet.app.recommendation.model.TrackFeatureRecord,
            seedFeatures: com.velvet.app.recommendation.model.TrackFeatureRecord?,
            vibe: SessionVibe,
            requestedLanguageIds: Set<String>,
            allowMixedLanguages: Boolean,
            artistLanguageMap: Map<String, ArtistLanguageProfile>,
            isSelectedArtistInArtistRadio: Boolean = false,
            widenMood: Boolean = false,
        ): Boolean {
            val candType = features.musicTypes.maxByOrNull { it.value }?.key
                ?: com.velvet.app.recommendation.model.MusicType.UNKNOWN
            if (candType == com.velvet.app.recommendation.model.MusicType.PODCAST_OR_SPOKEN) return false

            if (seedFeatures != null) {
                val seedType = seedFeatures.musicTypes.maxByOrNull { it.value }?.key
                    ?: com.velvet.app.recommendation.model.MusicType.UNKNOWN
                val seedIsDevotional = GenreOntology.DEVOTIONAL in seedFeatures.genreIds
                if (seedIsDevotional) {
                    val compatibility = GenreOntology.musicTypeCompatibility(seedType, candType)
                    val candHasPartyMood = (features.moodIds["party_celebratory"] ?: 0.0) >= 0.5
                    val candDevOrClassical = GenreOntology.DEVOTIONAL in features.genreIds ||
                        com.velvet.app.recommendation.model.MusicType.CLASSICAL in features.musicTypes
                    if (!candDevOrClassical || compatibility <= 0.1 || candHasPartyMood) return false

                    val seedIsHindiOrSanskrit = ("hi" in seedFeatures.languageIds || "sa" in seedFeatures.languageIds) &&
                        GenreOntology.SOUTH_INDIAN !in seedFeatures.genreIds
                    val candIsSouthIndic = GenreOntology.SOUTH_INDIAN in features.genreIds
                    val wantsSouth = requestedLanguageIds.any { it.lowercase(Locale.ROOT) in setOf("ta", "te", "ml", "kn") }
                    if (seedIsHindiOrSanskrit && candIsSouthIndic && !wantsSouth) return false
                }
            }

            if (isSelectedArtistInArtistRadio) return true

            val effectiveLangs = vibe.effectiveAllowedLanguages.ifEmpty {
                requestedLanguageIds.mapTo(linkedSetOf()) { it.lowercase(Locale.ROOT) }
            }
            val candArtistLang = ArtistLanguageMap.inferArtistLanguage(song.artist, artistLanguageMap)
            val (candLangs, candLangConf) = resolveSongLanguage(song, features, artistLanguageMap)
            if (effectiveLangs.isNotEmpty()) {
                if (candArtistLang != null && candArtistLang.second >= 0.72 && candArtistLang.first !in effectiveLangs) {
                    return false
                }
                if (candLangs.isNotEmpty() && candLangConf >= 0.65 && candLangs.none { it in effectiveLangs }) {
                    return false
                }
                // Library/instant catalog sources are NOT discovery lineage: reject unknown-language tracks when language is locked
                if (candLangs.isEmpty() && !allowMixedLanguages) {
                    return false
                }
            }

            if (seedFeatures != null) {
                val seedType = seedFeatures.musicTypes.maxByOrNull { it.value }?.key
                    ?: com.velvet.app.recommendation.model.MusicType.UNKNOWN
                val typeCompat = GenreOntology.musicTypeCompatibility(seedType, candType)
                if (seedType != com.velvet.app.recommendation.model.MusicType.UNKNOWN &&
                    candType != com.velvet.app.recommendation.model.MusicType.UNKNOWN &&
                    typeCompat < MIN_TYPE_COMPATIBILITY
                ) {
                    return false
                }
                val vibeGenres = vibe.genreWeights.keys.ifEmpty { seedFeatures.genreIds.keys }
                val candGenres = features.genreIds.keys
                if (vibeGenres.isNotEmpty() && candGenres.isNotEmpty()) {
                    if (maxGenreSimilarity(vibeGenres, candGenres) < MIN_GENRE_SIMILARITY) {
                        return false
                    }
                }
                if (!widenMood) {
                    val secularMoodClash =
                        (seedFeatures.moodIds.containsKey("sad_melancholic") && features.moodIds.containsKey("party_celebratory")) ||
                            (seedFeatures.moodIds.containsKey("party_celebratory") && features.moodIds.containsKey("sad_melancholic"))
                    if (secularMoodClash) return false
                }
            }
            return true
        }
    }
}
