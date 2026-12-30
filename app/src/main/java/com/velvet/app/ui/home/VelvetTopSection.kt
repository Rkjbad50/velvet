package com.velvet.app.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.compose.AsyncImage
import com.velvet.app.VelvetApp
import com.velvet.app.data.Song
import com.velvet.app.data.thumbSized
import com.velvet.app.recommendation.model.PlaybackAttribution
import com.velvet.app.recommendation.model.RecommendationMode
import com.velvet.app.recommendation.model.RecommendationSurface
import com.velvet.app.ui.AppIcons
import com.velvet.app.ui.GlassSurface
import com.velvet.app.ui.LocalNav
import com.velvet.app.ui.LocalReduceAnimations
import com.velvet.app.ui.LocalSongMenu
import com.velvet.app.ui.PlayerConnection
import com.velvet.app.ui.SongMenuRequest
import com.velvet.app.ui.captureOriginOnPress
import com.velvet.app.ui.prefetchOnTouch
import com.velvet.app.ui.rememberArtColor
import com.velvet.app.ui.tapFeedback
import com.velvet.app.ui.velvetColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal const val HOME_SPEED_DIAL_COLUMNS = 3
internal const val HOME_SPEED_DIAL_PAGE_SIZE = 9
internal const val HOME_SPEED_DIAL_PAGES = 2
internal const val HOME_SPEED_DIAL_TOTAL = HOME_SPEED_DIAL_PAGE_SIZE * HOME_SPEED_DIAL_PAGES

/** One dynamic top-4 playlist shortcut tile. */
internal data class HomePlaylistShortcut(
    val title: String,
    val art: @Composable () -> Unit,
    val open: () -> Unit,
)

/**
 * VELVET preserved: Top 4 dynamic playlists arranged cleanly in a 2×2 grid.
 */
@Composable
internal fun TopPlaylistsGrid(
    shortcuts: List<HomePlaylistShortcut>,
    modifier: Modifier = Modifier,
) {
    if (shortcuts.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        shortcuts.take(4).chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { shortcut ->
                    TopPlaylistTile(shortcut, Modifier.weight(1f))
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TopPlaylistTile(shortcut: HomePlaylistShortcut, modifier: Modifier) {
    GlassSurface(
        modifier = modifier
            .height(68.dp)
            .captureOriginOnPress(cornerRadiusDp = 18f)
            .clickable(onClick = shortcut.open),
        shape = RoundedCornerShape(18.dp),
        color = velvetColors.surface,
        borderColor = velvetColors.glassBorder,
    ) {
        Row(
            Modifier.padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            shortcut.art()
            Text(
                text = shortcut.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = velvetColors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp),
            )
        }
    }
}

/**
 * VELVET preserved: Stadium-pill CD Now Playing card with flush-left spinning disc
 * and slow breathing left-to-right ambient waves.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CdNowPlayingCard(
    song: Song,
    queue: List<Song>,
    featured: Boolean,
    modifier: Modifier = Modifier,
) {
    val nav = LocalNav.current
    val isCurrent = PlayerConnection.current?.id == song.id
    val isPlaying = isCurrent && PlayerConnection.isPlaying
    val isBuffering = isCurrent && PlayerConnection.isBuffering
    val isStreaming = isPlaying && !isBuffering
    val openMenu = LocalSongMenu.current
    val artColor = rememberArtColor(song.thumb, fallback = velvetColors.accent)

    val lifecycleOwner = LocalLifecycleOwner.current
    val reduceAnimations = LocalReduceAnimations.current
    val wavePhase = remember { Animatable(0f) }
    val breathing = remember { Animatable(0.55f) }

    LaunchedEffect(isStreaming, lifecycleOwner, reduceAnimations) {
        if (!isStreaming || reduceAnimations) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                wavePhase.animateTo(1f, tween(durationMillis = 6400, easing = LinearEasing))
                wavePhase.snapTo(0f)
            }
        }
    }
    LaunchedEffect(isStreaming, lifecycleOwner, reduceAnimations) {
        if (!isStreaming || reduceAnimations) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                breathing.animateTo(0.92f, tween(durationMillis = 3800, easing = FastOutSlowInEasing))
                breathing.animateTo(0.26f, tween(durationMillis = 3800, easing = FastOutSlowInEasing))
            }
        }
    }

    val accent = velvetColors.accent
    val baseWash = remember(artColor) {
        Brush.horizontalGradient(
            colors = listOf(
                artColor.copy(alpha = 0.34f),
                artColor.copy(alpha = 0.14f),
                Color.Transparent,
            ),
        )
    }
    val waveRibbon = remember(artColor, accent) {
        Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                artColor.copy(alpha = 0.36f),
                accent.copy(alpha = 0.22f),
                Color.Transparent,
            ),
        )
    }
    val discHalo = remember(artColor) {
        Brush.radialGradient(
            colors = listOf(
                artColor.copy(alpha = 0.50f),
                Color.Transparent,
            ),
        )
    }

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reduceAnimations) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 500f),
        label = "cdCardPress",
    )

    val cardHeight = 94.dp
    val cardShape = RoundedCornerShape(percent = 50)
    val discToTextGap = 24.dp

    GlassSurface(
        modifier = modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(cardHeight)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    if (!isCurrent) {
                        PlayerConnection.play(queue.take(50), queue.indexOfFirst { it.id == song.id }.coerceAtLeast(0))
                    }
                    nav.nowPlayingOpen = true
                },
                onLongClick = { openMenu(SongMenuRequest(song)) },
            ),
        shape = cardShape,
        color = velvetColors.surface,
        borderColor = velvetColors.glassBorder,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(cardShape),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = if (reduceAnimations) 0.6f else (0.5f + 0.5f * breathing.value)
                    }
                    .background(baseWash),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = wavePhase.value
                        translationX = if (reduceAnimations) 0f else (size.width * (-0.95f + 1.90f * p))
                        scaleX = 1.30f
                        alpha = if (reduceAnimations) 0f else kotlin.math.sin(p * Math.PI).toFloat().coerceIn(0f, 1f) * 0.70f
                    }
                    .background(waveRibbon),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p2 = (wavePhase.value + 0.5f) % 1f
                        translationX = if (reduceAnimations) 0f else (size.width * (-0.95f + 1.90f * p2))
                        scaleX = 1.20f
                        alpha = if (reduceAnimations) 0f else kotlin.math.sin(p2 * Math.PI).toFloat().coerceIn(0f, 1f) * 0.48f
                    }
                    .background(waveRibbon),
            )
            Box(
                modifier = Modifier
                    .size(cardHeight + 30.dp)
                    .align(Alignment.CenterStart)
                    .graphicsLayer {
                        val b = breathing.value
                        scaleX = if (reduceAnimations) 1f else (1f + 0.12f * b)
                        scaleY = if (reduceAnimations) 1f else (1f + 0.12f * b)
                        alpha = if (reduceAnimations) 0.45f else (0.35f + 0.50f * b)
                    }
                    .background(discHalo, CircleShape),
            )
            Box(
                modifier = Modifier
                    .size(cardHeight)
                    .align(Alignment.CenterStart),
                contentAlignment = Alignment.Center,
            ) {
                SpinningCdDisc(url = song.thumb, size = cardHeight, isPlaying = isStreaming)
            }

            val buttonSize = 52.dp
            val buttonEndPadding = (cardHeight - buttonSize) / 2
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = cardHeight + discToTextGap,
                        end = buttonSize + buttonEndPadding + 14.dp,
                        top = 12.dp,
                        bottom = 12.dp,
                    ),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.Start,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(
                                if (isStreaming || isBuffering) velvetColors.accentText else velvetColors.muted.copy(alpha = 0.6f),
                            ),
                    )
                    Text(
                        when {
                            isCurrent && isBuffering -> "BUFFERING"
                            isCurrent -> "NOW PLAYING"
                            featured -> "FROM TRENDING"
                            else -> "CONTINUE LISTENING"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            letterSpacing = 1.2.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = if (isCurrent) velvetColors.accentText else velvetColors.muted,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    song.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.2).sp,
                    ),
                    color = velvetColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    song.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = velvetColors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val btnInteraction = remember { MutableInteractionSource() }
            val btnPressed by btnInteraction.collectIsPressedAsState()
            val btnScale by animateFloatAsState(
                targetValue = if (btnPressed && !reduceAnimations) 0.88f else 1f,
                animationSpec = spring(dampingRatio = 0.65f, stiffness = 560f),
                label = "cdPlayScale",
            )
            val haptic = LocalHapticFeedback.current
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = buttonEndPadding)
                    .size(buttonSize)
                    .graphicsLayer {
                        scaleX = btnScale
                        scaleY = btnScale
                    }
                    .clip(CircleShape)
                    .background(if (isPlaying) velvetColors.accent.copy(alpha = 0.92f) else Color(0x28FFFFFF))
                    .border(1.dp, if (isPlaying) Color(0x55FFFFFF) else Color(0x40FFFFFF), CircleShape)
                    .clickable(interactionSource = btnInteraction, indication = null) {
                        runCatching { haptic.tapFeedback() }
                        if (isCurrent) {
                            PlayerConnection.togglePlay()
                        } else {
                            PlayerConnection.play(queue.take(50), queue.indexOfFirst { it.id == song.id }.coerceAtLeast(0))
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isPlaying) AppIcons.Pause else AppIcons.Play,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = if (isPlaying) velvetColors.onAccent else Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

@Composable
private fun SpinningCdDisc(url: String?, size: Dp = 64.dp, isPlaying: Boolean = false) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val reduceAnimations = LocalReduceAnimations.current
    val rotation = remember { Animatable(0f) }
    LaunchedEffect(isPlaying, lifecycleOwner, reduceAnimations) {
        if (!isPlaying || reduceAnimations) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                rotation.animateTo(rotation.value + 360f, tween(durationMillis = 8000, easing = LinearEasing))
                rotation.snapTo(rotation.value % 360f)
            }
        }
    }

    Box(
        modifier = Modifier
            .size(size)
            .shadow(elevation = 6.dp, shape = CircleShape)
            .graphicsLayer { rotationZ = if (reduceAnimations) 0f else rotation.value }
            .clip(CircleShape)
            .background(Color(0xFF141416))
            .border(1.dp, Color(0x33FFFFFF), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            val px = with(LocalDensity.current) { size.roundToPx() }
            AsyncImage(
                model = thumbSized(url, px),
                contentDescription = "CD Art",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        } else {
            Icon(AppIcons.MusicNote, contentDescription = null, tint = velvetColors.muted, modifier = Modifier.size(size * 0.4f))
        }
        Box(Modifier.fillMaxSize(0.84f).border(1.dp, Color(0x22FFFFFF), CircleShape))
        Box(Modifier.fillMaxSize(0.64f).border(1.dp, Color(0x18FFFFFF), CircleShape))
        Box(
            modifier = Modifier
                .size(size * 0.32f)
                .clip(CircleShape)
                .background(Color(0xD91C1C22))
                .border(1.5.dp, Color(0x88FFFFFF), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(size * 0.12f)
                    .clip(CircleShape)
                    .background(Color(0xFF0C0C0E))
                    .border(1.dp, Color(0x55FFFFFF), CircleShape),
            )
        }
    }
}

/**
 * VELVET preserved: 2-page 3×3 Speed Dial pager with smooth dot indicators.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SpeedDialPager(
    songs: List<Song>,
    homeVisitRequestId: String,
    modifier: Modifier = Modifier,
) {
    val openMenu = LocalSongMenu.current
    val pages = remember(songs) { songs.take(HOME_SPEED_DIAL_TOTAL).chunked(HOME_SPEED_DIAL_PAGE_SIZE) }
    if (pages.isEmpty()) return
    val pagerState = rememberPagerState(pageCount = { pages.size })
    LaunchedEffect(pages.size) {
        if (pagerState.currentPage >= pages.size) pagerState.scrollToPage(0)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        val spacing = 10.dp
        val tileSize = (maxWidth - spacing * (HOME_SPEED_DIAL_COLUMNS - 1)) / HOME_SPEED_DIAL_COLUMNS
        val pageHeight = tileSize * HOME_SPEED_DIAL_COLUMNS + spacing * (HOME_SPEED_DIAL_COLUMNS - 1)

        Column(Modifier.fillMaxWidth()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth().height(pageHeight),
                pageSpacing = 12.dp,
                userScrollEnabled = pages.size > 1,
            ) { pageIndex ->
                val pageSongs = pages[pageIndex]
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(spacing)) {
                    pageSongs.chunked(HOME_SPEED_DIAL_COLUMNS).forEachIndexed { rowIndex, rowSongs ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                            rowSongs.forEachIndexed { colIndex, song ->
                                val position = pageIndex * HOME_SPEED_DIAL_PAGE_SIZE + rowIndex * HOME_SPEED_DIAL_COLUMNS + colIndex
                                LaunchedEffect(homeVisitRequestId, song.id, position) {
                                    withContext(Dispatchers.Default) {
                                        VelvetApp.eventRecorderOrNull()?.recordHomeSongImpression(
                                            homeVisitRequestId = homeVisitRequestId,
                                            shelfId = "speed_dial",
                                            surface = RecommendationSurface.HOME_SONG_RAIL,
                                            position = position,
                                            song = song,
                                        )
                                    }
                                }
                                SpeedDialTile(
                                    song = song,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        PlayerConnection.play(
                                            songs = listOf(song),
                                            attribution = PlaybackAttribution(
                                                surface = RecommendationSurface.HOME_SONG_RAIL,
                                                mode = RecommendationMode.HOME_SONGS,
                                                requestId = homeVisitRequestId,
                                                shelfId = "speed_dial",
                                                resultPosition = position,
                                            ),
                                        )
                                    },
                                    onLongClick = { openMenu(SongMenuRequest(song)) },
                                )
                            }
                            repeat(HOME_SPEED_DIAL_COLUMNS - rowSongs.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }

            if (pages.size > 1) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val reduceAnimations = LocalReduceAnimations.current
                    repeat(pages.size) { index ->
                        val selected = pagerState.currentPage == index
                        val dotWidth by animateDpAsState(
                            targetValue = if (selected) 18.dp else 6.dp,
                            animationSpec = if (reduceAnimations) tween(0) else spring(dampingRatio = 0.72f, stiffness = 420f),
                            label = "sdDotWidth",
                        )
                        val dotColor by animateColorAsState(
                            targetValue = if (selected) velvetColors.accent else velvetColors.muted.copy(alpha = 0.35f),
                            animationSpec = tween(if (reduceAnimations) 0 else 180),
                            label = "sdDotColor",
                        )
                        Box(
                            Modifier
                                .padding(horizontal = 3.dp)
                                .height(6.dp)
                                .width(dotWidth)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SpeedDialTile(
    song: Song,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .captureOriginOnPress(cornerRadiusDp = 16f)
            .clip(RoundedCornerShape(16.dp))
            .background(velvetColors.raised)
            .border(1.dp, velvetColors.glassBorder, RoundedCornerShape(16.dp))
            .prefetchOnTouch(song.id)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        if (!song.thumb.isNullOrBlank()) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val artReq = remember(ctx, song.thumb) {
                val sized = thumbSized(song.thumb, 360) ?: song.thumb
                coil3.request.ImageRequest.Builder(ctx)
                    .data(sized)
                    .memoryCachePolicy(coil3.request.CachePolicy.ENABLED)
                    .diskCachePolicy(coil3.request.CachePolicy.ENABLED)
                    .networkCachePolicy(coil3.request.CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = artReq,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(AppIcons.MusicNote, contentDescription = null, tint = velvetColors.muted, modifier = Modifier.size(28.dp))
            }
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color(0x33000000), Color(0xCC000000), Color(0xF5000000)),
                    startY = 35f,
                ),
            ),
        )
        Column(
            Modifier.fillMaxSize().padding(8.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(
                    modifier = Modifier.size(22.dp).clip(CircleShape).background(Color(0x80000000)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Play, contentDescription = "Play", tint = Color.White, modifier = Modifier.size(11.dp))
                }
            }
            Column {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = Color.White,
                )
                Text(
                    text = song.artist,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = Color(0xFFD1D5DB),
                )
            }
        }
    }
}
