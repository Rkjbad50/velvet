package com.velvet.app.search

import com.velvet.app.data.Song
import com.velvet.app.recommendation.model.SourceTrustTier
import kotlin.math.log10

/**
 * Adapter between VELVET's [SearchEntity] rows and the fusion ranker.
 *
 * `SearchIndex.rank()` currently sorts by match-strength bucket and then by an additive quality
 * score. Swapping the comparator for this bridge keeps every existing hard rule (tier split,
 * variant handling, dedup) and only changes the *order*:
 *
 * ```kotlin
 * // SearchIndex.rank(...) — replace the sortedWith block with:
 * return SearchIndexFusionBridge.reorder(
 *     entities = entities,
 *     query = query,
 *     providerOrder = providerOrder,      // pass real YTM/NewPipe positions from the caller
 *     artistAffinity = tasteContext?.artistAffinityScores.orEmpty(),
 *     nowMillis = nowMillis,
 *     variantPenaltyOf = { entity ->
 *         val profile = entity.song?.let { SongIdentity.extractTrackProfile(it) }
 *         if (profile != null && profile.variantType != SongIdentity.TrackVariantType.STUDIO) 0.8 else 0.0
 *     },
 * )
 * ```
 *
 * The variant penalty stays a *penalty* here, not a hard drop, so a user who explicitly searches
 * "Kesariya lofi" still finds it.
 */
object SearchIndexFusionBridge {

    private const val DAY_MS = 86_400_000L
    private const val TITLE_WEIGHT = 3.0
    private const val SUBTITLE_HEAD_WEIGHT = 2.0
    private const val SUBTITLE_TAIL_WEIGHT = 1.0

    /** Popularity saturates around 1 billion views, which is the top of YouTube Music. */
    private const val MAX_LOG_VIEWS = 9.0

    fun reorder(
        entities: List<SearchEntity>,
        query: String,
        providerOrder: Map<String, Int> = emptyMap(),
        trendIds: Set<String> = emptySet(),
        artistAffinity: Map<String, Double> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis(),
        variantPenaltyOf: (SearchEntity) -> Double = { 0.0 },
        /**
         * Existing per-result quality score, used ONLY to break exact ties in the fused score.
         * Passing `SearchRankingPolicy.entityQualityScore` here keeps every behaviour the current
         * test suite already locks in (views, duration, official-source preference) while fusion
         * decides everything that is not a tie.
         */
        tieBreakScore: Map<String, Double> = emptyMap(),
        ranker: SearchFusionRanker = SearchFusionRanker(),
    ): List<SearchEntity> {
        if (entities.size <= 1 || query.isBlank()) return entities.toList()

        val coreQuery = SearchIndex.normalizeQueryCore(query).ifBlank { query }
        val intent = guessIntent(coreQuery, entities)
        val artistIntent = intent == SearchIntent.ARTIST
        val textScores = SearchTextModel.score(
            coreQuery,
            entities.map { entity -> textFields(entity, artistIntent) },
        )

        val docs = entities.mapIndexed { index, entity ->
            FusionDoc(
                id = entity.key,
                textScore = textScores.getOrElse(index) { 0.0 },
                providerRank = providerOrder[entity.key],
                authorityScore = authorityScore(entity),
                popularityScore = popularityScore(entity.song),
                freshnessScore = freshnessScore(entity.song, nowMillis),
                trendScore = if (entity.song?.id in trendIds || entity.key in trendIds) 1.0 else 0.0,
                tasteScore = tasteScore(entity, artistAffinity),
                kindScore = kindScore(entity, intent),
                tieBreakScore = tieBreakScore[entity.key] ?: 0.0,
                variantPenalty = variantPenaltyOf(entity).coerceIn(0.0, 1.0),
            )
        }

        val orderedIds = ranker.rank(docs, intent).map { it.id }
        val fusedScores = ranker.score(docs, intent)
        val sortedIds = orderedIds.sortedWith(
            compareByDescending<String> { fusedScores[it] ?: 0.0 }
                .thenByDescending { tieBreakScore[it] ?: 0.0 }
                .thenBy { it },
        )
        val byKey = LinkedHashMap<String, SearchEntity>(entities.size)
        for (entity in entities) byKey.putIfAbsent(entity.key, entity)

        val out = ArrayList<SearchEntity>(entities.size)
        for (id in sortedIds) byKey[id]?.let { out.add(it) }
        // Never lose a row: anything the ranker did not see keeps its original relative position.
        if (out.size < entities.size) {
            val emitted = out.mapTo(HashSet()) { it.key }
            for (entity in entities) if (entity.key !in emitted) out.add(entity)
        }
        return out
    }

    /**
     * Field weights, split by intent. For a song row the artist lives in the subtitle
     * ("Arijit Singh • Brahmastra • 2022"), so the first subtitle segment is treated as the artist
     * field and gets the heavy weight when the user typed an artist name.
     */
    private fun textFields(entity: SearchEntity, artistIntent: Boolean): List<TextField> {
        val fields = ArrayList<TextField>(4)
        val coreTitle = SearchIndex.normalizeQueryCore(entity.title).ifBlank { entity.title }
        fields.add(TextField(coreTitle, if (artistIntent) 1.5 else TITLE_WEIGHT))
        val segments = entity.subtitle.split('\u2022', '\u00B7', '|')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        segments.forEachIndexed { index, segment ->
            val weight = when {
                index == 0 -> if (artistIntent) 4.0 else SUBTITLE_HEAD_WEIGHT
                else -> SUBTITLE_TAIL_WEIGHT
            }
            fields.add(TextField(segment, weight))
        }
        entity.song?.album?.takeIf { it.isNotBlank() }?.let { album ->
            fields.add(TextField(album, SUBTITLE_TAIL_WEIGHT))
        }
        return fields
    }

    /**
     * Intent from the data, not from a keyword list.
     *
     * A song whose title IS the query always wins: the user typed a track name, not an artist.
     * This also keeps spam channels that are literally named after a song ("Hanuman Chalisa",
     * "Kesariya") from hijacking the Top result slot.
     */
    fun guessIntent(query: String, entities: List<SearchEntity>): SearchIntent {
        val normalizedQuery = SearchTextModel.tokens(query).joinToString(" ")
        if (normalizedQuery.isBlank()) return SearchIntent.GENERIC

        val exactSongTitle = entities.any { entity ->
            entity.kind == SearchEntityKind.SONG &&
                SearchTextModel.tokens(entity.title).joinToString(" ") == normalizedQuery
        }
        if (exactSongTitle) return SearchIntent.SONG

        val artistExact = entities.any { entity ->
            entity.kind == SearchEntityKind.ARTIST &&
                SearchTextModel.tokens(entity.title).joinToString(" ") == normalizedQuery
        }
        if (artistExact) return SearchIntent.ARTIST
        val albumExact = entities.any { entity ->
            (entity.kind == SearchEntityKind.ALBUM || entity.kind == SearchEntityKind.PLAYLIST) &&
                SearchTextModel.tokens(entity.title).joinToString(" ") == normalizedQuery
        }
        return if (albumExact) SearchIntent.ALBUM else SearchIntent.SONG
    }

    /**
     * "The row is the kind of thing that was asked for" — an artist card for an artist query, an
     * album card for an album query. Without this the artist card loses to its own songs, which
     * are better on every other signal.
     */
    private fun kindScore(entity: SearchEntity, intent: SearchIntent): Double = when (intent) {
        SearchIntent.ARTIST -> if (entity.kind == SearchEntityKind.ARTIST) 1.0 else 0.0
        SearchIntent.ALBUM -> when (entity.kind) {
            SearchEntityKind.ALBUM, SearchEntityKind.PLAYLIST -> 1.0
            else -> 0.0
        }
        else -> 0.0
    }

    private fun authorityScore(entity: SearchEntity): Double {
        if (entity.tier != SourceTrustTier.OFFICIAL) return 0.15
        val song = entity.song ?: return 1.0
        return when {
            song.isTopicRelease -> 1.0
            song.isYouTubeMusicCatalog -> 0.95
            song.isUploaderVerified -> 0.85
            else -> 0.7
        }
    }

    private fun popularityScore(song: Song?): Double {
        val views = song?.viewCount ?: 0L
        if (views <= 0L) return 0.0
        return (log10(views.toDouble() + 1.0) / MAX_LOG_VIEWS).coerceIn(0.0, 1.0)
    }

    private fun freshnessScore(song: Song?, nowMillis: Long): Double {
        val uploaded = song?.uploadedAtMillis ?: 0L
        if (uploaded <= 0L || uploaded > nowMillis) return 0.0
        val ageDays = (nowMillis - uploaded) / DAY_MS
        return when {
            ageDays <= 30L -> 1.0
            ageDays <= 180L -> 0.6
            ageDays <= 365L -> 0.3
            else -> 0.0
        }
    }

    private fun tasteScore(entity: SearchEntity, artistAffinity: Map<String, Double>): Double {
        if (artistAffinity.isEmpty()) return 0.0
        val artist = entity.song?.artist ?: entity.artist?.name ?: return 0.0
        val affinity = artistAffinity[artist] ?: return 0.0
        return (affinity / 8.0).coerceIn(0.0, 1.0)
    }
}
