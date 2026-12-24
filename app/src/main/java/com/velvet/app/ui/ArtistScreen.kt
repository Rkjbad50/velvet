package com.velvet.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.velvet.app.VelvetApp
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.PlaybackContext
import com.velvet.app.data.RecentType
import com.velvet.app.data.Song
import com.velvet.app.data.YouTube
import com.velvet.app.data.formatCount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class ArtistViewModel : ViewModel() {
    var page by mutableStateOf<YouTube.ArtistPage?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var loadedUrl: String? = null

    fun load(artist: ArtistRef, force: Boolean = false) {
        if (!force && loadedUrl == artist.url) return
        loadedUrl = artist.url
        error = null
        viewModelScope.launch {
            try {
                page = YouTube.artistPage(artist.url, artist.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Couldn't load artist"
            }
        }
    }
}

internal fun artistPopularCount(expanded: Boolean): Int = if (expanded) 10 else 5

internal fun artistReleaseCount(expanded: Boolean): Int = if (expanded) Int.MAX_VALUE else 6

internal fun artistFeaturingSongs(page: YouTube.ArtistPage): List<Song> =
    page.popular.filter { it.artistCredits.size > 1 }.take(8)

@Composable
fun ArtistScreen(artist: ArtistRef, onBack: () -> Unit) {
    val vm: ArtistViewModel = viewModel(key = "artist-" + artist.url)
    LaunchedEffect(artist.url) { vm.load(artist) }
    val nav = LocalNav.current
    val library = VelvetApp.library
    val data by library.data.collectAsStateWithLifecycle()
    val page = vm.page
    val info = page?.artist ?: artist
    val following = data.artists.any { it.url == artist.url }
    val tint = rememberArtColor(info.thumb)
    var popularExpanded by remember(artist.url) { mutableStateOf(false) }
    var releasesExpanded by remember(artist.url) { mutableStateOf(false) }

    val popular = page?.popular.orEmpty()
    val playbackContext = PlaybackContext(
        id = artist.url,
        type = RecentType.ARTIST,
        title = info.name,
        subtitle = "Artist",
        artworkUrl = info.thumb,
    )
    val artistSessionId = "artist:${artist.url}"
    val isPlayingArtist = PlayerConnection.isPlaylistSessionPlaying(artistSessionId)
    val isShuffledArtist = PlayerConnection.isPlaylistSessionActive(artistSessionId) && PlayerConnection.shuffle

    BackPage(onBack) {
        item(key = "artist_hero") {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(340.dp),
            ) {
                page?.banner?.let { banner ->
                    AsyncImage(
                        model = banner,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, velvetColors.background))),
                )
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .size(320.dp)
                        .background(Brush.radialGradient(listOf(tint.copy(alpha = 0.16f), Color.Transparent))),
                )
                Column(
                    Modifier.align(Alignment.BottomCenter),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .size(176.dp)
                            .clip(CircleShape)
                            .background(velvetColors.accent)
                            .padding(4.dp),
                    ) {
                        Artwork(info.thumb, 168.dp, corner = 84.dp, placeholder = Icons.Default.Person)
                    }
                    Text(
                        info.name,
                        style = MaterialTheme.typography.displaySmall,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    if (info.subscribers > 0) {
                        Text(
                            "${formatCount(info.subscribers)} listeners",
                            style = MaterialTheme.typography.bodyMedium,
                            color = velvetColors.muted,
                        )
                    }
                }
            }
        }

        item(key = "artist_actions") {
            Row(
                Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilterPill(if (following) "Following" else "Follow", selected = following) {
                    library.toggleFollow(info)
                }
                Spacer(Modifier.weight(1f))
                ShuffleActionButton(
                    isShuffled = isShuffledArtist,
                    enabled = popular.isNotEmpty(),
                    size = 48.dp,
                    onClick = { PlayerConnection.shufflePlayOrToggle(artistSessionId, popular, playbackContext) },
                )
                PlayCircle(
                    enabled = popular.isNotEmpty(),
                    icon = if (isPlayingArtist) AppIcons.Pause else AppIcons.Play,
                ) {
                    PlayerConnection.playOrResumePlaylist(artistSessionId, popular, playbackContext)
                }
            }
        }

        when {
            page == null && vm.error != null -> {
                item(key = "artist_error") { ErrorBox(vm.error ?: "") { vm.load(artist, force = true) } }
            }
            page == null -> item(key = "artist_loading") { LoadingBox() }
            else -> {
                val newTrack = page.popular.firstOrNull()
                if (newTrack != null) {
                    item(key = "artist_new_track_header") {
                        SectionTitle("Listen to the new track")
                    }
                    item(key = "artist_new_track") {
                        ArtistFeatureCard(
                            title = "Latest from ${info.name}",
                            subtitle = newTrack.title,
                            artwork = newTrack.thumb,
                            modifier = Modifier.clickable {
                                PlayerConnection.play(page.popular, 0, playlistId = artistSessionId, context = playbackContext)
                            },
                        )
                    }
                }

                if (page.popular.isNotEmpty()) {
                    val shown = page.popular.take(artistPopularCount(popularExpanded))
                    item(key = "artist_popular_header") {
                        SectionTitle(
                            "Popular",
                            action = if (popularExpanded) "See less" else "See all",
                            onAction = { popularExpanded = !popularExpanded },
                        )
                    }
                    itemsIndexed(shown, key = { _, s -> "p-" + s.id }) { i, song ->
                        SongRow(
                            song,
                            onClick = {
                                PlayerConnection.play(shown, i, playlistId = artistSessionId, context = playbackContext)
                            },
                            trackNumber = i + 1,
                        )
                    }
                }

                val pickAlbum = page.albums.firstOrNull()
                if (pickAlbum != null) {
                    item(key = "artist_pick_header") { SectionTitle("Artist Pick") }
                    item(key = "artist_pick") {
                        ArtistFeatureCard(
                            title = "Posted by ${info.name}",
                            subtitle = pickAlbum.title,
                            artwork = pickAlbum.thumb,
                            badge = "Single",
                            modifier = Modifier.clickable { nav.open(Route.Album(pickAlbum)) },
                        )
                    }
                }

                if (page.albums.isNotEmpty()) {
                    item(key = "artist_releases_header") {
                        SectionTitle(
                            "Popular releases",
                            action = if (releasesExpanded) "See less" else "See discography",
                            onAction = { releasesExpanded = !releasesExpanded },
                        )
                    }
                    item(key = "artist_releases_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(
                                page.albums.take(artistReleaseCount(releasesExpanded)),
                                key = { it.url },
                            ) { album ->
                                AlbumCard(album, 150.dp) { nav.open(Route.Album(album)) }
                            }
                        }
                    }
                }

                val featuring = artistFeaturingSongs(page)
                if (featuring.isNotEmpty()) {
                    item(key = "artist_featuring_header") {
                        SectionTitle("Featuring ${info.name}")
                    }
                    item(key = "artist_featuring_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            itemsIndexed(featuring, key = { _, s -> "feat-" + s.id }) { index, song ->
                                ArtistMiniSongCard(song) {
                                    PlayerConnection.play(featuring, index, playlistId = artistSessionId, context = playbackContext)
                                }
                            }
                        }
                    }
                }

                val radioTracks = page.popular.take(20)
                if (radioTracks.isNotEmpty()) {
                    item(key = "artist_radio_header") { SectionTitle("RADIO") }
                    item(key = "artist_radio") {
                        ArtistRadioCard(
                            artistName = info.name,
                            onClick = {
                                PlayerConnection.playOrResumePlaylist(
                                    "artist-radio:${artist.url}",
                                    radioTracks,
                                    playbackContext,
                                )
                            },
                        )
                    }
                }

                if (page.related.isNotEmpty()) {
                    item(key = "artist_fans_header") { SectionTitle("Fans also like") }
                    item(key = "artist_fans_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            items(page.related, key = { "fan-" + it.url }) { related ->
                                ArtistCircle(artist = related) { nav.open(Route.Artist(related)) }
                            }
                        }
                    }
                }

                if (popular.isEmpty() && page.albums.isEmpty() && page.videos.isEmpty() && page.related.isEmpty()) {
                    item(key = "artist_empty") {
                        EmptyHint("YouTube didn't return anything for this artist.")
                    }
                }

                item(key = "artist_end") { Spacer(Modifier.height(32.dp)) }
            }
        }
    }
}

@Composable
private fun ArtistFeatureCard(
    title: String,
    subtitle: String,
    artwork: String?,
    modifier: Modifier = Modifier,
    badge: String? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(velvetColors.surface)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(artwork, 72.dp, corner = 10.dp)
        Column(Modifier.padding(horizontal = 14.dp).weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = velvetColors.accentText)
            Text(
                subtitle,
                style = MaterialTheme.typography.titleMedium,
                color = velvetColors.text,
                maxLines = 2,
            )
            if (badge != null) {
                Text(badge, style = MaterialTheme.typography.bodySmall, color = velvetColors.muted)
            }
        }
    }
}

@Composable
private fun ArtistMiniSongCard(song: Song, onClick: () -> Unit) {
    Column(
        Modifier
            .width(140.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Artwork(song.thumb, 140.dp, corner = 12.dp)
        Text(
            song.title,
            style = MaterialTheme.typography.bodyMedium,
            color = velvetColors.text,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            song.artist,
            style = MaterialTheme.typography.bodySmall,
            color = velvetColors.muted,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ArtistRadioCard(artistName: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.linearGradient(
                    listOf(velvetColors.accent.copy(alpha = 0.32f), velvetColors.surface),
                ),
            )
            .clickable(onClick = onClick)
            .padding(18.dp),
    ) {
        Text("RADIO", style = MaterialTheme.typography.labelLarge, color = velvetColors.accentText)
        Text(
            "THIS IS ${artistName.uppercase()}",
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = velvetColors.text,
        )
        Text(
            "The essential tracks, all in one playlist.",
            style = MaterialTheme.typography.bodyMedium,
            color = velvetColors.muted,
        )
    }
}
