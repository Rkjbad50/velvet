package com.velvet.app.recommendation.home

import com.velvet.app.data.AlbumRef
import com.velvet.app.data.BrowseItem
import com.velvet.app.data.LanguageLocaleConfig
import com.velvet.app.data.SearchLanguageFilter
import com.velvet.app.data.SearchLanguageState
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.playback.SongIdentity
import com.velvet.app.playback.SongIdentity.TrackLanguageHint
import com.velvet.app.playback.SongIdentity.TrackVariantType
import com.velvet.app.playback.normalizePrimaryArtist
import com.velvet.app.recommendation.engine.RecommendationEngine
import com.velvet.app.recommendation.features.GenreOntology
import com.velvet.app.recommendation.features.TrackFeatureRepository
import com.velvet.app.recommendation.identity.GenuineMusicPredicate
import com.velvet.app.recommendation.identity.RecordingIdentityResolver
import com.velvet.app.recommendation.model.MusicType
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.model.RecommendationRequest
import com.velvet.app.recommendation.model.VersionKind
import com.velvet.app.recommendation.profile.UserProfileRepository
import com.velvet.app.recommendation.profile.UserTasteSnapshot
import java.util.Random
import java.util.UUID

data class PersonalizedMix(
    val title: String,
    val genreHint: String?,
    val songs: List<Song>,
)

data class BecauseYouListenedShelf(
    val anchorSong: Song?,
    val title: String,
    val tracks: List<Song>,
)

data class PersonalizedHomeBundle(
    val jumpBackIn: List<Song>,
    val quickPicks: List<Song>,
    val becauseYouListened: BecauseYouListenedShelf?,
)

data class MoreForYouQuery(val query: String, val filter: String)

/** Cache key for More for you: every habit artist invalidates the shelf when listening changes. */
fun buildMoreForYouSignature(
    languages: List<String>,
    artists: List<String>,
    genres: List<String>,
): String = buildString {
    append(languages.joinToString(","))
    append('|')
    append(artists.joinToString(","))
    append('|')
    append(genres.joinToString(","))
}

/** Pure query generation: every selected language stays in the pool, rotation comes from [seed]. */
fun buildMoreForYouQueryPool(
    languages: List<String>,
    genres: List<String>,
    artists: List<String>,
    seed: Long,
): List<MoreForYouQuery> {
    val selectedLanguages = LanguageLocaleConfig.fromSelectedLanguages(languages).selectedLanguages
    val rng = Random(seed)
    val playlistDescriptors = listOf(
        "Trending Now", "Top Hits", "Viral Hits", "New Releases",
        "Essentials", "Late Night Vibes", "Acoustic Chill", "Party Hits",
    )
    val albumDescriptors = listOf("Hits", "Essentials", "New Albums", "Top Releases")
    val shuffledPlaylistDescriptors = playlistDescriptors.shuffled(rng)
    val shuffledAlbumDescriptors = albumDescriptors.shuffled(rng)

    return buildList {
        selectedLanguages.forEachIndexed { idx, lang ->
            add(MoreForYouQuery("$lang ${shuffledPlaylistDescriptors[idx % shuffledPlaylistDescriptors.size]}", YouTube.FILTER_PLAYLISTS))
            add(MoreForYouQuery("$lang ${shuffledAlbumDescriptors[idx % shuffledAlbumDescriptors.size]}", YouTube.FILTER_ALBUMS))
        }
        genres.shuffled(rng).take(3).forEachIndexed { idx, genre ->
            val lang = selectedLanguages[idx % selectedLanguages.size]
            add(MoreForYouQuery("$lang $genre Playlist", YouTube.FILTER_PLAYLISTS))
            add(MoreForYouQuery("$lang $genre Best Albums", YouTube.FILTER_ALBUMS))
        }
        artists.shuffled(rng).take(3).forEach { artist ->
            add(MoreForYouQuery("$artist Mix", YouTube.FILTER_PLAYLISTS))
            add(MoreForYouQuery("$artist", YouTube.FILTER_ALBUMS))
        }
    }
}

/** Picks one query per chosen language first, then fills remaining slots round-robin. */
fun selectMoreForYouQueries(
    pool: List<MoreForYouQuery>,
    languages: List<String>,
    seed: Long,
    maxQueries: Int = 6,
): List<MoreForYouQuery> {
    if (maxQueries <= 0 || pool.isEmpty()) return emptyList()
    val rng = Random(seed)
    val selectedLanguages = LanguageLocaleConfig.fromSelectedLanguages(languages).selectedLanguages
    val byLanguage = selectedLanguages.associateWith { lang ->
        pool.filter { it.query.contains(lang, ignoreCase = true) }.toMutableList()
    }
    val selected = mutableListOf<MoreForYouQuery>()
    val used = mutableSetOf<MoreForYouQuery>()
    for (lang in selectedLanguages.shuffled(rng)) {
        if (selected.size >= maxQueries) break
        val candidate = byLanguage[lang]?.firstOrNull { used.add(it) }
        if (candidate != null) selected += candidate
    }
    for (query in pool.shuffled(rng)) {
        if (selected.size >= maxQueries) break
        if (used.add(query)) selected += query
    }
    return selected
}

/** Language-scoped album mapping used by More for you; wrong-language browse items never reach the shelf. */
fun filterMoreForYouAlbums(
    items: List<BrowseItem>,
    languageState: SearchLanguageState,
    explicitQuery: String,
): List<AlbumRef> =
    SearchLanguageFilter.filterBrowseItems(items, languageState, explicitQuery)
        .filterIsInstance<BrowseItem.AlbumItem>()
        .map { it.album }

/** Pure Made-for-you seed guard: explicit dislikes/hides and session removals never seed Artist Radio cards. */
fun filterMadeForYouSeeds(
    songs: List<Song>,
    tasteProfile: UserTasteSnapshot?,
): List<Song> = if (tasteProfile == null) {
    songs
} else {
    songs.filterNot { song ->
        tasteProfile.isExplicitlyDisliked(song) || tasteProfile.isFatiguedOrRemovedInSession(song)
    }
}

/**
 * Composes personalized, non-redundant Home shelves and Personalized Mix playlists while strictly
 * enforcing VELVET's Original Studio Audio Only invariant across all recommendation surfaces.
 *
 * Guarantees:
 * - Zero Official Music Videos, Lyric Videos, Visualizers, Live performances, or UNVERIFIED uploads.
 * - Cold-start safe (never crashes or fabricates fake taste on empty history).
 * - Deduplicates across canonical recording IDs and enforces shelf-level artist diversity.
 */
class HomeRecommendationComposer(
    private val engine: RecommendationEngine? = null,
    private val featureRepository: TrackFeatureRepository = TrackFeatureRepository(),
    private val profileRepository: UserProfileRepository? = null,
) {

    /**
     * Filters any track list to strict verified original studio audio only.
     * Unverified uploads, music videos, lyric videos, visualizers, live concerts,
     * spoken content, and unsolicited alternate versions fail closed.
     */
    fun filterStrictOriginalAudio(
        songs: List<Song>,
        allowAlternateVersions: Boolean = false,
    ): List<Song> {
        if (songs.isEmpty()) return emptyList()
        val seenRecIds = mutableSetOf<String>()
        return buildList {
            for (song in songs) {
                if (song.id.isBlank() || song.title.isBlank()) continue
                if (!GenuineMusicPredicate.isGenuineMusicSong(song)) continue
                val id = RecordingIdentityResolver.resolve(song)
                if (!id.releaseClassification.isVerifiedOriginalAudio) continue
                if (!allowAlternateVersions && id.versionKind !in ALLOWED_ORIGINAL_VERSIONS) continue

                val feat = featureRepository.getCachedOrExtract(song)
                val topType = feat.musicTypes.maxByOrNull { it.value }?.key
                if (topType == MusicType.PODCAST_OR_SPOKEN) continue

                val durSec = song.durationSec
                if (durSec in 1L..44L || durSec == 0L) continue
                val maxDurSec = if (topType in LONG_FORM_TYPES) 1_200L else 660L
                if (durSec > maxDurSec) continue

                if (seenRecIds.add(id.canonicalRecordingId)) {
                    add(song)
                }
            }
        }
    }

    /**
     * Filters raw Trending candidates to verified studio audio and boosts user-preferred languages,
     * preferred artists, and preferred genres cleanly while keeping genuine top-chart tracks first.
     */
    fun rankAndFilterTrending(
        rawTrending: List<Song>,
        preferredLanguageIds: Set<String> = emptySet(),
        preferredArtistNames: Set<String> = emptySet(),
        preferredGenres: List<String> = emptyList(),
        tasteProfile: UserTasteSnapshot? = null,
        limit: Int = 20,
    ): List<Song> {
        val strict = TrendingFeedPolicy.filterAllowedLanguages(
            songs = filterStrictOriginalAudio(rawTrending)
                .filterNot { tasteProfile?.isExplicitlyDisliked(it) == true },
            preferredLanguageIds = preferredLanguageIds,
        )
        if (strict.isEmpty()) return emptyList()

        val normPreferredArtists = buildSet {
            preferredArtistNames.forEach { raw ->
                val norm = normalizePrimaryArtist(raw)
                if (norm.isNotBlank()) {
                    add(norm)
                    add(SongIdentity.collapseHindiLatinVariants(norm))
                }
            }
            tasteProfile?.explicit?.followedArtistIds?.forEach { a ->
                if (a.isNotBlank()) {
                    add(a)
                    add(SongIdentity.collapseHindiLatinVariants(a))
                }
            }
        }
        val normPreferredGenres = preferredGenres.mapNotNullTo(mutableSetOf()) { GenreOntology.canonicalize(it) ?: it.trim().lowercase() }
        val total = strict.size.coerceAtLeast(1).toDouble()

        val sorted = strict.mapIndexed { idx, song ->
            val feat = featureRepository.getCachedOrExtract(song)
            val recId = RecordingIdentityResolver.resolve(song).canonicalRecordingId
            val chartFreshnessScore = 1.0 - (idx / total) * 0.45
            val langBonus = if (preferredLanguageIds.isNotEmpty() && feat.languageIds.keys.any { it in preferredLanguageIds }) 0.42 else 0.0
            val artistKey = normalizePrimaryArtist(song.artist)
            val artistMatch = artistKey.isNotBlank() &&
                (artistKey in normPreferredArtists || SongIdentity.collapseHindiLatinVariants(artistKey) in normPreferredArtists)
            val artistBonus = if (artistMatch) 0.38 else 0.0
            val genreBonus = if (normPreferredGenres.isNotEmpty()) {
                val matched = feat.genreIds.keys.any { g ->
                    g in normPreferredGenres || GenreOntology.parentOf(g) in normPreferredGenres
                } || feat.subgenreIds.keys.any { sg ->
                    sg in normPreferredGenres || GenreOntology.parentOf(sg) in normPreferredGenres
                }
                if (matched) 0.30 else 0.0
            } else {
                val profileGenre = feat.genreIds.entries.maxOfOrNull { (g, c) ->
                    ((tasteProfile?.longTerm?.genreWeights?.get(g) ?: 0.0) * 0.6 +
                        (tasteProfile?.mediumTerm?.genreWeights?.get(g) ?: 0.0) * 0.4) * c
                } ?: 0.0
                0.24 * profileGenre
            }
            val skipPenalty = (tasteProfile?.fatigue?.singleSkipPenalties?.get(recId) ?: 0.0) * 0.35
            val tierBonus = RecordingIdentityResolver.resolve(song).releaseClassification.audioClass.qualityTier * 0.03
            val totalScore = chartFreshnessScore + langBonus + artistBonus + genreBonus + tierBonus - skipPenalty
            song to totalScore
        }.sortedByDescending { it.second }.map { it.first }

        return capArtists(sorted, maxPerArtist = 2, limit = limit)
    }

    /**
     * Builds Home "Quick picks" using the recommendation engine when available, enriched with
     * diversity and strict original audio verification. Cold-start returns empty cleanly unless
     * explicit survey preferences or [fallbackCatalog] are provided.
     */
    /**
     * Builds Home "Quick picks" blending ~70% familiar affinity tracks with ~30% fresh unplayed
     * discovery tracks, filling up to [limit], filtering short/long_mix clutter & heavily skipped tracks,
     * and respecting [excludedCanonicalKeys] for cross-section deduplication.
     */
    suspend fun composeQuickPicks(
        recent: List<Song>,
        liked: List<Song> = emptyList(),
        preferredLanguageIds: Set<String> = emptySet(),
        directSearchProvider: (suspend (String) -> List<Song>)? = null,
        fallbackCatalog: List<Song> = emptyList(),
        preferredArtistNames: Set<String> = emptySet(),
        preferredGenres: List<String> = emptyList(),
        tasteProfile: UserTasteSnapshot? = null,
        excludedCanonicalKeys: Set<String> = emptySet(),
        limit: Int = 10,
    ): List<Song> {
        val verifiedSeeds = filterStrictOriginalAudio(recent + liked)
            .filterNot { isNegativelyAffinedOrClutter(it, tasteProfile, allowLongFormHistory = false) }
        val hasSurveyTaste = preferredArtistNames.isNotEmpty() || preferredGenres.isNotEmpty()
        if (verifiedSeeds.isEmpty() && fallbackCatalog.isEmpty() && (!hasSurveyTaste || directSearchProvider == null)) {
            return emptyList()
        }

        val playedIds = recent.mapTo(mutableSetOf()) { it.id }
        val playedRecs = recent.mapTo(mutableSetOf()) { RecordingIdentityResolver.resolve(it).canonicalRecordingId }
        val playedKeys = recent.mapTo(mutableSetOf()) { SongIdentity.canonicalKeyOf(it) }

        val eng = engine
        val engineSongs = if (eng != null && verifiedSeeds.isNotEmpty()) {
            val diverseSeeds = verifiedSeeds
                .distinctBy { normalizePrimaryArtist(it.artist) }
                .take(4)
            try {
                val result = eng.recommend(
                    RecommendationRequest(
                        requestId = UUID.randomUUID().toString(),
                        mode = RecommendationMode.HOME_SONGS,
                        seedSongs = diverseSeeds,
                        currentSong = diverseSeeds.firstOrNull(),
                        recentSongs = recent.take(12),
                        excludedProviderIds = playedIds,
                        excludedRecordingIds = playedRecs,
                        requestedLanguageIds = preferredLanguageIds,
                        limit = (limit * 2).coerceAtLeast(16),
                    ),
                )
                filterStrictOriginalAudio(result.candidates.map { it.song } + result.overflowSongs)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }

        val searchQueries = buildList {
            if (verifiedSeeds.isNotEmpty()) {
                verifiedSeeds
                    .mapNotNull { it.artist.trim().takeIf { a -> a.isNotBlank() } }
                    .distinctBy { it.lowercase() }
                    .take(3)
                    .forEach { add("$it songs") }
            }
            if (size < 3 && preferredArtistNames.isNotEmpty()) {
                preferredArtistNames.mapNotNull { it.trim().takeIf { a -> a.isNotBlank() } }
                    .distinctBy { it.lowercase() }
                    .take(3 - size)
                    .forEach { add("$it songs") }
            }
            if (size < 4 && preferredGenres.isNotEmpty()) {
                preferredGenres.take(2).forEach { add("$it hit songs") }
            }
        }

        val searchAndCatalog = if (engineSongs.size < limit * 2) {
            buildList {
                if (directSearchProvider != null && searchQueries.isNotEmpty()) {
                    for (q in searchQueries) {
                        val items = try {
                            directSearchProvider(q)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            emptyList()
                        }
                        addAll(items)
                    }
                }
                addAll(fallbackCatalog)
            }
        } else {
            fallbackCatalog
        }

        val normArtists = preferredArtistNames.mapNotNullTo(mutableSetOf()) { normalizePrimaryArtist(it).takeIf { a -> a.isNotBlank() } }
        val normGenres = preferredGenres.mapNotNullTo(mutableSetOf()) { GenreOntology.canonicalize(it) ?: it.trim().lowercase() }
        val allowLongForm = isLongFormHistoryPredominant(recent + liked)

        val candidates = filterStrictOriginalAudio(engineSongs + searchAndCatalog)
            .filterNot { song ->
                val canonKey = SongIdentity.canonicalKeyOf(song)
                val recId = RecordingIdentityResolver.resolve(song).canonicalRecordingId
                song.id in playedIds ||
                    recId in playedRecs ||
                    canonKey in excludedCanonicalKeys ||
                    recId in excludedCanonicalKeys ||
                    isNegativelyAffinedOrClutter(song, tasteProfile, allowLongFormHistory = allowLongForm)
            }

        val scored = candidates.sortedByDescending { song ->
            val feat = featureRepository.getCachedOrExtract(song)
            val artistKey = normalizePrimaryArtist(song.artist)
            var boost = (tasteProfile?.longTerm?.artistAffinity(song.artist) ?: 0.0) * 0.40 +
                (tasteProfile?.mediumTerm?.artistAffinity(song.artist) ?: 0.0) * 0.35
            if (artistKey in normArtists) boost += 0.45
            if (feat.genreIds.keys.any { it in normGenres || GenreOntology.parentOf(it) in normGenres }) boost += 0.30
            if (preferredLanguageIds.isNotEmpty() && feat.languageIds.keys.any { it in preferredLanguageIds }) boost += 0.20
            boost
        }

        val familiarPool = mutableListOf<Song>()
        val freshPool = mutableListOf<Song>()
        val seenKeys = mutableSetOf<String>()

        for (song in scored) {
            val canonKey = SongIdentity.canonicalKeyOf(song)
            val recId = RecordingIdentityResolver.resolve(song).canonicalRecordingId
            if (!seenKeys.add(canonKey)) continue
            val isUnplayed = song.id !in playedIds &&
                recId !in playedRecs &&
                canonKey !in playedKeys &&
                (tasteProfile == null || (recId !in tasteProfile.longTerm.recordingWeights && recId !in tasteProfile.mediumTerm.recordingWeights))
            val matchesFamiliarArtist = tasteProfile?.longTerm?.artistAffinity(song.artist)?.let { it > 0.15 } == true ||
                normalizePrimaryArtist(song.artist) in normArtists ||
                verifiedSeeds.any { normalizePrimaryArtist(it.artist) == normalizePrimaryArtist(song.artist) }
            if (isUnplayed && !matchesFamiliarArtist) {
                freshPool.add(song)
            } else {
                familiarPool.add(song)
            }
        }

        // Compose blending ~70% familiar affinity + ~30% fresh discovery (`playCount == 0`)
        val freshTarget = (limit * 0.30).toInt().coerceAtLeast(1).coerceAtMost(limit)
        val freshPicked = capArtists(freshPool, maxPerArtist = 2, limit = freshTarget)
        val familiarTarget = (limit - freshPicked.size).coerceAtLeast(0)
        val familiarPicked = capArtists(familiarPool, maxPerArtist = 2, limit = familiarTarget)

        val blended = mutableListOf<Song>()
        val usedIds = mutableSetOf<String>()
        val artistCounts = mutableMapOf<String, Int>()
        fun tryBlend(s: Song, maxPerArtist: Int): Boolean {
            if (blended.size >= limit) return false
            val k = SongIdentity.canonicalKeyOf(s)
            if (k in usedIds) return false
            val aKey = normalizePrimaryArtist(s.artist).ifBlank { s.artist.lowercase() }
            val count = artistCounts[aKey] ?: 0
            if (count >= maxPerArtist) return false
            usedIds.add(k)
            artistCounts[aKey] = count + 1
            blended.add(s)
            return true
        }

        var fIdx = 0
        var dIdx = 0
        while (blended.size < limit && (fIdx < familiarPicked.size || dIdx < freshPicked.size)) {
            repeat(2) {
                if (fIdx < familiarPicked.size && blended.size < limit) {
                    tryBlend(familiarPicked[fIdx++], maxPerArtist = 2)
                }
            }
            if (dIdx < freshPicked.size && blended.size < limit) {
                tryBlend(freshPicked[dIdx++], maxPerArtist = 2)
            }
        }
        if (blended.size < limit) {
            for (s in freshPool + familiarPool) {
                if (blended.size >= limit) break
                tryBlend(s, maxPerArtist = 2)
            }
        }
        if (blended.size < limit) {
            for (s in familiarPool + freshPool) {
                if (blended.size >= limit) break
                tryBlend(s, maxPerArtist = Int.MAX_VALUE)
            }
        }
        DiagnosticsLogger.i(
            "ALGO-DEBUG",
            "HomeFeed QuickPicks size=${blended.size} familiar=${familiarPicked.size} fresh=${freshPicked.size}",
        )
        return blended
    }

    /**
     * Composes "Jump back in" from strongly completed / high-affinity tracks, hiding the section on
     * cold start (< 3 completed tracks) and excluding early-skipped/disliked or clutter uploads.
     */
    fun composeJumpBackIn(
        recent: List<Song>,
        liked: List<Song> = emptyList(),
        playlistsSongs: List<Song> = emptyList(),
        tasteProfile: UserTasteSnapshot? = null,
        excludedCanonicalKeys: Set<String> = emptySet(),
        limit: Int = 12,
    ): List<Song> {
        val allowLongForm = isLongFormHistoryPredominant(recent + liked + playlistsSongs)
        val engagedPool = filterStrictOriginalAudio(recent + liked + playlistsSongs)
            .filterNot { isNegativelyAffinedOrClutter(it, tasteProfile, allowLongFormHistory = allowLongForm) }
            .filterNot { song ->
                val canonKey = SongIdentity.canonicalKeyOf(song)
                val recId = RecordingIdentityResolver.resolve(song).canonicalRecordingId
                canonKey in excludedCanonicalKeys || recId in excludedCanonicalKeys
            }

        // Require >= 3 completed / engaged distinct tracks before rendering Jump Back In (cold-start gate).
        val completedCount = engagedPool.count { song ->
            val recId = RecordingIdentityResolver.resolve(song).canonicalRecordingId
            val longW = tasteProfile?.longTerm?.recordingWeights?.get(recId) ?: 0.0
            val medW = tasteProfile?.mediumTerm?.recordingWeights?.get(recId) ?: 0.0
            longW > 0.0 || medW > 0.0 || recent.count { it.id == song.id } >= 1 || liked.any { it.id == song.id }
        }
        if (completedCount < 3 || engagedPool.size < 3) {
            return emptyList()
        }

        val freq = mutableMapOf<String, Int>()
        recent.forEach { s ->
            val k = SongIdentity.canonicalKeyOf(s)
            freq[k] = (freq[k] ?: 0) + 1
        }
        val likedKeys = liked.mapTo(mutableSetOf()) { SongIdentity.canonicalKeyOf(it) }

        val ranked = engagedPool.sortedByDescending { song ->
            val canonKey = SongIdentity.canonicalKeyOf(song)
            val recId = RecordingIdentityResolver.resolve(song).canonicalRecordingId
            val compScore = (tasteProfile?.longTerm?.recordingWeights?.get(recId) ?: 0.0) * 3.0 +
                (tasteProfile?.mediumTerm?.recordingWeights?.get(recId) ?: 0.0) * 2.0
            val countScore = (freq[canonKey] ?: 0).toDouble()
            val likedBonus = if (canonKey in likedKeys) 2.5 else 0.0
            compScore + countScore + likedBonus
        }

        val deduped = mutableListOf<Song>()
        val seenKeys = mutableSetOf<String>()
        for (song in ranked) {
            if (seenKeys.add(SongIdentity.canonicalKeyOf(song))) deduped.add(song)
        }
        return capArtists(deduped, maxPerArtist = 2, limit = limit)
    }

    /**
     * Generates a cohesive 10-15 track "Because you listened to [Top Song/Artist]" shelf anchored
     * to a strongly completed track's languageHint, vibeTags, and studio duration.
     */
    suspend fun composeBecauseYouListenedTo(
        recent: List<Song>,
        liked: List<Song> = emptyList(),
        directSearchProvider: (suspend (String) -> List<Song>)? = null,
        fallbackCatalog: List<Song> = emptyList(),
        preferredLanguageIds: Set<String> = emptySet(),
        tasteProfile: UserTasteSnapshot? = null,
        excludedCanonicalKeys: Set<String> = emptySet(),
        limit: Int = 15,
    ): BecauseYouListenedShelf? {
        val allowLongForm = isLongFormHistoryPredominant(recent + liked)
        val anchorCandidates = filterStrictOriginalAudio(recent + liked)
            .filterNot { isNegativelyAffinedOrClutter(it, tasteProfile, allowLongFormHistory = allowLongForm) }
        val anchor = anchorCandidates.maxByOrNull { song ->
            val recId = RecordingIdentityResolver.resolve(song).canonicalRecordingId
            (tasteProfile?.longTerm?.recordingWeights?.get(recId) ?: 0.0) * 2.5 +
                (tasteProfile?.mediumTerm?.recordingWeights?.get(recId) ?: 0.0) * 1.5 +
                (recent.count { it.id == song.id } * 0.6)
        } ?: return null

        val anchorProfile = SongIdentity.extractTrackProfile(anchor)
        val anchorKey = SongIdentity.canonicalKeyOf(anchor)
        val anchorRecId = RecordingIdentityResolver.resolve(anchor).canonicalRecordingId

        val eng = engine
        val rawEngine = if (eng != null) {
            try {
                val res = eng.recommend(
                    RecommendationRequest(
                        requestId = UUID.randomUUID().toString(),
                        mode = RecommendationMode.SIMILAR_SONGS,
                        seedSongs = listOf(anchor),
                        currentSong = anchor,
                        recentSongs = recent.take(10),
                        excludedProviderIds = setOf(anchor.id),
                        excludedRecordingIds = setOf(anchorRecId),
                        requestedLanguageIds = preferredLanguageIds,
                        limit = limit * 2,
                    ),
                )
                res.candidates.map { it.song } + res.overflowSongs
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }

        val searchSupplements = if (rawEngine.size < 10 && directSearchProvider != null) {
            val queries = buildList {
                if (anchor.artist.isNotBlank()) add("${anchor.artist} hits songs")
                if (anchor.title.isNotBlank()) add("${anchor.title} similar songs")
            }
            queries.flatMap { q ->
                try {
                    directSearchProvider(q)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
        } else {
            emptyList()
        }

        val pool = filterStrictOriginalAudio(rawEngine + searchSupplements + fallbackCatalog)
            .filterNot { song ->
                val canonKey = SongIdentity.canonicalKeyOf(song)
                val recId = RecordingIdentityResolver.resolve(song).canonicalRecordingId
                song.id == anchor.id ||
                    canonKey == anchorKey ||
                    recId == anchorRecId ||
                    canonKey in excludedCanonicalKeys ||
                    recId in excludedCanonicalKeys ||
                    isNegativelyAffinedOrClutter(song, tasteProfile, allowLongFormHistory = allowLongForm)
            }
            .sortedByDescending { song ->
                val p = SongIdentity.extractTrackProfile(song)
                var alignScore = 0.0
                if (anchorProfile.languageHint != TrackLanguageHint.UNKNOWN && p.languageHint == anchorProfile.languageHint) {
                    alignScore += 2.0
                } else if (anchorProfile.languageHint != TrackLanguageHint.UNKNOWN &&
                    p.languageHint != TrackLanguageHint.UNKNOWN &&
                    p.languageHint != anchorProfile.languageHint
                ) {
                    alignScore -= 1.5
                }
                val vibeOverlap = p.vibeTags.intersect(anchorProfile.vibeTags).size
                alignScore += vibeOverlap * 1.2
                if (p.variantType == TrackVariantType.STUDIO) alignScore += 0.8
                alignScore
            }

        val deduped = mutableListOf<Song>()
        val seenKeys = mutableSetOf<String>()
        for (s in pool) {
            if (seenKeys.add(SongIdentity.canonicalKeyOf(s))) deduped.add(s)
        }
        val tracks = capArtists(deduped, maxPerArtist = 2, limit = limit)
        if (tracks.size < 3) return null
        val displayAnchor = anchor.title.takeIf { it.isNotBlank() } ?: anchor.artist
        DiagnosticsLogger.i(
            "ALGO-DEBUG",
            "HomeFeed BecauseYouListened anchor='$displayAnchor' count=${tracks.size}",
        )
        return BecauseYouListenedShelf(
            anchorSong = anchor,
            title = "Because you listened to $displayAnchor",
            tracks = tracks,
        )
    }

    private fun isLongFormHistoryPredominant(history: List<Song>): Boolean {
        if (history.size < 4) return false
        val longCount = history.count { it.durationSec > 480L }
        return longCount * 2 > history.size
    }

    private fun isNegativelyAffinedOrClutter(
        song: Song,
        tasteProfile: UserTasteSnapshot?,
        allowLongFormHistory: Boolean,
    ): Boolean {
        if (tasteProfile?.isExplicitlyDisliked(song) == true) return true
        if (tasteProfile?.isEarlySkippedWithin14Days(song) == true) return true
        if (tasteProfile != null && tasteProfile.longTerm.artistAffinity(song.artist) < -0.35) return true
        val profile = SongIdentity.extractTrackProfile(song)
        if (profile.variantType == TrackVariantType.SHORT || song.durationSec in 1L..74L) return true
        if (!allowLongFormHistory && (profile.variantType == TrackVariantType.LONG_MIX || song.durationSec > 480L)) {
            return true
        }
        return false
    }

    /**
     * Builds "Speed Dial" filling all [limit] cells (default 9 = one 3x3 page; Home requests 18
     * for two pages) whenever verified studio audio exists, dynamically adapting to listening
     * habits (frequency, completion, likes, active genre/mood, preferred languages, onboarding
     * artists/genres, and fatigue/skips) blended with fresh discovery tracks.
     */
    fun composeSpeedDial(
        recent: List<Song>,
        liked: List<Song>,
        quickPicks: List<Song>,
        trending: List<Song>,
        limit: Int = 9,
        playlistsSongs: List<Song> = emptyList(),
        preferredLanguageIds: Set<String> = emptySet(),
        tasteProfile: UserTasteSnapshot? = null,
        preferredArtistNames: Set<String> = emptySet(),
        preferredGenres: List<String> = emptyList(),
    ): List<Song> {
        if (limit <= 0) return emptyList()

        val recentIndexMap = linkedMapOf<String, Int>()
        val historyFrequency = mutableMapOf<String, Int>()
        recent.forEachIndexed { idx, s ->
            val recId = RecordingIdentityResolver.resolve(s).canonicalRecordingId
            if (recId !in recentIndexMap) recentIndexMap[recId] = idx
            historyFrequency[recId] = (historyFrequency[recId] ?: 0) + 1
        }
        val likedRecIds = liked.mapTo(mutableSetOf()) { RecordingIdentityResolver.resolve(it).canonicalRecordingId }
        val playlistRecIds = playlistsSongs.mapTo(mutableSetOf()) { RecordingIdentityResolver.resolve(it).canonicalRecordingId }
        val normPreferredArtists = buildSet {
            preferredArtistNames.forEach { raw ->
                val norm = normalizePrimaryArtist(raw)
                if (norm.isNotBlank()) {
                    add(norm)
                    add(SongIdentity.collapseHindiLatinVariants(norm))
                }
            }
            tasteProfile?.explicit?.followedArtistIds?.forEach { a ->
                if (a.isNotBlank()) {
                    add(a)
                    add(SongIdentity.collapseHindiLatinVariants(a))
                }
            }
        }
        val normPreferredGenres = preferredGenres.mapNotNullTo(mutableSetOf()) { GenreOntology.canonicalize(it) ?: it.trim().lowercase() }

        fun habitScore(song: Song, recId: String, isFamiliar: Boolean): Double {
            if (tasteProfile?.isExplicitlyDisliked(song) == true) return Double.NEGATIVE_INFINITY
            val feat = featureRepository.getCachedOrExtract(song)
            var score = 0.0

            val recencyIdx = recentIndexMap[recId]
            if (recencyIdx != null) {
                score += 0.45 * (1.0 - (recencyIdx / 25.0).coerceAtMost(0.90))
            }
            val repeatCount = historyFrequency[recId] ?: 0
            if (repeatCount > 1) {
                score += minOf(0.30, (repeatCount - 1) * 0.12)
            }
            if (recId in likedRecIds) score += 0.30
            if (recId in playlistRecIds) score += 0.14

            val artistKey = normalizePrimaryArtist(song.artist)
            if (artistKey.isNotBlank() &&
                (artistKey in normPreferredArtists || SongIdentity.collapseHindiLatinVariants(artistKey) in normPreferredArtists)
            ) {
                score += 0.38
            }
            if (normPreferredGenres.isNotEmpty() &&
                (feat.genreIds.keys.any { it in normPreferredGenres || GenreOntology.parentOf(it) in normPreferredGenres } ||
                    feat.subgenreIds.keys.any { it in normPreferredGenres || GenreOntology.parentOf(it) in normPreferredGenres })
            ) {
                score += 0.30
            }

            if (tasteProfile != null) {
                score += (tasteProfile.longTerm.recordingWeights[recId] ?: 0.0) * 0.45
                score += (tasteProfile.mediumTerm.recordingWeights[recId] ?: 0.0) * 0.35
                score += (tasteProfile.session.recordingWeights[recId] ?: 0.0) * 0.25

                val genreFit = feat.genreIds.entries.maxOfOrNull { (g, c) ->
                    ((tasteProfile.mediumTerm.genreWeights[g] ?: 0.0) * 0.55 +
                        (tasteProfile.longTerm.genreWeights[g] ?: 0.0) * 0.45) * c
                } ?: 0.0
                val moodFit = feat.moodIds.entries.maxOfOrNull { (m, c) ->
                    ((tasteProfile.session.moodWeights[m] ?: 0.0) * 0.55 +
                        (tasteProfile.mediumTerm.moodWeights[m] ?: 0.0) * 0.45) * c
                } ?: 0.0
                score += 0.28 * genreFit + 0.20 * moodFit

                val skipPenalty = tasteProfile.fatigue.singleSkipPenalties[recId] ?: 0.0
                score -= (skipPenalty * 0.50).coerceAtMost(0.45)
                if (recId in tasteProfile.fatigue.dailyOverplayedRecordingIds) {
                    score -= 0.18
                }
            }

            if (preferredLanguageIds.isNotEmpty() && feat.languageIds.keys.any { it in preferredLanguageIds }) {
                score += 0.18
            }
            val tierBonus = RecordingIdentityResolver.resolve(song).releaseClassification.audioClass.qualityTier * 0.03
            if (!isFamiliar) score += tierBonus
            return score
        }

        val familiarFiltered = filterStrictOriginalAudio(recent + liked + playlistsSongs)
        val familiarScored = familiarFiltered
            .map { it to habitScore(it, RecordingIdentityResolver.resolve(it).canonicalRecordingId, isFamiliar = true) }
            .filter { it.second > Double.NEGATIVE_INFINITY }
            .sortedByDescending { it.second }
            .map { it.first }

        val freshFiltered = filterStrictOriginalAudio(quickPicks + trending)
        val freshScored = freshFiltered
            .map { it to habitScore(it, RecordingIdentityResolver.resolve(it).canonicalRecordingId, isFamiliar = false) }
            .filter { it.second > Double.NEGATIVE_INFINITY }
            .sortedByDescending { it.second }
            .map { it.first }

        val selected = mutableListOf<Song>()
        val selectedRecIds = mutableSetOf<String>()
        val artistCounts = mutableMapOf<String, Int>()

        fun tryAdd(song: Song, maxPerArtist: Int): Boolean {
            if (selected.size >= limit) return false
            val recId = RecordingIdentityResolver.resolve(song).canonicalRecordingId
            if (recId in selectedRecIds) return false
            val artistKey = normalizePrimaryArtist(song.artist).ifBlank { song.artist.lowercase() }
            val count = artistCounts[artistKey] ?: 0
            if (count >= maxPerArtist) return false
            selectedRecIds.add(recId)
            artistCounts[artistKey] = count + 1
            selected.add(song)
            return true
        }

        // Phase 1: Balanced mix — up to 4 habit/history tracks (diverse artists) + fresh discovery
        val familiarTarget = if (freshScored.isEmpty()) limit else minOf(4, familiarScored.size)
        for (song in familiarScored) {
            if (selected.size >= familiarTarget) break
            tryAdd(song, maxPerArtist = 1)
        }
        for (song in freshScored) {
            if (selected.size >= limit) break
            tryAdd(song, maxPerArtist = 2)
        }

        // Phase 2: Backfill remaining slots cleanly so all 9/9 Speed Dial cells fill whenever available
        if (selected.size < limit) {
            val remainder = familiarScored + freshScored
            for (song in remainder) {
                if (selected.size >= limit) break
                tryAdd(song, maxPerArtist = 2)
            }
            for (song in remainder) {
                if (selected.size >= limit) break
                tryAdd(song, maxPerArtist = Int.MAX_VALUE)
            }
        }

        return selected.take(limit)
    }

    /**
     * Picks verified studio seeds for "Made for you" Artist Radio cards, diversifying across
     * primary artists AND musical genres.
     */
    fun composeMadeForYouMixSeeds(
        recent: List<Song>,
        liked: List<Song>,
        limit: Int = 8,
        preferredArtistNames: Set<String> = emptySet(),
        fallbackCatalog: List<Song> = emptyList(),
        tasteProfile: UserTasteSnapshot? = null,
    ): List<Song> {
        val primaryPool = filterMadeForYouSeeds(filterStrictOriginalAudio(recent + liked), tasteProfile)
        val normPreferredArtists = preferredArtistNames.mapNotNullTo(mutableSetOf()) {
            normalizePrimaryArtist(it).takeIf { n -> n.isNotBlank() }
        }
        val catalogPool = if (fallbackCatalog.isNotEmpty() && normPreferredArtists.isNotEmpty()) {
            filterMadeForYouSeeds(filterStrictOriginalAudio(fallbackCatalog), tasteProfile).sortedByDescending { song ->
                val aKey = normalizePrimaryArtist(song.artist)
                if (aKey in normPreferredArtists) 1 else 0
            }
        } else emptyList()

        val strict = (primaryPool + catalogPool).distinctBy { it.id }
        if (strict.isEmpty()) return emptyList()

        val selected = mutableListOf<Song>()
        val usedArtists = mutableSetOf<String>()
        val genreCounts = mutableMapOf<String, Int>()

        // Pass 1: maximize artist + genre breadth
        for (song in strict) {
            if (selected.size >= limit) break
            val artistKey = normalizePrimaryArtist(song.artist).ifBlank { song.artist.lowercase() }
            if (!usedArtists.add(artistKey)) continue
            val topGenre = featureRepository.getCachedOrExtract(song).genreIds.maxByOrNull { it.value }?.key
            if (topGenre != null && (genreCounts[topGenre] ?: 0) >= 3 && selected.size < strict.size) continue
            selected.add(song)
            if (topGenre != null) genreCounts[topGenre] = (genreCounts[topGenre] ?: 0) + 1
        }
        // Pass 2: fill remainder cleanly from remaining distinct artists
        if (selected.size < limit) {
            for (song in strict) {
                if (selected.size >= limit) break
                val artistKey = normalizePrimaryArtist(song.artist).ifBlank { song.artist.lowercase() }
                if (artistKey in usedArtists) continue
                usedArtists.add(artistKey)
                selected.add(song)
            }
        }
        return selected
    }

    /**
     * Generates a transition-coherent personalized playlist using SequenceOptimizer via engine.
     */
    suspend fun composePersonalizedMix(
        recent: List<Song>,
        liked: List<Song>,
        fallbackTrending: List<Song> = emptyList(),
        preferredLanguageIds: Set<String> = emptySet(),
        limit: Int = 12,
    ): PersonalizedMix {
        val profile = try {
            profileRepository?.getSnapshot()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val topGenre = profile?.longTerm?.genreWeights?.maxByOrNull { it.value }?.key
            ?: profile?.mediumTerm?.genreWeights?.maxByOrNull { it.value }?.key
        val title = when (topGenre) {
            GenreOntology.DEVOTIONAL -> "Peaceful Bhakti & Devotional Mix"
            GenreOntology.SUFI_GHAZAL -> "Soulful Sufi & Ghazal Mix"
            GenreOntology.BOLLYWOOD -> "Personalized Hindi Studio Mix"
            GenreOntology.PUNJABI -> "Punjabi Studio Vibes Mix"
            GenreOntology.SOUTH_INDIAN -> "South Indian Audio Mix"
            else -> "Your Velvet Daily Mix"
        }

        val verifiedSeeds = filterStrictOriginalAudio(recent + liked)
        if (engine != null && verifiedSeeds.isNotEmpty()) {
            val result = engine.recommend(
                RecommendationRequest(
                    requestId = UUID.randomUUID().toString(),
                    mode = RecommendationMode.PERSONALIZED_PLAYLIST,
                    seedSongs = verifiedSeeds.take(3),
                    currentSong = verifiedSeeds.firstOrNull(),
                    recentSongs = recent.take(10),
                    requestedLanguageIds = preferredLanguageIds,
                    limit = limit,
                ),
            )
            val tracks = filterStrictOriginalAudio(result.candidates.map { it.song })
            if (tracks.isNotEmpty()) {
                return PersonalizedMix(title, topGenre, capArtists(tracks, maxPerArtist = 2, limit = limit))
            }
        }

        // Cold-start safe fallback: strict verified studio tracks only
        val fallback = capArtists(
            filterStrictOriginalAudio(liked + fallbackTrending),
            maxPerArtist = 2,
            limit = limit,
        )
        return PersonalizedMix(title, topGenre, fallback)
    }

    private fun capArtists(songs: List<Song>, maxPerArtist: Int, limit: Int): List<Song> {
        val counts = mutableMapOf<String, Int>()
        val result = mutableListOf<Song>()
        for (song in songs) {
            if (result.size >= limit) break
            val key = normalizePrimaryArtist(song.artist).ifBlank { song.artist.lowercase() }
            val current = counts[key] ?: 0
            if (current >= maxPerArtist) continue
            counts[key] = current + 1
            result.add(song)
        }
        return result
    }

    companion object {
        private val ALLOWED_ORIGINAL_VERSIONS = setOf(
            VersionKind.ORIGINAL_STUDIO,
            VersionKind.UNKNOWN,
        )
        private val LONG_FORM_TYPES = setOf(
            MusicType.CHALISA,
            MusicType.AARTI,
            MusicType.BHAJAN,
            MusicType.MANTRA,
            MusicType.DEVOTIONAL,
            MusicType.CLASSICAL,
            MusicType.INSTRUMENTAL,
            MusicType.SUFI,
            MusicType.QAWALI,
        )
    }
}
