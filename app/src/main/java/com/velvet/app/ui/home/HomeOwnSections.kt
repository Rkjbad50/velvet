// Adapted in part from Aeri Mobile (https://github.com/grapedjuice/aeri-mobile)
// Copyright (c) grapedjuice — Licensed under GPL-3.0.
package com.velvet.app.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import com.velvet.app.data.thumbSized
import com.velvet.app.ui.Artwork
import com.velvet.app.ui.LocalSongMenu
import com.velvet.app.ui.PlayerConnection
import com.velvet.app.ui.SongMenuRequest
import com.velvet.app.ui.SwipeableTrack
import com.velvet.app.ui.velvetColors

/**
 * Circular row of followed / frequently played artists.
 */
@Composable
internal fun FollowedArtistsRow(
    artists: List<ArtistRef>,
    onOpen: (ArtistRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (artists.isEmpty()) return
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(artists, key = { it.url.ifEmpty { it.name } }) { artist ->
            Column(
                modifier = Modifier
                    .width(96.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onOpen(artist) }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(CircleShape)
                        .background(velvetColors.raised),
                ) {
                    if (!artist.thumb.isNullOrBlank()) {
                        AsyncImage(
                            model = thumbSized(artist.thumb, 200),
                            contentDescription = artist.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Text(
                    text = artist.name,
                    color = velvetColors.text,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 7.dp),
                )
            }
        }
    }
}

/**
 * Compact Top 3 numbered preview rows for Trending 20 on Home,
 * modeled strictly after Aeri Mobile's `TopSongs` / `RankRow`.
 */
@Composable
internal fun TrendingPreviewRows(
    songs: List<Song>,
    onPlay: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val openMenu = LocalSongMenu.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        songs.take(3).forEachIndexed { index, song ->
            RankedSongRow(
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
private fun RankedSongRow(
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
                .padding(start = 6.dp, end = 2.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = rank.toString(),
                color = if (isLive || rank <= 3) velvetColors.accentText else velvetColors.muted,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.03).em,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.width(34.dp),
            )
            Spacer(Modifier.width(6.dp))
            Artwork(song.thumb, 54.dp, corner = 12.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = song.title,
                    color = if (isLive) velvetColors.accentText else velvetColors.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = song.artist,
                    color = velvetColors.muted,
                    fontSize = 13.sp,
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
