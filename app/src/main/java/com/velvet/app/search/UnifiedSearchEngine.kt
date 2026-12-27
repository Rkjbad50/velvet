package com.velvet.app.search

import com.velvet.app.data.AppDisplayLocale
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.data.YouTubeMusicInnertube
import com.velvet.app.data.YtmSearchBundle
import com.velvet.app.data.isOriginalMusicAudio
import com.velvet.app.recommendation.model.SourceTrustTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Result of one dynamic search pass. Sections are ordered by relevance, not by fixed tabs. */
data class UnifiedSearchResponse(
    val query: String,
    val sections: List<SearchSection>,
    val continuationToken: String?,
) {
    val allEntities: List<SearchEntity> get() = sections.flatMap { it.entities }.distinctBy { it.key }
}

/**
 * Builds one live Search result page from YouTube Music first and YouTube/NewPipe second.
 * Every backend rule is an ordering signal: nothing is silently dropped for being a video,
 * remix, short upload, third-party channel or a different language.
 */
class UnifiedSearchEngine(
    private val ytmSearch: suspend (String) -> YtmSearchBundle = { query ->
        withContext(Dispatchers.IO) {
            YouTubeMusicInnertube.searchAllLoose(
                query,
                glOverride = AppDisplayLocale.gl(),
                hlOverride = AppDisplayLocale.hl(),
            )
        }
    },
    private val ytmContinue: suspend (String) -> YtmSearchBundle = { token ->
        withContext(Dispatchers.IO) {
            YouTubeMusicInnertube.searchAllLooseContinuation(
                token,
                glOverride = AppDisplayLocale.gl(),
                hlOverride = AppDisplayLocale.hl(),
            )
        }
    },
    private val relatedSongs: suspend (String, Int) -> List<Song> = { videoId, limit ->
        withContext(Dispatchers.IO) { YouTubeMusicInnertube.fetchRelatedLoose(videoId, limit) }
    },
    private val fallbackSearch: suspend (String) -> YouTube.TopResults = { query ->
        withContext(Dispatchers.IO) { YouTube.searchAllRelaxed(query) }
    },
) {

    suspend fun search(
        query: String,
        tasteContext: SearchTasteContext? = null,
    ): UnifiedSearchResponse {
        if (query.isBlank()) return UnifiedSearchResponse(query, emptyList(), null)
        val emptyFallback = YouTube.TopResults(emptyList(), emptyList(), emptyList(), emptyList())
        val (ytm, fallback) = coroutineScope {
            val primary = async { runCatching { ytmSearch(query) }.getOrDefault(YtmSearchBundle()) }
            val secondary = async { runCatching { fallbackSearch(query) }.getOrDefault(emptyFallback) }
            primary.await() to secondary.await()
        }

        val stage1 = prepareStageOne(query, ytm, fallback, tasteContext)
        val topSong = stage1.topEntity?.song
        val (related, collateral) = if (topSong != null) {
            coroutineScope {
                val relatedJob = async {
                    runCatching { withTimeoutOrNull(2400L) { relatedSongs(topSong.id, 30) } ?: emptyList() }
                        .getOrDefault(emptyList())
                }
                val collateralJob = async {
                    val expandedQuery = listOf(topSong.title, topSong.artist).filter { it.isNotBlank() }.joinToString(" ")
                    runCatching { withTimeoutOrNull(2400L) { ytmSearch(expandedQuery) } ?: YtmSearchBundle() }
                        .getOrDefault(YtmSearchBundle())
                }
                relatedJob.await() to collateralJob.await()
            }
        } else {
            emptyList<Song>() to YtmSearchBundle()
        }

        return buildResponse(
            query = query,
            tasteContext = tasteContext,
            stage1 = stage1,
            related = related,
            collateral = collateral,
            continuationToken = ytm.continuationToken,
        )
    }

    /**
     * Progressive search stream for responsive UI: emits Stage 1 immediately once YouTube Music
     * (plus a short 380ms window for NewPipe fallback) resolves, then enriches in parallel with
     * related songs, late fallback results, and collateral album/artist context.
     */
    @Volatile
    private var innertubeCooldownUntilMs: Long = 0L

    @Volatile
    private var newPipeCooldownUntilMs: Long = 0L

    fun searchProgressive(
        query: String,
        tasteContext: SearchTasteContext? = null,
        /** false = only stage 1 (ytmSearch + fallback); skip extra related/collateral calls. */
        enrich: Boolean = true,
    ): Flow<UnifiedSearchResponse> = flow {
        if (query.isBlank()) {
            emit(UnifiedSearchResponse(query, emptyList(), null))
            return@flow
        }
        val emptyFallback = YouTube.TopResults(emptyList(), emptyList(), emptyList(), emptyList())
        coroutineScope {
            val now = System.currentTimeMillis()
            val primaryJob = if (now >= innertubeCooldownUntilMs) {
                async {
                    val res = runCatching { ytmSearch(query) }.getOrDefault(YtmSearchBundle())
                    if (res.songs.isEmpty() && res.artists.isEmpty() && res.collections.isEmpty() &&
                        (com.velvet.app.data.YouTubeMusicInnertube.lastSearchHttpCode == 403 ||
                            com.velvet.app.data.YouTubeMusicInnertube.lastSearchHttpCode == 429)
                    ) {
                        innertubeCooldownUntilMs = System.currentTimeMillis() + 60_000L
                    }
                    res
                }
            } else {
                async { YtmSearchBundle() }
            }
            val secondaryJob = if (now >= newPipeCooldownUntilMs) {
                async {
                    runCatching { withTimeoutOrNull(6500L) { fallbackSearch(query) } }
                        .onFailure { newPipeCooldownUntilMs = System.currentTimeMillis() + 60_000L }
                        .getOrNull() ?: emptyFallback
                }
            } else {
                async { emptyFallback }
            }

            val saavnJob = async(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    com.velvet.app.data.JioSaavnSource.searchSongs(query, limit = 10)
                }.getOrDefault(emptyList())
            }
            val ytmRaw = primaryJob.await()
            val saavnSongs = runCatching { withTimeoutOrNull(1_200L) { saavnJob.await() } }.getOrNull().orEmpty()
            val ytm = if (saavnSongs.isNotEmpty()) {
                val saavnKeys = saavnSongs.mapTo(HashSet()) {
                    com.velvet.app.data.JioSaavnSource.normalize("${it.title} ${it.artist.substringBefore(',')}")
                }
                val dedupedYtmSongs = ytmRaw.songs.filterNot { yt ->
                    com.velvet.app.data.JioSaavnSource.normalize("${yt.title} ${yt.artist.substringBefore(',')}") in saavnKeys
                }
                ytmRaw.copy(songs = saavnSongs + dedupedYtmSongs)
            } else {
                ytmRaw
            }
            val ytmHasPrimary = ytm.songs.isNotEmpty() || ytm.artists.isNotEmpty() || ytm.collections.isNotEmpty()
            val fastFallback = if (ytmHasPrimary) {
                withTimeoutOrNull(380L) { secondaryJob.await() }
            } else {
                // When YTM search is empty or rate-limited (e.g. HTTP 403), rely on NewPipe backup cleanly
                secondaryJob.await()
            }

            val initialStage1 = prepareStageOne(query, ytm, fastFallback ?: emptyFallback, tasteContext)
            val stage1Response = buildResponse(
                query = query,
                tasteContext = tasteContext,
                stage1 = initialStage1,
                related = emptyList(),
                collateral = YtmSearchBundle(),
                continuationToken = ytm.continuationToken,
            )

            var emittedInitial = false
            if (stage1Response.allEntities.isNotEmpty() || fastFallback != null) {
                emit(stage1Response)
                emittedInitial = true
            }

            val topSong = initialStage1.topEntity?.song
            val relatedDeferred: kotlinx.coroutines.Deferred<List<Song>>? = if (enrich && topSong != null) {
                async {
                    runCatching { withTimeoutOrNull(2200L) { relatedSongs(topSong.id, 30) } ?: emptyList() }
                        .getOrDefault(emptyList())
                }
            } else {
                null
            }
            val collateralDeferred: kotlinx.coroutines.Deferred<YtmSearchBundle>? = if (enrich && topSong != null) {
                async {
                    val expandedQuery = listOf(topSong.title, topSong.artist).filter { it.isNotBlank() }.joinToString(" ")
                    runCatching { withTimeoutOrNull(2200L) { ytmSearch(expandedQuery) } ?: YtmSearchBundle() }
                        .getOrDefault(YtmSearchBundle())
                }
            } else {
                null
            }

            val lateFallback = if (fastFallback == null) secondaryJob.await() else fastFallback
            val finalStage1 = if (lateFallback !== fastFallback) {
                prepareStageOne(query, ytm, lateFallback, tasteContext)
            } else {
                initialStage1
            }
            val related = relatedDeferred?.await() ?: emptyList()
            val collateral = collateralDeferred?.await() ?: YtmSearchBundle()

            val finalResponse = buildResponse(
                query = query,
                tasteContext = tasteContext,
                stage1 = finalStage1,
                related = related,
                collateral = collateral,
                continuationToken = ytm.continuationToken,
            )
            if (!emittedInitial || finalResponse != stage1Response) {
                emit(finalResponse)
            }
        }
    }

    private data class StageOneBundle(
        val songEntities: List<SearchEntity>,
        val artistEntities: List<SearchEntity>,
        val collectionEntities: List<SearchEntity>,
        val topEntity: SearchEntity?,
        /** Provider position per entity key, captured before anything is re-sorted. */
        val providerOrder: Map<String, Int> = emptyMap(),
        val preserveProviderOrder: Boolean = false,
    )

    private fun safeMapSongs(songs: List<Song>, query: String, source: SearchSource): List<SearchEntity> =
        songs.mapNotNull { s -> runCatching { SearchIndex.fromSong(s, query, source) }.getOrNull() }

    private fun safeMapArtists(artists: List<com.velvet.app.data.ArtistRef>, query: String, source: SearchSource): List<SearchEntity> =
        artists.mapNotNull { a -> runCatching { SearchIndex.fromArtist(a, query, source) }.getOrNull() }

    private fun safeMapCollections(
        collections: List<com.velvet.app.data.YtmCollection>,
        query: String,
        source: SearchSource,
    ): List<SearchEntity> = collections.mapNotNull { collection ->
        runCatching {
            val album = com.velvet.app.data.AlbumRef(
                url = "https://music.youtube.com/browse/${collection.browseId}",
                title = collection.title,
                subtitle = collection.subtitle,
                thumb = collection.thumb,
                isAlbum = collection.isAlbum,
            )
            SearchIndex.fromAlbum(album, query, source)
        }.getOrNull()
    }

    private fun safeMapAlbums(albums: List<com.velvet.app.data.AlbumRef>, query: String, source: SearchSource): List<SearchEntity> =
        albums.mapNotNull { a -> runCatching { SearchIndex.fromAlbum(a, query, source) }.getOrNull() }

    private fun prepareStageOne(
        query: String,
        ytm: YtmSearchBundle,
        fallback: YouTube.TopResults,
        tasteContext: SearchTasteContext?,
    ): StageOneBundle {
        val songEntities = SearchIndex.deduplicateSongs(
            entities = dedupe(
                safeMapSongs(ytm.songs, query, SearchSource.YOUTUBE_MUSIC) +
                    safeMapSongs(fallback.songs, query, SearchSource.YOUTUBE),
            ),
            query = query,
            preserveDistinctVariants = true,
        ).toList()
        val artistEntities = dedupe(
            safeMapArtists(ytm.artists, query, SearchSource.YOUTUBE_MUSIC) +
                safeMapArtists(fallback.artists, query, SearchSource.YOUTUBE),
        ).toList()
        val collectionEntities = dedupe(
            safeMapCollections(ytm.collections, query, SearchSource.YOUTUBE_MUSIC) +
                safeMapAlbums(fallback.albums, query, SearchSource.YOUTUBE) +
                safeMapAlbums(fallback.playlists, query, SearchSource.YOUTUBE),
        ).toList()
        // YouTube's own result position is the strongest relevance signal a client without training
        // data has. Capture it here, before any re-sorting.
        val providerOrder = songEntities
            .mapIndexed { index, entity -> entity.key to index + 1 }
            .toMap()

        val intent = SearchIndexFusionBridge.guessIntent(
            query,
            artistEntities + collectionEntities + songEntities,
        )
        val hasYtmResults = ytm.preserveProviderOrder && (
            songEntities.any { it.source == SearchSource.YOUTUBE_MUSIC } ||
                artistEntities.any { it.source == SearchSource.YOUTUBE_MUSIC } ||
                collectionEntities.any { it.source == SearchSource.YOUTUBE_MUSIC }
            )
        val topEntity = if (hasYtmResults) {
            when (intent) {
                SearchIntent.ARTIST ->
                    artistEntities.firstOrNull { it.source == SearchSource.YOUTUBE_MUSIC }
                        ?: songEntities.firstOrNull { it.source == SearchSource.YOUTUBE_MUSIC }
                SearchIntent.ALBUM ->
                    collectionEntities.firstOrNull { it.source == SearchSource.YOUTUBE_MUSIC }
                        ?: songEntities.firstOrNull { it.source == SearchSource.YOUTUBE_MUSIC }
                else ->
                    songEntities.firstOrNull { it.source == SearchSource.YOUTUBE_MUSIC }
                        ?: artistEntities.firstOrNull { it.source == SearchSource.YOUTUBE_MUSIC }
                        ?: collectionEntities.firstOrNull { it.source == SearchSource.YOUTUBE_MUSIC }
            }
        } else {
            when (intent) {
                SearchIntent.ARTIST ->
                    SearchIndex.rank(artistEntities, query, tasteContext = tasteContext).firstOrNull()
                SearchIntent.ALBUM ->
                    SearchIndex.rank(collectionEntities, query, tasteContext = tasteContext).firstOrNull()
                else -> {
                    val rankedSongPool = SearchIndex.rank(
                        songEntities,
                        query,
                        tasteContext = tasteContext,
                        providerOrder = providerOrder,
                    )
                    val firstSong = rankedSongPool.firstOrNull()
                    if (firstSong != null && firstSong.tier == SourceTrustTier.OFFICIAL) {
                        firstSong
                    } else {
                        val byKey = rankedSongPool.associateBy { it.key }
                        val topCandidates = rankedSongPool.mapIndexedNotNull { idx, entity ->
                            val s = entity.song ?: return@mapIndexedNotNull null
                            val profile = com.velvet.app.playback.SongIdentity.extractTrackProfile(s)
                            val isOrig = profile.variantType == com.velvet.app.playback.SongIdentity.TrackVariantType.STUDIO &&
                                s.isOriginalMusicAudio()
                            TopCandidate(
                                id = entity.key,
                                title = s.title,
                                isOriginalAudio = isOrig,
                                isOfficial = entity.tier == SourceTrustTier.OFFICIAL,
                                viewCount = s.viewCount,
                                providerRank = providerOrder[entity.key] ?: (idx + 1),
                            )
                        }
                        val promoted = if (topCandidates.any { it.isOriginalAudio }) {
                            TopResultPolicy.choose(query, topCandidates)?.let { byKey[it.id] }
                        } else null
                        promoted ?: firstSong
                    }
                }
            }
        } ?: SearchIndex.rank(
            songEntities + artistEntities + collectionEntities,
            query,
            tasteContext = tasteContext,
        ).firstOrNull()

        return StageOneBundle(songEntities, artistEntities, collectionEntities, topEntity, providerOrder, ytm.preserveProviderOrder)
    }

    private fun buildResponse(
        query: String,
        tasteContext: SearchTasteContext?,
        stage1: StageOneBundle,
        related: List<Song>,
        collateral: YtmSearchBundle,
        continuationToken: String?,
    ): UnifiedSearchResponse {
        val topEntity = stage1.topEntity
        val relatedEntities = if (related.isEmpty() && collateral.songs.isEmpty()) {
            emptyList()
        } else {
            SearchIndex.deduplicateSongs(
                entities = dedupe(
                    safeMapSongs(related, query, SearchSource.SONG_RADIO) +
                        safeMapSongs(collateral.songs, query, SearchSource.YOUTUBE_MUSIC),
                ).filter { it.key != topEntity?.key },
                query = query,
                preserveDistinctVariants = true,
            )
        }

        val albumsAndPlaylists = if (collateral.collections.isEmpty()) {
            stage1.collectionEntities
        } else {
            dedupe(
                stage1.collectionEntities + safeMapCollections(collateral.collections, query, SearchSource.YOUTUBE_MUSIC),
            )
        }
        val allArtists = if (collateral.artists.isEmpty()) {
            stage1.artistEntities
        } else {
            dedupe(
                stage1.artistEntities + safeMapArtists(collateral.artists, query, SearchSource.YOUTUBE_MUSIC),
            )
        }

        val ytmSongsInOrder = if (stage1.preserveProviderOrder) {
            stage1.songEntities.filter { it.source == SearchSource.YOUTUBE_MUSIC }
        } else {
            emptyList()
        }
        val rankedSongs = if (ytmSongsInOrder.isNotEmpty()) {
            val ytFallbackSongs = SearchIndex.rank(
                stage1.songEntities.filter { it.source != SearchSource.YOUTUBE_MUSIC },
                query,
                tasteContext = tasteContext,
                providerOrder = stage1.providerOrder,
            )
            ytmSongsInOrder + ytFallbackSongs
        } else {
            SearchIndex.rank(
                stage1.songEntities,
                query,
                tasteContext = tasteContext,
                providerOrder = stage1.providerOrder,
            )
        }
        val rankedRelated = if (relatedEntities.isEmpty()) {
            emptyList()
        } else {
            SearchIndex.rank(relatedEntities, query, tasteContext = tasteContext)
        }
        val rankedAlbums = SearchIndex.rank(albumsAndPlaylists.filter { it.album?.isAlbum == true }, query, tasteContext = tasteContext)
        val rankedPlaylists = SearchIndex.rank(albumsAndPlaylists.filter { it.album?.isAlbum == false }, query, tasteContext = tasteContext)
        val rankedArtists = SearchIndex.rank(allArtists, query, tasteContext = tasteContext)
            .filterNot { entity ->
                entity.artist?.let { artist ->
                    SearchIndex.isLikelyFakeArtistChannel(artist, query, rankedSongs)
                } == true
            }

        // Tier A rows stay in the primary sections. Tier 2 rows are still fully discoverable,
        // but they are grouped under "More from YouTube" and pruned of podcasts/non-music & off-topic rows.
        val officialSongs = rankedSongs.filter {
            it.tier == SourceTrustTier.OFFICIAL || (stage1.preserveProviderOrder && it.source == SearchSource.YOUTUBE_MUSIC)
        }
        val officialRelated = rankedRelated.filter { it.tier == SourceTrustTier.OFFICIAL }
        val aboveKeys = buildSet {
            topEntity?.let { add(it.key) }
            officialSongs.forEach { add(it.key) }
            officialRelated.forEach { add(it.key) }
            rankedPlaylists.forEach { add(it.key) }
            rankedAlbums.forEach { add(it.key) }
            rankedArtists.forEach { add(it.key) }
        }
        val moreFromYouTube = SearchIndex.rank(
            (rankedSongs.filter { it.tier == SourceTrustTier.THIRD_PARTY } +
                rankedRelated.filter { it.tier == SourceTrustTier.THIRD_PARTY })
                .filter { entity ->
                    entity.key !in aboveKeys &&
                        MoreFromYouTubeFilter.keep(
                            query = query,
                            title = entity.title,
                            subtitle = entity.subtitle,
                        )
                },
            query,
            tasteContext = tasteContext,
        )

        val sections = SearchOrderingPolicy.orderSectionsByTopEntity(
            buildList {
                if (topEntity != null) {
                    add(SearchSection(SearchSectionKind.TOP_RESULT, "Top result", listOf(topEntity)))
                }
                addSection(SearchSectionKind.SONGS, "Songs", officialSongs, continuationToken)
                addSection(SearchSectionKind.RELATED_SONGS, "Related songs", officialRelated)
                addSection(SearchSectionKind.PLAYLISTS, "Playlists", rankedPlaylists)
                addSection(SearchSectionKind.ALBUMS, "Albums", rankedAlbums)
                addSection(SearchSectionKind.ARTISTS, "Artists", rankedArtists)
                addSection(SearchSectionKind.MORE_FROM_YOUTUBE, "More from YouTube", moreFromYouTube)
            },
            topEntity,
        )
        return UnifiedSearchResponse(query, sections, continuationToken)
    }

    /** Fetches one YouTube Music continuation page and keeps paging only if fresh rows exist. */
    suspend fun loadMore(
        token: String,
        query: String,
        existingKeys: Set<String>,
        tasteContext: SearchTasteContext? = null,
    ): SearchPageMerge {
        val bundle = runCatching { ytmContinue(token) }.getOrDefault(YtmSearchBundle())
        val rawEntities = safeMapSongs(bundle.songs, query, SearchSource.YOUTUBE_MUSIC) +
            safeMapArtists(bundle.artists, query, SearchSource.YOUTUBE_MUSIC) +
            safeMapCollections(bundle.collections, query, SearchSource.YOUTUBE_MUSIC)
        val unseen = SearchOrderingPolicy.dedupByIdStable(rawEntities).filterNot { it.key in existingKeys }
        val deduped = SearchIndex.deduplicateSongs(
            entities = unseen,
            query = query,
            preserveDistinctVariants = true,
        )
        val fresh = SearchIndex.rank(deduped, query, tasteContext = tasteContext).toList()
        return SearchPageMerge(
            entities = fresh,
            continuationToken = bundle.continuationToken.takeIf { fresh.isNotEmpty() },
        )
    }

    private fun dedupe(entities: List<SearchEntity>): List<SearchEntity> = entities
        .groupBy { it.key }
        .mapNotNull { (_, group) -> group.maxWithOrNull(compareBy<SearchEntity> { sourceRank(it.source) }.thenBy { it.score }) }
        .toList()

    private fun sourceRank(source: SearchSource): Int = when (source) {
        SearchSource.YOUTUBE_MUSIC -> 4
        SearchSource.SONG_RADIO -> 3
        SearchSource.YOUTUBE -> 2
        SearchSource.LOCAL -> 1
    }

    private fun MutableList<SearchSection>.addSection(
        kind: SearchSectionKind,
        title: String,
        entities: List<SearchEntity>,
        continuationToken: String? = null,
    ) {
        if (entities.isEmpty()) return
        add(
            SearchSection(
                kind = kind,
                title = title,
                entities = entities.toList(),
                continuationToken = continuationToken.takeIf { kind == SearchSectionKind.SONGS },
                hasMore = continuationToken != null && kind == SearchSectionKind.SONGS,
            ),
        )
    }
}
