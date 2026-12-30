// Adapted in part from Aeri Mobile (https://github.com/grapedjuice/aeri-mobile)
// Copyright (c) grapedjuice — Licensed under GPL-3.0.
package com.velvet.app.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.velvet.app.data.thumbSized
import com.velvet.app.search.BrowseCard
import com.velvet.app.search.BrowseShelf
import com.velvet.app.ui.captureOriginOnPress
import com.velvet.app.ui.velvetColors

private val MIX_SIZE = 172.dp
private val COVER_SIZE = 144.dp
private val ARTIST_SIZE = 112.dp
private val VIDEO_WIDTH = 247.dp
private val VIDEO_HEIGHT = 139.dp

private val MIX_SHADE = Brush.verticalGradient(
    0.38f to Color.Transparent,
    1f to Color.Black.copy(alpha = 0.74f),
)

/** Visual style inferred dynamically from a shelf's title and content. */
internal enum class ShelfLook {
    Mixes,
    Videos,
    Covers,
}

internal fun BrowseShelf.detectLook(): ShelfLook {
    val t = title.lowercase()
    return when {
        "mix" in t || "made for you" in t || "replay" in t || "radio" in t -> ShelfLook.Mixes
        "video" in t || "live" in t || "performance" in t -> ShelfLook.Videos
        else -> ShelfLook.Covers
    }
}

/**
 * Aeri-style "Mixed for you" wide shelf: 172dp covers with bottom gradient shade and bold title overlay.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AeriMixRow(
    cards: List<BrowseCard>,
    onOpen: (BrowseCard) -> Unit,
    onLongPress: (BrowseCard) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(cards, key = { it.stableKey }) { card ->
            val shape = RoundedCornerShape(20.dp)
            Column(
                modifier = Modifier
                    .width(MIX_SIZE)
                    .captureOriginOnPress(cornerRadiusDp = 20f)
                    .clip(shape)
                    .combinedClickable(
                        onClick = { onOpen(card) },
                        onLongClick = { onLongPress(card) },
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .size(MIX_SIZE)
                        .clip(shape)
                        .background(velvetColors.raised),
                ) {
                    if (!card.thumb.isNullOrBlank()) {
                        AsyncImage(
                            model = thumbSized(card.thumb, 360),
                            contentDescription = card.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(Modifier.fillMaxSize().background(MIX_SHADE))
                    Text(
                        text = card.title,
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.03).em,
                        lineHeight = 1.05.em,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 12.dp, end = 12.dp, bottom = 11.dp),
                    )
                }
                if (card.subtitle.isNotBlank()) {
                    Text(
                        text = card.subtitle,
                        color = velvetColors.muted,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

/**
 * Aeri-style 16:9 music videos / live performances shelf.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AeriVideoRow(
    cards: List<BrowseCard>,
    onOpen: (BrowseCard) -> Unit,
    onLongPress: (BrowseCard) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(cards, key = { it.stableKey }) { card ->
            val shape = RoundedCornerShape(18.dp)
            Column(
                modifier = Modifier
                    .width(VIDEO_WIDTH)
                    .clip(shape)
                    .combinedClickable(
                        onClick = { onOpen(card) },
                        onLongClick = { onLongPress(card) },
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .size(VIDEO_WIDTH, VIDEO_HEIGHT)
                        .clip(shape)
                        .background(velvetColors.raised),
                ) {
                    if (!card.thumb.isNullOrBlank()) {
                        AsyncImage(
                            model = thumbSized(card.thumb, 480),
                            contentDescription = card.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Text(
                    text = card.title,
                    color = velvetColors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (card.subtitle.isNotBlank()) {
                    Text(
                        text = card.subtitle,
                        color = velvetColors.muted,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

/**
 * Aeri-style standard cover row (used for New releases, From the community, Forgotten favorites,
 * From your artists, Hindi Hits, and generic YTM shelves).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AeriCoverRow(
    cards: List<BrowseCard>,
    size: Dp = COVER_SIZE,
    onOpen: (BrowseCard) -> Unit,
    onLongPress: (BrowseCard) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(cards, key = { it.stableKey }) { card ->
            val round = card.round
            val cardSize = if (round) ARTIST_SIZE else size
            val shape = if (round) CircleShape else RoundedCornerShape(16.dp)
            Column(
                modifier = Modifier
                    .width(cardSize)
                    .captureOriginOnPress(cornerRadiusDp = if (round) 56f else 16f)
                    .clip(RoundedCornerShape(16.dp))
                    .combinedClickable(
                        onClick = { onOpen(card) },
                        onLongClick = { onLongPress(card) },
                    ),
                horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start,
            ) {
                Box(
                    modifier = Modifier
                        .size(cardSize)
                        .clip(shape)
                        .background(velvetColors.raised),
                ) {
                    if (!card.thumb.isNullOrBlank()) {
                        AsyncImage(
                            model = thumbSized(card.thumb, 320),
                            contentDescription = card.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Text(
                    text = card.title,
                    color = velvetColors.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (card.subtitle.isNotBlank() && !round) {
                    Text(
                        text = card.subtitle,
                        color = velvetColors.muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}
