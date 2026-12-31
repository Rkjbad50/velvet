package com.velvet.app.ui

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.IconButton
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import com.velvet.app.diagnostics.DiagnosticsLogger
import com.velvet.app.playback.SwipeSettleTracker
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import com.velvet.app.playback.ShuffleMode
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import com.velvet.app.VelvetApp
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Lyrics
import com.velvet.app.data.LyricsController
import com.velvet.app.data.LyricsTiming
import com.velvet.app.data.LyricsUiState
import com.velvet.app.data.SteadyPlace
import com.velvet.app.data.Song
import com.velvet.app.data.StreamResolver
import com.velvet.app.data.formatDuration
import com.velvet.app.playback.SleepTimer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Polls the live player position smoothly whenever playback controls are visible. */
@Composable
internal fun rememberPosition(intervalMs: Long = 250): Long {
    val songId = PlayerConnection.current?.id
    val isPlaying = PlayerConnection.isPlaying
    val controller = PlayerConnection.controller
    val lifecycleOwner = LocalLifecycleOwner.current
    var position by remember(songId) { mutableLongStateOf(PlayerConnection.positionMs()) }
    LaunchedEffect(controller, songId, isPlaying, intervalMs, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            position = PlayerConnection.positionMs()
            if (!isPlaying) return@repeatOnLifecycle
            while (isActive) {
                delay(intervalMs)
                position = PlayerConnection.positionMs()
            }
        }
    }
    return position
}

// ------------------------------------------------------------------ mini player

@Composable
private fun MiniPlayerTrackContent(song: Song, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.runtime.key(song.id) {
            Artwork(
                url = song.thumb,
                size = 42.dp,
                corner = 8.dp,
                crossfade = false,
                memoryCacheKey = "mini_art_${song.id}",
            )
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 6.dp)) {
            Text(song.title, style = MaterialTheme.typography.titleSmall, color = velvetColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist, style = MaterialTheme.typography.bodySmall, color = velvetColors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Theme-aware 3-stop vertical ambient gradient:
 * - Dark themes: rich saturated artwork hue fading smoothly into the active theme's `background`.
 * - Light themes: airy pastel-tinted artwork wash fading cleanly into the active theme's `background`.
 */
private fun ambientGradientStops(base: Color, themeBackground: Color, isDark: Boolean): List<Color> {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(base.toArgb(), hsv)
    if (isDark) {
        val isVibrant = hsv[1] > 0.25f && hsv[2] > 0.2f && hsv[2] < 0.9f
        val satFactor = if (isVibrant) 1.25f else 1.08f
        hsv[1] = (hsv[1] * satFactor).coerceIn(0f, 1f)
        hsv[2] = (hsv[2] * 0.85f).coerceIn(0.28f, 0.72f)
        val primary = Color(android.graphics.Color.HSVToColor(hsv))
        val top = androidx.compose.ui.graphics.lerp(themeBackground, primary, 0.78f)
        val mid = androidx.compose.ui.graphics.lerp(themeBackground, primary, 0.36f)
        return listOf(top, mid, themeBackground)
    } else {
        hsv[1] = (hsv[1] * 0.65f).coerceIn(0f, 0.45f)
        hsv[2] = hsv[2].coerceIn(0.86f, 0.97f)
        val pastel = Color(android.graphics.Color.HSVToColor(hsv))
        val top = androidx.compose.ui.graphics.lerp(themeBackground, pastel, 0.68f)
        val mid = androidx.compose.ui.graphics.lerp(themeBackground, pastel, 0.26f)
        return listOf(top, mid, themeBackground)
    }
}

@Composable
private fun NowPlayingArtworkCard(
    cardSong: Song,
    artworkSize: Dp,
    artworkCorner: Dp,
    isDark: Boolean,
    artColor: Color,
    isPlaying: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val shape = remember(artworkCorner) { RoundedCornerShape(artworkCorner) }
    val elevation by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (isPlaying) 30.dp else 14.dp,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 260f),
        label = "npArtElevation",
    )
    val rimBrush = remember(artColor) {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.22f),
                artColor.copy(alpha = 0.16f),
                Color.White.copy(alpha = 0.05f),
            ),
        )
    }
    Box(
        modifier = modifier
            .size(artworkSize)
            .shadow(
                elevation = elevation,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = if (isPlaying) 0.58f else 0.34f),
                spotColor = Color.Black.copy(alpha = if (isPlaying) 0.72f else 0.44f),
            )
            .clip(shape)
            .background(Color(0xFF121216)),
        contentAlignment = Alignment.Center,
    ) {
        Artwork(
            url = cardSong.thumb,
            size = artworkSize,
            corner = artworkCorner,
            crossfade = false,
            memoryCacheKey = "np_art_${cardSong.id}",
            fullResolution = true,
        )
        Box(
            Modifier
                .matchParentSize()
                .border(0.75.dp, rimBrush, shape),
        )
    }
}

@Composable
fun MiniPlayer(
    onOpen: () -> Unit,
    onBoundsInRoot: (NavOrigin) -> Unit = {},
) {
    val song = PlayerConnection.current ?: return
    val nextSong = PlayerConnection.upcomingNextSong
    val prevSong = PlayerConnection.previousTrackSong
    val miniContext = LocalContext.current
    val miniPx = with(LocalDensity.current) { 42.dp.roundToPx() }
    LaunchedEffect(song.id, prevSong?.id, nextSong?.id) {
        listOfNotNull(prevSong, nextSong).forEach { adj ->
            val url = adj.thumb?.let { com.velvet.app.data.thumbSized(it, miniPx) } ?: return@forEach
            coil3.SingletonImageLoader.get(miniContext).enqueue(
                coil3.request.ImageRequest.Builder(miniContext)
                    .data(url)
                    .memoryCacheKey("mini_art_${adj.id}")
                    .build(),
            )
        }
    }
    val miniScope = rememberCoroutineScope()
    val miniDragAnim = remember { Animatable(0f) }
    val miniSettleTracker = remember { SwipeSettleTracker() }
    var pendingMiniSettledSong by remember { mutableStateOf<Song?>(null) }
    var miniSettleEpoch by remember { mutableIntStateOf(0) }
    LaunchedEffect(song.id) {
        when (miniSettleTracker.onSongChanged(song.id, System.currentTimeMillis())) {
            SwipeSettleTracker.Outcome.SETTLED -> {
                DiagnosticsLogger.i("SWIPE", "mini settle=SETTLED songId=${song.id}")
                miniDragAnim.snapTo(0f)
                pendingMiniSettledSong = null
            }
            SwipeSettleTracker.Outcome.TIMED_OUT -> {
                DiagnosticsLogger.w("SWIPE", "mini settle=TIMED_OUT songId=${song.id}")
                miniDragAnim.snapTo(0f)
                pendingMiniSettledSong = null
            }
            else -> Unit
        }
    }
    LaunchedEffect(miniSettleEpoch) {
        if (miniSettleEpoch == 0 || !miniSettleTracker.isPending) return@LaunchedEffect
        delay(2_500L)
        if (miniSettleTracker.onSongChanged(null, System.currentTimeMillis()) == SwipeSettleTracker.Outcome.TIMED_OUT) {
            DiagnosticsLogger.w("SWIPE", "mini settle=TIMEOUT_ELAPSED songId=${song.id}")
            miniDragAnim.animateTo(0f, VelvetPopupMotion.sliderSpring)
            pendingMiniSettledSong = null
        }
    }
    var trackViewportWidthPx by remember { mutableFloatStateOf(0f) }
    var dragUpY by remember { mutableFloatStateOf(0f) }
    val latestOnOpen by rememberUpdatedState(onOpen)
    val latestNextSong by rememberUpdatedState(nextSong)
    val latestPrevSong by rememberUpdatedState(prevSong)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.985f else 1f,
        animationSpec = VelvetPopupMotion.sliderSpring,
        label = "miniPressScale",
    )
    val smoothDragUp by animateFloatAsState(
        targetValue = dragUpY,
        animationSpec = if (dragUpY == 0f) VelvetPopupMotion.sliderSpring else snap(),
        label = "miniDragUp",
    )
    val isDark = velvetColors.surface.luminance() < 0.5f
    val artColor = rememberArtColor(song.thumb, fallback = velvetColors.accent)

    val baseBg = velvetColors.raised
    val gradientBrush = remember(artColor, isDark, baseBg) {
        val subtleAlpha = if (isDark) 0.14f else 0.08f
        Brush.horizontalGradient(
            colors = listOf(
                artColor.copy(alpha = subtleAlpha),
                baseBg,
                baseBg,
            )
        )
    }

    val miniCorner = 20.dp
    val miniShape = RoundedCornerShape(miniCorner)
    val miniBgModifier = Modifier
        .clip(miniShape)
        .background(baseBg)
        .background(gradientBrush)

    Column(
        Modifier
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    onBoundsInRoot(NavOrigin.fromRect(coords.boundsInRoot(), cornerRadiusDp = miniCorner.value))
                }
            }
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                translationY = smoothDragUp * 0.25f
            }
            .then(miniBgModifier)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onOpen,
            )
            .semantics { contentDescription = "Open now playing" }
            .pointerInput(song.id) {
                val slop = viewConfiguration.touchSlop
                val lockSlop = (slop * 0.65f).coerceAtLeast(8f)
                val skipThreshold = (size.width * 0.24f).coerceIn(96f, 200f)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)
                    var totalDx = 0f
                    var totalDy = 0f
                    var dragDx = 0f
                    var mode = 0 // 0 = undecided, 1 = horizontal skip, 2 = vertical swipe-up open

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                            ?: break
                        if (!change.pressed) {
                            if (mode != 0) change.consume()
                            break
                        }
                        if (change.isConsumed && mode != 0) break

                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        val delta = change.positionChange()
                        totalDx += delta.x
                        totalDy += delta.y

                        if (mode == 0) {
                            val adx = abs(totalDx)
                            val ady = abs(totalDy)
                            when {
                                adx >= lockSlop && adx > ady * 1.15f -> {
                                    mode = 1
                                    change.consume()
                                    dragDx = totalDx
                                    val span = (if (trackViewportWidthPx > 0f) trackViewportWidthPx else size.width * 0.55f)
                                    val displayDx = dragDx.coerceIn(-span, span)
                                    miniScope.launch { miniDragAnim.snapTo(displayDx) }
                                }
                                ady >= lockSlop && totalDy < -lockSlop && ady >= adx -> {
                                    mode = 2
                                    change.consume()
                                    dragUpY = (dragUpY + delta.y).coerceIn(-160f, 0f)
                                }
                                ady >= slop && totalDy > slop -> break
                            }
                        } else if (mode == 1) {
                            change.consume()
                            dragDx += delta.x
                            val span = (if (trackViewportWidthPx > 0f) trackViewportWidthPx else size.width * 0.55f)
                            val displayDx = when {
                                dragDx < 0f && latestNextSong == null -> (dragDx * 0.4f).coerceIn(-span * 0.45f, 0f)
                                dragDx > 0f && latestPrevSong == null -> (dragDx * 0.4f).coerceIn(0f, span * 0.45f)
                                else -> dragDx.coerceIn(-span, span)
                            }
                            miniScope.launch { miniDragAnim.snapTo(displayDx) }
                        } else {
                            change.consume()
                            dragUpY = (dragUpY + delta.y).coerceIn(-160f, 0f)
                        }
                    }

                    when (mode) {
                        1 -> {
                            val velX = runCatching { velocityTracker.calculateVelocity().x }.getOrDefault(0f)
                            val dx = dragDx
                            val slideSpan = if (trackViewportWidthPx > 0f) trackViewportWidthPx else size.width * 0.55f
                            val goNext = dx < -skipThreshold || (dx < -40f && velX < -420f)
                            val goPrev = dx > skipThreshold || (dx > 40f && velX > 420f)
                            miniScope.launch {
                                when {
                                    goNext -> {
                                        val target = latestNextSong
                                        DiagnosticsLogger.i("SWIPE", "mini start mode=$mode dx=$dx target=${target?.id}")
                                        if (target != null) {
                                            miniSettleTracker.begin(target.id, System.currentTimeMillis())
                                            pendingMiniSettledSong = target
                                            miniSettleEpoch++
                                            miniDragAnim.animateTo(
                                                -slideSpan,
                                                spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
                                            )
                                            PlayerConnection.nextFromSwipe { outcome ->
                                                DiagnosticsLogger.i("SWIPE", "mini next outcome=$outcome current=${PlayerConnection.current?.id}")
                                                if (outcome != PlayerConnection.AdvanceOutcome.ADVANCED) {
                                                    miniSettleTracker.cancel()
                                                    pendingMiniSettledSong = null
                                                    miniScope.launch { miniDragAnim.animateTo(0f, VelvetPopupMotion.sliderSpring) }
                                                }
                                            }
                                        } else {
                                            PlayerConnection.nextFromSwipe { outcome ->
                                                DiagnosticsLogger.i("SWIPE", "mini next(noTarget) outcome=$outcome current=${PlayerConnection.current?.id}")
                                            }
                                            miniDragAnim.animateTo(0f, VelvetPopupMotion.sliderSpring)
                                        }
                                    }
                                    goPrev -> {
                                        val target = latestPrevSong
                                        DiagnosticsLogger.i("SWIPE", "mini start mode=$mode dx=$dx target=${target?.id}")
                                        if (target != null) {
                                            miniSettleTracker.begin(target.id, System.currentTimeMillis())
                                            pendingMiniSettledSong = target
                                            miniSettleEpoch++
                                            miniDragAnim.animateTo(
                                                slideSpan,
                                                spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
                                            )
                                            PlayerConnection.previousFromSwipe { outcome ->
                                                DiagnosticsLogger.i("SWIPE", "mini prev outcome=$outcome current=${PlayerConnection.current?.id}")
                                                if (outcome != PlayerConnection.AdvanceOutcome.ADVANCED) {
                                                    miniSettleTracker.cancel()
                                                    pendingMiniSettledSong = null
                                                    miniScope.launch { miniDragAnim.animateTo(0f, VelvetPopupMotion.sliderSpring) }
                                                }
                                            }
                                        } else {
                                            PlayerConnection.previousFromSwipe { outcome ->
                                                DiagnosticsLogger.i("SWIPE", "mini prev(noTarget) outcome=$outcome current=${PlayerConnection.current?.id}")
                                            }
                                            miniDragAnim.animateTo(0f, VelvetPopupMotion.sliderSpring)
                                        }
                                    }
                                    else -> {
                                        miniDragAnim.animateTo(0f, VelvetPopupMotion.sliderSpring)
                                    }
                                }
                            }
                        }
                        2 -> {
                            val velY = runCatching { velocityTracker.calculateVelocity().y }.getOrDefault(0f)
                            val shouldOpen = dragUpY < -44f || velY < -420f
                            dragUpY = 0f
                            if (shouldOpen) latestOnOpen()
                        }
                    }
                }
            },
    ) {
        Row(
            Modifier.padding(start = 10.dp, top = 9.dp, bottom = 7.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .clipToBounds()
                    .onSizeChanged { trackViewportWidthPx = it.width.toFloat() },
            ) {
                val span = if (trackViewportWidthPx > 0f) trackViewportWidthPx else 420f
                val offset = miniDragAnim.value
                val progress = (abs(offset) / span).coerceIn(0f, 1f)

                val shownPrevSong = if (miniSettleTracker.isPending && offset > 1f) pendingMiniSettledSong ?: prevSong else prevSong
                val shownNextSong = if (miniSettleTracker.isPending && offset < -1f) pendingMiniSettledSong ?: nextSong else nextSong

                if (offset > 1f && shownPrevSong != null) {
                    androidx.compose.runtime.key("mini_prev_${shownPrevSong.id}") {
                        MiniPlayerTrackContent(
                            song = shownPrevSong,
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    translationX = offset - span
                                    alpha = (0.35f + 0.65f * progress).coerceIn(0f, 1f)
                                },
                        )
                    }
                }
                androidx.compose.runtime.key("mini_curr_${song.id}") {
                    MiniPlayerTrackContent(
                        song = song,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                translationX = offset
                                alpha = (1f - 0.35f * progress).coerceIn(0f, 1f)
                            },
                    )
                }
                if (offset < -1f && shownNextSong != null) {
                    androidx.compose.runtime.key("mini_next_${shownNextSong.id}") {
                        MiniPlayerTrackContent(
                            song = shownNextSong,
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    translationX = offset + span
                                    alpha = (0.35f + 0.65f * progress).coerceIn(0f, 1f)
                                },
                        )
                    }
                }
            }
            DockButton(AppIcons.SkipPrevious, "Previous track", iconSize = 22, tint = velvetColors.muted, onClick = PlayerConnection::previous)
            PlayPauseButton(size = 48)
            DockButton(AppIcons.SkipNext, "Next track", iconSize = 22, tint = velvetColors.muted, onClick = PlayerConnection::next)
        }
        MiniPlayerProgressBar(artColor = artColor)
    }
}

@Composable
private fun MiniPlayerProgressBar(artColor: Color) {
    val songId = PlayerConnection.current?.id.orEmpty()
    val position = rememberPosition(160)
    val duration = PlayerConnection.durationMs
    val targetProgress = SeekbarMath.fractionForPosition(position, duration)
    val smooth = remember(songId) { Animatable(targetProgress) }
    LaunchedEffect(songId, targetProgress) {
        val delta = kotlin.math.abs(targetProgress - smooth.value)
        if (delta > 0.03f) {
            smooth.animateTo(targetProgress, VelvetMotion.Springs.WindowOpen)
        } else if (delta > 0.0005f) {
            smooth.animateTo(targetProgress, VelvetMotion.linearTween(150))
        } else {
            smooth.snapTo(targetProgress)
        }
    }
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .padding(bottom = 6.dp)
            .fillMaxWidth()
            .height(3.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(velvetColors.muted.copy(alpha = 0.2f)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(smooth.value.coerceIn(0f, 1f))
                .height(3.dp)
                .background(Brush.horizontalGradient(listOf(velvetColors.accent, artColor))),
        )
    }
}

/** Shows a subtle spinner when initial buffering stalls, while keeping Play/Pause smoothly animated. */
@Composable
private fun PlayPauseButton(size: Int) {
    val visualState = when {
        PlayerConnection.isBuffering -> 2
        PlayerConnection.isPlaying -> 1
        else -> 0
    }
    AccentCircleButton(
        if (PlayerConnection.isPlaying) AppIcons.Pause else AppIcons.Play,
        if (PlayerConnection.isPlaying) "Pause" else "Play",
        size = size.dp,
        content = {
            AnimatedContent(
                targetState = visualState,
                transitionSpec = {
                    (fadeIn(tween(150, easing = FastOutSlowInEasing)) + scaleIn(initialScale = 0.85f, animationSpec = tween(160)))
                        .togetherWith(fadeOut(tween(110, easing = FastOutSlowInEasing)) + scaleOut(targetScale = 0.85f, animationSpec = tween(110)))
                },
                label = "miniPlayPauseMorph",
            ) { state ->
                when (state) {
                    2 -> CircularProgressIndicator(Modifier.size((size * 0.42f).dp), color = velvetColors.onAccent, strokeWidth = 2.5.dp)
                    1 -> Icon(AppIcons.Pause, null, tint = velvetColors.onAccent, modifier = Modifier.size((size * 0.45f).dp))
                    else -> Icon(AppIcons.Play, null, tint = velvetColors.onAccent, modifier = Modifier.size((size * 0.45f).dp))
                }
            }
        },
        onClick = PlayerConnection::togglePlay,
    )
}

// ------------------------------------------------------------------ now playing

// Lyrics state & background preloading are owned by [LyricsController] (derived from Aeri Mobile).
private val sharedSteadyPlace = SteadyPlace()

/** "OPUS 160K", "OPUS 50K", or "OFFLINE" for downloads; fast-updating stream quality tracker. */
@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
private fun rememberQuality(song: Song, hiRes: Boolean): String {
    val initial = remember(song.id, hiRes) {
        if (VelvetApp.downloads.fileFor(song.id) != null) "OFFLINE"
        else com.velvet.app.engine.EnginePlaybackService.qualityOf(song.id)
            ?: StreamResolver.peek(song.id)?.quality
            ?: if (hiRes) "OPUS 160K" else "OPUS 50K"
    }
    return produceState(initialValue = initial, song.id, hiRes) {
        repeat(40) {
            if (VelvetApp.downloads.fileFor(song.id) != null) {
                value = "OFFLINE"
                return@produceState
            }
            com.velvet.app.engine.EnginePlaybackService.qualityOf(song.id)?.let {
                value = it
                return@produceState
            }
            StreamResolver.peek(song.id)?.let {
                value = it.quality
                return@produceState
            }
            delay(150)
        }
    }.value
}

@Composable
fun NowPlayingScreen(
    onMinimizeDrag: (Float) -> Unit = {},
    onClose: () -> Unit,
) {
    val song = PlayerConnection.current
    if (song == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val nav = LocalNav.current
    val context = LocalContext.current
    val openMenu = LocalSongMenu.current
    val likedIds by VelvetApp.library.likedIds.collectAsStateWithLifecycle()
    val sleep by SleepTimer.state.collectAsStateWithLifecycle()
    val liked = song.id in likedIds
    val settings by VelvetApp.library.data.collectAsStateWithLifecycle()
    val hiRes = !settings.dataSaver
    val ultra = settings.eq.ultra
    val uhqMode = com.velvet.app.playback.UhqUpscalerProcessor.Mode.fromId(settings.eq.uhqMode)
    val lastUhqProfile = com.velvet.app.playback.UhqUpscalerProcessor.Mode.fromId(settings.eq.lastUhqProfile)
        .takeIf { it != com.velvet.app.playback.UhqUpscalerProcessor.Mode.OFF }
        ?: com.velvet.app.playback.UhqUpscalerProcessor.Mode.BIT_AIR
    val quality = rememberQuality(song, hiRes)
    LaunchedEffect(song.id, settings.autoLyrics) {
        LyricsController.ensureLoaded(song, settings.autoLyrics)
    }
    val lyrics by LyricsController.state.collectAsStateWithLifecycle()
    val requestLyrics: () -> Unit = { LyricsController.refresh(song) }

    var showQueue by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showLyrics by remember { mutableStateOf(false) }
    var lyricsButtonOrigin by remember { mutableStateOf<NavOrigin?>(null) }
    val lyricsAnim = remember { Animatable(0f) }
    var renderLyrics by remember { mutableStateOf(false) }
    LaunchedEffect(showLyrics) {
        if (showLyrics) {
            renderLyrics = true
            lyricsAnim.animateTo(1f, OriginTransformCalculator.windowOpenSpring)
        } else if (renderLyrics) {
            lyricsAnim.animateTo(0f, OriginTransformCalculator.windowCloseSpring)
            renderLyrics = false
        }
    }
    val artDragAnim = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val pullAnim = remember { Animatable(0f) }
    val dragRangePx = with(LocalDensity.current) { 420.dp.toPx() }.coerceAtLeast(1f)

    val openArtist: (() -> Unit)? = song.artistUrl?.let { url ->
        { nav.open(Route.Artist(ArtistRef(url, song.artist))) }
    }

    // Connected to active theme palette (Light / Dark / Dynamic all adapt seamlessly)
    val isDark = velvetColors.background.luminance() < 0.5f
    val npText = velvetColors.text
    val npMuted = velvetColors.muted
    val npChipBg = if (isDark) Color.White.copy(alpha = 0.14f) else velvetColors.text.copy(alpha = 0.08f)
    val npChipBorder = if (isDark) Color.White.copy(alpha = 0.18f) else velvetColors.text.copy(alpha = 0.12f)

    CompositionLocalProvider(LocalContentColor provides npText) {
        BoxWithConstraints(
            Modifier.fillMaxSize(),
        ) {
            val accent = velvetColors.accent
            val artColor = rememberArtColor(song.thumb, fallback = accent)
            val themeBg = velvetColors.background
            val gradientColors = remember(artColor, themeBg, isDark) { ambientGradientStops(artColor, themeBg, isDark) }
            val isPlaying = PlayerConnection.isPlaying
            val reduceAnimations = LocalReduceAnimations.current
            val gradSpec: androidx.compose.animation.core.AnimationSpec<Color> =
                if (reduceAnimations) androidx.compose.animation.core.snap() else tween(durationMillis = 650)
            val topStop by androidx.compose.animation.animateColorAsState(
                targetValue = gradientColors[0],
                animationSpec = gradSpec,
                label = "gradTop",
            )
            val midStop by androidx.compose.animation.animateColorAsState(
                targetValue = gradientColors[1],
                animationSpec = gradSpec,
                label = "gradMid",
            )
            val bottomStop by androidx.compose.animation.animateColorAsState(
                targetValue = gradientColors[2],
                animationSpec = gradSpec,
                label = "gradBottom",
            )
            // Always opaque theme background base + smooth per-stop color morph (zero flash, zero jitter)
            Box(
                Modifier
                    .fillMaxSize()
                    .background(themeBg)
                    .background(
                        Brush.verticalGradient(
                            0.0f to topStop,
                            0.48f to midStop,
                            1.0f to bottomStop,
                        ),
                    ),
            )

            // Fully dynamic spacing derived from available viewport height (zero hardcoded layout gaps)
            val gap = maxHeight * 0.017f
            val lyricSlotHeight = maxHeight * 0.044f
            val bottomPadding = maxHeight * 0.036f
            var dragPullPx by remember { mutableFloatStateOf(0f) }
            val nextSong = PlayerConnection.upcomingNextSong
            val prevSong = PlayerConnection.previousTrackSong
            val latestNextSong by rememberUpdatedState(nextSong)
            val latestPrevSong by rememberUpdatedState(prevSong)
            var swipeStatusMessage by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(song.id) {
                swipeStatusMessage = null
            }
            LaunchedEffect(swipeStatusMessage) {
                if (swipeStatusMessage != null) {
                    delay(2_200L)
                    swipeStatusMessage = null
                }
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .draggable(
                        orientation = Orientation.Vertical,
                        enabled = !showQueue && !showLyrics && !showSleep,
                        state = rememberDraggableState { delta ->
                            dragPullPx = (dragPullPx + delta).coerceAtLeast(0f)
                            onMinimizeDrag((dragPullPx / dragRangePx).coerceIn(0f, 0.90f))
                        },
                        onDragStopped = { velocity ->
                            val currentDrag = dragPullPx
                            val shouldClose = currentDrag > dragRangePx * 0.24f || velocity > 550f
                            if (shouldClose) {
                                dragPullPx = 0f
                                onClose()
                            } else {
                                dragPullPx = 0f
                                scope.launch {
                                    pullAnim.snapTo(currentDrag)
                                    pullAnim.animateTo(0f, VelvetPopupMotion.enterSpring) {
                                        onMinimizeDrag((value / dragRangePx).coerceIn(0f, 0.90f))
                                    }
                                }
                            }
                        },
                    )
                    .systemBarsPadding()
                    .padding(start = 10.dp, end = 10.dp, bottom = bottomPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Top Bar - Non-overlapping symmetric layout keeping Radio title centered cleanly between controls
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Left slot mirrors the right action cluster (92.dp) so center text never overlaps icons
                    Box(
                        modifier = Modifier.width(92.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(npChipBg)
                                .border(0.75.dp, npChipBorder, CircleShape)
                                .clickable(onClick = onClose),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowDown,
                                contentDescription = "Close",
                                tint = npText,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }

                    val radioSubtitle = remember(PlayerConnection.isRadioActive, PlayerConnection.radioSeedSong, song) {
                        if (PlayerConnection.isRadioActive && PlayerConnection.radioSeedSong != null) {
                            PlayerConnection.radioSeedSong?.title?.trim()
                        } else null
                    }

                    // Center: "Now Playing" + Radio Subtitle + Theme Accent Indicator
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            "NOW PLAYING",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Medium,
                                fontSize = if (radioSubtitle != null) 12.sp else 13.5.sp,
                                letterSpacing = 1.8.sp,
                            ),
                            color = npText.copy(alpha = 0.88f),
                            maxLines = 1,
                        )
                        if (radioSubtitle != null) {
                            Text(
                                text = "$radioSubtitle Radio",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .basicMarquee(iterations = Int.MAX_VALUE),
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Box(
                            modifier = Modifier
                                .width(if (radioSubtitle != null) 30.dp else 36.dp)
                                .height(2.5.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(accent),
                        )
                    }

                    // Right: Lyrics & MoreVert Menu
                    Row(
                        modifier = Modifier.width(92.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .onGloballyPositioned { c ->
                                    if (c.isAttached) lyricsButtonOrigin = NavOrigin.fromRect(c.boundsInRoot(), 21f)
                                }
                                .captureOriginOnPress(cornerRadiusDp = 21f)
                                .clip(CircleShape)
                                .background(if (showLyrics) accent.copy(alpha = 0.20f) else npChipBg)
                                .border(0.75.dp, if (showLyrics) accent.copy(alpha = 0.50f) else npChipBorder, CircleShape)
                                .clickable {
                                    showLyrics = true
                                    if (lyrics == LyricsUiState.NotRequested || lyrics == LyricsUiState.Failed) requestLyrics()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                AppIcons.Lyrics,
                                contentDescription = "Lyrics",
                                tint = if (showLyrics) accent else npText,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(npChipBg)
                                .border(0.75.dp, npChipBorder, CircleShape)
                                .clickable { openMenu(SongMenuRequest(song, null)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.MoreVert,
                                contentDescription = "More",
                                tint = npText,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(gap))

                // Artwork with Connected Continuous Card Transition + zero-blink preloading
                val artSettleTracker = remember { SwipeSettleTracker() }
                var pendingArtSettledSong by remember { mutableStateOf<Song?>(null) }
                var artSettleEpoch by remember { mutableIntStateOf(0) }
                var lastSettledBySwipeId by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(song.id) {
                    when (artSettleTracker.onSongChanged(song.id, System.currentTimeMillis())) {
                        SwipeSettleTracker.Outcome.SETTLED -> {
                            DiagnosticsLogger.i("SWIPE", "art settle=SETTLED songId=${song.id}")
                            lastSettledBySwipeId = song.id
                            artDragAnim.snapTo(0f)
                            pendingArtSettledSong = null
                        }
                        SwipeSettleTracker.Outcome.TIMED_OUT -> {
                            DiagnosticsLogger.w("SWIPE", "art settle=TIMED_OUT songId=${song.id}")
                            artDragAnim.snapTo(0f)
                            pendingArtSettledSong = null
                        }
                        else -> Unit
                    }
                }
                LaunchedEffect(artSettleEpoch) {
                    if (artSettleEpoch == 0 || !artSettleTracker.isPending) return@LaunchedEffect
                    delay(2_500L)
                    if (artSettleTracker.onSongChanged(null, System.currentTimeMillis()) == SwipeSettleTracker.Outcome.TIMED_OUT) {
                        DiagnosticsLogger.w("SWIPE", "art settle=TIMEOUT_ELAPSED songId=${song.id}")
                        artDragAnim.animateTo(0f, VelvetPopupMotion.sliderSpring)
                        pendingArtSettledSong = null
                    }
                }
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds(),
                    contentAlignment = Alignment.Center,
                ) {
                    // Square cover art matched exactly to the Seekbar/Title horizontal edge (14dp inset each side)
                    val artworkSize = minOf((maxWidth - 28.dp).coerceAtLeast(16.dp), maxHeight * 0.94f)
                    if (artworkSize > 16.dp) {
                        val artworkCorner = artworkSize * 0.024f
                        val artPlayScale by animateFloatAsState(
                            targetValue = if (isPlaying) 1f else 0.92f,
                            animationSpec = spring(dampingRatio = 0.76f, stiffness = 260f),
                            label = "npArtPlayScale",
                        )
                        val density = LocalDensity.current
                        val artPx = with(density) { artworkSize.roundToPx() }
                        LaunchedEffect(song.id, prevSong?.id, nextSong?.id, artPx) {
                            listOfNotNull(prevSong, nextSong).forEach { adj ->
                                val url = adj.thumb?.let { com.velvet.app.data.thumbSized(it, artPx) } ?: return@forEach
                                coil3.SingletonImageLoader.get(context).enqueue(
                                    coil3.request.ImageRequest.Builder(context)
                                        .data(url)
                                        .size(artPx, artPx)
                                        .precision(coil3.size.Precision.INEXACT)
                                        .memoryCacheKey("np_art_${adj.id}")
                                        .build(),
                                )
                            }
                        }
                        val stridePx = with(density) { (artworkSize + 24.dp).toPx() }.coerceAtLeast(1f)
                        val thresholdPx = with(density) { artworkSize.toPx() * 0.34f }.coerceAtLeast(110f)
                        val offset = artDragAnim.value
                        val absProgress = (abs(offset) / stridePx).coerceIn(0f, 1f)

                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(artworkSize)
                                    .pointerInput(artworkSize) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            val velocityTracker = VelocityTracker()
                                            velocityTracker.addPosition(down.uptimeMillis, down.position)
                                            var totalDx = 0f
                                            var totalDy = 0f
                                            var dragDx = 0f
                                            var dragging = false
                                            val slop = viewConfiguration.touchSlop

                                            while (true) {
                                                val event = awaitPointerEvent()
                                                val change = event.changes.firstOrNull { it.id == down.id }
                                                    ?: event.changes.firstOrNull()
                                                    ?: break
                                                if (!change.pressed) {
                                                    if (dragging) change.consume()
                                                    break
                                                }
                                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                                val delta = change.positionChange()
                                                totalDx += delta.x
                                                totalDy += delta.y
                                                if (!dragging) {
                                                    if (abs(totalDx) >= slop * 1.15f && abs(totalDx) > abs(totalDy) * 1.35f) {
                                                        dragging = true
                                                        dragDx = totalDx
                                                        change.consume()
                                                        val displayDx = when {
                                                            dragDx < 0f && latestNextSong == null -> (dragDx * 0.4f).coerceIn(-stridePx * 0.45f, 0f)
                                                            dragDx > 0f && latestPrevSong == null -> (dragDx * 0.4f).coerceIn(0f, stridePx * 0.45f)
                                                            else -> dragDx.coerceIn(-stridePx, stridePx)
                                                        }
                                                        scope.launch { artDragAnim.snapTo(displayDx) }
                                                    } else if (abs(totalDy) >= slop) {
                                                        break
                                                    }
                                                } else {
                                                    change.consume()
                                                    dragDx += delta.x
                                                    val displayDx = when {
                                                        dragDx < 0f && latestNextSong == null -> (dragDx * 0.4f).coerceIn(-stridePx * 0.45f, 0f)
                                                        dragDx > 0f && latestPrevSong == null -> (dragDx * 0.4f).coerceIn(0f, stridePx * 0.45f)
                                                        else -> dragDx.coerceIn(-stridePx, stridePx)
                                                    }
                                                    scope.launch {
                                                        artDragAnim.snapTo(displayDx)
                                                    }
                                                }
                                            }

                                            if (dragging) {
                                            val velX = runCatching { velocityTracker.calculateVelocity().x }.getOrDefault(0f)
                                            val dx = dragDx
                                            val goNext = dx < -thresholdPx || (dx < -40f && velX < -380f)
                                            val goPrev = dx > thresholdPx || (dx > 40f && velX > 380f)
                                            scope.launch {
                                                when {
                                                    goNext -> {
                                                        val target = latestNextSong
                                                        DiagnosticsLogger.i("SWIPE", "art start mode=next dx=$dx target=${target?.id}")
                                                        if (target != null) {
                                                            artSettleTracker.begin(target.id, System.currentTimeMillis())
                                                            pendingArtSettledSong = target
                                                            artSettleEpoch++
                                                            artDragAnim.animateTo(
                                                                -stridePx,
                                                                spring(stiffness = 240f, dampingRatio = 0.66f),
                                                            )
                                                            PlayerConnection.nextFromSwipe { outcome ->
                                                                DiagnosticsLogger.i("SWIPE", "art next outcome=$outcome current=${PlayerConnection.current?.id}")
                                                                if (outcome != PlayerConnection.AdvanceOutcome.ADVANCED) {
                                                                    artSettleTracker.cancel()
                                                                    pendingArtSettledSong = null
                                                                    if (outcome == PlayerConnection.AdvanceOutcome.REFILL_STARTED) {
                                                                        swipeStatusMessage = "Finding similar songs…"
                                                                    }
                                                                    scope.launch { artDragAnim.animateTo(0f, VelvetPopupMotion.sliderSpring) }
                                                                }
                                                            }
                                                        } else {
                                                            PlayerConnection.nextFromSwipe { outcome ->
                                                                DiagnosticsLogger.i("SWIPE", "art next(noTarget) outcome=$outcome current=${PlayerConnection.current?.id}")
                                                                if (outcome == PlayerConnection.AdvanceOutcome.REFILL_STARTED) {
                                                                    swipeStatusMessage = "Finding similar songs…"
                                                                }
                                                            }
                                                            artDragAnim.animateTo(0f, VelvetPopupMotion.sliderSpring)
                                                        }
                                                    }
                                                    goPrev -> {
                                                        val target = latestPrevSong
                                                        DiagnosticsLogger.i("SWIPE", "art start mode=prev dx=$dx target=${target?.id}")
                                                        if (target != null) {
                                                            artSettleTracker.begin(target.id, System.currentTimeMillis())
                                                            pendingArtSettledSong = target
                                                            artSettleEpoch++
                                                            artDragAnim.animateTo(
                                                                stridePx,
                                                                spring(stiffness = 240f, dampingRatio = 0.66f),
                                                            )
                                                            PlayerConnection.previousFromSwipe { outcome ->
                                                                DiagnosticsLogger.i("SWIPE", "art prev outcome=$outcome current=${PlayerConnection.current?.id}")
                                                                if (outcome != PlayerConnection.AdvanceOutcome.ADVANCED) {
                                                                    artSettleTracker.cancel()
                                                                    pendingArtSettledSong = null
                                                                    scope.launch { artDragAnim.animateTo(0f, VelvetPopupMotion.sliderSpring) }
                                                                }
                                                            }
                                                        } else {
                                                            PlayerConnection.previousFromSwipe { outcome ->
                                                                DiagnosticsLogger.i("SWIPE", "art prev(noTarget) outcome=$outcome current=${PlayerConnection.current?.id}")
                                                            }
                                                            artDragAnim.animateTo(0f, VelvetPopupMotion.sliderSpring)
                                                        }
                                                    }
                                                    else -> {
                                                        artDragAnim.animateTo(0f, spring(stiffness = 380f, dampingRatio = 0.60f))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            val shownPrevSong = if (artSettleTracker.isPending && offset > 1f) pendingArtSettledSong ?: prevSong else prevSong
                            val shownNextSong = if (artSettleTracker.isPending && offset < -1f) pendingArtSettledSong ?: nextSong else nextSong

                            if (offset > 1f && shownPrevSong != null) {
                                androidx.compose.runtime.key("np_prev_${shownPrevSong.id}") {
                                    NowPlayingArtworkCard(
                                        cardSong = shownPrevSong,
                                        artworkSize = artworkSize,
                                        artworkCorner = artworkCorner,
                                        isDark = isDark,
                                        artColor = artColor,
                                        modifier = Modifier.graphicsLayer {
                                            val x = offset - stridePx
                                            val t = (x / stridePx.coerceAtLeast(1f)).coerceIn(-1.4f, 1.4f)
                                            translationX = x
                                            translationY = 28f * density.density * t * t
                                            rotationZ = 7f * t
                                            val s = 1f - 0.06f * abs(t)
                                            scaleX = s
                                            scaleY = s
                                        },
                                    )
                                }
                            }

                            val isManualSwipeSettle = lastSettledBySwipeId == song.id
                            if (offset != 0f || isManualSwipeSettle) {
                                androidx.compose.runtime.key("np_curr_${song.id}") {
                                    NowPlayingArtworkCard(
                                        cardSong = song,
                                        artworkSize = artworkSize,
                                        artworkCorner = artworkCorner,
                                        isDark = isDark,
                                        artColor = artColor,
                                        isPlaying = isPlaying,
                                        modifier = Modifier.graphicsLayer {
                                            val t = (offset / stridePx.coerceAtLeast(1f)).coerceIn(-1.4f, 1.4f)
                                            translationX = offset
                                            translationY = 28f * density.density * t * t
                                            rotationZ = 7f * t
                                            val s = artPlayScale * (1f - 0.06f * abs(t))
                                            scaleX = s
                                            scaleY = s
                                        },
                                    )
                                }
                            } else {
                                AnimatedContent(
                                    targetState = song,
                                    transitionSpec = {
                                        val enter = slideInHorizontally(
                                            animationSpec = tween(460, easing = FastOutSlowInEasing),
                                            initialOffsetX = { fullWidth -> (fullWidth * 0.28f).toInt() },
                                        ) + fadeIn(
                                            animationSpec = tween(420, easing = FastOutSlowInEasing),
                                        ) + scaleIn(
                                            initialScale = 0.92f,
                                            animationSpec = tween(460, easing = FastOutSlowInEasing),
                                        )
                                        val exit = slideOutHorizontally(
                                            animationSpec = tween(460, easing = FastOutSlowInEasing),
                                            targetOffsetX = { fullWidth -> -(fullWidth * 0.28f).toInt() },
                                        ) + fadeOut(
                                            animationSpec = tween(360, easing = FastOutSlowInEasing),
                                        ) + scaleOut(
                                            targetScale = 0.92f,
                                            animationSpec = tween(460, easing = FastOutSlowInEasing),
                                        )
                                        enter togetherWith exit
                                    },
                                    contentKey = { it.id },
                                    label = "npAutoCoverTransition",
                                ) { cardSong ->
                                    NowPlayingArtworkCard(
                                        cardSong = cardSong,
                                        artworkSize = artworkSize,
                                        artworkCorner = artworkCorner,
                                        isDark = isDark,
                                        artColor = artColor,
                                        isPlaying = isPlaying,
                                        modifier = Modifier.graphicsLayer {
                                            scaleX = artPlayScale
                                            scaleY = artPlayScale
                                        },
                                    )
                                }
                            }

                            if (offset < -1f && shownNextSong != null) {
                                androidx.compose.runtime.key("np_next_${shownNextSong.id}") {
                                    NowPlayingArtworkCard(
                                        cardSong = shownNextSong,
                                        artworkSize = artworkSize,
                                        artworkCorner = artworkCorner,
                                        isDark = isDark,
                                        artColor = artColor,
                                        modifier = Modifier.graphicsLayer {
                                            val x = offset + stridePx
                                            val t = (x / stridePx.coerceAtLeast(1f)).coerceIn(-1.4f, 1.4f)
                                            translationX = x
                                            translationY = 28f * density.density * t * t
                                            rotationZ = 7f * t
                                            val s = 1f - 0.06f * abs(t)
                                            scaleX = s
                                            scaleY = s
                                        },
                                    )
                                }
                            }

                        }
                        }
                    }
                }

                Spacer(Modifier.height(gap * 0.8f))

                // Display-only left-aligned live synced lyric line with karaoke/lipsync word highlight
                // positioned close to the title inside a fixed dynamic slot (zero cover art jump).
                LiveSyncedLyricLine(
                    lyrics = lyrics,
                    textColor = npText,
                    slotHeight = lyricSlotHeight,
                )

                Spacer(Modifier.height(gap * 0.45f))

                // Track Info & Favorite Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            song.title,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 23.sp,
                                letterSpacing = (-0.3).sp,
                            ),
                            color = npText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                        )
                        Spacer(Modifier.height(4.dp))
                        if (song.artistCredits.any { !it.url.isNullOrBlank() }) {
                            ArtistCreditsText(
                                song = song,
                                onArtistClick = { ref -> nav.open(Route.Artist(ref)) },
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.5.sp),
                                color = npMuted,
                            )
                        } else {
                            Text(
                                song.artist,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 15.5.sp,
                                ),
                                color = npMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (openArtist != null) Modifier.clickable(onClick = openArtist) else Modifier,
                            )
                        }
                    }

                    Spacer(Modifier.width(12.dp))

                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(if (liked) accent.copy(alpha = 0.18f) else npChipBg)
                            .border(0.8.dp, if (liked) accent.copy(alpha = 0.55f) else npChipBorder, CircleShape)
                            .clickable { VelvetApp.library.toggleLike(song) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = if (liked) "Unlike" else "Like",
                            tint = if (liked) accent else npText,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }

                Spacer(Modifier.height(gap * 1.15f))

                // Dynamic Seekbar & Timers (decoupled composable so live ticks never recompose full player)
                Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                    SeekbarTimelineSection(
                        song = song,
                        quality = quality,
                        hiRes = hiRes,
                        accent = accent,
                        seekbarStyle = "WIDE",
                    )
                }

                Spacer(Modifier.height(gap * 0.85f))

                // Playback Controls Dock (dynamic proportional Play/Pause radius & spacing)
                Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                    ModernControlDock(accent = accent)
                }

                Spacer(Modifier.height(gap * 1.65f))

                // Bottom 3 Action Cards (Sound Mode, Queue, Sleep Timer)
                Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                    PlayerBottomCards(
                        ultra = ultra,
                        uhqMode = uhqMode,
                        lastUhqProfile = lastUhqProfile,
                        sleep = sleep,
                        accent = accent,
                        onSoundModeSelected = { nextUltra, nextUhqId ->
                            VelvetApp.library.updateEq { it.copy(ultra = nextUltra, uhqMode = nextUhqId) }
                        },
                        onQueue = { showQueue = true },
                        onSleep = { showSleep = true },
                    )
                }
            }

            AnimatedVisibility(
                visible = swipeStatusMessage != null,
                enter = fadeIn(tween(180)) + slideInVertically { -it / 2 },
                exit = fadeOut(tween(180)) + slideOutVertically { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .systemBarsPadding()
                    .padding(top = 54.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = velvetColors.raised.copy(alpha = 0.94f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, velvetColors.glassBorder),
                ) {
                    Text(
                        text = swipeStatusMessage.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = velvetColors.text,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }

            // Back closes the full-screen lyrics, submerging back into the top-right Lyrics button
            BackHandler(enabled = showLyrics) { showLyrics = false }
            if (renderLyrics) {
                OriginTransformBox(
                    origin = lyricsButtonOrigin,
                    progressProvider = { lyricsAnim.value },
                    isExiting = !showLyrics,
                    containerBackground = velvetColors.background,
                    showScrim = true,
                ) {
                    SyncedLyricsOverlay(lyrics, onRequest = requestLyrics, onClose = { showLyrics = false })
                }
            }

            if (showQueue) {
                QueueSheet(maxHeight = maxHeight) { showQueue = false }
            }
        }

        if (showSleep) SleepSheet { showSleep = false }
    }
}

@Composable
private fun SeekbarTimelineSection(
    song: Song,
    quality: String,
    hiRes: Boolean,
    accent: Color,
    seekbarStyle: String,
) {
    val position = rememberPosition(120)
    val duration = PlayerConnection.durationMs
    val isPlaying = PlayerConnection.isPlaying
    var seekPreview by remember(song.id) { mutableStateOf<Float?>(null) }
    val progress = SeekbarMath.fractionForPosition(position, duration)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
    ) {
        val reduceAnimations = LocalReduceAnimations.current
        WavySeekBar(
            songId = song.id,
            progress = progress,
            isPlaying = isPlaying && !reduceAnimations,
            modifier = Modifier.fillMaxWidth().height(42.dp),
            playedColor = accent,
            playheadColor = accent,
            unplayedColor = velvetColors.text.copy(alpha = 0.20f),
            style = seekbarStyle,
            onSeek = { f ->
                if (duration > 0) PlayerConnection.seekTo(SeekbarMath.positionForFraction(f, duration))
            },
            onSeekPreview = { seekPreview = it },
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                formatDuration((seekPreview?.let { SeekbarMath.positionForFraction(it, duration) } ?: position) / 1000),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                color = velvetColors.muted,
                modifier = Modifier.align(Alignment.CenterStart),
            )
            Text(
                quality.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.8.sp,
                ),
                color = velvetColors.muted.copy(alpha = 0.82f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .clickable { PlayerConnection.setHiRes(!hiRes) },
            )
            Text(
                formatDuration(duration / 1000),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                color = velvetColors.muted,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

@Composable
private fun SyncedLyricsOverlay(
    lyrics: LyricsUiState,
    onRequest: () -> Unit,
    onClose: () -> Unit,
) {
    val position = rememberPosition(120)
    FullLyrics(lyrics, position, onRequest = onRequest, onClose = onClose)
}

@Composable
private fun LiveSyncedLyricLine(
    lyrics: LyricsUiState,
    textColor: Color,
    slotHeight: androidx.compose.ui.unit.Dp,
) {
    val result = (lyrics as? LyricsUiState.Found)?.result
    // Always reserve exact dynamic slot height so cover art NEVER resizes or jumps.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(slotHeight)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (result != null && result.synced) {
            SyncedLyricLineBody(result = result, textColor = textColor)
        } else if (result != null && result.plain.isNotBlank()) {
            val previewLine = remember(result.plain) {
                result.plain.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }.orEmpty()
            }
            if (previewLine.isNotBlank()) {
                Text(
                    text = previewLine,
                    style = MaterialTheme.typography.titleMedium.copy(
                        color = textColor.copy(alpha = 0.55f),
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                        fontWeight = FontWeight.Normal,
                        fontSize = 15.5.sp,
                        lineHeight = 20.sp,
                        letterSpacing = 0.25.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SyncedLyricLineBody(
    result: com.velvet.app.data.Lyrics.Result,
    textColor: Color,
) {
    val position = rememberPosition(120)
    val lineWindow = remember(result, position / 120L) {
        val lines = result.lines
        val idx = currentLine(lines, position)
        if (idx < 0) return@remember Triple("", 0f, -1)
        val text = lines[idx].text.trim()
        val startMs = lines[idx].timeMs
        val endMs = lines.getOrNull(idx + 1)?.timeMs ?: (startMs + 3_500L)
        val dur = (endMs - startMs).coerceAtLeast(400L)
        val frac = ((position - startMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        Triple(text, frac, idx)
    }
    val (lineText, targetProgress, lineIdx) = lineWindow
    val smoothProgress = remember(lineIdx) { Animatable(0f) }
    LaunchedEffect(lineIdx, targetProgress) {
        if (lineIdx < 0 || lineText.isBlank()) {
            smoothProgress.snapTo(0f)
        } else if (targetProgress < smoothProgress.value - 0.15f) {
            smoothProgress.snapTo(targetProgress)
        } else {
            smoothProgress.animateTo(
                targetProgress,
                animationSpec = tween(durationMillis = 120, easing = LinearEasing),
            )
        }
    }
    if (lineText.isNotBlank()) {
        val p = smoothProgress.value.coerceIn(0f, 1f)
        val feather = 0.12f
        val stopA = (p - feather).coerceIn(0f, 1f)
        val stopB = (p + feather).coerceIn(0f, 1f)
        val sweepBrush = Brush.horizontalGradient(
            colorStops = arrayOf(
                0f to textColor.copy(alpha = 0.96f),
                stopA to textColor.copy(alpha = 0.96f),
                stopB to textColor.copy(alpha = 0.36f),
                1f to textColor.copy(alpha = 0.36f),
            ),
        )
        Text(
            text = lineText,
            style = MaterialTheme.typography.titleMedium.copy(
                brush = sweepBrush,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                fontWeight = FontWeight.Medium,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.25.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Start,
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ModernControlDock(accent: Color) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        val playCircleSize = maxWidth * 0.185f
        val playGlyphSize = playCircleSize * 0.48f
        val skipIconSize = maxWidth * 0.095f
        val sideIconSize = maxWidth * 0.068f
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
        val shuffleMode = PlayerConnection.shuffleMode
        val shuffleInteractionSource = remember { MutableInteractionSource() }
        val isShufflePressed by shuffleInteractionSource.collectIsPressedAsState()
        val shuffleScale by animateFloatAsState(
            targetValue = if (isShufflePressed) 0.88f else 1.0f,
            animationSpec = VelvetMotion.Springs.TactilePress,
            label = "shuffleScale",
        )

        Box(
            modifier = Modifier
                .scale(shuffleScale)
                .size(48.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = shuffleInteractionSource,
                    indication = null,
                ) {
                    try {
                        haptic.tapFeedback()
                    } catch (_: Exception) {}
                    PlayerConnection.cycleShuffle(context)
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val isSmart = shuffleMode == ShuffleMode.SMART
                Icon(
                    if (isSmart) AppIcons.SmartShuffle else AppIcons.Shuffle,
                    contentDescription = when (shuffleMode) {
                        ShuffleMode.OFF -> "Shuffle off"
                        ShuffleMode.STANDARD -> "Shuffle on"
                        ShuffleMode.SMART -> "Smart Shuffle on"
                    },
                    tint = if (shuffleMode == ShuffleMode.OFF) velvetColors.muted else accent,
                    modifier = Modifier.size(sideIconSize),
                )
                if (shuffleMode != ShuffleMode.OFF) {
                    Spacer(Modifier.height(3.dp))
                    if (isSmart) {
                        Box(
                            modifier = Modifier
                                .width(14.dp)
                                .height(3.dp)
                                .background(accent, CircleShape),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(4.dp)
                                .background(accent, CircleShape),
                        )
                    }
                }
            }
        }

        val prevInteractionSource = remember { MutableInteractionSource() }
        val isPrevPressed by prevInteractionSource.collectIsPressedAsState()
        val prevScale by animateFloatAsState(
            targetValue = if (isPrevPressed) 0.86f else 1.0f,
            animationSpec = VelvetMotion.Springs.TactilePress,
            label = "prevScale",
        )

        Box(
            modifier = Modifier
                .scale(prevScale)
                .size(52.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = prevInteractionSource,
                    indication = null,
                ) {
                    try {
                        haptic.tapFeedback()
                    } catch (_: Exception) {}
                    PlayerConnection.previous()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                AppIcons.SkipPrevious,
                contentDescription = "Previous",
                tint = velvetColors.text,
                modifier = Modifier.size(skipIconSize),
            )
        }

        // Hero Play/Pause button: pure white circle with crisp dark glyph for luxury contrast on any cover gradient
        val playPauseInteractionSource = remember { MutableInteractionSource() }
        val isPressed by playPauseInteractionSource.collectIsPressedAsState()
        val playPauseScale by animateFloatAsState(
            targetValue = if (isPressed) 0.87f else 1.0f,
            animationSpec = spring(dampingRatio = 0.55f, stiffness = 750f),
            label = "playPauseScale",
        )
        val playPauseIconColor = velvetColors.onAccent
        val playVisualState = when {
            PlayerConnection.isBuffering -> 2
            PlayerConnection.isPlaying -> 1
            else -> 0
        }

        Box(
            modifier = Modifier
                .scale(playPauseScale)
                .size(playCircleSize)
                .shadow(
                    elevation = if (isPressed) 3.dp else 10.dp,
                    shape = CircleShape,
                    spotColor = accent.copy(alpha = 0.42f),
                    ambientColor = accent.copy(alpha = 0.22f),
                )
                .clip(CircleShape)
                .background(accent)
                .clickable(
                    interactionSource = playPauseInteractionSource,
                    indication = null,
                ) {
                    try {
                        haptic.tapFeedback()
                    } catch (_: Exception) {}
                    PlayerConnection.togglePlay()
                },
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = playVisualState,
                transitionSpec = {
                    (fadeIn(VelvetMotion.fastTween(150)) + scaleIn(initialScale = 0.86f, animationSpec = VelvetMotion.fastTween(160)))
                        .togetherWith(fadeOut(VelvetMotion.fastTween(110)) + scaleOut(targetScale = 0.86f, animationSpec = VelvetMotion.fastTween(110)))
                },
                label = "nowPlayingPlayPauseMorph",
            ) { state ->
                when (state) {
                    2 -> CircularProgressIndicator(
                        modifier = Modifier.size(playGlyphSize * 0.82f),
                        color = playPauseIconColor,
                        strokeWidth = 2.8.dp,
                    )
                    1 -> Icon(
                        AppIcons.Pause,
                        contentDescription = "Pause",
                        tint = playPauseIconColor,
                        modifier = Modifier.size(playGlyphSize),
                    )
                    else -> Icon(
                        AppIcons.Play,
                        contentDescription = "Play",
                        tint = playPauseIconColor,
                        modifier = Modifier.size(playGlyphSize),
                    )
                }
            }
        }

        val nextInteractionSource = remember { MutableInteractionSource() }
        val isNextPressed by nextInteractionSource.collectIsPressedAsState()
        val nextScale by animateFloatAsState(
            targetValue = if (isNextPressed) 0.86f else 1.0f,
            animationSpec = VelvetMotion.Springs.TactilePress,
            label = "nextScale",
        )

        Box(
            modifier = Modifier
                .scale(nextScale)
                .size(52.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = nextInteractionSource,
                    indication = null,
                ) {
                    try {
                        haptic.tapFeedback()
                    } catch (_: Exception) {}
                    PlayerConnection.next()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                AppIcons.SkipNext,
                contentDescription = "Next",
                tint = velvetColors.text,
                modifier = Modifier.size(skipIconSize),
            )
        }

        val repeatMode = PlayerConnection.repeatMode
        val repeatInteractionSource = remember { MutableInteractionSource() }
        val isRepeatPressed by repeatInteractionSource.collectIsPressedAsState()
        val repeatScale by animateFloatAsState(
            targetValue = if (isRepeatPressed) 0.88f else 1.0f,
            animationSpec = VelvetMotion.Springs.TactilePress,
            label = "repeatScale",
        )

        Box(
            modifier = Modifier
                .scale(repeatScale)
                .size(48.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = repeatInteractionSource,
                    indication = null,
                ) {
                    try {
                        haptic.tapFeedback()
                    } catch (_: Exception) {}
                    PlayerConnection.cycleRepeat()
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    if (repeatMode == Player.REPEAT_MODE_ONE) AppIcons.RepeatOne else AppIcons.Repeat,
                    contentDescription = "Repeat",
                    tint = if (repeatMode == Player.REPEAT_MODE_OFF) velvetColors.muted else accent,
                    modifier = Modifier.size(sideIconSize),
                )
                if (repeatMode != Player.REPEAT_MODE_OFF) {
                    Spacer(Modifier.height(3.dp))
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .background(accent, CircleShape),
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun PlayerBottomCards(
    ultra: Boolean,
    uhqMode: com.velvet.app.playback.UhqUpscalerProcessor.Mode,
    lastUhqProfile: com.velvet.app.playback.UhqUpscalerProcessor.Mode,
    sleep: SleepTimer.State,
    accent: Color,
    onSoundModeSelected: (Boolean, String) -> Unit,
    onQueue: () -> Unit,
    onSleep: () -> Unit,
) {
    val sleepActive = sleep != SleepTimer.State.Off
    val uhqEnabled = uhqMode != com.velvet.app.playback.UhqUpscalerProcessor.Mode.OFF
    val soundModeActive = ultra || uhqEnabled
    val soundModeIndex = when {
        ultra && uhqEnabled -> 3
        uhqEnabled -> 2
        ultra -> 1
        else -> 0
    }
    val preferredUhqMode = if (uhqEnabled) uhqMode else lastUhqProfile
    val preferredUhqId = preferredUhqMode.id
    val offUhqId = com.velvet.app.playback.UhqUpscalerProcessor.Mode.OFF.id
    var showSoundMenu by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val isDark = velvetColors.surface.luminance() < 0.5f

    val ultraInteraction = remember { MutableInteractionSource() }
    val isUltraPressed by ultraInteraction.collectIsPressedAsState()
    val ultraScale by animateFloatAsState(
        targetValue = if (isUltraPressed) 0.93f else 1.0f,
        animationSpec = VelvetMotion.Springs.TactilePress,
        label = "ultraScale",
    )

    val queueInteraction = remember { MutableInteractionSource() }
    val isQueuePressed by queueInteraction.collectIsPressedAsState()
    val queueScale by animateFloatAsState(
        targetValue = if (isQueuePressed) 0.93f else 1.0f,
        animationSpec = VelvetMotion.Springs.TactilePress,
        label = "queueScale",
    )

    val sleepInteraction = remember { MutableInteractionSource() }
    val isSleepPressed by sleepInteraction.collectIsPressedAsState()
    val sleepScale by animateFloatAsState(
        targetValue = if (isSleepPressed) 0.93f else 1.0f,
        animationSpec = VelvetMotion.Springs.TactilePress,
        label = "sleepScale",
    )

    val dividerColor = velvetColors.text.copy(alpha = if (isDark) 0.14f else 0.10f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.75.dp)
                .background(dividerColor.copy(alpha = if (isDark) 0.08f else 0.08f)),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Button 1: Sound Mode (Off · ULT Bass · UHQ · Both)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .scale(ultraScale)
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(
                        interactionSource = ultraInteraction,
                        indication = null,
                    ) {
                        try {
                            haptic.tapFeedback()
                        } catch (_: Exception) {}
                        showSoundMenu = true
                    },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        AppIcons.UltBass,
                        contentDescription = "Sound Mode",
                        tint = if (soundModeActive) accent else velvetColors.muted,
                        modifier = Modifier.size(24.dp),
                    )
                    if (soundModeActive) {
                        Text(
                            text = when (soundModeIndex) {
                                3 -> "BOTH"
                                2 -> "UHQ"
                                else -> "ULT"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = accent,
                            maxLines = 1,
                        )
                    }
                }
                DropdownMenu(
                    expanded = showSoundMenu,
                    onDismissRequest = { showSoundMenu = false },
                    modifier = Modifier.background(velvetColors.raised),
                ) {
                    val options = listOf(
                        Triple(0, "Off", "Neutral playback"),
                        Triple(1, "ULT Bass", "Deep sub-bass & punch"),
                        Triple(2, "UHQ Upscaler", preferredUhqMode.label),
                        Triple(3, "Both", "ULT Bass + ${preferredUhqMode.label}"),
                    )
                    options.forEach { (idx, title, subtitle) ->
                        val selected = idx == soundModeIndex
                        DropdownMenuItem(
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(
                                                if (selected) accent else velvetColors.muted.copy(alpha = 0.25f),
                                                CircleShape,
                                            ),
                                    )
                                    Column {
                                        Text(
                                            text = title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (selected) accent else velvetColors.text,
                                        )
                                        Text(
                                            text = subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = velvetColors.muted,
                                        )
                                    }
                                }
                            },
                            onClick = {
                                showSoundMenu = false
                                try {
                                    haptic.tapFeedback()
                                } catch (_: Exception) {}
                                when (idx) {
                                    0 -> onSoundModeSelected(false, offUhqId)
                                    1 -> onSoundModeSelected(true, offUhqId)
                                    2 -> onSoundModeSelected(false, preferredUhqId)
                                    else -> onSoundModeSelected(true, preferredUhqId)
                                }
                            },
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .width(0.85.dp)
                    .height(22.dp)
                    .background(dividerColor),
            )

            // Button 2: Queue
            Box(
                modifier = Modifier
                    .weight(1f)
                    .captureOriginOnPress(cornerRadiusDp = 14f)
                    .scale(queueScale)
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(
                        interactionSource = queueInteraction,
                        indication = null,
                    ) {
                        try {
                            haptic.tapFeedback()
                        } catch (_: Exception) {}
                        onQueue()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.QueueMusic,
                    contentDescription = "Queue",
                    tint = velvetColors.text.copy(alpha = 0.80f),
                    modifier = Modifier.size(24.dp),
                )
            }

            Box(
                modifier = Modifier
                    .width(0.85.dp)
                    .height(22.dp)
                    .background(dividerColor),
            )

            // Button 3: Sleep Timer
            Box(
                modifier = Modifier
                    .weight(1f)
                    .captureOriginOnPress(cornerRadiusDp = 14f)
                    .scale(sleepScale)
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(
                        interactionSource = sleepInteraction,
                        indication = null,
                    ) {
                        try {
                            haptic.tapFeedback()
                        } catch (_: Exception) {}
                        onSleep()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.Timer,
                    contentDescription = if (sleepActive) "Sleep Timer (${sleepLabel(sleep)})" else "Sleep Timer",
                    tint = if (sleepActive) accent else velvetColors.muted,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

@Composable
private fun DockButton(icon: ImageVector, label: String, iconSize: Int = 24, tint: Color = velvetColors.text, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.86f else 1f,
        animationSpec = VelvetMotion.Springs.TactilePress,
        label = "dockBtnScale",
    )
    Box(
        Modifier
            .size(48.dp)
            .scale(scale)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    haptic.tapFeedback()
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(iconSize.dp))
    }
}

@Composable
private fun sleepLabel(state: SleepTimer.State): String = when (state) {
    is SleepTimer.State.At -> {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        val lifecycleOwner = LocalLifecycleOwner.current
        LaunchedEffect(state, lifecycleOwner) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    now = System.currentTimeMillis()
                    delay(1000)
                }
            }
        }
        "Sleep " + formatDuration(((state.endsAtMs - now) / 1000).coerceAtLeast(0))
    }
    SleepTimer.State.EndOfSong -> "Sleep: end of song"
    SleepTimer.State.Off -> "Sleep"
}

// ------------------------------------------------------------------ lyrics

private fun currentLine(lines: List<Lyrics.Line>, positionMs: Long): Int {
    val stablePos = sharedSteadyPlace.at(positionMs, PlayerConnection.current?.id)
    return LyricsTiming.lineAt(lines, stablePos)
}

@Composable
private fun FullLyrics(
    state: LyricsUiState,
    position: Long,
    onRequest: () -> Unit,
    onClose: () -> Unit,
) {
    val songId = PlayerConnection.current?.id.orEmpty()
    val targetLang = remember { com.velvet.app.data.LyricsTranslator.defaultTargetLanguage() }
    val targetLabel = remember(targetLang) { com.velvet.app.data.LyricsTranslator.languageDisplayName(targetLang) }
    var translateEnabled by remember(songId) { mutableStateOf(false) }
    var translatedLines by remember(songId) { mutableStateOf<List<String>?>(null) }
    var translating by remember(songId) { mutableStateOf(false) }
    var translateFailed by remember(songId) { mutableStateOf(false) }

    LaunchedEffect(translateEnabled, state, songId, targetLang) {
        if (!translateEnabled || state !is LyricsUiState.Found || translatedLines != null) return@LaunchedEffect
        val sourceLines = if (state.result.synced) {
            state.result.lines.map { it.text }
        } else {
            state.result.plain.lines()
        }
        translating = true
        translateFailed = false
        val fetched = runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.velvet.app.data.LyricsTranslator.translateLines(
                    client = VelvetApp.http,
                    songId = songId,
                    lines = sourceLines,
                    targetLang = targetLang,
                )
            }
        }.getOrNull()
        translating = false
        if (fetched != null) {
            translatedLines = fetched
        } else {
            translateFailed = true
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        PaperBackground()
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PanelIconButton(Icons.Default.Close, "Close lyrics", onClick = onClose)
                Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
                    Text("Lyrics", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        PlayerConnection.current?.title.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = velvetColors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state is LyricsUiState.Found) {
                    val pillBg = if (translateEnabled) velvetColors.accent.copy(alpha = 0.2f) else velvetColors.raised
                    val pillText = if (translateEnabled) velvetColors.accentText else velvetColors.text
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(pillBg)
                            .clickable {
                                if (translateFailed) {
                                    translateFailed = false
                                    translatedLines = null
                                    translateEnabled = true
                                } else {
                                    translateEnabled = !translateEnabled
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = when {
                                translating -> "Translating…"
                                translateFailed -> "Retry"
                                translateEnabled -> targetLabel
                                else -> "Translate"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = pillText,
                            maxLines = 1,
                        )
                    }
                }
            }

            when (state) {
                LyricsUiState.Loading -> LoadingBox(Modifier.fillMaxSize())
                LyricsUiState.Missing -> EmptyHint("No lyrics found for this song.")
                LyricsUiState.Failed -> ErrorBox("Couldn't reach the lyrics service.", onRetry = onRequest)
                LyricsUiState.NotRequested -> TextButton(
                    onClick = onRequest,
                    modifier = Modifier.padding(horizontal = 12.dp),
                ) {
                    Text("Look up lyrics")
                }
                is LyricsUiState.Found -> LyricsText(
                    result = state.result,
                    position = position,
                    translations = if (translateEnabled) translatedLines else null,
                )
            }
        }
    }
}

@Composable
private fun LyricsText(
    result: Lyrics.Result,
    position: Long,
    translations: List<String>? = null,
) {
    val listState = rememberLazyListState()
    val current = if (result.synced) currentLine(result.lines, position) else -1

    LaunchedEffect(current) {
        if (current >= 0) listState.animateScrollToItem((current - 2).coerceAtLeast(0))
    }

    if (result.synced) {
        LazyColumn(state = listState, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp)) {
            itemsIndexed(result.lines) { i, line ->
                val color by animateColorAsState(
                    if (i == current) velvetColors.accentText else velvetColors.muted,
                    tween(180),
                    label = "lyricHighlight",
                )
                val translated = translations?.getOrNull(i).orEmpty()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { PlayerConnection.seekTo(line.timeMs) }
                        .padding(vertical = 8.dp),
                ) {
                    Text(
                        line.text.ifBlank { "♪" },
                        fontSize = 26.sp,
                        lineHeight = 34.sp,
                        fontWeight = FontWeight.Bold,
                        color = color,
                    )
                    if (translated.isNotBlank()) {
                        Text(
                            translated,
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            color = if (i == current) {
                                velvetColors.text.copy(alpha = 0.78f)
                            } else {
                                velvetColors.muted.copy(alpha = 0.65f)
                            },
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    } else {
        val plainLines = remember(result.plain) { result.plain.lines() }
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        ) {
            plainLines.forEachIndexed { i, line ->
                Text(
                    line,
                    fontSize = 22.sp,
                    lineHeight = 32.sp,
                )
                val translated = translations?.getOrNull(i).orEmpty()
                if (translated.isNotBlank()) {
                    Text(
                        translated,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                        color = velvetColors.muted.copy(alpha = 0.75f),
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ sheets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SleepSheet(onDismiss: () -> Unit) {
    val state by SleepTimer.state.collectAsStateWithLifecycle()
    VelvetModalSheet(
        onDismissRequest = onDismiss,
    ) { sheet ->
        Text("Sleep timer", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 22.dp, bottom = 8.dp))
        listOf(5, 15, 30, 45, 60, 90, 120).forEach { minutes ->
            SheetOption("$minutes minutes") { sheet.dismissThen { SleepTimer.start(minutes) } }
        }
        SheetOption("End of song") { sheet.dismissThen { SleepTimer.endOfSong() } }
        if (state != SleepTimer.State.Off) SheetOption("Turn off timer") { sheet.dismissThen { SleepTimer.cancel() } }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SheetOption(label: String, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 15.dp),
    )
}
