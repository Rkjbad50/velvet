package com.velvet.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.velvet.app.VelvetApp
import com.velvet.app.data.AlbumRef
import com.velvet.app.data.AppDisplayLocale
import com.velvet.app.data.GenreTileSpec
import com.velvet.app.data.LanguageLocaleConfig
import com.velvet.app.data.SearchLanguageFilter
import com.velvet.app.data.SearchLanguageState
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.data.YouTubeMusicInnertube
import com.velvet.app.data.YtmCollection
import com.velvet.app.data.formatDuration
import com.velvet.app.search.VelvetBrowse
import com.velvet.app.search.BrowseCard
import com.velvet.app.search.MoodTile
import com.velvet.app.search.MoodGroup
import com.velvet.app.search.BrowseMoodPage
import com.velvet.app.search.VelvetSearch
import com.velvet.app.search.VelvetSearchResults
import com.velvet.app.search.SearchSection
import com.velvet.app.search.SearchSpelling
import com.velvet.app.search.SearchSuggestions
import com.velvet.app.search.BrowseTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class SearchBodyMode {
    IDLE_HOME,
    FOCUSED_RECENTS,
    SUGGESTIONS,
    RESULTS,
}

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

/**
 * Search ViewModel powered by native InnerTube search:
 * - Parallel 7-way WEB_REMIX search (Top result, Spelling, Songs, Videos, Artists, Albums,
 *   Playlists, Community playlists) with zero local re-ranking or dropped results.
 * - Live suggestions returning both query terms and instant clickable/playable entity hits.
 * - In-place "Show all" expansion with continuation paging for Songs & Videos.
 * - Unified Browse genres + live Moods & Genres discovery with 2x2 collage cover fallbacks.
 */
class SearchViewModel : ViewModel() {

    private companion object {
        private val tileArtCache = com.velvet.app.data.BoundedCache<String, String>(64)
    }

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

    val genreTiles: StateFlow<List<GenreTileSpec>> = languageState
        .map { LanguageLocaleConfig.genreCatalogFor(it) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = LanguageLocaleConfig.genreCatalogFor(languageState.value),
        )

    private val _genreArtUrls = MutableStateFlow<Map<String, String>>(emptyMap())
    val genreArtUrls: StateFlow<Map<String, String>> = _genreArtUrls.asStateFlow()

    private val _moodGroups = MutableStateFlow<List<MoodGroup>>(emptyList())
    val moodGroups: StateFlow<List<MoodGroup>> = _moodGroups.asStateFlow()

    private val _collectionCollageThumbs = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val collectionCollageThumbs: StateFlow<Map<String, List<String>>> = _collectionCollageThumbs.asStateFlow()
    private val collageRequested = com.velvet.app.data.BoundedCache<String, Boolean>(120)

    var query by mutableStateOf("")
        private set
    var suggestions by mutableStateOf(SearchSuggestions())
        private set
    var results by mutableStateOf<VelvetSearchResults?>(null)
        private set
    var showAllSection by mutableStateOf<SearchSection?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var showingResults by mutableStateOf(false)
        private set

    var homeResetNonce by mutableIntStateOf(0)
        private set

    private var suggestJob: Job? = null
    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var genreArtJob: Job? = null
    private var searchSeq: Long = 0L

    init {
        viewModelScope.launch {
            languageState.collect { state ->
                loadGenreTileArtwork(state, LanguageLocaleConfig.genreCatalogFor(state))
                loadMoodSections()
            }
        }
    }

    private fun loadMoodSections() {
        viewModelScope.launch {
            val groups = runCatching { VelvetBrowse.moods() }.getOrDefault(emptyList())
            if (groups.isNotEmpty()) {
                _moodGroups.value = groups
            }
        }
    }

    private fun loadGenreTileArtwork(state: SearchLanguageState, tiles: List<GenreTileSpec>) {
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
                                limit = 4,
                                glOverride = AppDisplayLocale.gl(),
                                hlOverride = AppDisplayLocale.hl(),
                            )
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                    val artUrl = songs.firstNotNullOfOrNull { s ->
                        s.thumb?.takeIf { it.isNotBlank() && !it.contains("i.ytimg.com/vi/") }
                    } ?: songs.firstOrNull()?.thumb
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

    fun ensureCollectionCollages(collections: List<YtmCollection>) {
        val missing = collections
            .filter {
                it.thumb.isNullOrBlank() &&
                    if (collageRequested.containsKey(it.browseId)) false
                    else { collageRequested[it.browseId] = true; true }
            }
            .take(12)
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

    fun ensureCardCollages(cards: List<BrowseCard>) {
        val missing = cards.mapNotNull { card ->
            if (!card.thumb.isNullOrBlank()) return@mapNotNull null
            val url = when (val t = card.target) {
                is BrowseTarget.AlbumTarget -> t.album.url
                is BrowseTarget.PlaylistTarget -> t.playlist.url
                else -> return@mapNotNull null
            }
            val browseId = extractBrowseIdFromUrl(url) ?: return@mapNotNull null
            YtmCollection(browseId, card.title, card.subtitle, null, card.target is BrowseTarget.AlbumTarget)
        }
        ensureCollectionCollages(missing)
    }

    fun onQuery(newQuery: String) {
        query = newQuery
        showingResults = false
        showAllSection = null
        error = null
        suggestJob?.cancel()
        searchJob?.cancel()
        loadMoreJob?.cancel()
        searchSeq++
        loading = false

        val trimmed = newQuery.trim()
        if (trimmed.isEmpty()) {
            suggestions = SearchSuggestions()
            results = null
            return
        }

        suggestJob = viewModelScope.launch {
            delay(280L)
            val fetched = runCatching { VelvetSearch.suggestions(trimmed) }.getOrDefault(SearchSuggestions())
            if (query.trim() == trimmed && !showingResults) {
                suggestions = fetched
            }
        }
    }

    fun fillQuery(text: String) {
        onQuery(text)
    }

    fun submit(searchQuery: String = query, remember: Boolean = true) {
        val q = searchQuery.trim()
        if (q.isEmpty()) return

        // Direct YouTube / YouTube Music song link support
        val linkedVideoId = YouTube.videoIdFromText(q)
        if (linkedVideoId != null) {
            query = ""
            showingResults = false
            suggestions = SearchSuggestions()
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
        showingResults = true
        showAllSection = null
        suggestions = SearchSuggestions()
        suggestJob?.cancel()
        searchJob?.cancel()
        loadMoreJob?.cancel()
        error = null
        results = null
        loading = true

        if (remember) VelvetApp.library.addSearch(q)
        val seq = ++searchSeq

        searchJob = viewModelScope.launch {
            try {
                val fresh = VelvetSearch.searchAll(q)
                if (seq != searchSeq) return@launch
                results = fresh
                ensureCardCollages(fresh.albums + fresh.playlists + fresh.community)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (seq == searchSeq) error = e.message ?: "Search failed"
            } finally {
                if (seq == searchSeq) loading = false
            }
        }
    }

    fun openShowAll(section: SearchSection) {
        showAllSection = section
    }

    fun closeShowAll() {
        showAllSection = null
    }

    fun loadMore(section: SearchSection) {
        val current = results ?: return
        val token = when (section) {
            SearchSection.SONGS -> if (current.tracksMoreLoading) null else current.tracksMore
            SearchSection.VIDEOS -> if (current.videosMoreLoading) null else current.videosMore
            else -> null
        } ?: return

        val seq = searchSeq
        results = when (section) {
            SearchSection.SONGS -> current.copy(tracksMoreLoading = true)
            SearchSection.VIDEOS -> current.copy(videosMoreLoading = true)
            else -> current
        }

        loadMoreJob?.cancel()
        loadMoreJob = viewModelScope.launch {
            val page = runCatching { VelvetSearch.searchMore(token) }.getOrNull()
            if (seq != searchSeq) return@launch
            val latest = results ?: return@launch
            results = when (section) {
                SearchSection.SONGS -> latest.copy(
                    tracks = (latest.tracks + page?.tracks.orEmpty()).distinctBy { it.id },
                    tracksMore = page?.continuation?.takeIf { !page.tracks.isEmpty() },
                    tracksMoreLoading = false,
                )
                SearchSection.VIDEOS -> latest.copy(
                    videos = (latest.videos + page?.tracks.orEmpty()).distinctBy { it.id },
                    videosMore = page?.continuation?.takeIf { !page.tracks.isEmpty() },
                    videosMoreLoading = false,
                )
                else -> latest
            }
        }
    }

    fun clear() {
        suggestJob?.cancel()
        searchJob?.cancel()
        loadMoreJob?.cancel()
        searchSeq++
        query = ""
        suggestions = SearchSuggestions()
        results = null
        showAllSection = null
        loading = false
        error = null
        showingResults = false
    }

    fun resetToHome() {
        clear()
        homeResetNonce += 1
    }
}

private fun extractBrowseIdFromUrl(url: String): String? =
    Regex("""/browse/([^/?#]+)""").find(url)?.groupValues?.getOrNull(1)
        ?: Regex("""[?&]list=([^&#]+)""").find(url)?.groupValues?.getOrNull(1)

private fun formatPlayCountShort(count: Long): String = when {
    count >= 1_000_000_000L -> String.format(Locale.US, "%.1fB plays", count / 1_000_000_000.0).replace(".0B", "B")
    count >= 1_000_000L -> String.format(Locale.US, "%.1fM plays", count / 1_000_000.0).replace(".0M", "M")
    count >= 1_000L -> String.format(Locale.US, "%.0fK plays", count / 1_000.0)
    else -> ""
}

@Composable
fun SearchScreen(vm: SearchViewModel) {
    val library = VelvetApp.library
    val data by library.data.collectAsStateWithLifecycle()
    val langState by vm.languageState.collectAsStateWithLifecycle()
    val genreTiles by vm.genreTiles.collectAsStateWithLifecycle()
    val genreArtUrls by vm.genreArtUrls.collectAsStateWithLifecycle()
    val moodGroups by vm.moodGroups.collectAsStateWithLifecycle()
    val collageThumbs by vm.collectionCollageThumbs.collectAsStateWithLifecycle()

    val nav = LocalNav.current
    val focus = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }
    val homeGridState = rememberLazyGridState()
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

    fun recordSongRecent(song: Song) {
        VelvetApp.library.addSearchRecent(
            com.velvet.app.data.SearchRecentItem(
                key = "song:${song.id}",
                kind = "SONG",
                title = song.title,
                subtitle = song.artist,
                thumb = song.thumb,
                song = song,
            ),
        )
    }

    fun openCard(card: BrowseCard) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        keyboardController?.hide()
        focus.clearFocus()
        isSearchFocused = false
        when (val t = card.target) {
            is BrowseTarget.SongTarget -> {
                recordSongRecent(t.song)
                PlayerConnection.playSimilarSongs(t.song)
            }
            is BrowseTarget.ArtistTarget -> {
                VelvetApp.library.addSearchRecent(
                    com.velvet.app.data.SearchRecentItem(
                        key = "artist:${t.artist.url.ifBlank { t.artist.name.lowercase() }}",
                        kind = "ARTIST",
                        title = t.artist.name,
                        subtitle = "Artist",
                        thumb = t.artist.thumb ?: card.thumb,
                        artist = t.artist,
                    ),
                )
                nav.open(Route.Artist(t.artist))
            }
            is BrowseTarget.AlbumTarget -> {
                VelvetApp.library.addSearchRecent(
                    com.velvet.app.data.SearchRecentItem(
                        key = "album:${t.album.url}",
                        kind = "ALBUM",
                        title = t.album.title,
                        subtitle = t.album.subtitle.ifBlank { "Album" },
                        thumb = t.album.thumb ?: card.thumb,
                        album = t.album,
                    ),
                )
                nav.open(Route.Album(t.album))
            }
            is BrowseTarget.PlaylistTarget -> {
                VelvetApp.library.addSearchRecent(
                    com.velvet.app.data.SearchRecentItem(
                        key = "playlist:${t.playlist.url}",
                        kind = "PLAYLIST",
                        title = t.playlist.title,
                        subtitle = t.playlist.subtitle.ifBlank { "Playlist" },
                        thumb = t.playlist.thumb ?: card.thumb,
                        album = t.playlist,
                    ),
                )
                nav.open(Route.Album(t.playlist))
            }
        }
    }

    BackHandler(
        enabled = nav.tab == 1 &&
            nav.currentEntries.isEmpty() &&
            !nav.nowPlayingOpen &&
            !languageSheetOpen &&
            (vm.showAllSection != null || isSearchFocused || vm.showingResults || vm.query.isNotBlank()),
    ) {
        when {
            vm.showAllSection != null -> vm.closeShowAll()
            else -> exitSearch()
        }
    }

    LaunchedEffect(nav.tab) {
        if (nav.tab != 1) {
            keyboardController?.hide()
            focus.clearFocus()
            isSearchFocused = false
        }
    }

    LaunchedEffect(vm.homeResetNonce) {
        if (vm.homeResetNonce > 0) {
            keyboardController?.hide()
            focus.clearFocus()
            isSearchFocused = false
        }
    }

    // Double-tapping / re-tapping the Search bottom-tab icon focuses the search bar immediately
    LaunchedEffect(nav.searchFocusNonce) {
        if (nav.searchFocusNonce > 0 && nav.tab == 1) {
            isSearchFocused = true
            runCatching { searchFocusRequester.requestFocus() }
            keyboardController?.show()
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
        // Header + Language Pill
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
                    .clip(CircleShape)
                    .background(velvetColors.surface)
                    .border(1.dp, velvetColors.glassBorder, CircleShape)
                    .clickable(
                        interactionSource = langChipInteraction,
                        indication = ripple(color = velvetColors.accent),
                        role = Role.Button,
                    ) { languageSheetOpen = true }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(velvetColors.accent))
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

        // Pill Search Bar
        val isSearchActive = isSearchFocused || vm.query.isNotEmpty() || vm.showingResults
        OutlinedTextField(
            value = vm.query,
            onValueChange = vm::onQuery,
            placeholder = {
                Text(
                    text = "Search songs, artists, albums, playlists",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    if (isSearchActive) {
                        IconButton(onClick = { exitSearch() }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = velvetColors.text)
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
                .onFocusChanged { isSearchFocused = it.isFocused },
        )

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
            label = "searchBody",
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
        ) { mode ->
            when (mode) {
                SearchBodyMode.RESULTS -> {
                    val activeSection = vm.showAllSection
                    if (activeSection != null) {
                        SearchShowAllView(
                            section = activeSection,
                            results = vm.results,
                            collageThumbs = collageThumbs,
                            onBack = vm::closeShowAll,
                            onCardClick = ::openCard,
                            onLoadMore = { vm.loadMore(activeSection) },
                        )
                    } else {
                        SearchResultsView(
                            vm = vm,
                            collageThumbs = collageThumbs,
                            onDidYouMeanClick = { submitPickedQuery(it) },
                            onCardClick = ::openCard,
                            onShowAll = vm::openShowAll,
                        )
                    }
                }
                SearchBodyMode.SUGGESTIONS -> SearchSuggestionsView(
                    suggestions = vm.suggestions,
                    onPickTerm = { submitPickedQuery(it) },
                    onFillTerm = { vm.fillQuery(it) },
                    onHitClick = ::openCard,
                )
                SearchBodyMode.FOCUSED_RECENTS -> {
                    val mergedRecents = remember(data.searchRecents, data.searches) {
                        if (data.searchRecents.isNotEmpty()) {
                            data.searchRecents
                        } else {
                            data.searches.map { q ->
                                com.velvet.app.data.SearchRecentItem(
                                    key = "query:${q.trim().lowercase()}",
                                    kind = "QUERY",
                                    title = q,
                                    query = q,
                                )
                            }
                        }
                    }
                    val openMenu = LocalSongMenu.current
                    FocusedRecentsView(
                        recents = mergedRecents,
                        onRecentClick = { item ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            keyboardController?.hide()
                            focus.clearFocus()
                            isSearchFocused = false
                            when (item.kind) {
                                "SONG" -> item.song?.let { s ->
                                    recordSongRecent(s)
                                    PlayerConnection.playSimilarSongs(s)
                                }
                                "ARTIST" -> item.artist?.let { nav.open(Route.Artist(it)) }
                                "ALBUM", "PLAYLIST" -> item.album?.let { nav.open(Route.Album(it)) }
                                else -> submitPickedQuery(item.query ?: item.title)
                            }
                        },
                        onAddToQueue = { song ->
                            PlayerConnection.enqueue(song)
                        },
                        onAddToPlaylist = { song ->
                            openMenu(SongMenuRequest(song, startAtPlaylistPicker = true))
                        },
                        onRemoveRecent = library::removeSearchRecent,
                        onClearRecent = library::clearSearches,
                    )
                }
                SearchBodyMode.IDLE_HOME -> SearchHome(
                    gridState = homeGridState,
                    langState = langState,
                    moodGroups = moodGroups,
                    genreTiles = genreTiles,
                    genreArtUrls = genreArtUrls,
                    onMoodClick = { mood ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        nav.open(Route.Mood(mood.title, mood.params))
                    },
                    onGenre = { genre ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        nav.open(Route.Genre(genre.title))
                    },
                )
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

// ------------------------------------------------------------------ Suggestions

@Composable
private fun SearchSuggestionsView(
    suggestions: SearchSuggestions,
    onPickTerm: (String) -> Unit,
    onFillTerm: (String) -> Unit,
    onHitClick: (BrowseCard) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().clipToBounds(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        if (suggestions.hits.isNotEmpty()) {
            item(key = "sug_hits_hdr") {
                Text(
                    text = "Top matches",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = velvetColors.accentText,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
            items(suggestions.hits, key = { "hit_${it.stableKey}" }) { card ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onHitClick(card) }
                        .padding(horizontal = 20.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Artwork(
                        url = card.thumb,
                        size = 48.dp,
                        corner = if (card.round) 24.dp else 8.dp,
                        placeholder = if (card.round) Icons.Default.Person else AppIcons.Album,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = card.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = velvetColors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (card.subtitle.isNotBlank()) {
                            Text(
                                text = card.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = velvetColors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (suggestions.terms.isNotEmpty()) {
                item(key = "sug_div") {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                        color = velvetColors.rule,
                    )
                }
            }
        }
        items(suggestions.terms, key = { "term_$it" }) { term ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPickTerm(term) }
                    .padding(start = 20.dp, end = 8.dp, top = 11.dp, bottom = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Search, null, tint = velvetColors.muted, modifier = Modifier.size(18.dp))
                Text(
                    text = term,
                    style = MaterialTheme.typography.bodyLarge,
                    color = velvetColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 14.dp),
                )
                IconButton(onClick = { onFillTerm(term) }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Fill query",
                        tint = velvetColors.muted,
                        modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = 45f },
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Search Results

@Composable
private fun SearchResultsView(
    vm: SearchViewModel,
    collageThumbs: Map<String, List<String>>,
    onDidYouMeanClick: (String) -> Unit,
    onCardClick: (BrowseCard) -> Unit,
    onShowAll: (SearchSection) -> Unit,
) {
    val r = vm.results
    LazyColumn(
        modifier = Modifier.fillMaxSize().clipToBounds(),
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        when {
            vm.loading -> item(key = "res_loading") { LoadingBox() }
            vm.error != null && r == null -> item(key = "res_err") {
                ErrorBox(vm.error ?: "Search failed") { vm.submit(remember = false) }
            }
            r == null || r.isEmpty -> item(key = "res_empty") {
                val code = YouTubeMusicInnertube.lastSearchHttpCode
                val msg = when (code) {
                    403, 429 -> "YouTube temporarily rate-limited this network (HTTP $code). Switch Wi-Fi/Mobile Data or try again."
                    -1 -> "Network is slow or unreachable. Check your connection and try again."
                    else -> "No results found for \"${vm.query}\"."
                }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyHint(msg)
                    TextButton(onClick = { vm.submit(remember = false) }) {
                        Text("Try again", color = velvetColors.accentText, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            else -> {
                if (r.usedFallback) {
                    item(key = "fallback_note") {
                        Text(
                            text = "Showing backup results while YouTube Music recovers.",
                            style = MaterialTheme.typography.labelSmall,
                            color = velvetColors.muted,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
                    }
                }

                // Spelling banner ("Showing results for …" / "Did you mean …?")
                when (val sp = r.spelling) {
                    is SearchSpelling.ShowingFor -> item(key = "spelling_for") {
                        Text(
                            text = "Showing results for \"${sp.query}\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = velvetColors.muted,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                        )
                    }
                    is SearchSpelling.DidYouMean -> item(key = "did_you_mean") {
                        Text(
                            text = "Did you mean \"${sp.query}\"?",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = velvetColors.accentText,
                            modifier = Modifier
                                .clickable { onDidYouMeanClick(sp.query) }
                                .padding(horizontal = 20.dp, vertical = 6.dp),
                        )
                    }
                    null -> Unit
                }

                // Top result hero card
                val heroCard = r.top ?: r.tracks.firstOrNull()?.let { first ->
                    BrowseCard(
                        title = first.title,
                        subtitle = listOf("Song", first.artist, if (first.durationSec > 0) formatDuration(first.durationSec) else "").filter { it.isNotBlank() }.joinToString(" • "),
                        thumb = first.thumb,
                        round = false,
                        target = BrowseTarget.SongTarget(first),
                    )
                }
                if (heroCard != null) {
                    item(key = "top_result_hdr") {
                        Text(
                            text = "Top result",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = velvetColors.text,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 10.dp),
                        )
                    }
                    item(key = "top_result_card") {
                        TopResultCard(
                            card = heroCard,
                            onClick = { onCardClick(heroCard) },
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                }

                // Songs section: Play pill + first 4 tracks
                if (r.tracks.isNotEmpty()) {
                    item(key = "songs_hdr") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 16.dp, top = 22.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Songs",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = velvetColors.text,
                            )
                            Spacer(Modifier.width(12.dp))
                            Surface(
                                shape = CircleShape,
                                color = velvetColors.accent,
                                onClick = { PlayerConnection.play(r.tracks, 0) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Default.PlayArrow, null, tint = velvetColors.onAccent, modifier = Modifier.size(16.dp))
                                    Text("Play", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = velvetColors.onAccent)
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            if (r.tracks.size > 4 || r.tracksMore != null) {
                                TextButton(onClick = { onShowAll(SearchSection.SONGS) }) {
                                    Text("Show all", color = velvetColors.accentText, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                    val firstFour = r.tracks.take(4)
                    itemsIndexed(firstFour, key = { idx, s -> "top_song_${s.id}_$idx" }) { _, song ->
                        BrowseTrackRow(song = song, onClick = {
                    VelvetApp.library.addSearchRecent(
                        com.velvet.app.data.SearchRecentItem(
                            key = "song:${song.id}",
                            kind = "SONG",
                            title = song.title,
                            subtitle = song.artist,
                            thumb = song.thumb,
                            song = song,
                        ),
                    )
                    PlayerConnection.playSimilarSongs(song)
                })
                    }
                }

                // Artists carousel
                if (r.artists.isNotEmpty()) {
                    item(key = "artists_hdr") {
                        SearchSectionHeader(
                            title = "Artists",
                            showAll = r.allArtists.isNotEmpty(),
                            onShowAll = { onShowAll(SearchSection.ARTISTS) },
                        )
                    }
                    item(key = "artists_row") {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().clipToBounds(),
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            items(r.artists, key = { "art_${it.stableKey}" }) { card ->
                                val artist = (card.target as? BrowseTarget.ArtistTarget)?.artist ?: return@items
                                ArtistCircle(artist = artist) { onCardClick(card) }
                            }
                        }
                    }
                }

                // Albums carousel
                if (r.albums.isNotEmpty()) {
                    item(key = "albums_hdr") {
                        SearchSectionHeader(
                            title = "Albums",
                            showAll = r.allAlbums.isNotEmpty(),
                            onShowAll = { onShowAll(SearchSection.ALBUMS) },
                        )
                    }
                    item(key = "albums_row") {
                        BrowseCardRow(cards = r.albums, collageThumbs = collageThumbs, onCardClick = onCardClick)
                    }
                }

                // Videos section (first 10)
                if (r.videos.isNotEmpty()) {
                    item(key = "videos_hdr") {
                        SearchSectionHeader(
                            title = "Videos",
                            showAll = r.videos.size > 10 || r.videosMore != null,
                            onShowAll = { onShowAll(SearchSection.VIDEOS) },
                        )
                    }
                    itemsIndexed(r.videos.take(10), key = { idx, s -> "vid_${s.id}_$idx" }) { _, song ->
                        BrowseTrackRow(song = song, onClick = {
                    VelvetApp.library.addSearchRecent(
                        com.velvet.app.data.SearchRecentItem(
                            key = "song:${song.id}",
                            kind = "SONG",
                            title = song.title,
                            subtitle = song.artist,
                            thumb = song.thumb,
                            song = song,
                        ),
                    )
                    PlayerConnection.playSimilarSongs(song)
                })
                    }
                }

                // More songs (songs 4..end)
                if (r.tracks.size > 4) {
                    item(key = "more_songs_hdr") {
                        SearchSectionHeader(
                            title = "More songs",
                            showAll = r.tracksMore != null || r.tracks.size > 12,
                            onShowAll = { onShowAll(SearchSection.SONGS) },
                        )
                    }
                    itemsIndexed(r.tracks.drop(4).take(12), key = { idx, s -> "more_song_${s.id}_$idx" }) { _, song ->
                        BrowseTrackRow(song = song, onClick = {
                    VelvetApp.library.addSearchRecent(
                        com.velvet.app.data.SearchRecentItem(
                            key = "song:${song.id}",
                            kind = "SONG",
                            title = song.title,
                            subtitle = song.artist,
                            thumb = song.thumb,
                            song = song,
                        ),
                    )
                    PlayerConnection.playSimilarSongs(song)
                })
                    }
                }

                // Playlists carousel
                if (r.playlists.isNotEmpty()) {
                    item(key = "playlists_hdr") {
                        SearchSectionHeader(
                            title = "Playlists",
                            showAll = r.allPlaylists.isNotEmpty(),
                            onShowAll = { onShowAll(SearchSection.PLAYLISTS) },
                        )
                    }
                    item(key = "playlists_row") {
                        BrowseCardRow(cards = r.playlists, collageThumbs = collageThumbs, onCardClick = onCardClick)
                    }
                }

                // Community playlists carousel
                if (r.community.isNotEmpty()) {
                    item(key = "community_hdr") {
                        SearchSectionHeader(title = "Community playlists", showAll = false, onShowAll = {})
                    }
                    item(key = "community_row") {
                        BrowseCardRow(cards = r.community, collageThumbs = collageThumbs, onCardClick = onCardClick)
                    }
                }
            }
        }
    }
}

@Composable
private fun TopResultCard(
    card: BrowseCard,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .velvetTactilePress(interaction, pressedScale = 0.98f)
            .clip(shape)
            .background(velvetColors.surface)
            .border(1.dp, velvetColors.glassBorder, shape)
            .clickable(interactionSource = interaction, indication = ripple(color = velvetColors.accent), onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            url = card.thumb,
            size = 86.dp,
            corner = if (card.round) 43.dp else 14.dp,
            placeholder = if (card.round) Icons.Default.Person else AppIcons.Album,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = card.title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 20.sp),
                color = velvetColors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (card.subtitle.isNotBlank()) {
                Text(
                    text = card.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = velvetColors.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .shadow(8.dp, CircleShape, spotColor = velvetColors.accent.copy(alpha = 0.45f))
                .clip(CircleShape)
                .background(velvetColors.accent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.PlayArrow,
                contentDescription = "Play ${card.title}",
                tint = velvetColors.onAccent,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
private fun SearchSectionHeader(title: String, showAll: Boolean, onShowAll: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 22.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = velvetColors.text,
        )
        if (showAll) {
            TextButton(onClick = onShowAll) {
                Text("Show all", color = velvetColors.accentText, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun BrowseCardRow(
    cards: List<BrowseCard>,
    collageThumbs: Map<String, List<String>>,
    onCardClick: (BrowseCard) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth().clipToBounds(),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(cards.distinctBy { it.stableKey }, key = { it.stableKey }) { card ->
            when (val t = card.target) {
                is BrowseTarget.AlbumTarget -> {
                    val browseId = extractBrowseIdFromUrl(t.album.url)
                    AlbumCard(
                        album = t.album,
                        size = 150.dp,
                        fallbackThumbs = browseId?.let { collageThumbs[it] }.orEmpty(),
                    ) { onCardClick(card) }
                }
                is BrowseTarget.PlaylistTarget -> {
                    val browseId = extractBrowseIdFromUrl(t.playlist.url)
                    AlbumCard(
                        album = t.playlist,
                        size = 150.dp,
                        fallbackThumbs = browseId?.let { collageThumbs[it] }.orEmpty(),
                    ) { onCardClick(card) }
                }
                is BrowseTarget.SongTarget -> {
                    // Music video & song cards inside Moods/Genres categories (plays audio-only!)
                    AlbumCard(
                        album = AlbumRef(
                            url = t.song.id,
                            title = t.song.title,
                            subtitle = t.song.artist.ifBlank { card.subtitle },
                            thumb = t.song.thumb ?: card.thumb,
                            isAlbum = false,
                        ),
                        size = 164.dp,
                    ) { onCardClick(card) }
                }
                is BrowseTarget.ArtistTarget -> {
                    ArtistCircle(artist = t.artist, size = 128.dp) { onCardClick(card) }
                }
            }
        }
    }
}

@Composable
private fun BrowseTrackRow(song: Song, onClick: () -> Unit) {
    val playsText = remember(song.viewCount) {
        if (song.viewCount > 0) formatPlayCountShort(song.viewCount) else ""
    }
    val displaySong = remember(song, playsText) {
        if (playsText.isNotBlank() && song.artist.isNotBlank() && song.artist != "Unknown Artist") {
            song.copy(artist = "${song.artist} • $playsText")
        } else {
            song
        }
    }
    SongRow(
        song = displaySong,
        sourceHint = null,
        artistSubtitleClickable = false,
        onClick = onClick,
    )
}

@Composable
private fun SearchShowAllView(
    section: SearchSection,
    results: VelvetSearchResults?,
    collageThumbs: Map<String, List<String>>,
    onBack: () -> Unit,
    onCardClick: (BrowseCard) -> Unit,
    onLoadMore: () -> Unit,
) {
    if (results == null) {
        LoadingBox()
        return
    }
    val listState = rememberLazyListState()
    val hasMore = when (section) {
        SearchSection.SONGS -> results.tracksMore != null
        SearchSection.VIDEOS -> results.videosMore != null
        else -> false
    }
    LaunchedEffect(listState, section, hasMore) {
        if (!hasMore) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) to info.totalItemsCount
        }.collect { (last, total) ->
            if (total > 0 && last >= total - 5) onLoadMore()
        }
    }

    Column(Modifier.fillMaxSize().clipToBounds()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = velvetColors.text)
            }
            Text(
                text = section.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = velvetColors.text,
            )
            if (section == SearchSection.SONGS && results.tracks.isNotEmpty()) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { PlayerConnection.play(results.tracks, 0) }) {
                    Text("Play all", color = velvetColors.accentText, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        when (section) {
            SearchSection.SONGS, SearchSection.VIDEOS -> {
                val list = if (section == SearchSection.SONGS) results.tracks else results.videos
                val loadingMore = if (section == SearchSection.SONGS) results.tracksMoreLoading else results.videosMoreLoading
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    itemsIndexed(list, key = { idx, s -> "all_${section.name}_${s.id}_$idx" }) { _, song ->
                        BrowseTrackRow(song = song, onClick = {
                    VelvetApp.library.addSearchRecent(
                        com.velvet.app.data.SearchRecentItem(
                            key = "song:${song.id}",
                            kind = "SONG",
                            title = song.title,
                            subtitle = song.artist,
                            thumb = song.thumb,
                            song = song,
                        ),
                    )
                    PlayerConnection.playSimilarSongs(song)
                })
                    }
                    if (loadingMore) {
                        item(key = "show_all_loading") { LoadingBox() }
                    }
                }
            }
            SearchSection.ARTISTS, SearchSection.ALBUMS, SearchSection.PLAYLISTS -> {
                val cards = when (section) {
                    SearchSection.ARTISTS -> results.allArtists.ifEmpty { results.artists }
                    SearchSection.ALBUMS -> results.allAlbums.ifEmpty { results.albums }
                    SearchSection.PLAYLISTS -> results.allPlaylists.ifEmpty { results.playlists + results.community }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 148.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    gridItems(cards, key = { "grid_${it.stableKey}" }) { card ->
                        when (val t = card.target) {
                            is BrowseTarget.ArtistTarget -> ArtistCircle(artist = t.artist, size = 136.dp) { onCardClick(card) }
                            is BrowseTarget.AlbumTarget -> {
                                val browseId = extractBrowseIdFromUrl(t.album.url)
                                AlbumCard(album = t.album, size = 148.dp, fallbackThumbs = browseId?.let { collageThumbs[it] }.orEmpty()) { onCardClick(card) }
                            }
                            is BrowseTarget.PlaylistTarget -> {
                                val browseId = extractBrowseIdFromUrl(t.playlist.url)
                                AlbumCard(album = t.playlist, size = 148.dp, fallbackThumbs = browseId?.let { collageThumbs[it] }.orEmpty()) { onCardClick(card) }
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Idle Home (Browse Genres -> Moods -> Genres)

@Composable
private fun FocusedRecentsView(
    recents: List<com.velvet.app.data.SearchRecentItem>,
    onRecentClick: (com.velvet.app.data.SearchRecentItem) -> Unit,
    onAddToQueue: (Song) -> Unit,
    onAddToPlaylist: (Song) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
) {
    val library = VelvetApp.library
    val likedIds by library.likedIds.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    LazyColumn(
        modifier = Modifier.fillMaxSize().clipToBounds(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (recents.isNotEmpty()) {
            item(key = "rec_hdr") {
                Text(
                    "Recents",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = velvetColors.text,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
            }
            items(recents, key = { "rec-${it.key}" }) { item ->
                val song = item.song
                val rowContent: @Composable () -> Unit = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(velvetColors.background)
                            .clickable { onRecentClick(item) }
                            .padding(start = 4.dp, end = 0.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when (item.kind) {
                            "ARTIST" -> Artwork(
                                url = item.thumb,
                                size = 50.dp,
                                corner = 25.dp,
                                placeholder = Icons.Default.Person,
                            )
                            "QUERY" -> Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(velvetColors.surface),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(AppIcons.History, contentDescription = null, tint = velvetColors.muted, modifier = Modifier.size(20.dp))
                            }
                            else -> Artwork(
                                url = item.thumb,
                                size = 50.dp,
                                corner = 10.dp,
                                placeholder = if (item.kind == "SONG") AppIcons.MusicNote else AppIcons.Album,
                            )
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp),
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = velvetColors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sub = when (item.kind) {
                                "SONG" -> if (item.subtitle.isNotBlank()) "Song • ${item.subtitle}" else "Song"
                                "ARTIST" -> "Artist"
                                "ALBUM" -> if (item.subtitle.isNotBlank()) "Album • ${item.subtitle}" else "Album"
                                "PLAYLIST" -> if (item.subtitle.isNotBlank()) "Playlist • ${item.subtitle}" else "Playlist"
                                else -> "Search"
                            }
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.bodySmall,
                                color = velvetColors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (song != null) {
                            val isLiked = song.id in likedIds
                            IconButton(
                                onClick = {
                                    runCatching { haptic.tapFeedback() }
                                    library.toggleLike(song)
                                },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    imageVector = if (isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                    contentDescription = if (isLiked) "Unlike" else "Like",
                                    tint = if (isLiked) velvetColors.accentText else velvetColors.muted,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                runCatching { haptic.tapFeedback() }
                                onRemoveRecent(item.key)
                            },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Remove ${item.title}",
                                tint = velvetColors.muted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                if (song != null) {
                    val offsetX = remember(item.key) { androidx.compose.animation.core.Animatable(0f) }
                    val thresholdPx = with(LocalDensity.current) { 78.dp.toPx() }
                    val maxSwipePx = with(LocalDensity.current) { 108.dp.toPx() }
                    var triggered by remember(item.key) { mutableStateOf(false) }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .pointerInput(item.key) {
                                var dragPx = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        triggered = false
                                        dragPx = offsetX.value
                                        scope.launch { offsetX.stop() }
                                    },
                                    onDragEnd = {
                                        val cur = dragPx
                                        if (cur <= -thresholdPx && !triggered) {
                                            triggered = true
                                            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                                            onAddToQueue(song)
                                        } else if (cur >= thresholdPx && !triggered) {
                                            triggered = true
                                            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                                            onAddToPlaylist(song)
                                        }
                                        dragPx = 0f
                                        scope.launch {
                                            offsetX.animateTo(
                                                0f,
                                                animationSpec = androidx.compose.animation.core.spring(
                                                    dampingRatio = 0.78f,
                                                    stiffness = 460f,
                                                ),
                                            )
                                        }
                                    },
                                    onDragCancel = {
                                        dragPx = 0f
                                        scope.launch {
                                            offsetX.animateTo(0f)
                                        }
                                    },
                                    onHorizontalDrag = { change, dragAmount ->
                                        change.consume()
                                        val prev = dragPx
                                        dragPx = (dragPx + dragAmount).coerceIn(-maxSwipePx, maxSwipePx)
                                        if (!triggered && kotlin.math.abs(dragPx) >= thresholdPx && kotlin.math.abs(prev) < thresholdPx) {
                                            runCatching { haptic.tapFeedback() }
                                        }
                                        val target = dragPx
                                        scope.launch { offsetX.snapTo(target) }
                                    },
                                )
                            },
                    ) {
                        val dx = offsetX.value
                        if (dx != 0f) {
                            val isRight = dx > 0f
                            val reached = kotlin.math.abs(dx) >= thresholdPx
                            val bgColor = if (isRight) {
                                velvetColors.accent.copy(alpha = if (reached) 0.30f else 0.16f)
                            } else {
                                velvetColors.surface
                            }
                            Row(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(bgColor)
                                    .padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = if (isRight) Arrangement.Start else Arrangement.End,
                            ) {
                                if (isRight) {
                                    Icon(
                                        AppIcons.PlaylistAdd,
                                        contentDescription = "Add to playlist",
                                        tint = velvetColors.accentText,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "Playlist",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = velvetColors.accentText,
                                    )
                                } else {
                                    Text(
                                        "Queue",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = velvetColors.accentText,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        AppIcons.QueueMusic,
                                        contentDescription = "Add to queue",
                                        tint = velvetColors.accentText,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .offset { androidx.compose.ui.unit.IntOffset(dx.toInt(), 0) },
                        ) {
                            rowContent()
                        }
                    }
                } else {
                    rowContent()
                }
            }
            item(key = "rec_clear_btn") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Clear recent searches",
                        style = MaterialTheme.typography.labelLarge,
                        color = velvetColors.text,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .border(1.dp, velvetColors.glassBorder, RoundedCornerShape(50))
                            .clickable(onClick = onClearRecent)
                            .padding(horizontal = 22.dp, vertical = 10.dp),
                    )
                }
            }
        } else {
            item(key = "rec_empty") {
                EmptyHint("Search any song, artist, album, playlist, or paste a YouTube Music link.")
            }
        }
    }
}

@Composable
private fun SearchHome(
    gridState: LazyGridState,
    langState: SearchLanguageState,
    moodGroups: List<MoodGroup>,
    genreTiles: List<GenreTileSpec>,
    genreArtUrls: Map<String, String>,
    onMoodClick: (MoodTile) -> Unit,
    onGenre: (GenreTileSpec) -> Unit,
) {
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = 156.dp),
        modifier = Modifier.fillMaxSize().clipToBounds(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Browse genres on top
        item(key = "genres_header", span = { GridItemSpan(maxLineSpan) }) {
            Column(modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)) {
                Text("Browse genres", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = velvetColors.text)
                Text("Tuned for ${langState.summaryLabel}", style = MaterialTheme.typography.bodySmall, color = velvetColors.muted)
            }
        }
        gridItems(items = genreTiles, key = { "${langState.key}:${it.id}" }) { tile ->
            SpotifyGenreTile(spec = tile, artworkUrl = genreArtUrls[tile.id], onClick = { onGenre(tile) })
        }

        // 2. Live Moods & moments, 3. Genres — unified gradient tile design
        moodGroups.forEachIndexed { groupIdx, group ->
            item(key = "mood_hdr_$groupIdx", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = group.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = velvetColors.text,
                    modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                )
            }
            gridItems(items = group.moods.distinctBy { it.params }, key = { "mood_${groupIdx}_${it.params}" }) { mood ->
                val spec = remember(mood) {
                    val primary = (mood.colorArgb.toInt() or 0xFF000000.toInt()).let { argb ->
                        if (argb == 0xFF000000.toInt()) 0xFF6366F1.toInt() else argb
                    }
                    val c = Color(primary)
                    val darker = Color((c.red * 0.58f).coerceIn(0f, 1f), (c.green * 0.58f).coerceIn(0f, 1f), (c.blue * 0.58f).coerceIn(0f, 1f), 1f)
                    val argbPrimary = 0xFF000000L or (primary.toLong() and 0xFFFFFFL)
                    val argbSecondary = (0xFFL shl 24) or ((darker.red * 255).toLong() shl 16) or ((darker.green * 255).toLong() shl 8) or (darker.blue * 255).toLong()
                    GenreTileSpec(
                        id = "mood_${mood.params}",
                        title = mood.title,
                        subtitle = if (groupIdx == 0) "Curated moods" else "Genre playlists",
                        primaryColorArgb = argbPrimary,
                        secondaryColorArgb = argbSecondary,
                        iconKey = if (groupIdx == 0) "sparkles" else "disc",
                        trendingSeed = mood.title,
                        albumSeed = mood.title,
                        playlistSeeds = listOf(mood.title),
                        rotatingSeeds = listOf(mood.title),
                    )
                }
                SpotifyGenreTile(spec = spec, artworkUrl = null, onClick = { onMoodClick(mood) })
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
            ImageRequest.Builder(context).data(url).crossfade(VelvetMotion.Duration.ArtworkCrossfade).build()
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
            .background(Brush.linearGradient(colors = listOf(primaryColor, secondaryColor)))
            .border(1.dp, Color.White.copy(alpha = 0.14f), VelvetMotion.Shape.Tile)
            .clickable(interactionSource = interactionSource, indication = ripple(color = Color.White.copy(alpha = 0.30f)), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "${spec.title} genre" },
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 18.dp, y = 18.dp)
                .size(86.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f)),
        )
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth(0.68f)
                .padding(start = 14.dp, top = 13.dp, end = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(spec.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(spec.subtitle, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.84f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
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
                AsyncImage(model = artRequest, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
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
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
            Text("Search & discovery languages", style = MaterialTheme.typography.titleLarge, color = velvetColors.text, fontWeight = FontWeight.Bold)
            Text("Genres and mood discovery stay synced to your picked languages.", style = MaterialTheme.typography.bodySmall, color = velvetColors.muted, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                allLanguages.forEach { spec ->
                    val checked = spec.id in chosen
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                if (checked) {
                                    if (chosen.size > 1) chosen.remove(spec.id)
                                } else chosen.add(spec.id)
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(spec.accentArgb)))
                            Text("${spec.id} (${spec.nativeLabel})", style = MaterialTheme.typography.bodyLarge, color = if (checked) velvetColors.accentText else velvetColors.text, fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal)
                        }
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { on ->
                                if (on) {
                                    if (spec.id !in chosen) chosen.add(spec.id)
                                } else if (chosen.size > 1) chosen.remove(spec.id)
                            },
                            colors = CheckboxDefaults.colors(checkedColor = velvetColors.accent, checkmarkColor = Color.White, uncheckedColor = velvetColors.muted),
                        )
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { sheet.dismissThen(onDismiss) }) { Text("Cancel", color = velvetColors.muted) }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { sheet.dismissThen { onSave(chosen.toList()) } }) { Text("Apply", color = velvetColors.accentText, fontWeight = FontWeight.Bold) }
            }
        }
    }
}
