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
import com.velvet.app.data.AlbumRef
import com.velvet.app.data.PlaybackContext
import com.velvet.app.data.RecentType
import com.velvet.app.data.Song
import com.velvet.app.data.isValidVideoId
import com.velvet.app.search.YtmRsBrowse
import com.velvet.app.search.YtmRsCard
import com.velvet.app.search.YtmRsMoodPage
import com.velvet.app.search.YtmRsTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

@Immutable
data class MoodCategoryUiState(
    val title: String = "",
    val params: String = "",
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val page: YtmRsMoodPage? = null,
    val error: String? = null,
)

/**
 * Dedicated ViewModel for Moods & Moments / Genres category pages.
 * Rebuilt cleanly around YtmRsBrowse with safe retry, cancellation handling,
 * and zero dead inline/bottom-sheet state shared with SearchScreen.
 */
class MoodCategoryViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(MoodCategoryUiState())
    val uiState: StateFlow<MoodCategoryUiState> = _uiState.asStateFlow()

    private var loadedParams: String? = null
    private var loadJob: Job? = null

    fun load(title: String, params: String, force: Boolean = false) {
        val cleanParams = params.trim()
        val cleanTitle = title.trim().ifBlank { "Discover" }
        if (cleanParams.isBlank()) {
            _uiState.value = MoodCategoryUiState(
                title = cleanTitle,
                params = cleanParams,
                isLoading = false,
                error = "Invalid category link.",
            )
            return
        }
        if (!force && loadedParams == cleanParams && _uiState.value.page != null) return
        loadedParams = cleanParams

        val previous = _uiState.value.page.takeIf { _uiState.value.params == cleanParams }
        _uiState.value = MoodCategoryUiState(
            title = cleanTitle,
            params = cleanParams,
            isLoading = previous == null,
            isRefreshing = previous != null,
            page = previous,
        )

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                val result = YtmRsBrowse.moodPage(cleanParams, forceRefresh = force)
                _uiState.value = MoodCategoryUiState(
                    title = result?.title?.ifBlank { cleanTitle } ?: cleanTitle,
                    params = cleanParams,
                    isLoading = false,
                    isRefreshing = false,
                    page = result,
                    error = if (result == null) "Couldn't load \"$cleanTitle\" right now." else null,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isRefreshing = false,
                    error = e.message ?: "Couldn't load \"$cleanTitle\" right now.",
                )
            }
        }
    }
}

private fun moodGradientFor(title: String): Pair<Color, Color> {
    val palettes = listOf(
        Color(0xFF4C1D95) to Color(0xFF7C3AED),
        Color(0xFF0F766E) to Color(0xFF14B8A6),
        Color(0xFF9D174D) to Color(0xFFEC4899),
        Color(0xFF1E3A8A) to Color(0xFF3B82F6),
        Color(0xFF9A3412) to Color(0xFFF97316),
        Color(0xFF3F6212) to Color(0xFF84CC16),
    )
    return palettes[abs(title.lowercase(Locale.ROOT).hashCode()) % palettes.size]
}

private fun formatMoodPlays(count: Long): String = when {
    count >= 1_000_000_000L -> String.format(Locale.US, "%.1fB plays", count / 1_000_000_000.0).replace(".0B", "B")
    count >= 1_000_000L -> String.format(Locale.US, "%.1fM plays", count / 1_000_000.0).replace(".0M", "M")
    count >= 1_000L -> String.format(Locale.US, "%.0fK plays", count / 1_000.0)
    else -> ""
}

/**
 * Full-screen Moods & Moments / Genre Category screen opened via [Route.Mood].
 * Fixes empty-queue music video playback and duplicate Compose key crashes by:
 * 1) Queuing ALL songs/music videos from the tapped shelf (or entire page fallback) with a valid [PlaybackContext].
 * 2) Enabling Song Radio automatically only when literally 1 track exists on the entire page.
 * 3) Deduplicating every LazyRow / LazyColumn key strictly.
 */
@Composable
fun MoodCategoryScreen(title: String, params: String, onBack: () -> Unit) {
    val vm: MoodCategoryViewModel = viewModel(key = "mood-cat-${params.hashCode()}")
    LaunchedEffect(title, params) { vm.load(title, params, force = false) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val nav = LocalNav.current

    val page = state.page
    val resolvedTitle = page?.title?.ifBlank { title } ?: title
    val (primaryColor, secondaryColor) = remember(resolvedTitle) { moodGradientFor(resolvedTitle) }

    val allPageSongs = remember(page) {
        page?.shelves
            .orEmpty()
            .flatMap { shelf -> shelf.cards }
            .mapNotNull { (it.target as? YtmRsTarget.SongTarget)?.song }
            .filter { isValidVideoId(it.id) }
            .distinctBy { it.id }
    }
    val sessionId = remember(params) { "mood:${params.take(48)}" }
    val playbackContext = remember(sessionId, resolvedTitle) {
        PlaybackContext(
            id = sessionId,
            type = RecentType.REMOTE_PLAYLIST,
            title = resolvedTitle,
            subtitle = "Moods & Genres",
            artworkUrl = null,
        )
    }

    fun playSongFromShelf(shelfSongs: List<Song>, tapped: Song) {
        if (!isValidVideoId(tapped.id)) return
        val pool = when {
            shelfSongs.size > 1 -> shelfSongs
            allPageSongs.size > 1 -> allPageSongs
            else -> listOf(tapped)
        }.distinctBy { it.id }
        val startIdx = pool.indexOfFirst { it.id == tapped.id }.coerceAtLeast(0)
        // If only a single track exists on the page, start radio so queue is never dead-empty.
        PlayerConnection.play(
            songs = pool,
            startIndex = startIdx,
            radio = pool.size <= 1,
            playlistId = sessionId,
            context = playbackContext,
        )
    }

    fun openCard(card: YtmRsCard, shelfSongs: List<Song>) {
        when (val t = card.target) {
            is YtmRsTarget.SongTarget -> playSongFromShelf(shelfSongs, t.song)
            is YtmRsTarget.ArtistTarget -> nav.open(Route.Artist(t.artist))
            is YtmRsTarget.AlbumTarget -> nav.open(Route.Album(t.album))
            is YtmRsTarget.PlaylistTarget -> nav.open(Route.Album(t.playlist))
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
        item(key = "mood_topbar") {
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
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = velvetColors.text,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    text = resolvedTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = velvetColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(velvetColors.surface)
                        .border(1.dp, velvetColors.glassBorder, CircleShape)
                        .clickable { vm.load(title, params, force = true) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = "Refresh",
                        tint = velvetColors.text,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // 2. Gradient Hero Card
        item(key = "mood_hero") {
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
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.24f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "YouTube Music",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = resolvedTitle,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 28.sp,
                        ),
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (allPageSongs.isNotEmpty()) {
                            "${allPageSongs.size} playable tracks & curated shelves"
                        } else {
                            "Curated playlists, albums & music picks"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.88f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (allPageSongs.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(
                                shape = CircleShape,
                                color = Color.White,
                                onClick = {
                                    PlayerConnection.play(
                                        songs = allPageSongs,
                                        startIndex = 0,
                                        radio = allPageSongs.size <= 1,
                                        playlistId = sessionId,
                                        context = playbackContext,
                                    )
                                },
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
                                onClick = {
                                    PlayerConnection.shufflePlayOrToggle(sessionId, allPageSongs, playbackContext)
                                },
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
        }

        when {
            state.isLoading -> item(key = "mood_shimmer") { GenreHubShimmer() }
            state.error != null && page == null -> item(key = "mood_err") {
                ErrorBox(state.error ?: "Couldn't load \"$resolvedTitle\" right now.") {
                    vm.load(title, params, force = true)
                }
            }
            page == null || page.shelves.isEmpty() -> item(key = "mood_empty") {
                EmptyHint("No playlists or tracks found for \"$resolvedTitle\". Tap refresh to try again.")
            }
            else -> page.shelves.forEachIndexed { shelfIdx, shelf ->
                val uniqueCards = shelf.cards.distinctBy { it.stableKey }
                if (uniqueCards.isEmpty()) return@forEachIndexed
                val shelfSongs = uniqueCards
                    .mapNotNull { (it.target as? YtmRsTarget.SongTarget)?.song }
                    .filter { isValidVideoId(it.id) }
                    .distinctBy { it.id }
                val isPureSongShelf = uniqueCards.all { it.target is YtmRsTarget.SongTarget }

                if (shelf.title.isNotBlank()) {
                    item(key = "mood_sh_hdr_$shelfIdx") {
                        Text(
                            text = shelf.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = velvetColors.text,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
                        )
                    }
                }

                if (isPureSongShelf && shelfSongs.size >= 4) {
                    itemsIndexed(shelfSongs.take(16), key = { idx, s -> "mood_s_${shelfIdx}_${s.id}_$idx" }) { _, song ->
                        val plays = remember(song.viewCount) {
                            if (song.viewCount > 0) formatMoodPlays(song.viewCount) else ""
                        }
                        val shown = remember(song, plays) {
                            if (plays.isNotBlank() && song.artist.isNotBlank()) {
                                song.copy(artist = "${song.artist} • $plays")
                            } else {
                                song
                            }
                        }
                        SongRow(
                            song = shown,
                            sourceHint = null,
                            artistSubtitleClickable = false,
                            onClick = { playSongFromShelf(shelfSongs, song) },
                        )
                    }
                } else {
                    item(key = "mood_sh_row_$shelfIdx") {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().clipToBounds(),
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(uniqueCards, key = { "mc_${shelfIdx}_${it.stableKey}" }) { card ->
                                when (val t = card.target) {
                                    is YtmRsTarget.AlbumTarget -> AlbumCard(album = t.album, size = 150.dp) {
                                        openCard(card, shelfSongs)
                                    }
                                    is YtmRsTarget.PlaylistTarget -> AlbumCard(album = t.playlist, size = 150.dp) {
                                        openCard(card, shelfSongs)
                                    }
                                    is YtmRsTarget.SongTarget -> AlbumCard(
                                        album = AlbumRef(
                                            url = t.song.id,
                                            title = t.song.title,
                                            subtitle = t.song.artist.ifBlank { card.subtitle },
                                            thumb = t.song.thumb ?: card.thumb,
                                            isAlbum = false,
                                        ),
                                        size = 160.dp,
                                    ) { openCard(card, shelfSongs) }
                                    is YtmRsTarget.ArtistTarget -> ArtistCircle(artist = t.artist, size = 128.dp) {
                                        openCard(card, shelfSongs)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
