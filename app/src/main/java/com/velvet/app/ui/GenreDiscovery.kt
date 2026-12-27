package com.velvet.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.velvet.app.VelvetApp
import com.velvet.app.data.AlbumRef
import com.velvet.app.data.GenreTileSpec
import com.velvet.app.data.LanguageLocaleConfig
import com.velvet.app.data.PlaybackContext
import com.velvet.app.data.RecentType
import com.velvet.app.data.SearchLanguageState
import com.velvet.app.data.Song
import com.velvet.app.recommendation.identity.RecordingIdentityResolver
import com.velvet.app.search.YtmRsBrowse
import com.velvet.app.search.YtmRsCard
import com.velvet.app.search.YtmRsSearch
import com.velvet.app.search.YtmRsShelf
import com.velvet.app.search.YtmRsTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.Random
import java.util.concurrent.ConcurrentHashMap

@Immutable
data class GenreHubContent(
    val spec: GenreTileSpec,
    val languageState: SearchLanguageState,
    val trendingTracks: List<Song>,
    val latestAlbums: List<AlbumRef>,
    val curatedPlaylists: List<AlbumRef>,
    val artists: List<YtmRsCard>,
    val moodShelves: List<YtmRsShelf>,
    val moreTracks: List<Song>,
    val loadedAtMs: Long,
) {
    val isEmpty: Boolean
        get() = trendingTracks.isEmpty() &&
            latestAlbums.isEmpty() &&
            curatedPlaylists.isEmpty() &&
            moodShelves.isEmpty() &&
            moreTracks.isEmpty()
}

@Immutable
data class GenreUiState(
    val genreName: String = "",
    val spec: GenreTileSpec? = null,
    val languageSummary: String = "",
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val content: GenreHubContent? = null,
    val error: String? = null,
)

/**
 * Pure Kotlin helpers for genre seed resolution, time/spin-based rotating recommendations,
 * artist diversification, and trending/rotating deduplication (kept for existing unit tests).
 */
object GenreRotationStrategy {

    private const val ROTATION_WINDOW_MS = 15 * 60 * 1000L

    fun resolveSpec(name: String, state: SearchLanguageState): GenreTileSpec {
        val trimmed = name.trim()
        val catalog = LanguageLocaleConfig.genreCatalogFor(state)
        catalog.firstOrNull {
            it.title.equals(trimmed, ignoreCase = true) || it.id.equals(trimmed, ignoreCase = true)
        }?.let { return it }

        val langLabel = state.primaryLanguage
        return GenreTileSpec(
            id = trimmed.lowercase(Locale.ROOT).replace(Regex("""[^a-z0-9]+"""), "_").trim('_').ifBlank { "genre" },
            title = trimmed.ifBlank { "Discover" },
            subtitle = "$langLabel curated picks & new releases",
            primaryColorArgb = 0xFF4C1D95,
            secondaryColorArgb = 0xFF8B5CF6,
            iconKey = "sparkles",
            trendingSeed = "$trimmed trending songs",
            albumSeed = "$trimmed latest albums",
            playlistSeeds = listOf("$trimmed top playlist", "$trimmed chill mix", "$trimmed essentials"),
            rotatingSeeds = listOf("$trimmed fresh picks", "$trimmed acoustic hits", "$trimmed hidden gems"),
        )
    }

    fun selectRotatingSeeds(
        spec: GenreTileSpec,
        spin: Int,
        nowMs: Long = System.currentTimeMillis(),
        maxSeeds: Int = 2,
    ): List<String> {
        val pool = (spec.rotatingSeeds + spec.playlistSeeds).distinct()
        if (pool.isEmpty()) return emptyList()
        val bucket = (nowMs / ROTATION_WINDOW_MS) + spin * 17L
        val shuffled = pool.shuffled(Random(bucket xor spec.id.hashCode().toLong()))
        return shuffled.take(maxSeeds.coerceIn(1, pool.size))
    }

    fun filterRotatingExcludingTrending(
        candidates: List<Song>,
        trending: List<Song>,
        spin: Int = 0,
        nowMs: Long = System.currentTimeMillis(),
        limit: Int = 14,
    ): List<Song> {
        val trendingIds = trending.mapTo(mutableSetOf()) { it.id }
        val trendingRecordings = trending.mapTo(mutableSetOf()) {
            RecordingIdentityResolver.resolve(it).canonicalRecordingId
        }
        val bucket = (nowMs / ROTATION_WINDOW_MS) + spin * 31L
        val shuffled = candidates
            .distinctBy { it.id }
            .filter { song ->
                song.id !in trendingIds &&
                    RecordingIdentityResolver.resolve(song).canonicalRecordingId !in trendingRecordings
            }
            .shuffled(Random(bucket))

        val byArtist = linkedMapOf<String, ArrayDeque<Song>>()
        for (song in shuffled) {
            val key = song.artist.trim().lowercase(Locale.ROOT)
            byArtist.getOrPut(key) { ArrayDeque() }.addLast(song)
        }
        val diversified = mutableListOf<Song>()
        while (diversified.size < limit && byArtist.values.any { it.isNotEmpty() }) {
            for (queue in byArtist.values) {
                if (diversified.size >= limit) break
                if (queue.isNotEmpty()) diversified += queue.removeFirst()
            }
        }
        return diversified
    }
}

/**
 * Genre hub rebuilt from scratch around grapedjuice/ytm-rs:
 * - Parallel live `YtmRsSearch.searchAll(trendingSeed)` + matching `YtmRsBrowse.moodPage(params)`
 * - Zero slow multi-stage NewPipe waterfall or dropped songs
 * - In-memory 5-min cache for instant back/revisit navigation
 */
class GenreViewModel : ViewModel() {

    private companion object {
        private const val CACHE_TTL_MS = 5 * 60 * 1000L
        private val hubCache = com.velvet.app.data.BoundedCache<String, GenreHubContent>(32)
    }

    private val _uiState = MutableStateFlow(GenreUiState())
    val uiState: StateFlow<GenreUiState> = _uiState.asStateFlow()

    private var loadedName: String? = null
    private var loadJob: kotlinx.coroutines.Job? = null

    fun load(name: String, force: Boolean = false) {
        val clean = name.trim()
        if (!force && loadedName == clean && _uiState.value.content != null) return
        loadedName = clean

        val langState = LanguageLocaleConfig.fromSelectedLanguages(
            runCatching { VelvetApp.library.data.value.musicLanguages }.getOrDefault(emptyList()),
        )
        val spec = GenreRotationStrategy.resolveSpec(clean, langState)
        val cacheKey = "${spec.id}|${langState.key}"
        val cached = hubCache[cacheKey]
        if (!force && cached != null && (System.currentTimeMillis() - cached.loadedAtMs) in 0L..CACHE_TTL_MS) {
            _uiState.value = GenreUiState(
                genreName = clean,
                spec = spec,
                languageSummary = langState.summaryLabel,
                isLoading = false,
                content = cached,
            )
            return
        }

        _uiState.value = GenreUiState(
            genreName = clean,
            spec = spec,
            languageSummary = langState.summaryLabel,
            isLoading = cached == null,
            isRefreshing = cached != null,
            content = cached,
        )

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                val (searchRes, moodShelves) = coroutineScope {
                    val searchJob = async {
                        runCatching { YtmRsSearch.searchAll(spec.trendingSeed) }.getOrNull()
                    }
                    val moodJob = async {
                        runCatching {
                            val groups = YtmRsBrowse.moods()
                            val tokens = spec.title.lowercase(Locale.ROOT)
                                .split(Regex("""[^a-z0-9]+"""))
                                .filter { it.length >= 3 }
                            val match = groups.flatMap { it.moods }.firstOrNull { mood ->
                                val mt = mood.title.lowercase(Locale.ROOT)
                                mt == spec.title.lowercase(Locale.ROOT) || tokens.any { mt.contains(it) }
                            }
                            if (match != null) {
                                YtmRsBrowse.moodPage(match.params)?.shelves.orEmpty()
                            } else {
                                emptyList()
                            }
                        }.getOrDefault(emptyList())
                    }
                    searchJob.await() to moodJob.await()
                }

                val songs = searchRes?.tracks.orEmpty()
                val trending = songs.take(8)
                val more = songs.drop(8)
                val albums = searchRes?.albums.orEmpty().mapNotNull { (it.target as? YtmRsTarget.AlbumTarget)?.album }
                val playlists = (searchRes?.playlists.orEmpty() + searchRes?.community.orEmpty())
                    .mapNotNull { (it.target as? YtmRsTarget.PlaylistTarget)?.playlist }
                    .distinctBy { it.url }
                val artists = searchRes?.artists.orEmpty()

                val built = GenreHubContent(
                    spec = spec,
                    languageState = langState,
                    trendingTracks = trending,
                    latestAlbums = albums,
                    curatedPlaylists = playlists,
                    artists = artists,
                    moodShelves = moodShelves,
                    moreTracks = more,
                    loadedAtMs = System.currentTimeMillis(),
                )
                if (!built.isEmpty) {
                    hubCache[cacheKey] = built
                }
                _uiState.value = GenreUiState(
                    genreName = clean,
                    spec = spec,
                    languageSummary = langState.summaryLabel,
                    isLoading = false,
                    isRefreshing = false,
                    content = built,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isRefreshing = false,
                    error = e.message ?: "Couldn't load $clean",
                )
            }
        }
    }
}

private fun formatGenrePlays(count: Long): String = when {
    count >= 1_000_000_000L -> String.format(Locale.US, "%.1fB plays", count / 1_000_000_000.0).replace(".0B", "B")
    count >= 1_000_000L -> String.format(Locale.US, "%.1fM plays", count / 1_000_000.0).replace(".0M", "M")
    count >= 1_000L -> String.format(Locale.US, "%.0fK plays", count / 1_000.0)
    else -> ""
}

@Composable
fun GenreScreen(name: String, onBack: () -> Unit) {
    val vm: GenreViewModel = viewModel(key = "genre-ytmrs-$name")
    val libData by VelvetApp.library.data.collectAsStateWithLifecycle()
    val musicLanguages = libData.musicLanguages
    LaunchedEffect(name, musicLanguages) { vm.load(name, force = false) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    val langState = LanguageLocaleConfig.fromSelectedLanguages(musicLanguages)
    val spec = state.spec ?: GenreRotationStrategy.resolveSpec(name, langState)
    val content = state.content
    val primaryColor = Color(spec.primaryColorArgb)
    val secondaryColor = Color(spec.secondaryColorArgb)
    val allSongs = remember(content) {
        (content?.trendingTracks.orEmpty() + content?.moreTracks.orEmpty()).distinctBy { it.id }
    }
    val sessionId = "genre:${spec.id}"
    val playbackContext = remember(spec.id, spec.title) {
        PlaybackContext(id = sessionId, type = RecentType.REMOTE_PLAYLIST, title = spec.title, subtitle = "Genre", artworkUrl = null)
    }

    fun openCard(card: YtmRsCard, shelfSongs: List<Song> = emptyList()) {
        when (val t = card.target) {
            is YtmRsTarget.SongTarget -> {
                if (!com.velvet.app.data.isValidVideoId(t.song.id)) return
                val pool = when {
                    shelfSongs.size > 1 -> shelfSongs
                    allSongs.size > 1 -> allSongs
                    else -> listOf(t.song)
                }.distinctBy { it.id }
                val idx = pool.indexOfFirst { it.id == t.song.id }.coerceAtLeast(0)
                PlayerConnection.play(
                    songs = pool,
                    startIndex = idx,
                    radio = pool.size <= 1,
                    playlistId = sessionId,
                    context = playbackContext,
                )
            }
            is YtmRsTarget.AlbumTarget -> nav.open(Route.Album(t.album))
            is YtmRsTarget.PlaylistTarget -> nav.open(Route.Album(t.playlist))
            is YtmRsTarget.ArtistTarget -> nav.open(Route.Artist(t.artist))
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(velvetColors.background)
            .clipToBounds(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        // 1. Clean Top Bar
        item(key = "genre_topbar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(velvetColors.surface)
                        .border(1.dp, velvetColors.glassBorder, CircleShape)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = velvetColors.text, modifier = Modifier.size(20.dp))
                }
                Text(
                    text = spec.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = velvetColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )
                if (state.languageSummary.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(velvetColors.surface)
                            .border(1.dp, velvetColors.glassBorder, CircleShape)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(state.languageSummary, style = MaterialTheme.typography.labelSmall, color = velvetColors.accentText, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // 2. Rich Gradient Hero Card
        item(key = "genre_hero") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Brush.linearGradient(listOf(primaryColor, secondaryColor)))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(22.dp))
                    .padding(20.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.24f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("YouTube Music", style = MaterialTheme.typography.labelSmall, color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.22f))
                                .clickable { vm.load(name, force = true) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                    Text(
                        text = spec.title,
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold, fontSize = 30.sp),
                        color = Color.White,
                    )
                    Text(
                        text = spec.subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.88f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = CircleShape,
                            color = Color.White,
                            enabled = allSongs.isNotEmpty(),
                            onClick = { PlayerConnection.play(allSongs, 0, playlistId = sessionId, context = playbackContext) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Default.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                Text("Play", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = Color.Black)
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.28f),
                            enabled = allSongs.isNotEmpty(),
                            onClick = { PlayerConnection.shufflePlayOrToggle(sessionId, allSongs, playbackContext) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(AppIcons.Shuffle, null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Text("Shuffle", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = Color.White)
                            }
                        }
                    }
                }
            }
        }

        when {
            state.isLoading -> item(key = "genre_shimmer") { GenreHubShimmer() }
            state.error != null && content == null -> item(key = "genre_err") {
                ErrorBox(state.error ?: "Couldn't load $name") { vm.load(name, force = true) }
            }
            content == null || content.isEmpty -> item(key = "genre_empty") {
                EmptyHint("No results found for \"${spec.title}\". Tap refresh to try again.")
            }
            else -> {
                // 3. Trending Songs
                if (content.trendingTracks.isNotEmpty()) {
                    item(key = "g_songs_hdr") {
                        Text(
                            text = "Trending songs",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = velvetColors.text,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp),
                        )
                    }
                    itemsIndexed(content.trendingTracks, key = { idx, s -> "gt_${s.id}_$idx" }) { idx, song ->
                        val plays = remember(song.viewCount) {
                            if (song.viewCount > 0) formatGenrePlays(song.viewCount) else ""
                        }
                        val shown = remember(song, plays) {
                            if (plays.isNotBlank() && song.artist.isNotBlank()) song.copy(artist = "${song.artist} • $plays") else song
                        }
                        SongRow(
                            song = shown,
                            sourceHint = null,
                            artistSubtitleClickable = false,
                            onClick = { PlayerConnection.play(allSongs, idx, playlistId = sessionId, context = playbackContext) },
                        )
                    }
                }

                // 4. Live YouTube Music category shelves (if matched)
                content.moodShelves.forEachIndexed { sIdx, shelf ->
                    if (shelf.title.isNotBlank()) {
                        item(key = "g_ms_hdr_$sIdx") {
                            Text(
                                text = shelf.title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = velvetColors.text,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp),
                            )
                        }
                    }
                    item(key = "g_ms_row_$sIdx") {
                        val uniqueShelfCards = remember(shelf.cards) { shelf.cards.distinctBy { it.stableKey } }
                        val shelfSongs = remember(uniqueShelfCards) {
                            uniqueShelfCards
                                .mapNotNull { (it.target as? YtmRsTarget.SongTarget)?.song }
                                .filter { com.velvet.app.data.isValidVideoId(it.id) }
                                .distinctBy { it.id }
                        }
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().clipToBounds(),
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(uniqueShelfCards, key = { "gms_${sIdx}_${it.stableKey}" }) { card ->
                                when (val t = card.target) {
                                    is YtmRsTarget.AlbumTarget -> AlbumCard(album = t.album, size = 150.dp) { openCard(card, shelfSongs) }
                                    is YtmRsTarget.PlaylistTarget -> AlbumCard(album = t.playlist, size = 150.dp) { openCard(card, shelfSongs) }
                                    is YtmRsTarget.SongTarget -> AlbumCard(
                                        album = AlbumRef(
                                            url = t.song.id,
                                            title = t.song.title,
                                            subtitle = t.song.artist.ifBlank { card.subtitle },
                                            thumb = t.song.thumb ?: card.thumb,
                                            isAlbum = false,
                                        ),
                                        size = 156.dp,
                                    ) { openCard(card, shelfSongs) }
                                    is YtmRsTarget.ArtistTarget -> ArtistCircle(artist = t.artist, size = 124.dp) { openCard(card, shelfSongs) }
                                }
                            }
                        }
                    }
                }

                // 5. Albums
                if (content.latestAlbums.isNotEmpty()) {
                    item(key = "g_alb_hdr") {
                        Text(
                            text = "Albums",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = velvetColors.text,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp),
                        )
                    }
                    item(key = "g_alb_row") {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().clipToBounds(),
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(content.latestAlbums.distinctBy { it.url }, key = { "ga_${it.url}" }) { album ->
                                AlbumCard(album = album, size = 150.dp) { nav.open(Route.Album(album)) }
                            }
                        }
                    }
                }

                // 6. Playlists
                if (content.curatedPlaylists.isNotEmpty()) {
                    item(key = "g_pl_hdr") {
                        Text(
                            text = "Featured playlists",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = velvetColors.text,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp),
                        )
                    }
                    item(key = "g_pl_row") {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().clipToBounds(),
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(content.curatedPlaylists.distinctBy { it.url }, key = { "gp_${it.url}" }) { pl ->
                                AlbumCard(album = pl, size = 150.dp) { nav.open(Route.Album(pl)) }
                            }
                        }
                    }
                }

                // 7. Artists
                if (content.artists.isNotEmpty()) {
                    item(key = "g_art_hdr") {
                        Text(
                            text = "Top artists",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = velvetColors.text,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp),
                        )
                    }
                    item(key = "g_art_row") {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().clipToBounds(),
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            items(content.artists.distinctBy { it.stableKey }, key = { "gart_${it.stableKey}" }) { card ->
                                val artist = (card.target as? YtmRsTarget.ArtistTarget)?.artist ?: return@items
                                ArtistCircle(artist = artist) { openCard(card) }
                            }
                        }
                    }
                }

                // 8. More songs
                if (content.moreTracks.isNotEmpty()) {
                    item(key = "g_more_hdr") {
                        Text(
                            text = "More picks",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = velvetColors.text,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 6.dp),
                        )
                    }
                    itemsIndexed(content.moreTracks, key = { idx, s -> "gm_${s.id}_$idx" }) { idx, song ->
                        val plays = remember(song.viewCount) {
                            if (song.viewCount > 0) formatGenrePlays(song.viewCount) else ""
                        }
                        val shown = remember(song, plays) {
                            if (plays.isNotBlank() && song.artist.isNotBlank()) song.copy(artist = "${song.artist} • $plays") else song
                        }
                        SongRow(
                            song = shown,
                            sourceHint = null,
                            artistSubtitleClickable = false,
                            onClick = { PlayerConnection.play(allSongs, content.trendingTracks.size + idx, playlistId = sessionId, context = playbackContext) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun GenreHubShimmer() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.width(150.dp).height(20.dp).clip(RoundedCornerShape(8.dp)).background(velvetColors.surface))
        repeat(5) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(velvetColors.surface))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.width(180.dp).height(14.dp).clip(RoundedCornerShape(6.dp)).background(velvetColors.surface))
                    Box(Modifier.width(110.dp).height(11.dp).clip(RoundedCornerShape(6.dp)).background(velvetColors.surface))
                }
            }
        }
    }
}
