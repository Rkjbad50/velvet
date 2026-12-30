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
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.velvet.app.VelvetApp
import com.velvet.app.data.AlbumRef
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.PlaybackContext
import com.velvet.app.data.RecentType
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.data.formatCount
import com.velvet.app.search.BrowseArtistPage
import com.velvet.app.search.VelvetBrowse
import com.velvet.app.search.BrowseCard
import com.velvet.app.search.BrowseShelf
import com.velvet.app.search.BrowseTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

class ArtistViewModel : ViewModel() {
    var page by mutableStateOf<BrowseArtistPage?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    private var loadedUrl: String? = null

    fun load(artist: ArtistRef, force: Boolean = false) {
        if (!force && loadedUrl == artist.url && (page != null || error == null)) return
        loadedUrl = artist.url
        error = null
        loading = true
        viewModelScope.launch {
            try {
                // Primary: InnerTube WEB_REMIX artist page
                val ytm = runCatching { VelvetBrowse.artist(artist.url, forceRefresh = force) }.getOrNull()
                if (ytm != null) {
                    page = ytm
                } else {
                    // Graceful fallback to NewPipe channel page
                    val np = YouTube.artistPage(artist.url, artist.name)
                    page = BrowseArtistPage(
                        id = artist.url,
                        name = np.artist.name.ifBlank { artist.name },
                        banner = np.banner ?: np.artist.thumb ?: artist.thumb,
                        subscribers = np.artist.subscribers.takeIf { it > 0 }?.let { "${formatCount(it)} subscribers" },
                        monthlyAudience = null,
                        description = null,
                        mixPlaylistId = null,
                        topSongs = np.popular,
                        topPlaylistId = null,
                        releaseShelves = if (np.albums.isNotEmpty()) {
                            listOf(
                                BrowseShelf(
                                    title = "Albums & Singles",
                                    cards = np.albums.map {
                                        BrowseCard(it.title, it.subtitle, it.thumb, round = false, target = BrowseTarget.AlbumTarget(it))
                                    },
                                ),
                            )
                        } else emptyList(),
                        videos = np.videos.map {
                            BrowseCard(it.title, it.artist, it.thumb, round = false, target = BrowseTarget.SongTarget(it))
                        },
                        playlists = emptyList(),
                        similar = np.related.map {
                            BrowseCard(it.name, "Artist", it.thumb, round = true, target = BrowseTarget.ArtistTarget(it))
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Couldn't load artist"
            } finally {
                loading = false
            }
        }
    }

    override fun onCleared() {
        com.velvet.app.diagnostics.DiagnosticsLogger.i("EntryStores", "ArtistViewModel cleared")
    }
}

internal fun artistPopularCount(expanded: Boolean): Int = if (expanded) 10 else 5

internal fun artistReleaseCount(expanded: Boolean): Int = if (expanded) Int.MAX_VALUE else 6

internal fun artistFeaturingSongs(page: YouTube.ArtistPage): List<Song> =
    page.popular.filter { it.artistCredits.size > 1 }.take(8)

private fun formatArtistPlays(count: Long): String = when {
    count >= 1_000_000_000L -> String.format(Locale.US, "%.1fB plays", count / 1_000_000_000.0).replace(".0B", "B")
    count >= 1_000_000L -> String.format(Locale.US, "%.1fM plays", count / 1_000_000.0).replace(".0M", "M")
    count >= 1_000L -> String.format(Locale.US, "%.0fK plays", count / 1_000.0)
    else -> ""
}

/**
 * Artist page powered by InnerTube WEB_REMIX:
 * - Cinematic hero banner with smooth multi-stop scrim, bold artist name, subscribers & monthly audience
 * - Clean action row: Play, Shuffle, Radio, Follow heart
 * - Top songs with crisp 2-line play counts + Show all
 * - Live Albums / Singles & EPs, Videos, Featured Playlists, Fans Might Also Like, and About bio
 */
@Composable
fun ArtistScreen(artist: ArtistRef, onBack: () -> Unit) {
    val vm: ArtistViewModel = viewModel(key = "artist-" + artist.url)
    LaunchedEffect(artist.url) { vm.load(artist) }

    val nav = LocalNav.current
    val library = VelvetApp.library
    val data by library.data.collectAsStateWithLifecycle()
    val page = vm.page
    val displayName = page?.name?.ifBlank { artist.name } ?: artist.name
    val bannerUrl = page?.banner ?: artist.thumb
    val following = data.artists.any { it.url == artist.url }
    val accent = velvetColors.accent
    val artColor = rememberArtColor(bannerUrl, fallback = accent)
    val scope = rememberCoroutineScope()
    var radioLoading by remember(artist.url) { mutableStateOf(false) }
    var aboutExpanded by remember(artist.url) { mutableStateOf(false) }

    val topSongs = page?.topSongs.orEmpty()
    val playbackContext = remember(artist.url, displayName, bannerUrl) {
        PlaybackContext(
            id = artist.url,
            type = RecentType.ARTIST,
            title = displayName,
            subtitle = "Artist",
            artworkUrl = bannerUrl,
        )
    }
    val sessionId = "artist:${artist.url}"

    fun openCard(card: BrowseCard) {
        when (val t = card.target) {
            is BrowseTarget.SongTarget -> PlayerConnection.playSimilarSongs(t.song)
            is BrowseTarget.AlbumTarget -> nav.open(Route.Album(t.album))
            is BrowseTarget.PlaylistTarget -> nav.open(Route.Album(t.playlist))
            is BrowseTarget.ArtistTarget -> nav.open(Route.Artist(t.artist))
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(velvetColors.background),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().clipToBounds(),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            // 1. Modern Uniform Artist Hero (zero stretching/pixelation on any aspect ratio)
            item(key = "artist_hero") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0.0f to artColor.copy(alpha = 0.42f),
                                0.55f to artColor.copy(alpha = 0.16f),
                                1.0f to velvetColors.background,
                            ),
                        )
                        .statusBarsPadding()
                        .padding(top = 12.dp, bottom = 12.dp),
                ) {
                    // Crisp uniform portrait + typography (never stretched!)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 24.dp, start = 24.dp, end = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(164.dp)
                                .shadow(20.dp, CircleShape, spotColor = artColor.copy(alpha = 0.55f))
                                .clip(CircleShape)
                                .background(velvetColors.surface)
                                .border(2.5.dp, artColor.copy(alpha = 0.72f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Artwork(
                                url = bannerUrl,
                                size = 164.dp,
                                corner = 82.dp,
                                placeholder = Icons.Default.Person,
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.headlineLarge.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 30.sp,
                                lineHeight = 34.sp,
                            ),
                            color = velvetColors.text,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val metrics = remember(page?.subscribers, page?.monthlyAudience) {
                            listOfNotNull(page?.subscribers, page?.monthlyAudience)
                        }
                        if (metrics.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                metrics.forEach { label ->
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(velvetColors.surface.copy(alpha = 0.85f))
                                            .border(0.8.dp, velvetColors.glassBorder, CircleShape)
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = velvetColors.muted,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Action Pill Row: Play • Shuffle • Radio • Follow
            item(key = "artist_actions") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = accent,
                        enabled = topSongs.isNotEmpty(),
                        onClick = { PlayerConnection.play(topSongs, 0, playlistId = sessionId, context = playbackContext) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Default.PlayArrow, null, tint = velvetColors.onAccent, modifier = Modifier.size(20.dp))
                            Text("Play", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = velvetColors.onAccent)
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = velvetColors.surface,
                        border = androidx.compose.foundation.BorderStroke(1.dp, velvetColors.glassBorder),
                        enabled = topSongs.isNotEmpty(),
                        onClick = { PlayerConnection.shufflePlayOrToggle(sessionId, topSongs, playbackContext) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(AppIcons.Shuffle, null, tint = velvetColors.text, modifier = Modifier.size(16.dp))
                            Text("Shuffle", style = MaterialTheme.typography.labelLarge, color = velvetColors.text)
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = velvetColors.surface,
                        border = androidx.compose.foundation.BorderStroke(1.dp, velvetColors.glassBorder),
                        enabled = topSongs.isNotEmpty() && !radioLoading,
                        onClick = {
                            val seed = topSongs.firstOrNull() ?: return@Surface
                            radioLoading = true
                            scope.launch {
                                try {
                                    val allowedArtists = buildSet {
                                        add(displayName.lowercase(Locale.ROOT).trim())
                                        page?.similar?.forEach { add(it.title.lowercase(Locale.ROOT).trim()) }
                                        topSongs.forEach { add(it.artist.lowercase(Locale.ROOT).trim()) }
                                    }.filter { it.isNotBlank() }.toSet()

                                    val fetched = runCatching {
                                        VelvetBrowse.radio(videoId = seed.id, mixPlaylistId = page?.mixPlaylistId, limit = 30)
                                    }.getOrDefault(emptyList())

                                    // Keep Artist Radio strictly anchored to the artist + YouTube's related artists
                                    // so off-artist trending songs (e.g. Rito Riba in Pawan Singh radio) never hijack it.
                                    val anchored = fetched.filter { song ->
                                        val a = song.artist.lowercase(Locale.ROOT)
                                        allowedArtists.any { allowed -> allowed.length >= 3 && (a.contains(allowed) || allowed.contains(a)) }
                                    }
                                    val finalQueue = when {
                                        anchored.size >= 5 -> anchored
                                        topSongs.size >= 5 -> (topSongs.shuffled() + anchored).distinctBy { it.id }
                                        fetched.isNotEmpty() -> fetched
                                        else -> topSongs
                                    }
                                    if (finalQueue.isNotEmpty()) {
                                        PlayerConnection.play(
                                            finalQueue,
                                            0,
                                            playlistId = "radio:$sessionId",
                                            context = playbackContext.copy(subtitle = "$displayName Radio"),
                                        )
                                    } else {
                                        PlayerConnection.playSimilarSongs(seed)
                                    }
                                } finally {
                                    radioLoading = false
                                }
                            }
                        },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(AppIcons.Sparkles, null, tint = accent, modifier = Modifier.size(16.dp))
                            Text(if (radioLoading) "Loading…" else "Radio", style = MaterialTheme.typography.labelLarge, color = velvetColors.text)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(if (following) accent.copy(alpha = 0.16f) else velvetColors.surface)
                            .border(1.dp, if (following) accent else velvetColors.glassBorder, CircleShape)
                            .clickable {
                                library.toggleFollow(artist.copy(name = displayName, thumb = bannerUrl))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (following) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = if (following) "Unfollow" else "Follow",
                            tint = if (following) accent else velvetColors.text,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            when {
                vm.loading && page == null -> item(key = "artist_loading") { LoadingBox() }
                vm.error != null && page == null -> item(key = "artist_err") {
                    ErrorBox(vm.error ?: "Couldn't load artist") { vm.load(artist, force = true) }
                }
                page != null -> {
                    // 3. Top songs
                    if (topSongs.isNotEmpty()) {
                        item(key = "artist_top_hdr") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 20.dp, end = 12.dp, top = 20.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Top songs", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = velvetColors.text)
                                page.topPlaylistId?.let { pid ->
                                    TextButton(
                                        onClick = {
                                            nav.open(
                                                Route.Album(
                                                    AlbumRef(
                                                        url = "https://music.youtube.com/browse/VL$pid",
                                                        title = "$displayName — Top songs",
                                                        subtitle = displayName,
                                                        thumb = bannerUrl,
                                                        isAlbum = false,
                                                    ),
                                                ),
                                            )
                                        },
                                    ) {
                                        Text("Show all", color = velvetColors.accentText, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                        itemsIndexed(topSongs.take(5), key = { idx, s -> "at_${s.id}_$idx" }) { idx, song ->
                            val plays = remember(song.viewCount) {
                                if (song.viewCount > 0) formatArtistPlays(song.viewCount) else ""
                            }
                            val shown = remember(song, plays) {
                                if (plays.isNotBlank() && song.artist.isNotBlank()) song.copy(artist = "${song.artist} • $plays") else song
                            }
                            SongRow(
                                song = shown,
                                sourceHint = null,
                                artistSubtitleClickable = false,
                                onClick = { PlayerConnection.play(topSongs, idx, playlistId = sessionId, context = playbackContext) },
                            )
                        }
                    }

                    // 4. Albums / Singles & EPs shelves
                    page.releaseShelves.forEachIndexed { sIdx, shelf ->
                        item(key = "rel_hdr_$sIdx") {
                            Text(
                                text = shelf.title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = velvetColors.text,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp),
                            )
                        }
                        item(key = "rel_row_$sIdx") {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth().clipToBounds(),
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(shelf.cards, key = { "rel_${sIdx}_${it.stableKey}" }) { card ->
                                    val album = (card.target as? BrowseTarget.AlbumTarget)?.album ?: return@items
                                    AlbumCard(album = album, size = 150.dp) { openCard(card) }
                                }
                            }
                        }
                    }

                    // 5. Videos
                    if (page.videos.isNotEmpty()) {
                        item(key = "vid_hdr") {
                            Text(
                                text = "Videos",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = velvetColors.text,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp),
                            )
                        }
                        item(key = "vid_row") {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth().clipToBounds(),
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(page.videos, key = { "av_${it.stableKey}" }) { card ->
                                    val song = (card.target as? BrowseTarget.SongTarget)?.song ?: return@items
                                    AlbumCard(
                                        album = AlbumRef(url = song.id, title = song.title, subtitle = card.subtitle, thumb = song.thumb, isAlbum = false),
                                        size = 160.dp,
                                    ) { PlayerConnection.playSimilarSongs(song) }
                                }
                            }
                        }
                    }

                    // 6. Playlists / Featured on
                    if (page.playlists.isNotEmpty()) {
                        item(key = "pl_hdr") {
                            Text(
                                text = "Featured on",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = velvetColors.text,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp),
                            )
                        }
                        item(key = "pl_row") {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth().clipToBounds(),
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(page.playlists, key = { "ap_${it.stableKey}" }) { card ->
                                    val pl = (card.target as? BrowseTarget.PlaylistTarget)?.playlist ?: return@items
                                    AlbumCard(album = pl, size = 150.dp) { openCard(card) }
                                }
                            }
                        }
                    }

                    // 7. Fans might also like
                    if (page.similar.isNotEmpty()) {
                        item(key = "sim_hdr") {
                            Text(
                                text = "Fans might also like",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = velvetColors.text,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp),
                            )
                        }
                        item(key = "sim_row") {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth().clipToBounds(),
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                items(page.similar, key = { "as_${it.stableKey}" }) { card ->
                                    val rel = (card.target as? BrowseTarget.ArtistTarget)?.artist ?: return@items
                                    ArtistCircle(artist = rel) { openCard(card) }
                                }
                            }
                        }
                    }

                    // 8. About bio card
                    val bio = page.description
                    if (!bio.isNullOrBlank()) {
                        item(key = "about_hdr") {
                            Text(
                                text = "About",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = velvetColors.text,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 8.dp),
                            )
                        }
                        item(key = "about_body") {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = velvetColors.surface,
                                border = androidx.compose.foundation.BorderStroke(1.dp, velvetColors.glassBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp)
                                    .clickable { aboutExpanded = !aboutExpanded },
                            ) {
                                Text(
                                    text = bio,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = velvetColors.muted,
                                    maxLines = if (aboutExpanded) Int.MAX_VALUE else 4,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        // Pinned floating Back button stays accessible while scrolling artist page
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(start = 16.dp, top = 12.dp)
                .size(44.dp)
                .clip(CircleShape)
                .background(velvetColors.surface.copy(alpha = 0.78f))
                .border(1.dp, velvetColors.glassBorder, CircleShape)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = velvetColors.text,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
