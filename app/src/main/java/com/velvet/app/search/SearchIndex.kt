package com.velvet.app.search

import com.velvet.app.data.AlbumRef
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.playback.SongIdentity
import com.velvet.app.playback.SongIdentity.TrackLanguageHint
import com.velvet.app.playback.SongIdentity.TrackVariantType
import com.velvet.app.recommendation.identity.OfficialSourceRegistry
import com.velvet.app.recommendation.model.SourceTrustTier
import java.text.Normalizer
import java.util.Locale

data class SearchQueryIntent(
    val rawQuery: String,
    val normalizedQuery: String,
    val tokens: List<String>,
    val requestedVariant: TrackVariantType,
    val explicitVariantTerms: Set<String>,
)

data class SearchTasteContext(
    val artistAffinityScores: Map<String, Double> = emptyMap(),
    val preferredLanguageHints: Set<TrackLanguageHint> = emptySet(),
)

/**
 * Deterministic indexing and ranking for the unified Search surface.
 *
 * Search never applies the Autoplay/Radio original-audio gate. A remix, live take, lyric video or
 * unknown uploader is still a legitimate discovery result; intent-aware quality signals push them
 * down for standard searches while surfacing them cleanly when explicitly requested.
 */
object SearchIndex {

    private val VARIANT_WORDS = setOf(
        "remix", "remixed", "cover", "live", "unplugged", "concert", "karaoke", "instrumental",
        "lofi", "lo fi", "slowed", "reverb", "sped up", "speed up", "mashup", "megamix",
        "jukebox", "nightcore", "visualizer", "lyrical", "acoustic", "version", "status",
        "ringtone", "8d", "bass boosted",
    )

    private val ROMAN_ALIASES = listOf(
        "श्री" to "shree", "श्री" to "shri", "हनुमान" to "hanuman", "चालीसा" to "chalisa",
        "भजन" to "bhajan", "आरती" to "aarti", "मंत्र" to "mantra", "गीत" to "geet",
        "सोंग" to "song", "सॉन्ग" to "song", "सॉंग" to "song", "सांग" to "song", "प्रेम" to "prem", "रात" to "raat",
        "दिल" to "dil", "इश्क" to "ishq", "प्यार" to "pyaar", "महादेव" to "mahadev",
        "शिव" to "shiv", "कृष्ण" to "krishna", "राम" to "ram", "दुर्गा" to "durga",
        "लक्ष्मी" to "lakshmi", "गणेश" to "ganesh", "सरस्वती" to "saraswati",
        "तमिल" to "tamil", "तेलुगु" to "telugu", "हिंदी" to "hindi", "पंजाबी" to "punjabi",
    )

    fun normalize(value: String): String = runCatching {
        var text = value
        for ((source, replacement) in ROMAN_ALIASES) {
            text = text.replace(source, replacement, ignoreCase = true)
        }
        text.replace(Regex("""['’‘`´]"""), " ")
            .let { Normalizer.normalize(it, Normalizer.Form.NFKD) }
            .replace(Regex("""\p{M}+"""), "")
            .lowercase(Locale.ROOT)
            .replace('&', ' ')
            .replace(Regex("""[^\p{L}\p{Nd}]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }.getOrDefault("")

    private val LEADING_HONORIFICS = setOf("shree", "shri", "sri", "om", "jai", "the", "a", "an")

    private val JUNK_ARTIST_CHANNEL_MARKERS = setOf(
        "lyrics", "lyric", "status", "whatsapp", "ringtone", "8d audio", "karaoke",
    )

    fun normalizeQueryCore(text: String): String = runCatching {
        val tokens = normalize(text).split(' ').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return@runCatching ""
        var idx = 0
        while (idx < tokens.size - 1 && tokens[idx] in LEADING_HONORIFICS) {
            idx++
        }
        tokens.drop(idx).joinToString(" ")
    }.getOrDefault("")

    fun isLikelyFakeArtistChannel(
        artist: ArtistRef,
        query: String,
        rankedSongs: List<SearchEntity>,
    ): Boolean {
        val normArtist = normalize(artist.name)
        val coreArtist = normalizeQueryCore(artist.name)
        val coreQuery = normalizeQueryCore(query)
        if (normArtist.isBlank()) return true

        val lowAuthority = artist.subscribers < 50_000L
        if (lowAuthority && JUNK_ARTIST_CHANNEL_MARKERS.any { marker -> normArtist.contains(marker) }) {
            return true
        }
        if (coreQuery.isNotBlank() && coreArtist == coreQuery && lowAuthority) {
            val matchesSongTitleWithDifferentArtist = rankedSongs.any { songEntity ->
                songEntity.score >= 85 &&
                    normalizeQueryCore(songEntity.title) == coreQuery &&
                    normalizeQueryCore(songEntity.subtitle) != coreArtist
            }
            if (matchesSongTitleWithDifferentArtist) return true
        }
        return false
    }

    fun tokens(value: String): List<String> = normalize(value)
        .split(' ')
        .filter { it.length >= 2 || it.all(Char::isDigit) }

    fun tierOf(song: Song): SourceTrustTier = OfficialSourceRegistry.tierOf(song)

    fun tierOf(entity: SearchEntity): SourceTrustTier = entity.tier

    fun isVariant(value: String): Boolean {
        val normalized = normalize(value)
        return VARIANT_WORDS.any { word ->
            normalized == word || normalized.startsWith("$word ") ||
                normalized.contains(" $word ") || normalized.endsWith(" $word")
        }
    }

    /** Parses user search text into canonical intent + requested version variant (defaults to STUDIO). */
    fun parseSearchIntent(query: String): SearchQueryIntent {
        val norm = normalize(query)
        val qTokens = tokens(query)
        val explicitTerms = VARIANT_WORDS.filter { word ->
            norm == word || norm.startsWith("$word ") || norm.contains(" $word ") || norm.endsWith(" $word")
        }.toSet()

        val requestedVariant = when {
            explicitTerms.any { it in setOf("slowed", "reverb", "sped up", "speed up", "nightcore", "lofi", "lo fi") } ->
                TrackVariantType.SLOWED_REVERB
            explicitTerms.any { it in setOf("remix", "remixed", "mashup", "megamix", "jukebox", "8d", "bass boosted") } ||
                qTokens.contains("dj") ->
                TrackVariantType.REMIX
            explicitTerms.any { it in setOf("live", "unplugged", "concert", "acoustic") } ->
                TrackVariantType.LIVE
            explicitTerms.any { it in setOf("cover", "karaoke", "instrumental") } ->
                TrackVariantType.COVER
            explicitTerms.any { it in setOf("status", "ringtone") } ->
                TrackVariantType.SHORT
            else -> TrackVariantType.STUDIO
        }

        return SearchQueryIntent(
            rawQuery = query,
            normalizedQuery = norm,
            tokens = qTokens,
            requestedVariant = requestedVariant,
            explicitVariantTerms = explicitTerms,
        )
    }

    fun score(query: String, title: String, subtitle: String): Int {
        val intent = parseSearchIntent(query)
        val q = intent.normalizedQuery
        val t = normalize(title)
        val qCore = normalizeQueryCore(query)
        val tCore = normalizeQueryCore(title)
        if (q.isBlank() || t.isBlank()) return 0

        var score = when {
            t == q || (qCore.isNotBlank() && tCore == qCore) -> 100
            t.startsWith(q) || (qCore.isNotBlank() && tCore.startsWith(qCore)) -> 92
            (q.startsWith(t) && t.length >= 3) || (qCore.isNotBlank() && tCore.length >= 3 && qCore.startsWith(tCore)) -> 84
            t.contains(q) || (qCore.isNotBlank() && tCore.contains(qCore)) -> 80
            else -> 0
        }.let { base ->
            if (base > 0) base else maxOf(tokenScore(q, t), tokenScore(qCore, tCore))
        }

        val qTokens = intent.tokens
        val titleTokens = tokens(title)
        val subtitleTokens = tokens(subtitle)
        val normSubtitle = normalize(subtitle)
        val explicitVariant = intent.explicitVariantTerms.firstOrNull { word ->
            val w = normalize(word)
            w in titleTokens || t.contains(w)
        }
        if (explicitVariant != null && score > 0) score += 18
        val bonus = when {
            score == 0 && normSubtitle == q && qTokens.isNotEmpty() -> 76
            score == 0 && qTokens.size >= 2 && qTokens.all { it in subtitleTokens } -> 68
            qTokens.size >= 2 && qTokens.all { it in subtitleTokens } -> 10
            qTokens.any { it in subtitleTokens } -> 4
            else -> 0
        }
        val variantPenalty = if (isVariant(title) && intent.requestedVariant == TrackVariantType.STUDIO &&
            intent.explicitVariantTerms.isEmpty()
        ) 18 else 0
        return (score + bonus - variantPenalty).coerceIn(0, 110)
    }

    fun strengthOf(score: Int): SearchMatchStrength = when {
        score >= 88 -> SearchMatchStrength.EXACT
        score >= 68 -> SearchMatchStrength.STRONG
        score >= 42 -> SearchMatchStrength.RELATED
        else -> SearchMatchStrength.WEAK
    }

    /**
     * Ordering is decided by [SearchIndexFusionBridge] (provider order + BM25F text, then bounded
     * boosts). The existing quality score is kept, but only as a tie-break between results whose
     * fused relevance is exactly equal, which preserves every behaviour the test suite locks in
     * (view count, duration, official source) without letting it decide the whole order.
     */
    fun rank(
        entities: List<SearchEntity>,
        query: String,
        nowMillis: Long = System.currentTimeMillis(),
        tasteContext: SearchTasteContext? = null,
        providerOrder: Map<String, Int> = emptyMap(),
        trendIds: Set<String> = emptySet(),
    ): List<SearchEntity> {
        if (entities.isEmpty()) return emptyList()
        val intent = parseSearchIntent(query)
        val qualityByKey = HashMap<String, Double>(entities.size)
        for (entity in entities) {
            qualityByKey.putIfAbsent(
                entity.key,
                runCatching {
                    SearchRankingPolicy.entityQualityScore(entity, nowMillis, intent, tasteContext)
                }.getOrDefault(0).toDouble(),
            )
        }
        val sorted = runCatching {
            SearchIndexFusionBridge.reorder(
                entities = entities,
                query = query,
                providerOrder = providerOrder,
                trendIds = trendIds,
                artistAffinity = tasteContext?.artistAffinityScores.orEmpty(),
                nowMillis = nowMillis,
                variantPenaltyOf = { entity ->
                    val unrequestedVariant = intent.requestedVariant == TrackVariantType.STUDIO &&
                        isVariant(entity.title)
                    if (unrequestedVariant) 0.8 else 0.0
                },
                tieBreakScore = qualityByKey,
            )
        }.getOrElse { entities.toList() }
        if (sorted.isNotEmpty() && query.isNotBlank()) {
            val preview = sorted.take(5).joinToString(" | ") { e ->
                val qScore = qualityByKey[e.key] ?: 0.0
                "${e.title} [text=${e.score}, q=${qScore.toInt()}, tier=${e.tier.name}]"
            }
            DiagnosticsLogger.i(
                "ALGO-DEBUG",
                "SearchRanker query='${query.take(40)}' variant=${intent.requestedVariant.name} top5: $preview",
            )
        }
        return sorted.toList()
    }

    /**
     * Collapses duplicate song uploads sharing the same canonical identity + variant while keeping
     * distinct requested/discovered variants intact and keeping the cleanest source via [SongIdentity.selectBetterSource].
     */
    fun deduplicateSongs(
        entities: List<SearchEntity>,
        query: String,
        preserveDistinctVariants: Boolean = true,
    ): List<SearchEntity> {
        if (entities.size <= 1) return entities
        val intent = parseSearchIntent(query)
        val nonSongs = mutableListOf<SearchEntity>()
        val keptSongs = mutableListOf<SearchEntity>()

        for (entity in entities) {
            val song = entity.song
            if (song == null) {
                if (nonSongs.none { it.key == entity.key }) nonSongs.add(entity)
                continue
            }
            val matchIndex = keptSongs.indexOfFirst { existing ->
                val existingSong = existing.song ?: return@indexOfFirst false
                SongIdentity.isSameSong(
                    a = existingSong,
                    b = song,
                    ignoreVariantMismatch = !preserveDistinctVariants && intent.requestedVariant == TrackVariantType.STUDIO,
                )
            }
            if (matchIndex < 0) {
                keptSongs.add(entity)
            } else {
                val existing = keptSongs[matchIndex]
                val existingSong = existing.song!!
                val winnerSong = SongIdentity.selectBetterSource(existingSong, song, intent.requestedVariant)
                val winnerEntity = if (winnerSong.id == song.id && entity.tier == existing.tier) {
                    entity.copy(score = maxOf(entity.score, existing.score))
                } else if (winnerSong.id == song.id && existing.tier != SourceTrustTier.OFFICIAL) {
                    entity.copy(score = maxOf(entity.score, existing.score))
                } else {
                    existing
                }
                keptSongs[matchIndex] = winnerEntity
            }
        }

        val collapsed = entities.size - (nonSongs.size + keptSongs.size)
        if (collapsed > 0) {
            DiagnosticsLogger.i(
                "ALGO-DEBUG",
                "SearchRanker dedup query='${query.take(40)}' collapsed=$collapsed remaining=${keptSongs.size + nonSongs.size}",
            )
        }
        return keptSongs + nonSongs
    }

    fun entityKey(kind: SearchEntityKind, id: String): String = "${kind.name}:$id"

    fun fromSong(song: Song, query: String, source: SearchSource): SearchEntity {
        val safeTitle = song.title.ifBlank { "Untitled" }
        val safeArtist = song.artist.ifBlank { "YouTube Music" }
        val value = runCatching { score(query, safeTitle, safeArtist) }.getOrDefault(0)
        val tier = runCatching { tierOf(song) }.getOrDefault(SourceTrustTier.THIRD_PARTY)
        val safeId = song.id.ifBlank { "${safeTitle.hashCode()}_${safeArtist.hashCode()}" }
        return SearchEntity(
            key = entityKey(SearchEntityKind.SONG, safeId),
            kind = SearchEntityKind.SONG,
            title = safeTitle,
            subtitle = safeArtist,
            thumb = song.thumb,
            tier = tier,
            match = strengthOf(value),
            score = value,
            source = source,
            song = song,
        )
    }

    fun fromAlbum(album: AlbumRef, query: String, source: SearchSource): SearchEntity {
        val safeTitle = album.title.ifBlank { "Untitled" }
        val safeSubtitle = album.subtitle
        val value = runCatching { score(query, safeTitle, safeSubtitle) }.getOrDefault(0)
        val safeUrl = album.url.ifBlank { "${safeTitle.hashCode()}_${safeSubtitle.hashCode()}" }
        return SearchEntity(
            key = entityKey(
                if (album.isAlbum) SearchEntityKind.ALBUM else SearchEntityKind.PLAYLIST,
                safeUrl,
            ),
            kind = if (album.isAlbum) SearchEntityKind.ALBUM else SearchEntityKind.PLAYLIST,
            title = safeTitle,
            subtitle = safeSubtitle,
            thumb = album.thumb,
            tier = SourceTrustTier.OFFICIAL,
            match = strengthOf(value),
            score = value,
            source = source,
            album = album,
        )
    }

    fun fromArtist(artist: ArtistRef, query: String, source: SearchSource): SearchEntity {
        val safeName = artist.name.ifBlank { "Unknown Artist" }
        val value = runCatching { score(query, safeName, "Artist") }.getOrDefault(0)
        val safeUrl = artist.url.ifBlank { "artist_${safeName.hashCode()}" }
        return SearchEntity(
            key = entityKey(SearchEntityKind.ARTIST, safeUrl),
            kind = SearchEntityKind.ARTIST,
            title = safeName,
            subtitle = "Artist",
            thumb = artist.thumb,
            tier = SourceTrustTier.OFFICIAL,
            match = strengthOf(value),
            score = value,
            source = source,
            artist = artist,
        )
    }

    private fun matchRank(match: SearchMatchStrength): Int = when (match) {
        SearchMatchStrength.EXACT -> 4
        SearchMatchStrength.STRONG -> 3
        SearchMatchStrength.RELATED -> 2
        SearchMatchStrength.WEAK -> 1
    }

    private fun tokenScore(query: String, title: String): Int {
        val qTokens = tokens(query)
        val tTokens = tokens(title)
        if (qTokens.isEmpty() || tTokens.isEmpty()) return 0
        val coverage = qTokens.count { it in tTokens }.toDouble() / qTokens.size.toDouble()
        val reverseCoverage = tTokens.count { it in qTokens }.toDouble() / tTokens.size.toDouble()
        val contiguous = containsAnySequence(qTokens, tTokens)
        return when {
            contiguous && coverage >= 0.5 -> 78
            coverage == 1.0 -> 74
            coverage >= 0.66 -> 66
            coverage >= 0.34 -> 54
            reverseCoverage >= 0.5 -> 48
            else -> 0
        }
    }

    private fun containsAnySequence(needle: List<String>, haystack: List<String>): Boolean {
        if (needle.size < 2 || haystack.size < 2) return false
        for (size in minOf(needle.size, 4) downTo 2) {
            for (start in 0..(needle.size - size)) {
                val fragment = needle.subList(start, start + size)
                if (containsSequence(fragment, haystack)) return true
            }
        }
        return false
    }

    private fun containsSequence(needle: List<String>, haystack: List<String>): Boolean {
        if (needle.isEmpty() || needle.size > haystack.size) return false
        for (start in 0..(haystack.size - needle.size)) {
            if (haystack.subList(start, start + needle.size) == needle) return true
        }
        return false
    }
}
