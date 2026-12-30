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
 * Screenshot-style numbered vertical rows (`1 / 2 / 3 ...`) for Home Trending Now.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TrendingNumberedRows(
    songs: List<Song>,
    expanded: Boolean,
    onPlay: (Int) -> Unit,
) {
    val openMenu = LocalSongMenu.current
    val visible = if (expanded) songs.take(HOME_SHELF_LIMIT) else songs.take(3)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        visible.forEachIndexed { index, song ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .combinedClickable(
                        onClick = { onPlay(index) },
                        onLongClick = { openMenu(SongMenuRequest(song)) },
                    )
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                    ),
                    color = velvetColors.text,
                    modifier = Modifier.width(24.dp),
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
                IconButton(onClick = { openMenu(SongMenuRequest(song)) }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More", tint = velvetColors.muted)
                }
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
