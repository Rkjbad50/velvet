package com.velvet.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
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
 * Compact Top 3 numbered preview rows (`1 / 2 / 3`) on Home Trending Now,
 * modeled strictly after Aeri Mobile's `TopSongs` / `RankRow` (tabular rank, 54dp cover,
 * swipe actions, and more button).
 * Full Top 20 opens in [TrendingTop20Overlay].
 */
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
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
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
    val isLive = PlayerConnection.current?.id == song.id
    SwipeableTrack(song = song) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clip(RoundedCornerShape(12.dp))
                .combinedClickable(onClick = onClick, onLongClick = onMenu)
                .padding(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = rank.toString(),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 20.sp,
                    letterSpacing = (-0.03).em,
                    fontFeatureSettings = "tnum",
                ),
                color = if (isLive || rank <= 3) velvetColors.accentText else velvetColors.muted,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.width(36.dp),
            )
            Spacer(Modifier.width(6.dp))
            Artwork(song.thumb, 54.dp, corner = 12.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                    color = if (isLive) velvetColors.accentText else velvetColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = song.artist,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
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
}

/**
 * Full-screen Top 20 Trending page modeled strictly after Aeri Mobile's `TitledPage` + `ChartsPage`.
 * Root consumes ALL pointer events so taps on the header, title, country chip, or status bar area
 * can NEVER fall through to the underlying Home feed.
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
    val listState = rememberLazyListState()
    val collapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 72
        }
    }

    BackHandler(onBack = onBack)

    // Opaque full-screen container that consumes all stray taps so HomeScreen behind never reacts.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(velvetColors.background)
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 12.dp, end = 8.dp, bottom = 124.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "top20_title") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(top = 56.dp, start = 12.dp, end = 12.dp, bottom = 14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Trending 20",
                            style = MaterialTheme.typography.headlineLarge.copy(
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = (-0.03).em,
                            ),
                            color = velvetColors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (country.isNotBlank()) {
                            Text(
                                text = country,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = velvetColors.accentText,
                                modifier = Modifier
                                    .background(velvetColors.accent.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Top songs right now",
                        style = MaterialTheme.typography.bodySmall,
                        color = velvetColors.muted,
                    )
                }
            }
            itemsIndexed(top20, key = { _, s -> "top20_${s.id}" }) { index, song ->
                TrendingSongRowItem(
                    rank = index + 1,
                    song = song,
                    onClick = { onPlay(index) },
                    onMenu = { openMenu(SongMenuRequest(song)) },
                )
            }
        }

        // Fixed top bar modeled on Aeri Mobile's GlassHeader: solid pointer barrier,
        // back button always reachable, collapsed title fades in once the big title scrolls away.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (collapsed) velvetColors.background.copy(alpha = 0.96f)
                    else velvetColors.background,
                )
                .pointerInput(Unit) { detectTapGestures { } }
                .statusBarsPadding()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = velvetColors.text,
                )
            }
            AnimatedVisibility(
                visible = collapsed,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Trending 20",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = velvetColors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (country.isNotBlank()) {
                        Text(
                            text = country,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = velvetColors.accentText,
                            modifier = Modifier
                                .background(velvetColors.accent.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Full 2-column grid view for Home "New releases" (matching the reference screenshot).
 * Root consumes ALL pointer events so taps on the header never leak through to HomeScreen.
 */
@Composable
internal fun NewReleasesFullGridOverlay(
    cards: List<BrowseCard>,
    onBack: () -> Unit,
    onOpenAlbum: (AlbumRef) -> Unit,
) {
    BackHandler(onBack = onBack)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(velvetColors.background)
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) { detectTapGestures { } }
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
}
