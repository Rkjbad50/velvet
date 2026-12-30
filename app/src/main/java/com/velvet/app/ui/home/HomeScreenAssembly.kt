// Adapted in part from Aeri Mobile (https://github.com/grapedjuice/aeri-mobile)
// Copyright (c) grapedjuice — Licensed under GPL-3.0.
package com.velvet.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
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
    val speedDialSongs: List<Song>,
    val homeVisitRequestId: String,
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
