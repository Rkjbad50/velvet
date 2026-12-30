// Adapted in part from Aeri Mobile (https://github.com/grapedjuice/aeri-mobile)
// Copyright (c) grapedjuice — Licensed under GPL-3.0.
package com.velvet.app.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import com.velvet.app.search.BrowseCard
import com.velvet.app.search.BrowseShelf
import com.velvet.app.search.BrowseTarget
import com.velvet.app.ui.velvetColors

/**
 * Dynamic, zero-hardcode snapshot passed into the Aeri-style HomeScreen section assembler.
 */
@Immutable
internal data class HomeDynamicData(
    val shortcuts: List<HomePlaylistShortcut>,
    val cdSong: Song?,
    val cdQueue: List<Song>,
    val cdFeatured: Boolean,
    val showCdCard: Boolean,
    val quickPlaySongs: List<Song>,
    val speedDialSongs: List<Song>,
    val homeVisitRequestId: String,
    val becauseTitle: String?,
    val becauseSongs: List<Song>,
    val communityCards: List<BrowseCard>,
    val trendingSongs: List<Song>,
    val trendingTitle: String,
    val followedArtists: List<ArtistRef>,
    val mixesShelf: BrowseShelf?,
    val forgottenSongs: List<Song>,
    val fromArtistsCards: List<BrowseCard>,
    val shelves: List<BrowseShelf>,
    val isLoading: Boolean,
    val isMoodFeed: Boolean = false,
)

/** Converts a [Song] into a [BrowseCard] for Aeri cover rows. */
internal fun Song.asBrowseCard(): BrowseCard = BrowseCard(
    title = title,
    subtitle = artist,
    thumb = thumb,
    round = false,
    target = BrowseTarget.SongTarget(this),
)

/**
 * Computes all available [HomePart]s dynamically from [data].
 */
internal fun buildDynamicHomeParts(data: HomeDynamicData): List<HomePart> {
    val shelfEntries = data.shelves.map { shelf ->
        shelf.title to (shelf.cards.firstOrNull()?.thumb.orEmpty())
    }
    return HomeParts.build(
        hasTopPlaylists = data.shortcuts.isNotEmpty(),
        topPlaylistsArt = "",
        showCdCard = data.showCdCard && data.cdSong != null,
        cdArt = data.cdSong?.thumb.orEmpty(),
        hasDial = data.speedDialSongs.isNotEmpty(),
        dialArt = data.speedDialSongs.firstOrNull()?.thumb.orEmpty(),
        hasQuickPlay = data.quickPlaySongs.isNotEmpty(),
        quickPlayArt = data.quickPlaySongs.firstOrNull()?.thumb.orEmpty(),
        becauseTitle = if (data.becauseSongs.isNotEmpty()) data.becauseTitle else null,
        becauseArt = data.becauseSongs.firstOrNull()?.thumb.orEmpty(),
        communityCount = data.communityCards.size,
        communityArt = data.communityCards.firstOrNull()?.thumb.orEmpty(),
        mixesTitle = data.mixesShelf?.title,
        mixesArt = data.mixesShelf?.cards?.firstOrNull()?.thumb.orEmpty(),
        followedCount = data.followedArtists.size,
        followedArt = data.followedArtists.firstOrNull()?.thumb.orEmpty(),
        forgottenCount = data.forgottenSongs.size,
        forgottenArt = data.forgottenSongs.firstOrNull()?.thumb.orEmpty(),
        artistsCount = data.fromArtistsCards.size,
        artistsArt = data.fromArtistsCards.firstOrNull()?.thumb.orEmpty(),
        topSongsCount = data.trendingSongs.size,
        topSongsTitle = data.trendingTitle,
        topSongsArt = data.trendingSongs.firstOrNull()?.thumb.orEmpty(),
        shelfEntries = shelfEntries,
        isMoodFeed = data.isMoodFeed,
    )
}

/**
 * Emits all visible Home sections into a [LazyListScope] in the user's dynamic order.
 */
internal fun LazyListScope.homeDynamicSections(
    data: HomeDynamicData,
    allParts: List<HomePart>,
    setup: HomeSetup,
    onOpenCard: (BrowseCard) -> Unit,
    onLongPressCard: (BrowseCard) -> Unit,
    onOpenArtist: (ArtistRef) -> Unit,
    onOpenTrendingTop20: (List<Song>) -> Unit,
    onPlayTrending: (Int) -> Unit,
    onPlayQuickPlay: (Int) -> Unit,
    onPlayBecause: (Int) -> Unit,
    onOpenNewReleases: (() -> Unit)?,
    onArrange: () -> Unit,
) {
    val visibleParts = HomeParts.shown(allParts, setup)

    if (data.isLoading && visibleParts.isEmpty()) {
        item(key = "home-skeleton") {
            HomeSkeleton(
                showChips = false,
                parts = HomeParts.expected(
                    setup = setup,
                    showCdCard = data.showCdCard,
                    isMoodFeed = data.isMoodFeed,
                    hasOwnHistory = data.forgottenSongs.isNotEmpty(),
                    hasFollowed = data.followedArtists.isNotEmpty(),
                    hasTopSongs = data.trendingSongs.isNotEmpty(),
                ),
            )
        }
        return
    }

    val shelfByKey = HashMap<String, BrowseShelf>()
    val shelfParts = allParts.filter { it.kind == PartKind.Shelf }
    shelfParts.forEachIndexed { idx, part ->
        data.shelves.getOrNull(idx)?.let { shelfByKey[part.key] = it }
    }

    var first = true
    for (part in visibleParts) {
        val topGap = if (first) 6.dp else 18.dp
        first = false

        when (part.kind) {
            PartKind.TopPlaylists -> {
                item(key = "part/${part.key}") {
                    TopPlaylistsGrid(
                        shortcuts = data.shortcuts,
                        modifier = Modifier.padding(top = topGap),
                    )
                }
            }

            PartKind.CdNowPlaying -> {
                val song = data.cdSong ?: continue
                item(key = "part/${part.key}") {
                    CdNowPlayingCard(
                        song = song,
                        queue = data.cdQueue,
                        featured = data.cdFeatured,
                        modifier = Modifier.padding(top = topGap),
                    )
                }
            }

            PartKind.QuickPlay -> {
                item(key = "title/${part.key}") {
                    HomeHeading(
                        title = "Quick play",
                        modifier = Modifier.padding(top = (topGap - HEADING_ROOM).coerceAtLeast(0.dp)),
                        onArrange = onArrange,
                    )
                }
                item(key = "part/${part.key}") {
                    QuickPlayBannerCarousel(
                        songs = data.quickPlaySongs,
                        onPlay = onPlayQuickPlay,
                    )
                }
            }

            PartKind.Dial -> {
                item(key = "title/${part.key}") {
                    HomeHeading(
                        title = part.title,
                        modifier = Modifier.padding(top = (topGap - HEADING_ROOM).coerceAtLeast(0.dp)),
                        onArrange = onArrange,
                    )
                }
                item(key = "part/${part.key}") {
                    SpeedDialPager(
                        songs = data.speedDialSongs,
                        homeVisitRequestId = data.homeVisitRequestId,
                    )
                }
            }

            PartKind.Because -> {
                val title = data.becauseTitle ?: continue
                item(key = "title/${part.key}") {
                    HomeHeading(
                        title = title,
                        modifier = Modifier.padding(top = (topGap - HEADING_ROOM).coerceAtLeast(0.dp)),
                        onArrange = onArrange,
                    )
                }
                item(key = "part/${part.key}") {
                    val cards = data.becauseSongs.take(12)
                    AeriCoverRow(
                        cards = cards.map { it.asBrowseCard() },
                        onOpen = { clicked ->
                            val idx = cards.indexOfFirst { it.id == (clicked.target as? BrowseTarget.SongTarget)?.song?.id }
                            if (idx >= 0) onPlayBecause(idx) else onOpenCard(clicked)
                        },
                        onLongPress = onLongPressCard,
                    )
                }
            }

            PartKind.Community -> {
                item(key = "title/${part.key}") {
                    HomeHeading(
                        title = "Community playlists",
                        modifier = Modifier.padding(top = (topGap - HEADING_ROOM).coerceAtLeast(0.dp)),
                        onArrange = onArrange,
                    )
                }
                item(key = "part/${part.key}") {
                    AeriCoverRow(
                        cards = data.communityCards,
                        onOpen = onOpenCard,
                        onLongPress = onLongPressCard,
                    )
                }
            }

            PartKind.Mixes -> {
                val shelf = data.mixesShelf ?: continue
                item(key = "title/${part.key}") {
                    HomeHeading(
                        title = shelf.title,
                        modifier = Modifier.padding(top = (topGap - HEADING_ROOM).coerceAtLeast(0.dp)),
                        onArrange = onArrange,
                    )
                }
                item(key = "part/${part.key}") {
                    AeriMixRow(
                        cards = shelf.cards,
                        onOpen = onOpenCard,
                        onLongPress = onLongPressCard,
                    )
                }
            }

            PartKind.Followed -> {
                item(key = "title/${part.key}") {
                    HomeHeading(
                        title = part.title,
                        modifier = Modifier.padding(top = (topGap - HEADING_ROOM).coerceAtLeast(0.dp)),
                        onArrange = onArrange,
                    )
                }
                item(key = "part/${part.key}") {
                    FollowedArtistsRow(
                        artists = data.followedArtists,
                        onOpen = onOpenArtist,
                    )
                }
            }

            PartKind.Forgotten -> {
                item(key = "title/${part.key}") {
                    HomeHeading(
                        title = part.title,
                        modifier = Modifier.padding(top = (topGap - HEADING_ROOM).coerceAtLeast(0.dp)),
                        onArrange = onArrange,
                    )
                }
                item(key = "part/${part.key}") {
                    AeriCoverRow(
                        cards = data.forgottenSongs.take(20).map { it.asBrowseCard() },
                        onOpen = onOpenCard,
                        onLongPress = onLongPressCard,
                    )
                }
            }

            PartKind.Artists -> {
                item(key = "title/${part.key}") {
                    HomeHeading(
                        title = part.title,
                        modifier = Modifier.padding(top = (topGap - HEADING_ROOM).coerceAtLeast(0.dp)),
                        onArrange = onArrange,
                    )
                }
                item(key = "part/${part.key}") {
                    AeriCoverRow(
                        cards = data.fromArtistsCards,
                        onOpen = onOpenCard,
                        onLongPress = onLongPressCard,
                    )
                }
            }

            PartKind.TopSongs -> {
                item(key = "title/${part.key}") {
                    HomeHeading(
                        title = part.title,
                        modifier = Modifier.padding(top = (topGap - HEADING_ROOM).coerceAtLeast(0.dp)),
                        side = if (data.trendingSongs.size > 3) "Top 20" else null,
                        onArrange = onArrange,
                        onOpen = if (data.trendingSongs.size > 3) {
                            { onOpenTrendingTop20(data.trendingSongs) }
                        } else {
                            null
                        },
                    )
                }
                item(key = "part/${part.key}") {
                    TrendingPreviewRows(
                        songs = data.trendingSongs,
                        onPlay = onPlayTrending,
                    )
                }
            }

            PartKind.Shelf -> {
                val shelf = shelfByKey[part.key] ?: continue
                val isNewReleases = shelf.title.equals("New releases", ignoreCase = true)
                item(key = "title/${part.key}") {
                    HomeHeading(
                        title = shelf.title,
                        modifier = Modifier.padding(top = (topGap - HEADING_ROOM).coerceAtLeast(0.dp)),
                        onArrange = onArrange,
                        onOpen = if (isNewReleases && onOpenNewReleases != null) onOpenNewReleases else null,
                    )
                }
                item(key = "part/${part.key}") {
                    when (shelf.detectLook()) {
                        ShelfLook.Mixes -> AeriMixRow(shelf.cards, onOpenCard, onLongPressCard)
                        ShelfLook.Videos -> AeriVideoRow(shelf.cards, onOpenCard, onLongPressCard)
                        ShelfLook.Covers -> AeriCoverRow(shelf.cards, onOpen = onOpenCard, onLongPress = onLongPressCard)
                    }
                }
            }
        }
    }

    if (allParts.isNotEmpty()) {
        item(key = "home-arrange-footer") {
            Spacer(Modifier.height(10.dp))
            ArrangeHomePill(onClick = onArrange)
        }
    }
}

@Composable
private fun ArrangeHomePill(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 18.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(velvetColors.raised)
                .clickable(onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Arrange Home",
                color = velvetColors.text,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * Mature fixed-height horizontal banner carousel for Home "Quick play" (capped at 10).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickPlayBannerCarousel(
    songs: List<Song>,
    onPlay: (Int) -> Unit,
) {
    val openMenu = com.velvet.app.ui.LocalSongMenu.current
    val shown = songs.take(10)
    val cardShape = RoundedCornerShape(16.dp)
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(shown.size, key = { idx -> "qp_banner_${shown[idx].id}" }) { index ->
            val song = shown[index]
            Row(
                modifier = Modifier
                    .width(282.dp)
                    .height(92.dp)
                    .clip(cardShape)
                    .background(velvetColors.surface)
                    .border(1.dp, velvetColors.glassBorder, cardShape)
                    .combinedClickable(
                        onClick = { onPlay(index) },
                        onLongClick = { openMenu(com.velvet.app.ui.SongMenuRequest(song)) },
                    )
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                com.velvet.app.ui.Artwork(song.thumb, 74.dp, corner = 13.dp)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 6.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = song.title,
                        color = velvetColors.text,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = song.artist,
                        color = velvetColors.muted,
                        fontSize = 12.5.sp,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val album = song.album?.takeIf { it.isNotBlank() && !it.equals(song.title, ignoreCase = true) }
                    if (album != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = album,
                            color = velvetColors.muted.copy(alpha = 0.65f),
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
