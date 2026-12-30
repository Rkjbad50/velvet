package com.velvet.app.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velvet.app.data.AlbumRef
import com.velvet.app.data.Song
import com.velvet.app.search.BrowseCard
import com.velvet.app.search.BrowseTarget

internal const val HOME_SHELF_LIMIT = 10
internal const val TRENDING_TOP_LIMIT = 20

/**
 * Wide banner carousel for Home Quick Picks (capped at [HOME_SHELF_LIMIT]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun QuickPicksBannerCarousel(
    songs: List<Song>,
    onPlay: (Int) -> Unit,
) {
    val openMenu = LocalSongMenu.current
    val shown = songs.take(HOME_SHELF_LIMIT)
    BrowseSection("Quick picks")
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(shown, key = { _, s -> "qp_banner_${s.id}" }) { index, song ->
            Row(
                modifier = Modifier
                    .width(276.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(velvetColors.surface)
                    .border(1.dp, velvetColors.glassBorder, RoundedCornerShape(18.dp))
                    .combinedClickable(
                        onClick = { onPlay(index) },
                        onLongClick = { openMenu(SongMenuRequest(song)) },
                    )
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Artwork(song.thumb, 64.dp, corner = 12.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        song.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = velvetColors.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        song.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = velvetColors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(velvetColors.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = "Play ${song.title}",
                        tint = velvetColors.onAccent,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/**
 * Compact Top 3 numbered preview rows (`1 / 2 / 3`) on Home Trending Now.
 * Full Top 20 opens in [TrendingTop20Overlay] for a clean, uncluttered feed.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TrendingNumberedRows(
    songs: List<Song>,
    onPlay: (Int) -> Unit,
) {
    val openMenu = LocalSongMenu.current
    val visible = songs.take(3)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        visible.forEachIndexed { index, song ->
            TrendingSongRowItem(
                rank = index + 1,
                song = song,
                onClick = { onPlay(index) },
                onMenu = { openMenu(SongMenuRequest(song)) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrendingSongRowItem(
    rank: Int,
    song: Song,
    onClick: () -> Unit,
    onMenu: () -> Unit,
) {
    val isTop3 = rank <= 3
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onMenu)
            .padding(vertical = 6.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "$rank",
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = if (isTop3) FontWeight.ExtraBold else FontWeight.SemiBold,
                fontSize = if (isTop3) 18.sp else 16.sp,
            ),
            color = if (isTop3) velvetColors.accentText else velvetColors.muted,
            modifier = Modifier.width(28.dp),
        )
        Artwork(song.thumb, 52.dp, corner = 10.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = velvetColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = song.artist,
                style = MaterialTheme.typography.bodySmall,
                color = velvetColors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onMenu) {
            Icon(Icons.Default.MoreVert, contentDescription = "More", tint = velvetColors.muted)
        }
    }
}

/**
 * Clean full-screen Top 20 Trending list overlay (keeps Home feed sleek and uncluttered).
 */
@Composable
internal fun TrendingTop20Overlay(
    songs: List<Song>,
    country: String,
    onBack: () -> Unit,
    onPlay: (Int) -> Unit,
) {
    val openMenu = LocalSongMenu.current
    val top20 = songs.take(TRENDING_TOP_LIMIT)
    BackHandler(onBack = onBack)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(velvetColors.background)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = velvetColors.text)
            }
            Text(
                "Trending 20",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = velvetColors.text,
            )
            Text(
                country,
                style = MaterialTheme.typography.labelSmall,
                color = velvetColors.accentText,
                modifier = Modifier
                    .background(velvetColors.accent.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        androidx.compose.foundation.lazy.LazyColumn(
            contentPadding = PaddingValues(start = 18.dp, end = 12.dp, bottom = 120.dp, top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(top20, key = { _, s -> "top20_${s.id}" }) { index, song ->
                TrendingSongRowItem(
                    rank = index + 1,
                    song = song,
                    onClick = { onPlay(index) },
                    onMenu = { openMenu(SongMenuRequest(song)) },
                )
            }
        }
    }
}

/**
 * Full 2-column grid view for Home "New releases" (matching the reference screenshot).
 */
@Composable
internal fun NewReleasesFullGridOverlay(
    cards: List<BrowseCard>,
    onBack: () -> Unit,
    onOpenAlbum: (AlbumRef) -> Unit,
) {
    BackHandler(onBack = onBack)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(velvetColors.background)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = velvetColors.text)
            }
            Text(
                "New releases",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = velvetColors.text,
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp, top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(cards.distinctBy { it.stableKey }, key = { "nr_grid_${it.stableKey}" }) { card ->
                val ref = when (val t = card.target) {
                    is BrowseTarget.AlbumTarget -> t.album
                    is BrowseTarget.PlaylistTarget -> t.playlist
                    else -> null
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = ref != null) { ref?.let(onOpenAlbum) },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(velvetColors.surface),
                    ) {
                        Artwork(card.thumb, 180.dp, corner = 14.dp)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        card.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = velvetColors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (card.subtitle.isNotBlank()) {
                        Text(
                            card.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = velvetColors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
