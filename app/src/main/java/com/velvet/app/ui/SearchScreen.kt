package com.velvet.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.velvet.app.VelvetApp
import com.velvet.app.data.AppDisplayLocale
import com.velvet.app.data.BrowseItem
import com.velvet.app.data.GenreTileSpec
import com.velvet.app.data.LanguageLocaleConfig
import com.velvet.app.data.SearchLanguageFilter
import com.velvet.app.data.SearchLanguageState
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.data.YouTubeMusicInnertube
import com.velvet.app.playback.SongIdentity
import com.velvet.app.playback.SongIdentity.TrackLanguageHint
import com.velvet.app.recommendation.model.PlaybackAttribution
import com.velvet.app.search.SearchEntityKind
import com.velvet.app.search.SearchIndex
import com.velvet.app.search.SearchOrderingPolicy
import com.velvet.app.search.SearchPageCache
import com.velvet.app.search.SearchSectionKind
import com.velvet.app.search.SearchSource
import com.velvet.app.search.SearchTasteContext
import com.velvet.app.search.UnifiedSearchEngine
import com.velvet.app.search.UnifiedSearchResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlin.random.Random
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Body modes displayed below the Search bar. Recent searches remain hidden on [IDLE_HOME]
 * and only appear once the user actively taps/focuses the search bar ([FOCUSED_RECENTS]).
 */
enum class SearchBodyMode {
    IDLE_HOME,
    FOCUSED_RECENTS,
    SUGGESTIONS,
    RESULTS,
}

/**
 * Resolves the active [SearchBodyMode] from result state, query text, and search-bar focus.
 */
internal fun resolveSearchBodyMode(
    showingResults: Boolean,
    query: String,
    isSearchFocused: Boolean,
): SearchBodyMode = when {
    showingResults -> SearchBodyMode.RESULTS
    query.isNotBlank() -> SearchBodyMode.SUGGESTIONS
    isSearchFocused -> SearchBodyMode.FOCUSED_RECENTS
    else -> SearchBodyMode.IDLE_HOME
}

enum class SearchFilter(val label: String, val ytFilter: String?) {
    All("All", null),
    Songs("Songs", YouTube.FILTER_SONGS),
    Artists("Artists", YouTube.FILTER_ARTISTS),
    Albums("Albums", YouTube.FILTER_ALBUMS),
    Playlists("Playlists", YouTube.FILTER_PLAYLISTS),
}

/** Shared policy: a new search starts at All; re-submits and filter switches keep the selection. */
internal fun nextSearchFilter(current: SearchFilter, reset: Boolean): SearchFilter =
    if (reset) SearchFilter.All else current

/** Search rows keep artist subtitles inert so a song tap never lands on an artist by mistake. */
internal const val SEARCH_RESULT_ARTIST_SUBTITLE_CLICKABLE = false

/**
 * Search playback must not preserve the search-result order in the queue. The tapped song stays
 * first, while every other result is reshuffled 2-3 times before QueueManager applies its own
 * standard shuffle.
 *
 * Only for an explicit "play this whole list" action. A single row tap must use
 * [PlayerConnection.playSimilarSongs] so the queue is built from the song, not from the search page.
 */
internal fun searchShuffledPlaylist(
    songs: List<Song>,
    tappedIndex: Int,
    rounds: Int = 3,
    rng: Random = Random.Default,
): List<Song> {
    if (songs.size <= 2) return songs
    val safeIndex = tappedIndex.coerceIn(0, songs.lastIndex)
    val tapped = songs[safeIndex]
    var rest = songs.filterIndexed { index, _ -> index != safeIndex }
    repeat(rounds.coerceIn(2, 3)) { rest = rest.shuffled(rng) }
    return listOf(tapped) + rest
}

class SearchViewModel : ViewModel() {

    private companion object {
        private val tileArtCache = ConcurrentHashMap<String, String>()
    }

    /** Single authoritative Selected Language StateFlow shared across Search UI & APIs. */
    val languageState: StateFlow<SearchLanguageState> = VelvetApp.library.data
        .map { LanguageLocaleConfig.fromSelectedLanguages(it.musicLanguages) }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = LanguageLocaleConfig.fromSelectedLanguages(
                runCatching { VelvetApp.library.data.value.musicLanguages }.getOrDefault(emptyList()),
            ),
        )

    val preHintQueries: StateFlow<List<String>> = languageState
        .map { LanguageLocaleConfig.preHintQueriesFor(it) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = LanguageLocaleConfig.preHintQueriesFor(languageState.value),
        )

    val genreTiles: StateFlow<List<GenreTileSpec>> = languageState
        .map { LanguageLocaleConfig.genreCatalogFor(it) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = LanguageLocaleConfig.genreCatalogFor(languageState.value),
        )

    private val _genreArtUrls = MutableStateFlow<Map<String, String>>(emptyMap())
    val genreArtUrls: StateFlow<Map<String, String>> = _genreArtUrls.asStateFlow()

    private val _moodSections = MutableStateFlow<List<YouTubeMusicInnertube.YtmMoodSection>>(emptyList())
    val moodSections: StateFlow<List<YouTubeMusicInnertube.YtmMoodSection>> = _moodSections.asStateFlow()

    private val _collectionCollageThumbs = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val collectionCollageThumbs: StateFlow<Map<String, List<String>>> = _collectionCollageThumbs.asStateFlow()
    private val collageRequested = ConcurrentHashMap.newKeySet<String>()

    var activeMoodTitle by mutableStateOf<String?>(null)
        private set
    var activeMoodLoading by mutableStateOf(false)
        private set
    var activeMoodPage by mutableStateOf<YouTubeMusicInnertube.YtmMoodPage?>(null)
        private set
    private var moodJob: Job? = null

    fun ensureCollectionCollages(collections: List<com.velvet.app.data.YtmCollection>) {
        val missing = collections
            .filter { it.thumb.isNullOrBlank() && collageRequested.add(it.browseId) }
            .take(10)
        if (missing.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val semaphore = Semaphore(3)
            for (c in missing) {
                semaphore.withPermit {
                    val thumbs = withTimeoutOrNull(4_000L) {
                        runCatching {
                            YouTubeMusicInnertube.browseCollectionTracks(c.browseId, limit = 8)
                                .mapNotNull { it.thumb?.trim()?.takeIf { t -> t.isNotBlank() } }
                                .distinct()
                                .take(4)
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                    if (thumbs.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            _collectionCollageThumbs.value = _collectionCollageThumbs.value + (c.browseId to thumbs)
                        }
                    }
                }
            }
        }
    }

    fun ensureAlbumCollages(albums: List<com.velvet.app.data.AlbumRef>) {
        val missing = albums.mapNotNull { album ->
            if (!album.thumb.isNullOrBlank()) return@mapNotNull null
            val browseId = Regex("""/browse/([^/?#]+)""").find(album.url)?.groupValues?.getOrNull(1)
                ?: Regex("""[?&]list=([^&#]+)""").find(album.url)?.groupValues?.getOrNull(1)
                ?: return@mapNotNull null
            com.velvet.app.data.YtmCollection(browseId, album.title, album.subtitle, null, album.isAlbum)
        }
        ensureCollectionCollages(missing)
    }

    var query by mutableStateOf("")
        private set
    var filter by mutableStateOf(SearchFilter.All)
        private set
    var suggestions by mutableStateOf<List<String>>(emptyList())
        private set
    /** Dynamic, tier-aware Search result page produced by [UnifiedSearchEngine] for the All tab. */
    var unified by mutableStateOf<UnifiedSearchResponse?>(null)
        private set
    var items by mutableStateOf<List<BrowseItem>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var paging by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var showingResults by mutableStateOf(false)
        private set

    var activeSearchSessionId by mutableStateOf<String?>(null)
        private set
    var activeQueryId by mutableStateOf<String?>(null)
        private set
    var homeResetNonce by mutableIntStateOf(0)
        private set

    private val unifiedEngine = UnifiedSearchEngine()
    private val unifiedPageCache = SearchPageCache<UnifiedSearchResponse>(60)
    private val songsPageCache = SearchPageCache<BrowseItem>(80)
    private val artistsPageCache = SearchPageCache<BrowseItem>(80)
    private val albumsPageCache = SearchPageCache<BrowseItem>(80)
    private val playlistsPageCache = SearchPageCache<BrowseItem>(80)

    private fun pageCacheFor(filter: SearchFilter): SearchPageCache<BrowseItem>? = when (filter) {
        SearchFilter.Songs -> songsPageCache
        SearchFilter.Artists -> artistsPageCache
        SearchFilter.Albums -> albumsPageCache
        SearchFilter.Playlists -> playlistsPageCache
        SearchFilter.All -> null
    }

    private fun invalidatePerTypeSearchCaches() {
        unifiedPageCache.invalidate()
        songsPageCache.invalidate()
        artistsPageCache.invalidate()
        albumsPageCache.invalidate()
        playlistsPageCache.invalidate()
        YouTubeMusicInnertube.clearAllSearchCaches()
    }
    private var pager: YouTube.Search? = null
    private var suggestJob: Job? = null
    private var searchJob: Job? = null
    /** Tracked load-more job so obsolete pagination can be cancelled on query change / clear / new search. */
    private var loadMoreJob: Job? = null
    /** Hard concurrency lock preventing overlapping pagination requests near scroll bottom. */
    private var isLoadingMoreSearch: Boolean = false
    /** Monotonic request generation: latest-query-wins; obsolete callbacks are ignored. */
    private var searchRequestSeq: Long = 0L
    private var genreArtJob: Job? = null
    private var lastAppliedLanguageKey: String? = null
    @Volatile
    private var cachedTasteContext: SearchTasteContext? = null
    @Volatile
    private var cachedTasteContextAtMs: Long = 0L

    init {
        viewModelScope.launch(Dispatchers.IO) {
            buildSearchTasteContext(forceRefresh = true)
        }
        viewModelScope.launch {
            languageState.collect { state ->
                val changed = lastAppliedLanguageKey != null && lastAppliedLanguageKey != state.key
                lastAppliedLanguageKey = state.key
                loadGenreTileArtwork(state, LanguageLocaleConfig.genreCatalogFor(state))
                loadMoodSections()
                if (changed) {
                    invalidatePerTypeSearchCaches()
                    suggestions = emptyList()
                    if (showingResults && query.isNotBlank()) {
                        submit(searchQuery = query, remember = false, resetFilter = false)
                    } else if (query.isNotBlank()) {
                        onQuery(query, resetFilter = false)
                    }
                }
            }
        }
    }

    private fun loadMoodSections() {
        viewModelScope.launch(Dispatchers.IO) {
            val sections = runCatching {
                YouTubeMusicInnertube.fetchMoodAndGenres(
                    glOverride = AppDisplayLocale.gl(),
                    hlOverride = AppDisplayLocale.hl(),
                )
            }.getOrDefault(emptyList())
            if (sections.isNotEmpty()) {
                _moodSections.value = sections
            }
        }
    }

    fun openMood(item: YouTubeMusicInnertube.YtmMoodItem) {
        moodJob?.cancel()
        activeMoodTitle = item.title
        activeMoodPage = null
        activeMoodLoading = true
        moodJob = viewModelScope.launch {
            val page = withContext(Dispatchers.IO) {
                runCatching {
                    YouTubeMusicInnertube.browseMoodPage(
                        browseId = item.browseId,
                        params = item.params,
                        glOverride = AppDisplayLocale.gl(),
                        hlOverride = AppDisplayLocale.hl(),
                    )
                }.getOrNull()
            }
            activeMoodPage = page
            activeMoodLoading = false
            if (page != null && page.playlists.isNotEmpty()) {
                ensureCollectionCollages(page.playlists)
            }
        }
    }

    fun closeMood() {
        moodJob?.cancel()
        activeMoodTitle = null
        activeMoodPage = null
        activeMoodLoading = false
    }

    private fun loadGenreTileArtwork(state: SearchLanguageState, tiles: List<GenreTileSpec>) {
        // Hydrate any cached entries immediately without waiting for network
        val initialMap = buildMap {
            for (tile in tiles) {
                tileArtCache["${tile.id}|${state.key}"]?.let { put(tile.id, it) }
            }
        }
        _genreArtUrls.value = initialMap

        val missing = tiles.filter { !tileArtCache.containsKey("${it.id}|${state.key}") }
        if (missing.isEmpty()) return

        genreArtJob?.cancel()
        genreArtJob = viewModelScope.launch(Dispatchers.IO) {
            val semaphore = Semaphore(3)
            for (tile in missing) {
                semaphore.withPermit {
                    val scopedQuery = SearchLanguageFilter.scopeSearchQuery(
                        query = tile.trendingSeed,
                        state = state,
                        forceLanguageHint = true,
                    )
                    val songs = withTimeoutOrNull(2_400L) {
                        runCatching {
                            YouTubeMusicInnertube.searchSongs(
                                query = scopedQuery,
                                limit = 5,
                                glOverride = AppDisplayLocale.gl(),
                                hlOverride = AppDisplayLocale.hl(),
                            )
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                    val filtered = SearchLanguageFilter.filterSongs(songs, state, tile.trendingSeed)
                    val artUrl = filtered.firstNotNullOfOrNull { s ->
                        s.thumb?.takeIf { it.isNotBlank() && !it.contains("i.ytimg.com/vi/") }
                    } ?: filtered.firstOrNull()?.thumb
                    if (!artUrl.isNullOrBlank()) {
                        tileArtCache["${tile.id}|${state.key}"] = artUrl
                        withContext(Dispatchers.Main) {
                            _genreArtUrls.value = _genreArtUrls.value + (tile.id to artUrl)
                        }
                    }
                }
            }
        }
    }

    fun onQuery(newQuery: String, resetFilter: Boolean = true) {
        query = newQuery
        filter = nextSearchFilter(filter, resetFilter)
        showingResults = false
        error = null
        suggestJob?.cancel()
        // Obsolete request cancellation + latest-query-wins: a query change invalidates
        // any in-flight search and pagination from the previous query.
        searchJob?.cancel()
        loadMoreJob?.cancel()
        isLoadingMoreSearch = false
        searchRequestSeq++
        paging = false
        loading = false
        val trimmed = newQuery.trim()
        if (trimmed.isEmpty()) {
            // Clear-query reset: drop suggestions, results, and pagination state.
            suggestions = emptyList()
            unified = null
            items = emptyList()
            pager = null
            return
        }
        val langState = languageState.value
        val localHints = preHintQueries.value
            .filter { it.contains(trimmed, ignoreCase = true) }
        suggestions = localHints

        suggestJob = viewModelScope.launch {
            // 500 ms debounce prevents every keystroke from hammering /search on flagged networks
            delay(500)
            val remote = withContext(Dispatchers.IO) {
                runCatching { YouTube.suggestions(trimmed, langState) }.getOrDefault(emptyList())
            }
            val merged = SearchLanguageFilter.filterSuggestions(
                suggestions = localHints + remote,
                rawQuery = trimmed,
                state = langState,
            )
            // Latest-query-wins: only apply if query still matches.
            if (query.trim() == trimmed && !showingResults) {
                suggestions = merged.take(10)
            }
        }
    }

    fun clear() {
        suggestJob?.cancel()
        searchJob?.cancel()
        loadMoreJob?.cancel()
        searchRequestSeq++ // invalidate any in-flight results / pagination
        query = ""
        filter = nextSearchFilter(filter, reset = true)
        suggestions = emptyList()
        unified = null
        items = emptyList()
        pager = null
        paging = false
        isLoadingMoreSearch = false
        loading = false
        error = null
        showingResults = false
        activeQueryId = null
    }

    /** Clears active search state and signals the Search screen to drop focus back to idle browse. */
    fun resetToHome() {
        clear()
        homeResetNonce += 1
    }

    fun submit(
        searchQuery: String = query,
        remember: Boolean = true,
        resetFilter: Boolean = true,
    ) {
        val q = searchQuery.trim()
        if (q.isEmpty()) return
        closeMood()
        // Vivi Music link-paste support: play direct YouTube / YT Music track links immediately
        val linkedVideoId = YouTube.videoIdFromText(q)
        if (linkedVideoId != null) {
            query = ""
            showingResults = false
            suggestions = emptyList()
            viewModelScope.launch {
                val info = withContext(Dispatchers.IO) {
                    runCatching { YouTube.streamInfo(linkedVideoId) }.getOrNull()
                }
                if (info != null) {
                    PlayerConnection.playSimilarSongs(YouTube.songFrom(info))
                } else {
                    error = "Couldn't open that link."
                }
            }
            return
        }
        query = q
        filter = nextSearchFilter(filter, resetFilter)
        showingResults = true
        suggestions = emptyList()
        suggestJob?.cancel()
        genreArtJob?.cancel()
        if (remember) VelvetApp.library.addSearch(q)

        val sessionId = activeSearchSessionId ?: UUID.randomUUID().toString().also {
            activeSearchSessionId = it
        }
        val queryId = UUID.randomUUID().toString()
        activeQueryId = queryId
        VelvetApp.eventRecorderOrNull()?.recordSearchSubmitted(
            queryId = queryId,
            rawQuery = q,
            searchSessionId = sessionId,
        )

        val langState = languageState.value
        searchJob?.cancel()
        loadMoreJob?.cancel() // obsolete pagination must not bleed into the new query
        isLoadingMoreSearch = false
        paging = false
        unified = null
        items = emptyList()
        pager = null
        error = null
        loading = true

        val requestSeq = ++searchRequestSeq
        val requestQuery = q
        val requestFilter = filter

        searchJob = viewModelScope.launch {
            try {
                if (filter == SearchFilter.All) {
                    unifiedPageCache.get(q, null)?.firstOrNull()?.takeIf { it.allEntities.isNotEmpty() }?.let { cachedUnified ->
                        unified = cachedUnified
                        loading = false
                        return@launch
                    }
                    // Progressive SearchFilter.All: show Stage 1 immediately while related/collateral
                    // shelves enrich concurrently in the background.
                    val taste = withContext(Dispatchers.IO) { buildSearchTasteContext() }
                    var impressionsRecorded = false
                    unifiedEngine.searchProgressive(q, tasteContext = taste)
                        .flowOn(Dispatchers.IO)
                        .collect { response ->
                            // Latest-query-wins: drop obsolete results if query/filter/order changed.
                            if (requestSeq != searchRequestSeq || query != requestQuery || filter != requestFilter) return@collect
                            unified = response
                            if (response.allEntities.isNotEmpty()) {
                                unifiedPageCache.put(q, null, listOf(response))
                            }
                            loading = false
                            if (!impressionsRecorded) {
                                val impressionCandidates = response.allEntities.mapNotNull { it.song }.take(8)
                                if (impressionCandidates.isNotEmpty()) {
                                    impressionsRecorded = true
                                    VelvetApp.eventRecorderOrNull()?.let { rec ->
                                        impressionCandidates.forEachIndexed { idx, song ->
                                            rec.recordSearchResultImpression(
                                                queryId = queryId,
                                                rawQuery = q,
                                                requestId = queryId,
                                                position = idx,
                                                song = song,
                                                searchSessionId = sessionId,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                } else {
                    val search = YouTube.Search(q, filter.ytFilter!!, languageState = langState)
                    pager = search
                    val tabCache = pageCacheFor(requestFilter)
                    val loadedItems = tabCache?.get(q, null) ?: withContext(Dispatchers.IO) {
                        if (requestFilter == SearchFilter.Songs) {
                            rankSongSearchPage(
                                rawItems = search.loadNextRelaxed(),
                                query = requestQuery,
                                languageState = langState,
                                tasteContext = buildSearchTasteContext(),
                            )
                        } else {
                            search.loadNext()
                        }
                    }.also { fresh -> tabCache?.put(q, null, fresh) }
                    // Latest-query-wins: drop obsolete results if query/filter/order changed.
                    if (requestSeq != searchRequestSeq || query != requestQuery || filter != requestFilter) return@launch
                    items = loadedItems
                    val songCandidates = loadedItems.filterIsInstance<BrowseItem.SongItem>().map { it.song }.take(8)
                    if (songCandidates.isNotEmpty()) {
                        VelvetApp.eventRecorderOrNull()?.let { rec ->
                            songCandidates.forEachIndexed { idx, song ->
                                rec.recordSearchResultImpression(
                                    queryId = queryId,
                                    rawQuery = q,
                                    requestId = queryId,
                                    position = idx,
                                    song = song,
                                    searchSessionId = sessionId,
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Only surface errors for the latest request; obsolete ones are ignored.
                if (requestSeq == searchRequestSeq) error = e.message ?: "Search failed"
            } finally {
                // Don't let a cancelled/obsolete request clear loading for a newer one.
                if (requestSeq == searchRequestSeq) loading = false
            }
        }
    }

    fun selectFilter(f: SearchFilter) {
        if (filter == f) return
        filter = f
        if (showingResults) submit(remember = false, resetFilter = false)
    }

    fun loadMore() {
        val s = pager ?: return
        if (isLoadingMoreSearch || paging || loading || !s.hasMore) return
        isLoadingMoreSearch = true
        paging = true
        val requestSeq = searchRequestSeq
        val requestQuery = query
        val requestFilter = filter
        val langState = languageState.value
        loadMoreJob = viewModelScope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    if (requestFilter == SearchFilter.Songs) {
                        rankSongSearchPage(
                            rawItems = s.loadNextRelaxed(),
                            query = requestQuery,
                            languageState = langState,
                            tasteContext = buildSearchTasteContext(),
                        )
                    } else {
                        s.loadNext()
                    }
                }
                if (requestSeq != searchRequestSeq || query != requestQuery || filter != requestFilter) return@launch
                items = dedupBrowseItems(items, page).toList()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // ignore load-more transient failure cleanly
            } finally {
                if (requestSeq == searchRequestSeq) {
                    paging = false
                    isLoadingMoreSearch = false
                }
            }
        }
    }

    private suspend fun buildSearchTasteContext(forceRefresh: Boolean = false): SearchTasteContext = runCatching {
        val nowMs = System.currentTimeMillis()
        val cached = cachedTasteContext
        if (!forceRefresh && cached != null && (nowMs - cachedTasteContextAtMs) in 0L..60_000L) {
            return@runCatching cached
        }
        val lib = VelvetApp.library.data.value
        val snap = if (forceRefresh) {
            VelvetApp.userProfileRepository.getSnapshot()
        } else {
            withTimeoutOrNull(60L) { VelvetApp.userProfileRepository.getSnapshot() }
        }
        val artistScores = buildMap<String, Double> {
            snap?.longTerm?.artistWeights?.forEach { (k, w) ->
                if (w > 0.0) put(SongIdentity.collapseHindiLatinVariants(k), w * 12.0)
            }
            snap?.mediumTerm?.artistWeights?.forEach { (k, w) ->
                if (w > 0.0) {
                    val key = SongIdentity.collapseHindiLatinVariants(k)
                    put(key, maxOf(this[key] ?: 0.0, w * 14.0))
                }
            }
            lib.preferredArtists.forEach { raw ->
                val norm = SongIdentity.normalizeArtistProfile(raw).primaryArtist
                if (norm.isNotBlank()) put(norm, maxOf(this[norm] ?: 0.0, 8.0))
            }
        }
        val langHints = buildSet {
            lib.musicLanguages.forEach { lang ->
                when (lang.lowercase()) {
                    "hindi", "hi" -> add(TrackLanguageHint.HINDI)
                    "punjabi", "pa" -> add(TrackLanguageHint.PUNJABI)
                    "english", "en" -> add(TrackLanguageHint.ENGLISH)
                    "bhojpuri", "bho" -> add(TrackLanguageHint.BHOJPURI)
                    "tamil", "telugu", "malayalam", "kannada", "ta", "te", "ml", "kn" -> add(TrackLanguageHint.SOUTH)
                }
            }
            snap?.longTerm?.languageWeights?.forEach { (lang, w) ->
                if (w > 0.2) {
                    when (lang.lowercase()) {
                        "hi", "hindi" -> add(TrackLanguageHint.HINDI)
                        "pa", "punjabi" -> add(TrackLanguageHint.PUNJABI)
                        "en", "english" -> add(TrackLanguageHint.ENGLISH)
                        "bho", "bhojpuri" -> add(TrackLanguageHint.BHOJPURI)
                        "ta", "te", "ml", "kn", "tamil", "telugu" -> add(TrackLanguageHint.SOUTH)
                    }
                }
            }
        }
        SearchTasteContext(artistAffinityScores = artistScores, preferredLanguageHints = langHints).also { built ->
            if (snap != null || cachedTasteContext == null) {
                cachedTasteContext = built
                cachedTasteContextAtMs = System.currentTimeMillis()
            }
        }
    }.getOrDefault(cachedTasteContext ?: SearchTasteContext())

    private fun rankSongSearchPage(
        rawItems: List<BrowseItem>,
        query: String,
        languageState: SearchLanguageState,
        tasteContext: SearchTasteContext? = null,
    ): List<BrowseItem> {
        val langFiltered = SearchLanguageFilter.filterBrowseItems(rawItems, languageState, explicitQuery = query)
        val songs = langFiltered.filterIsInstance<BrowseItem.SongItem>().map { it.song }
        val deduped = SearchIndex.deduplicateSongs(
            entities = songs.map { SearchIndex.fromSong(it, query, SearchSource.YOUTUBE_MUSIC) },
            query = query,
            preserveDistinctVariants = true,
        )
        val ranked = SearchIndex.rank(
            entities = deduped,
            query = query,
            tasteContext = tasteContext,
        ).mapNotNull { it.song }
        return ranked.map { BrowseItem.SongItem(it) }
    }

    private fun dedupBrowseItems(existing: List<BrowseItem>, next: List<BrowseItem>): List<BrowseItem> {
        val seenKeys = existing.mapTo(HashSet()) { itemKey(it) }
        val fresh = next.filter { seenKeys.add(itemKey(it)) }
        return if (fresh.isEmpty()) existing else existing + fresh
    }

    private fun itemKey(item: BrowseItem): String = when (item) {
        is BrowseItem.SongItem -> "s-${item.song.id}"
        is BrowseItem.ArtistItem -> "a-${item.artist.url}"
        is BrowseItem.AlbumItem -> "l-${item.album.url}"
    }

    /**
     * Appends one continuation page strictly to the end of "More from YouTube" in the unified All results.
     * Already-rendered sections above the current scroll position are never re-sorted or mutated.
     */
    fun loadMoreUnified() {
        val current = unified ?: return
        val token = current.continuationToken ?: return
        if (isLoadingMoreSearch || paging || loading) return
        isLoadingMoreSearch = true
        paging = true
        val requestSeq = searchRequestSeq
        val requestQuery = query
        loadMoreJob = viewModelScope.launch {
            try {
                val existing = current.allEntities
                val page = withContext(Dispatchers.IO) {
                    unifiedEngine.loadMore(
                        token = token,
                        query = requestQuery,
                        existingKeys = existing.map { it.key }.toSet(),
                        tasteContext = buildSearchTasteContext(),
                    )
                }
                // Latest-query-wins / obsolete cancellation: ignore stale pagination.
                if (requestSeq != searchRequestSeq || query != requestQuery || unified !== current) return@launch
                unified = SearchOrderingPolicy.appendUnifiedContinuationPage(current, page)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // ignore load-more transient failure cleanly
            } finally {
                if (requestSeq == searchRequestSeq) {
                    paging = false
                    isLoadingMoreSearch = false
                }
            }
        }
    }
}

@Composable
fun SearchScreen(vm: SearchViewModel) {
    val library = VelvetApp.library
    val data by library.data.collectAsStateWithLifecycle()
    val langState by vm.languageState.collectAsStateWithLifecycle()
    val preHintQueries by vm.preHintQueries.collectAsStateWithLifecycle()
    val genreTiles by vm.genreTiles.collectAsStateWithLifecycle()
    val genreArtUrls by vm.genreArtUrls.collectAsStateWithLifecycle()
    val moodSections by vm.moodSections.collectAsStateWithLifecycle()
    val collectionCollageThumbs by vm.collectionCollageThumbs.collectAsStateWithLifecycle()

    val nav = LocalNav.current
    val focus = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }
    var languageSheetOpen by remember { mutableStateOf(false) }
    var isSearchFocused by rememberSaveable { mutableStateOf(false) }

    fun exitSearch() {
        keyboardController?.hide()
        focus.clearFocus()
        isSearchFocused = false
        vm.clear()
    }

    fun submitPickedQuery(picked: String) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        keyboardController?.hide()
        focus.clearFocus()
        isSearchFocused = false
        vm.submit(picked)
    }

    BackHandler(
        enabled = nav.tab == 1 &&
            nav.currentEntries.isEmpty() &&
            !nav.nowPlayingOpen &&
            !languageSheetOpen &&
            (vm.activeMoodTitle != null || isSearchFocused || vm.showingResults || vm.query.isNotBlank()),
    ) {
        if (vm.activeMoodTitle != null) {
            vm.closeMood()
        } else {
            exitSearch()
        }
    }

    LaunchedEffect(nav.tab) {
        if (nav.tab != 1) {
            keyboardController?.hide()
            focus.clearFocus()
            if (!vm.showingResults && vm.query.isBlank()) {
                isSearchFocused = false
            }
        }
    }

    LaunchedEffect(vm.homeResetNonce) {
        if (vm.homeResetNonce > 0) {
            keyboardController?.hide()
            focus.clearFocus()
            isSearchFocused = false
        }
    }

    DisposableEffect(Unit) {
        onDispose { isSearchFocused = false }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // Modern Search Header + Active Language Switcher Pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Search",
                style = MaterialTheme.typography.headlineMedium,
                color = velvetColors.text,
            )
            val langChipInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .velvetTactilePress(langChipInteraction, pressedScale = 0.94f)
                    .captureOriginOnPress(cornerRadiusDp = 18f)
                    .clip(CircleShape)
                    .background(velvetColors.surface)
                    .border(1.dp, velvetColors.glassBorder, CircleShape)
                    .clickable(
                        interactionSource = langChipInteraction,
                        indication = ripple(color = velvetColors.accent),
                        role = Role.Button,
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        languageSheetOpen = true
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(velvetColors.accent),
                )
                Text(
                    text = langState.summaryLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = velvetColors.text,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        val hintExample = preHintQueries.firstOrNull() ?: "${langState.primaryLanguage} hits"
        val isSearchActive = isSearchFocused || vm.query.isNotEmpty() || vm.showingResults
        OutlinedTextField(
            value = vm.query,
            onValueChange = vm::onQuery,
            placeholder = {
                Text(
                    text = "Search songs, artists, albums in ${langState.primaryLanguage}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    if (isSearchActive) {
                        IconButton(
                            onClick = { exitSearch() },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = velvetColors.text,
                            )
                        }
                    } else {
                        Icon(Icons.Default.Search, null, tint = velvetColors.muted)
                    }
                }
            },
            trailingIcon = {
                if (vm.query.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            vm.clear()
                            isSearchFocused = true
                            runCatching { searchFocusRequester.requestFocus() }
                            keyboardController?.show()
                        },
                    ) {
                        Icon(Icons.Default.Clear, "Clear search query")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = velvetColors.surface,
                unfocusedContainerColor = velvetColors.surface,
                focusedBorderColor = velvetColors.accent,
                unfocusedBorderColor = velvetColors.glassBorder,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                if (vm.query.isNotBlank()) {
                    keyboardController?.hide()
                    focus.clearFocus()
                    isSearchFocused = false
                    vm.submit()
                }
            }),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .zIndex(1f)
                .focusRequester(searchFocusRequester)
                .onFocusChanged { state ->
                    isSearchFocused = state.isFocused
                },
        )

        AnimatedVisibility(
            visible = vm.showingResults,
            enter = fadeIn(VelvetMotion.fastTween()),
            exit = fadeOut(VelvetMotion.fastTween()),
        ) {
            FilterChips(vm.filter, vm::selectFilter)
        }

        val viewMode = resolveSearchBodyMode(
            showingResults = vm.showingResults,
            query = vm.query,
            isSearchFocused = isSearchFocused,
        )

        AnimatedContent(
            targetState = viewMode,
            transitionSpec = {
                (fadeIn(VelvetMotion.fastTween()) togetherWith fadeOut(VelvetMotion.fastTween(110)))
                    .using(SizeTransform(clip = true) { _, _ -> snap() })
            },
            label = "searchBodyTransition",
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
        ) { mode ->
            when (mode) {
                SearchBodyMode.RESULTS -> {
                    if (vm.filter == SearchFilter.All) {
                        UnifiedResults(vm)
                    } else {
                        SearchResults(vm)
                    }
                }
                SearchBodyMode.SUGGESTIONS -> Suggestions(
                    list = vm.suggestions,
                    placeholderHint = hintExample,
                    loading = false,
                    onPick = { submitPickedQuery(it) },
                )
                SearchBodyMode.FOCUSED_RECENTS -> FocusedRecentsView(
                    recentSearches = data.searches,
                    langState = langState,
                    preHintQueries = preHintQueries,
                    onRecentClick = { submitPickedQuery(it) },
                    onRemoveRecent = library::removeSearch,
                    onClearRecent = library::clearSearches,
                    onQuickPickClick = { submitPickedQuery(it) },
                )
                SearchBodyMode.IDLE_HOME -> if (vm.activeMoodTitle != null) {
                    MoodDetailView(
                        title = vm.activeMoodTitle.orEmpty(),
                        loading = vm.activeMoodLoading,
                        page = vm.activeMoodPage,
                        collageThumbs = collectionCollageThumbs,
                        onBack = { vm.closeMood() },
                        onPlaySong = { song -> PlayerConnection.playSimilarSongs(song) },
                        onOpenCollection = { collection ->
                            val album = com.velvet.app.data.AlbumRef(
                                url = "https://music.youtube.com/browse/${collection.browseId}",
                                title = collection.title,
                                subtitle = collection.subtitle,
                                thumb = collection.thumb,
                                isAlbum = collection.isAlbum,
                            )
                            nav.open(Route.Album(album))
                        },
                    )
                } else {
                    SearchHome(
                        langState = langState,
                        preHintQueries = preHintQueries,
                        moodSections = moodSections,
                        genreTiles = genreTiles,
                        genreArtUrls = genreArtUrls,
                        onPreHintClick = { submitPickedQuery(it) },
                        onMoodClick = { mood ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            vm.openMood(mood)
                        },
                        onGenre = { genre ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            nav.open(Route.Genre(genre.title))
                        },
                    )
                }
            }
        }
    }

    if (languageSheetOpen) {
        SearchLanguageSelectorSheet(
            selected = langState.selectedLanguages,
            onDismiss = { languageSheetOpen = false },
            onSave = { updated ->
                library.setMusicLanguages(updated)
                languageSheetOpen = false
            },
        )
    }
}

@Composable
private fun FilterChips(selected: SearchFilter, onSelect: (SearchFilter) -> Unit) {
    Row(
        Modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SearchFilter.entries.forEach { f ->
            BrowseChip(f.label, selected = selected == f) { onSelect(f) }
        }
    }
}

@Composable
private fun Suggestions(
    list: List<String>,
    placeholderHint: String,
    loading: Boolean,
    onPick: (String) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        if (list.isEmpty() && !loading) {
            item(key = "hint_empty") {
                EmptyHint("Try searching \"$placeholderHint\" or press Search on your keyboard.")
            }
        }
        items(list, key = { it }) { item ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .animateItem(placementSpec = VelvetMotion.Springs.ListPlacement)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = velvetColors.accent),
                        onClick = { onPick(item) },
                    )
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(Icons.Default.Search, null, tint = velvetColors.muted, modifier = Modifier.size(18.dp))
                Text(
                    text = item,
                    style = MaterialTheme.typography.bodyLarge,
                    color = velvetColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider(Modifier.padding(start = 52.dp, end = 20.dp), color = velvetColors.rule)
        }
    }
}

@Composable
private fun QuickPickChipsRow(
    langKey: String,
    queries: List<String>,
    onPick: (String) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(queries, key = { "$langKey:$it" }) { hint ->
            val interaction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .velvetTactilePress(interaction, pressedScale = 0.94f)
                    .clip(CircleShape)
                    .background(velvetColors.surface)
                    .border(1.dp, velvetColors.glassBorder, CircleShape)
                    .clickable(
                        interactionSource = interaction,
                        indication = ripple(color = velvetColors.accent),
                        role = Role.Button,
                        onClick = { onPick(hint) },
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    AppIcons.Sparkles,
                    null,
                    tint = velvetColors.accentText,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelLarge,
                    color = velvetColors.text,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun FocusedRecentsView(
    recentSearches: List<String>,
    langState: SearchLanguageState,
    preHintQueries: List<String>,
    onRecentClick: (String) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    onQuickPickClick: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (recentSearches.isNotEmpty()) {
            item(key = "focused_recent_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Recent searches",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = velvetColors.text,
                    )
                    TextButton(onClick = onClearRecent) {
                        Text("Clear")
                    }
                }
            }
            item(key = "focused_recent_list") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(velvetColors.surface)
                        .border(1.dp, velvetColors.glassBorder, RoundedCornerShape(16.dp)),
                ) {
                    recentSearches.forEachIndexed { idx, q ->
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = velvetColors.rule,
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(color = velvetColors.accent),
                                    onClick = { onRecentClick(q) },
                                )
                                .padding(start = 16.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                AppIcons.History,
                                null,
                                tint = velvetColors.muted,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = q,
                                style = MaterialTheme.typography.bodyLarge,
                                color = velvetColors.text,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 12.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IconButton(onClick = { onRemoveRecent(q) }) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Remove $q",
                                    tint = velvetColors.muted,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        } else {
            item(key = "focused_recent_empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "No recent searches yet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = velvetColors.text,
                    )
                    Text(
                        text = "Type a song, artist, or album — or pick a quick search in ${langState.summaryLabel}.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = velvetColors.muted,
                    )
                }
            }
            if (preHintQueries.isNotEmpty()) {
                item(key = "focused_quick_picks_header") {
                    Text(
                        text = "Quick picks in ${langState.summaryLabel}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = velvetColors.text,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                item(key = "focused_quick_picks_strip") {
                    QuickPickChipsRow(
                        langKey = langState.key,
                        queries = preHintQueries,
                        onPick = onQuickPickClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchHome(
    langState: SearchLanguageState,
    preHintQueries: List<String>,
    moodSections: List<YouTubeMusicInnertube.YtmMoodSection>,
    genreTiles: List<GenreTileSpec>,
    genreArtUrls: Map<String, String>,
    onPreHintClick: (String) -> Unit,
    onMoodClick: (YouTubeMusicInnertube.YtmMoodItem) -> Unit,
    onGenre: (GenreTileSpec) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 156.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Pre-hint language-scoped quick picks
        if (preHintQueries.isNotEmpty()) {
            item(key = "pre_hints_header", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = "Quick picks in ${langState.summaryLabel}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = velvetColors.text,
                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                )
            }
            item(key = "pre_hints_strip", span = { GridItemSpan(maxLineSpan) }) {
                QuickPickChipsRow(
                    langKey = langState.key,
                    queries = preHintQueries,
                    onPick = onPreHintClick,
                )
            }
        }

        // 2. Spotify-style Browse All / Genres FIRST on top (consistent professional visual anchor)
        item(key = "genres_header", span = { GridItemSpan(maxLineSpan) }) {
            Column(modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)) {
                Text(
                    text = "Browse genres",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = velvetColors.text,
                )
                Text(
                    text = "Tuned for ${langState.summaryLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = velvetColors.muted,
                )
            }
        }

        gridItems(
            items = genreTiles,
            key = { "${langState.key}:${it.id}" },
        ) { tile ->
            SpotifyGenreTile(
                spec = tile,
                artworkUrl = genreArtUrls[tile.id],
                modifier = Modifier.animateItem(placementSpec = VelvetMotion.Springs.ListPlacement),
                onClick = { onGenre(tile) },
            )
        }

        // 3. Moods & Genres from YouTube Music rendered with the exact same unified tile design
        moodSections.take(2).forEachIndexed { sectionIdx, section ->
            item(key = "mood_hdr_$sectionIdx", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = section.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = velvetColors.text,
                    modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                )
            }
            gridItems(
                items = section.items.take(12),
                key = { "mood_${sectionIdx}_${it.browseId}_${it.params.orEmpty()}" },
            ) { mood ->
                val spec = remember(mood) {
                    val primary = (mood.stripeColorArgb.toInt() or 0xFF000000.toInt()).let { argb ->
                        if (argb == 0xFF000000.toInt()) 0xFF6366F1.toInt() else argb
                    }
                    val c = Color(primary)
                    val darker = Color(
                        red = (c.red * 0.62f).coerceIn(0f, 1f),
                        green = (c.green * 0.62f).coerceIn(0f, 1f),
                        blue = (c.blue * 0.62f).coerceIn(0f, 1f),
                        alpha = 1f,
                    )
                    val argbPrimary = (0xFF000000L or (primary.toLong() and 0xFFFFFFL))
                    val argbSecondary = (
                        (0xFFL shl 24) or
                            ((darker.red * 255).toLong() shl 16) or
                            ((darker.green * 255).toLong() shl 8) or
                            (darker.blue * 255).toLong()
                        )
                    GenreTileSpec(
                        id = "ytm_${mood.browseId}_${mood.params.orEmpty()}",
                        title = mood.title,
                        subtitle = if (sectionIdx == 0) "Mood playlists" else "Genre picks",
                        primaryColorArgb = argbPrimary,
                        secondaryColorArgb = argbSecondary,
                        iconKey = if (sectionIdx == 0) "sparkles" else "disc",
                        trendingSeed = mood.title,
                        albumSeed = mood.title,
                        playlistSeeds = listOf(mood.title),
                        rotatingSeeds = listOf(mood.title),
                    )
                }
                SpotifyGenreTile(
                    spec = spec,
                    artworkUrl = null,
                    onClick = { onMoodClick(mood) },
                )
            }
        }
    }
}

@Composable
private fun MoodDetailView(
    title: String,
    loading: Boolean,
    page: YouTubeMusicInnertube.YtmMoodPage?,
    collageThumbs: Map<String, List<String>>,
    onBack: () -> Unit,
    onPlaySong: (Song) -> Unit,
    onOpenCollection: (com.velvet.app.data.YtmCollection) -> Unit,
) {
    val songFallbackThumbs = remember(page?.songs) {
        page?.songs.orEmpty()
            .mapNotNull { it.thumb?.trim()?.takeIf { t -> t.isNotBlank() } }
            .distinct()
            .take(4)
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "mood_detail_hdr") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = velvetColors.text,
                    )
                }
                Text(
                    text = page?.title?.ifBlank { title } ?: title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = velvetColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when {
            loading -> item(key = "mood_loading") { LoadingBox() }
            page == null || (page.playlists.isEmpty() && page.songs.isEmpty()) -> {
                item(key = "mood_empty") {
                    EmptyHint("Couldn't load \"$title\" right now. Try again shortly.")
                }
            }
            else -> {
                if (page.playlists.isNotEmpty()) {
                    item(key = "mood_playlists_hdr") { BrowseSection("Featured playlists") }
                    item(key = "mood_playlists_row") {
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clipToBounds(),
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(
                                items = page.playlists.distinctBy { it.browseId },
                                key = { it.browseId },
                            ) { collection ->
                                val album = remember(collection) {
                                    com.velvet.app.data.AlbumRef(
                                        url = "https://music.youtube.com/browse/${collection.browseId}",
                                        title = collection.title,
                                        subtitle = collection.subtitle,
                                        thumb = collection.thumb,
                                        isAlbum = collection.isAlbum,
                                    )
                                }
                                val fallback = collageThumbs[collection.browseId] ?: songFallbackThumbs
                                AlbumCard(
                                    album = album,
                                    size = 150.dp,
                                    fallbackThumbs = fallback,
                                ) { onOpenCollection(collection) }
                            }
                        }
                    }
                }
                if (page.songs.isNotEmpty()) {
                    item(key = "mood_songs_hdr") { BrowseSection("Songs") }
                    itemsIndexed(page.songs, key = { idx, s -> "ms_${s.id}_$idx" }) { _, song ->
                        SongRow(
                            song = song,
                            artistSubtitleClickable = SEARCH_RESULT_ARTIST_SUBTITLE_CLICKABLE,
                            onClick = { onPlaySong(song) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpotifyGenreTile(
    spec: GenreTileSpec,
    artworkUrl: String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val primaryColor = Color(spec.primaryColorArgb)
    val secondaryColor = Color(spec.secondaryColorArgb)
    val context = LocalContext.current
    val artRequest = remember(context, artworkUrl) {
        artworkUrl?.let { url ->
            ImageRequest.Builder(context)
                .data(url)
                .crossfade(VelvetMotion.Duration.ArtworkCrossfade)
                .build()
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(108.dp)
            .velvetTactilePress(interactionSource, pressedScale = 0.95f)
            .captureOriginOnPress(cornerRadiusDp = 16f)
            .shadow(6.dp, VelvetMotion.Shape.Tile, spotColor = primaryColor.copy(alpha = 0.35f))
            .clip(VelvetMotion.Shape.Tile)
            .background(
                Brush.linearGradient(
                    colors = listOf(primaryColor, secondaryColor),
                ),
            )
            .border(1.dp, Color.White.copy(alpha = 0.14f), VelvetMotion.Shape.Tile)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = Color.White.copy(alpha = 0.30f)),
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = "${spec.title} genre" },
    ) {
        // Subtle ambient glow arc behind angled artwork
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 18.dp, y = 18.dp)
                .size(86.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f)),
        )

        // Bold title + 1-line subtitle pinned left so corner artwork never collides with text
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth(0.68f)
                .padding(start = 14.dp, top = 13.dp, end = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = spec.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = spec.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.84f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Angled / cropped Spotify-style decorative cover card anchored bottom-right
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 10.dp, y = 10.dp)
                .size(66.dp)
                .graphicsLayer { rotationZ = 22f }
                .shadow(10.dp, RoundedCornerShape(10.dp), spotColor = Color.Black.copy(alpha = 0.45f))
                .clip(RoundedCornerShape(10.dp))
                .background(Color.Black.copy(alpha = 0.25f))
                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = when (spec.iconKey) {
                    "disc", "vinyl" -> AppIcons.Album
                    "sparkles" -> AppIcons.Sparkles
                    else -> AppIcons.MusicNote
                },
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(28.dp),
            )
            if (artRequest != null) {
                AsyncImage(
                    model = artRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun UnifiedResults(vm: SearchViewModel) {
    val state = rememberLazyListState()
    val nav = LocalNav.current
    val response = vm.unified
    var expandMoreFromYt by remember(response?.query) { mutableStateOf(false) }

    LaunchedEffect(state, response?.query, response?.continuationToken) {
        snapshotFlow {
            val info = state.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount
        }.collect { (last, totalItems) ->
            if (response?.continuationToken != null && totalItems > 0 && last >= totalItems - 4) {
                vm.loadMoreUnified()
            }
        }
    }

    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        when {
            vm.error != null && response == null -> {
                item(key = "unified_err") {
                    ErrorBox(vm.error ?: "") { vm.submit(remember = false) }
                }
            }
            response != null && response.allEntities.isEmpty() -> {
                item(key = "unified_empty") {
                    val lastCode = YouTubeMusicInnertube.lastSearchHttpCode
                    val msg = when (lastCode) {
                        403, 429 -> "YouTube temporarily rate-limited this network (HTTP $lastCode). Switch Wi-Fi/Mobile Data or try again later."
                        -1 -> "Network is slow or unreachable. Check your connection and try again."
                        else -> "No results matched \"${response.query}\". Try another query."
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        EmptyHint(msg)
                        TextButton(onClick = { vm.submit(remember = false) }) {
                            Text("Try again", color = velvetColors.accentText, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            response != null -> {
                response.sections.forEach { section ->
                    val sectionKey = "unified_${section.kind.name}"
                    when (section.kind) {
                        SearchSectionKind.TOP_RESULT -> {
                            item(key = "${sectionKey}_hdr") { BrowseSection(section.title) }
                            section.entities.forEachIndexed { idx, entity ->
                                item(key = "${sectionKey}_${entity.key}_$idx") {
                                    when {
                                        entity.song != null -> UnifiedSongRow(
                                            vm, entity.song, 0, listOf(entity.song),
                                            modifier = Modifier.animateItem(placementSpec = VelvetMotion.Springs.ListPlacement),
                                        )
                                        entity.artist != null -> BrowseRow(
                                            title = entity.artist.name,
                                            subtitle = "Artist",
                                            thumb = entity.artist.thumb,
                                            round = true,
                                            placeholder = Icons.Default.Person,
                                            onClick = { nav.open(Route.Artist(entity.artist)) },
                                        )
                                        entity.album != null -> BrowseRow(
                                            title = entity.album.title,
                                            subtitle = entity.album.subtitle.ifBlank {
                                                if (entity.album.isAlbum) "Album" else "Playlist"
                                            },
                                            thumb = entity.album.thumb,
                                            round = false,
                                            placeholder = AppIcons.Album,
                                            onClick = { nav.open(Route.Album(entity.album)) },
                                        )
                                    }
                                }
                            }
                        }
                        SearchSectionKind.SONGS,
                        SearchSectionKind.RELATED_SONGS,
                        SearchSectionKind.MORE_FROM_YOUTUBE,
                        -> {
                            val isMoreFromYt = section.kind == SearchSectionKind.MORE_FROM_YOUTUBE
                            val seeAllAction: (() -> Unit)? = when (section.kind) {
                                SearchSectionKind.SONGS -> { { vm.selectFilter(SearchFilter.Songs) } }
                                SearchSectionKind.MORE_FROM_YOUTUBE -> {
                                    if (section.entities.size > 3 && !expandMoreFromYt) {
                                        { expandMoreFromYt = true }
                                    } else {
                                        null
                                    }
                                }
                                else -> null
                            }
                            val seeAllLabel = if (seeAllAction != null) {
                                if (isMoreFromYt) "Show more" else "See all"
                            } else null
                            item(key = "${sectionKey}_hdr") {
                                BrowseSection(section.title, action = seeAllLabel, onAction = seeAllAction ?: {})
                            }
                            val displayedEntities = if (isMoreFromYt && !expandMoreFromYt) {
                                section.entities.take(3)
                            } else {
                                section.entities
                            }
                            val songList = displayedEntities.mapNotNull { it.song }
                            itemsIndexed(displayedEntities, key = { idx, entity -> "${sectionKey}_${entity.key}_$idx" }) { idx, entity ->
                                val song = entity.song ?: return@itemsIndexed
                                UnifiedSongRow(
                                    vm = vm,
                                    song = song,
                                    position = idx.coerceIn(0, (songList.size - 1).coerceAtLeast(0)),
                                    songs = songList,
                                    modifier = Modifier.animateItem(placementSpec = VelvetMotion.Springs.ListPlacement),
                                    showTier = isMoreFromYt,
                                )
                            }
                        }
                        SearchSectionKind.PLAYLISTS,
                        SearchSectionKind.ALBUMS,
                        -> {
                            item(key = "${sectionKey}_hdr") { BrowseSection(section.title) }
                            item(key = "${sectionKey}_row") {
                                val collageThumbs by vm.collectionCollageThumbs.collectAsStateWithLifecycle()
                                LaunchedEffect(section.entities) {
                                    vm.ensureAlbumCollages(section.entities.mapNotNull { it.album })
                                }
                                LazyRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clipToBounds(),
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    itemsIndexed(section.entities, key = { idx, entity -> "${sectionKey}_card_${entity.key}_$idx" }) { _, entity ->
                                        val album = entity.album ?: return@itemsIndexed
                                        val browseId = Regex("""/browse/([^/?#]+)""").find(album.url)?.groupValues?.getOrNull(1)
                                            ?: Regex("""[?&]list=([^&#]+)""").find(album.url)?.groupValues?.getOrNull(1)
                                        AlbumCard(
                                            album = album,
                                            fallbackThumbs = browseId?.let { collageThumbs[it] }.orEmpty(),
                                        ) { nav.open(Route.Album(album)) }
                                    }
                                }
                            }
                        }
                        SearchSectionKind.ARTISTS -> {
                            item(key = "${sectionKey}_hdr") { BrowseSection(section.title) }
                            item(key = "${sectionKey}_row") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    itemsIndexed(section.entities, key = { idx, entity -> "${sectionKey}_artist_${entity.key}_$idx" }) { _, entity ->
                                        val artist = entity.artist ?: return@itemsIndexed
                                        ArtistCircle(artist = artist) { nav.open(Route.Artist(artist)) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (vm.loading || vm.paging) {
            item(key = "unified_loading") { LoadingBox() }
        }
    }
}

@Composable
private fun UnifiedSongRow(
    vm: SearchViewModel,
    song: Song,
    position: Int,
    songs: List<Song>,
    modifier: Modifier = Modifier,
    showTier: Boolean = false,
) {
    Box(modifier) {
        SongRow(
            song = song,
            sourceHint = if (showTier) "YouTube" else null,
            artistSubtitleClickable = SEARCH_RESULT_ARTIST_SUBTITLE_CLICKABLE,
            onClick = {
                val attr = VelvetApp.eventRecorderOrNull()?.recordSearchResultClicked(
                    queryId = vm.activeQueryId ?: "search",
                    rawQuery = vm.query,
                    requestId = vm.activeQueryId ?: "search",
                    position = position,
                    song = song,
                    searchSessionId = vm.activeSearchSessionId ?: vm.activeQueryId ?: "search",
                ) ?: PlaybackAttribution()
                // A single tap plays THIS song and lets the recommendation engine decide what
                // follows. Search results are ordered by text relevance to the query, not by
                // similarity to the song, so they must never become the queue.
                PlayerConnection.playSimilarSongs(song, attribution = attr)
            },
        )
    }
}

@Composable
private fun SearchResults(vm: SearchViewModel) {
    val state = rememberLazyListState()
    val nav = LocalNav.current
    val langState by vm.languageState.collectAsStateWithLifecycle()

    LaunchedEffect(state) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last -> if (vm.filter != SearchFilter.All && last >= vm.items.size - 5) vm.loadMore() }
    }

    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        when {
            vm.error != null && vm.items.isEmpty() -> {
                item(key = "search_err") {
                    ErrorBox(vm.error ?: "") { vm.submit(remember = false) }
                }
            }
            vm.items.isNotEmpty() -> {
                val songList = vm.items.filterIsInstance<BrowseItem.SongItem>().map { it.song }
                itemsIndexed(vm.items, key = { idx, item ->
                    when (item) {
                        is BrowseItem.SongItem -> "s-${item.song.id}-$idx"
                        is BrowseItem.ArtistItem -> "a-${item.artist.url}-$idx"
                        is BrowseItem.AlbumItem -> "l-${item.album.url}-$idx"
                    }
                }) { idx, item ->
                    val qId = vm.activeQueryId
                    val sSessId = vm.activeSearchSessionId
                    Box(Modifier.animateItem(placementSpec = VelvetMotion.Springs.ListPlacement)) {
                        when (item) {
                            is BrowseItem.SongItem -> {
                                val songIdx = songList.indexOfFirst { it.id == item.song.id }.coerceAtLeast(0)
                                SongRow(
                                    song = item.song,
                                    artistSubtitleClickable = SEARCH_RESULT_ARTIST_SUBTITLE_CLICKABLE,
                                    onClick = {
                                        val attr = VelvetApp.eventRecorderOrNull()?.recordSearchResultClicked(
                                            queryId = qId ?: "search",
                                            rawQuery = vm.query,
                                            requestId = qId ?: "search",
                                            position = songIdx,
                                            song = item.song,
                                            searchSessionId = sSessId ?: qId ?: "search",
                                        ) ?: PlaybackAttribution()
                                        // Same rule as the Songs section: one tap plays one song,
                                        // and the engine builds the queue from it.
                                        PlayerConnection.playSimilarSongs(item.song, attribution = attr)
                                    },
                                )
                            }
                            is BrowseItem.ArtistItem -> BrowseRow(
                                title = item.artist.name,
                                subtitle = "Artist",
                                thumb = item.artist.thumb,
                                round = true,
                                placeholder = Icons.Default.Person,
                                onClick = { nav.open(Route.Artist(item.artist)) },
                            )
                            is BrowseItem.AlbumItem -> BrowseRow(
                                title = item.album.title,
                                subtitle = item.album.subtitle,
                                thumb = item.album.thumb,
                                round = false,
                                placeholder = AppIcons.Album,
                                onClick = { nav.open(Route.Album(item.album)) },
                            )
                        }
                    }
                }
            }
            !vm.loading -> {
                item(key = "search_empty_tab") {
                    EmptyHint(
                        "No ${vm.filter.label.lowercase()} matched in ${langState.summaryLabel}.",
                    )
                }
            }
        }
        if (vm.loading || vm.paging) {
            item(key = "search_loading") { LoadingBox() }
        }
    }
}

@Composable
private fun SearchLanguageSelectorSheet(
    selected: List<String>,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit,
) {
    val allLanguages = remember { LanguageLocaleConfig.allLanguages }
    val chosen = remember { mutableStateListOf<String>().apply { addAll(selected) } }

    VelvetModalSheet(onDismissRequest = onDismiss) { sheet ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp),
        ) {
            Text(
                text = "Search & discovery languages",
                style = MaterialTheme.typography.titleLarge,
                color = velvetColors.text,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Pre-hints, genres, suggestions, and search results stay synced to your picked languages.",
                style = MaterialTheme.typography.bodySmall,
                color = velvetColors.muted,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                allLanguages.forEach { spec ->
                    val checked = spec.id in chosen
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                if (checked) {
                                    if (chosen.size > 1) chosen.remove(spec.id)
                                } else {
                                    chosen.add(spec.id)
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(Color(spec.accentArgb)),
                            )
                            Text(
                                text = "${spec.id} (${spec.nativeLabel})",
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (checked) velvetColors.accentText else velvetColors.text,
                                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { on ->
                                if (on) {
                                    if (spec.id !in chosen) chosen.add(spec.id)
                                } else if (chosen.size > 1) {
                                    chosen.remove(spec.id)
                                }
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = velvetColors.accent,
                                checkmarkColor = Color.White,
                                uncheckedColor = velvetColors.muted,
                            ),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = { sheet.dismissThen(onDismiss) }) {
                    Text("Cancel", color = velvetColors.muted)
                }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { sheet.dismissThen { onSave(chosen.toList()) } }) {
                    Text("Apply", color = velvetColors.accentText, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
