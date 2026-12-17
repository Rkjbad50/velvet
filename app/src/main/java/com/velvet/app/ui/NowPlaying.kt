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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
internal fun rememberPosition(intervalMs: Long = 140): Long {
    val songId = PlayerConnection.current?.id
    val isPlaying = PlayerConnection.isPlaying
    val controller = PlayerConnection.controller
    val lifecycleOwner = LocalLifecycleOwner.current
    var position by remember(songId) { mutableLongStateOf(PlayerConnection.positionMs()) }
    LaunchedEffect(controller, songId, isPlaying, intervalMs, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                position = PlayerConnection.positionMs()
                delay(if (isPlaying) intervalMs else maxOf(intervalMs, 240L))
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

@Composable
private fun NowPlayingArtworkCard(
    cardSong: Song,
    artworkSize: Dp,
    artworkCorner: Dp,
    isDark: Boolean,
    artColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.size(artworkSize),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(artworkSize + 22.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            artColor.copy(alpha = 0.45f),
                            artColor.copy(alpha = 0.12f),
                            Color.Transparent,
                        )
                    )
                )
        )
        Box(
            Modifier
                .size(artworkSize)
                .shadow(
                    elevation = 24.dp,
                    shape = RoundedCornerShape(artworkCorner),
                    spotColor = artColor.copy(alpha = 0.60f),
                    ambientColor = artColor.copy(alpha = 0.35f),
                )
                .clip(RoundedCornerShape(artworkCorner)),
            contentAlignment = Alignment.Center,
        ) {
            Artwork(
                url = cardSong.thumb,
                size = artworkSize,
                corner = artworkCorner,
                crossfade = false,
                memoryCacheKey = "np_art_${cardSong.id}",
            )

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = if (isDark) {
                                listOf(
                                    Color.Transparent,
                                    Color.Transparent,
                                    Color(0x330A0C0E),
                                    Color(0x880A0C0E),
                                    Color(0xDD0A0C0E),
                                )
                            } else {
                                listOf(
                                    Color.Transparent,
                                    Color.Transparent,
                                    Color(0x10000000),
                                    Color(0x30000000),
                                    Color(0x55000000),
                                )
                            }
                        )
                    )
            )

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.radialGradient(
                            colors = if (isDark) {
                                listOf(
                                    Color.Transparent,
                                    Color.Transparent,
                                    Color(0x440A0C0E),
                                    Color(0x880A0C0E),
                                )
                            } else {
                                listOf(
                                    Color.Transparent,
                                    Color.Transparent,
                                    Color(0x18000000),
                                    Color(0x40000000),
                                )
                            }
                        )
                    )
            )
        }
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
            coil.Coil.imageLoader(miniContext).enqueue(
                coil.request.ImageRequest.Builder(miniContext)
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
        val subtleAlpha = if (isDark) 0.28f else 0.16f
        Brush.horizontalGradient(
            colors = listOf(
                artColor.copy(alpha = subtleAlpha),
                baseBg,
                baseBg,
            )
        )
    }

    val miniCorner = if (isLiquidGlass) 22.dp else 16.dp
    val miniShape = RoundedCornerShape(miniCorner)
    val miniBgModifier = if (isLiquidGlass) {
        Modifier
            .liquidGlassSurface(shape = miniShape, baseColor = baseBg)
            .background(gradientBrush)
    } else {
        Modifier
            .clip(miniShape)
            .background(baseBg)
            .background(gradientBrush)
            .border(1.dp, velvetColors.glassBorder, miniShape)
    }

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

private sealed interface LyricsState {
    /** Automatic lookup is off in Settings; nothing is sent until the user taps. */
    data object NotRequested : LyricsState
    data object Loading : LyricsState
    data object Missing : LyricsState
    /** LRCLIB couldn't be reached; tapping retries. */
    data object Failed : LyricsState
    class Found(val result: Lyrics.Result) : LyricsState
}

// Compose lint misses the producer's value assignments with this Kotlin toolchain.
@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
private fun rememberLyrics(song: Song, automatic: Boolean, attempt: Int): LyricsState =
    produceState<LyricsState>(LyricsState.Loading, song.id, automatic, attempt) {
        if (!automatic && attempt == 0) {
            value = LyricsState.NotRequested
            return@produceState
        }
        value = LyricsState.Loading
        value = withContext(Dispatchers.IO) {
            try {
                Lyrics.find(VelvetApp.http, song)?.let { LyricsState.Found(it) } ?: LyricsState.Missing
            } catch (e: Exception) {
                LyricsState.Failed
            }
        }
    }.value

/** "OPUS 160K", "OPUS 50K", or "OFFLINE" for downloads; fast-updating stream quality tracker. */
@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
private fun rememberQuality(song: Song, hiRes: Boolean): String {
    val initial = remember(song.id, hiRes) {
        if (VelvetApp.downloads.fileFor(song.id) != null) "OFFLINE"
        else StreamResolver.peek(song.id)?.quality ?: if (hiRes) "OPUS 160K" else "OPUS 50K"
    }
    return produceState(initialValue = initial, song.id, hiRes) {
        repeat(40) {
            if (VelvetApp.downloads.fileFor(song.id) != null) {
                value = "OFFLINE"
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
    val quality = rememberQuality(song, hiRes)
    var lyricsAttempt by remember(song.id) { mutableIntStateOf(0) }
    val lyrics = key(song.id) { rememberLyrics(song, settings.autoLyrics, lyricsAttempt) }
    val requestLyrics: () -> Unit = { lyricsAttempt++ }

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

    // this overlay sits outside the Scaffold, so set the content color it would have provided
    CompositionLocalProvider(LocalContentColor provides velvetColors.text) {
        BoxWithConstraints(
            Modifier.fillMaxSize(),
        ) {
            PaperBackground()
            val accent = velvetColors.accent
            val isDark = velvetColors.surface.luminance() < 0.5f
            val artColor = rememberArtColor(song.thumb, fallback = accent)
            val isPlaying = PlayerConnection.isPlaying
            val lifecycleOwner = LocalLifecycleOwner.current

            // 1. Continuous monotonic breathing bloom evaluated strictly inside drawBehind
            // (zero per-frame recompositions or gradient Brush allocations across the tree).
            var breathPhase by remember { mutableFloatStateOf(0f) }
            LaunchedEffect(isPlaying, lifecycleOwner) {
                if (!isPlaying) return@LaunchedEffect
                lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    var lastNs = withFrameNanos { it }
                    while (isActive) {
                        val nowNs = withFrameNanos { it }
                        val dtSec = ((nowNs - lastNs).coerceIn(0L, 64_000_000L)) / 1_000_000_000f
                        lastNs = nowNs
                        breathPhase = (breathPhase + dtSec * ((2f * Math.PI.toFloat()) / 5.2f)) % (2f * Math.PI.toFloat())
                    }
                }
            }
            val breathActiveState = animateFloatAsState(
                targetValue = if (isPlaying) 1f else 0f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
                label = "artBreathActive",
            )

            // Dynamic cover art accent gradient + radial ambient bloom drawn cleanly on GPU DrawScope
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val pulse = 1f + 0.18f * breathActiveState.value *
                            kotlin.math.sin(breathPhase.toDouble()).toFloat()
                        val breathAlpha = (if (isDark) 0.36f else 0.20f) * pulse
                        val verticalColors = if (isDark) {
                            listOf(
                                artColor.copy(alpha = (breathAlpha * 1.15f).coerceIn(0.12f, 0.55f)),
                                artColor.copy(alpha = (breathAlpha * 0.65f).coerceIn(0.06f, 0.35f)),
                                artColor.copy(alpha = (breathAlpha * 0.25f).coerceIn(0.02f, 0.15f)),
                                Color.Transparent,
                                Color.Transparent,
                            )
                        } else {
                            listOf(
                                artColor.copy(alpha = (breathAlpha * 0.85f).coerceIn(0.06f, 0.26f)),
                                artColor.copy(alpha = (breathAlpha * 0.40f).coerceIn(0.03f, 0.14f)),
                                Color.Transparent,
                                Color.Transparent,
                            )
                        }
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = verticalColors,
                                startY = 0f,
                                endY = 1600f,
                            ),
                        )
                        val bloomHeight = minOf(size.height, 480.dp.toPx())
                        val bloomRadius = (700f * pulse).coerceAtLeast(1f)
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    artColor.copy(alpha = (breathAlpha * 0.90f).coerceIn(0.08f, 0.45f)),
                                    artColor.copy(alpha = (breathAlpha * 0.35f).coerceIn(0.03f, 0.20f)),
                                    Color.Transparent,
                                ),
                                center = Offset(size.width * 0.5f, bloomHeight * 0.5f),
                                radius = bloomRadius,
                            ),
                            size = Size(size.width, bloomHeight),
                        )
                    },
            )

            val gap = if (maxHeight < 720.dp) 6.dp else 10.dp
            val bottomPadding = if (maxHeight < 720.dp) 14.dp else 22.dp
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
                    .pointerInput(song.id) {
                        val slop = viewConfiguration.touchSlop
                        val threshold = (size.width * 0.20f).coerceAtLeast(110f)
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val velocityTracker = VelocityTracker()
                            velocityTracker.addPosition(down.uptimeMillis, down.position)
                            var totalDx = 0f
                            var totalDy = 0f
                            var locked = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.firstOrNull()
                                    ?: break
                                if (!change.pressed) {
                                    if (locked) change.consume()
                                    break
                                }
                                if (change.isConsumed) break
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                val delta = change.positionChange()
                                totalDx += delta.x
                                totalDy += delta.y
                                if (!locked) {
                                    val adx = abs(totalDx)
                                    val ady = abs(totalDy)
                                    if (ady >= slop && ady >= adx) break
                                    if (adx >= slop && adx > ady * 1.25f) {
                                        locked = true
                                        change.consume()
                                    }
                                } else {
                                    change.consume()
                                }
                            }
                            if (!locked) return@awaitEachGesture
                            val velX = runCatching { velocityTracker.calculateVelocity().x }.getOrDefault(0f)
                            val goNext = totalDx < -threshold || (totalDx < -40f && velX < -420f)
                            val goPrev = totalDx > threshold || (totalDx > 40f && velX > 420f)
                            when {
                                goNext -> {
                                    DiagnosticsLogger.i("SWIPE", "page start dir=next dx=$totalDx target=${latestNextSong?.id}")
                                    PlayerConnection.nextFromSwipe { outcome ->
                                        DiagnosticsLogger.i("SWIPE", "page next outcome=$outcome current=${PlayerConnection.current?.id}")
                                        if (outcome == PlayerConnection.AdvanceOutcome.REFILL_STARTED) {
                                            swipeStatusMessage = "Finding similar songs…"
                                        }
                                    }
                                }
                                goPrev -> {
                                    DiagnosticsLogger.i("SWIPE", "page start dir=prev dx=$totalDx target=${latestPrevSong?.id}")
                                    PlayerConnection.previousFromSwipe { outcome ->
                                        DiagnosticsLogger.i("SWIPE", "page prev outcome=$outcome current=${PlayerConnection.current?.id}")
                                    }
                                }
                            }
                        }
                    }
                    .systemBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, bottom = bottomPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Top Bar - Non-overlapping symmetric layout keeping Radio title centered cleanly between controls
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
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
                                .background(if (isDark) Color(0x24FFFFFF) else velvetColors.surface)
                                .border(1.dp, if (isDark) Color(0x1AFFFFFF) else velvetColors.glassBorder, CircleShape)
                                .clickable(onClick = onClose),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowDown,
                                contentDescription = "Close",
                                tint = velvetColors.text,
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
                            "Now Playing",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = if (radioSubtitle != null) 14.sp else 16.sp,
                            ),
                            color = velvetColors.text,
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
                                .background(if (isDark) Color(0x24FFFFFF) else velvetColors.surface)
                                .border(1.dp, if (isDark) Color(0x1AFFFFFF) else velvetColors.glassBorder, CircleShape)
                                .clickable {
                                    showLyrics = true
                                    if (lyrics == LyricsState.NotRequested || lyrics == LyricsState.Failed) requestLyrics()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                AppIcons.Lyrics,
                                contentDescription = "Lyrics",
                                tint = if (showLyrics) accent else velvetColors.text,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(if (isDark) Color(0x24FFFFFF) else velvetColors.surface)
                                .border(1.dp, if (isDark) Color(0x1AFFFFFF) else velvetColors.glassBorder, CircleShape)
                                .clickable { openMenu(SongMenuRequest(song, null)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.MoreVert,
                                contentDescription = "More",
                                tint = velvetColors.text,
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
                LaunchedEffect(song.id) {
                    when (artSettleTracker.onSongChanged(song.id, System.currentTimeMillis())) {
                        SwipeSettleTracker.Outcome.SETTLED -> {
                            DiagnosticsLogger.i("SWIPE", "art settle=SETTLED songId=${song.id}")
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
                    val artworkSize = minOf(maxWidth - 2.dp, maxHeight, 345.dp)
                    if (artworkSize > 16.dp) {
                        val artworkCorner = 24.dp
                        val density = LocalDensity.current
                        val artPx = with(density) { artworkSize.roundToPx() }
                        LaunchedEffect(song.id, prevSong?.id, nextSong?.id, artPx) {
                            listOfNotNull(prevSong, nextSong).forEach { adj ->
                                val url = adj.thumb?.let { com.velvet.app.data.thumbSized(it, artPx) } ?: return@forEach
                                coil.Coil.imageLoader(context).enqueue(
                                    coil.request.ImageRequest.Builder(context)
                                        .data(url)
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
                            modifier = Modifier
                                .fillMaxSize()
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
                                                if (abs(totalDx) >= slop * 0.65f && abs(totalDx) > abs(totalDy) * 1.1f) {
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
                                                                spring(stiffness = 420f, dampingRatio = 0.88f),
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
                                                                spring(stiffness = 420f, dampingRatio = 0.88f),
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
                                                        artDragAnim.animateTo(0f, VelvetPopupMotion.sliderSpring)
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
                                            translationX = offset - stridePx
                                            val s = 0.88f + 0.12f * absProgress
                                            scaleX = s
                                            scaleY = s
                                            alpha = (0.45f + 0.55f * absProgress).coerceIn(0f, 1f)
                                        },
                                    )
                                }
                            }

                            androidx.compose.runtime.key("np_curr_${song.id}") {
                                NowPlayingArtworkCard(
                                    cardSong = song,
                                    artworkSize = artworkSize,
                                    artworkCorner = artworkCorner,
                                    isDark = isDark,
                                    artColor = artColor,
                                    modifier = Modifier.graphicsLayer {
                                        translationX = offset
                                        val s = 1f - 0.10f * absProgress
                                        scaleX = s
                                        scaleY = s
                                        alpha = (1f - 0.25f * absProgress).coerceIn(0f, 1f)
                                    },
                                )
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
                                            translationX = offset + stridePx
                                            val s = 0.88f + 0.12f * absProgress
                                            scaleX = s
                                            scaleY = s
                                            alpha = (0.45f + 0.55f * absProgress).coerceIn(0f, 1f)
                                        },
                                    )
                                }
                            }

                            // Floating Share Button directly positioned underneath top bar's 3-dot icon
                            Box(
                                modifier = Modifier
                                    .size(artworkSize)
                                    .graphicsLayer {
                                        translationX = offset
                                        alpha = (1f - absProgress * 1.4f).coerceIn(0f, 1f)
                                    },
                            ) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 10.dp, end = 6.dp)
                                        .size(42.dp)
                                        .clip(CircleShape)
                                        .background(if (isDark) Color(0x66000000) else velvetColors.surface.copy(alpha = 0.92f))
                                        .border(1.dp, if (isDark) Color(0x33FFFFFF) else velvetColors.glassBorder, CircleShape)
                                        .clickable { shareSong(context, song) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Default.Share,
                                        contentDescription = "Share",
                                        tint = if (isDark) Color.White else velvetColors.text,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(gap))

                // Track Info & Favorite Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            song.title,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 22.sp,
                            ),
                            color = velvetColors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        if (song.artistCredits.any { !it.url.isNullOrBlank() }) {
                            ArtistCreditsText(
                                song = song,
                                onArtistClick = { ref -> nav.open(Route.Artist(ref)) },
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
                                color = velvetColors.muted,
                            )
                        } else {
                            Text(
                                song.artist,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 15.sp,
                                ),
                                color = velvetColors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (openArtist != null) Modifier.clickable(onClick = openArtist) else Modifier,
                            )
                        }
                    }

                    // Heart/Favorite inside circular button with glowing theme accent border
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(velvetColors.surface)
                            .border(1.5.dp, accent, CircleShape)
                            .clickable { VelvetApp.library.toggleLike(song) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = if (liked) "Unlike" else "Like",
                            tint = accent,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                Spacer(Modifier.height(gap))

                // Dynamic Seekbar & Timers (decoupled composable so live ticks never recompose full player)
                SeekbarTimelineSection(
                    song = song,
                    quality = quality,
                    hiRes = hiRes,
                    accent = accent,
                    seekbarStyle = "WIDE",
                )

                Spacer(Modifier.height(gap))

                // Playback Controls Dock (Clicky, Spring-Responsive & Accent Themed)
                ModernControlDock(accent = accent)

                Spacer(Modifier.height(gap))

                // Bottom 3 Action Cards (ULT Bass, Queue, Sleep Timer)
                PlayerBottomCards(
                    ultra = ultra,
                    sleep = sleep,
                    accent = accent,
                    onUltraToggle = { VelvetApp.library.updateEq { it.copy(ultra = !it.ultra) } },
                    onQueue = { showQueue = true },
                    onSleep = { showSleep = true },
                )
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
        WavySeekBar(
            songId = song.id,
            progress = progress,
            isPlaying = isPlaying,
            modifier = Modifier.fillMaxWidth().height(42.dp),
            playedColor = accent,
            playheadColor = accent,
            unplayedColor = accent.copy(alpha = 0.22f),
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
                    fontWeight = FontWeight.Light,
                    letterSpacing = 0.85.sp,
                ),
                color = accent.copy(alpha = 0.88f),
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
    lyrics: LyricsState,
    onRequest: () -> Unit,
    onClose: () -> Unit,
) {
    val position = rememberPosition(160)
    FullLyrics(lyrics, position, onRequest = onRequest, onClose = onClose)
}

@Composable
private fun ModernControlDock(accent: Color) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp),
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
                .size(46.dp)
                .clip(CircleShape)
                .background(velvetColors.surface)
                .border(1.dp, if (shuffleMode != ShuffleMode.OFF) accent else velvetColors.glassBorder, CircleShape)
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
            when (shuffleMode) {
                ShuffleMode.OFF -> {
                    Icon(
                        AppIcons.Shuffle,
                        contentDescription = "Shuffle off",
                        tint = velvetColors.muted,
                        modifier = Modifier.size(22.dp),
                    )
                }
                ShuffleMode.STANDARD -> {
                    Icon(
                        AppIcons.Shuffle,
                        contentDescription = "Shuffle on",
                        tint = accent,
                        modifier = Modifier.size(22.dp),
                    )
                }
                ShuffleMode.SMART -> {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            AppIcons.Shuffle,
                            contentDescription = "Smart Shuffle on",
                            tint = accent,
                            modifier = Modifier.size(22.dp),
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-4).dp)
                                .size(9.dp)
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
                .size(48.dp)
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
                modifier = Modifier.size(30.dp),
            )
        }

        // Tactile Smooth Play/Pause Button (shows Pause/Spinner smoothly without jerking or blocking Pause taps)
        val playPauseInteractionSource = remember { MutableInteractionSource() }
        val isPressed by playPauseInteractionSource.collectIsPressedAsState()
        val playPauseScale by animateFloatAsState(
            targetValue = if (isPressed) 0.90f else 1.0f,
            animationSpec = VelvetMotion.Springs.TactilePress,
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
                .size(68.dp)
                .shadow(
                    elevation = if (isPressed) 8.dp else 18.dp,
                    shape = CircleShape,
                    spotColor = accent.copy(alpha = 0.65f),
                    ambientColor = accent.copy(alpha = 0.45f),
                )
                .clip(CircleShape)
                .background(accent)
                .clickable(
                    interactionSource = playPauseInteractionSource,
                    indication = null,
                ) {
                    try {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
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
                        modifier = Modifier.size(28.dp),
                        color = playPauseIconColor,
                        strokeWidth = 3.dp,
                    )
                    1 -> Icon(
                        AppIcons.Pause,
                        contentDescription = "Pause",
                        tint = playPauseIconColor,
                        modifier = Modifier.size(32.dp),
                    )
                    else -> Icon(
                        AppIcons.Play,
                        contentDescription = "Play",
                        tint = playPauseIconColor,
                        modifier = Modifier.size(32.dp),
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
                .size(48.dp)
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
                modifier = Modifier.size(30.dp),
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
                .size(46.dp)
                .clip(CircleShape)
                .background(velvetColors.surface)
                .border(1.dp, if (repeatMode != Player.REPEAT_MODE_OFF) accent else velvetColors.glassBorder, CircleShape)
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
            Icon(
                if (repeatMode == Player.REPEAT_MODE_ONE) AppIcons.RepeatOne else AppIcons.Repeat,
                contentDescription = "Repeat",
                tint = if (repeatMode == Player.REPEAT_MODE_OFF) velvetColors.muted else accent,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun PlayerBottomCards(
    ultra: Boolean,
    sleep: SleepTimer.State,
    accent: Color,
    onUltraToggle: () -> Unit,
    onQueue: () -> Unit,
    onSleep: () -> Unit,
) {
    val sleepActive = sleep != SleepTimer.State.Off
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

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Card 1: ULT Bass (Tactile spring bounce)
        Box(
            modifier = Modifier
                .weight(1f)
                .scale(ultraScale)
                .height(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .then(
                    if (ultra) {
                        Modifier
                            .background(Brush.verticalGradient(listOf(accent.copy(alpha = if (isDark) 0.22f else 0.14f), accent.copy(alpha = if (isDark) 0.08f else 0.04f))))
                            .border(1.5.dp, accent, RoundedCornerShape(16.dp))
                    } else {
                        Modifier
                            .background(velvetColors.surface)
                            .border(1.dp, velvetColors.glassBorder, RoundedCornerShape(16.dp))
                    }
                )
                .clickable(
                    interactionSource = ultraInteraction,
                    indication = null,
                ) {
                    try {
                        haptic.tapFeedback()
                    } catch (_: Exception) {}
                    onUltraToggle()
                }
                .padding(horizontal = 6.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    AppIcons.VolumeUp,
                    contentDescription = "ULT Bass",
                    tint = if (ultra) accent else velvetColors.muted,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "ULT Bass",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                    ),
                    color = if (ultra) (if (isDark) Color.White else accent) else velvetColors.muted,
                )
            }
        }

        // Card 2: Queue (Tactile spring bounce)
        Box(
            modifier = Modifier
                .weight(1f)
                .captureOriginOnPress(cornerRadiusDp = 16f)
                .scale(queueScale)
                .height(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(velvetColors.surface)
                .border(1.dp, velvetColors.glassBorder, RoundedCornerShape(16.dp))
                .clickable(
                    interactionSource = queueInteraction,
                    indication = null,
                ) {
                    try {
                        haptic.tapFeedback()
                    } catch (_: Exception) {}
                    onQueue()
                }
                .padding(horizontal = 6.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    AppIcons.QueueMusic,
                    contentDescription = "Queue",
                    tint = velvetColors.text,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Queue",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                    ),
                    color = velvetColors.text,
                )
            }
        }

        // Card 3: Sleep Timer (Tactile spring bounce)
        Box(
            modifier = Modifier
                .weight(1f)
                .captureOriginOnPress(cornerRadiusDp = 16f)
                .scale(sleepScale)
                .height(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .then(
                    if (sleepActive) {
                        Modifier
                            .background(Brush.verticalGradient(listOf(accent.copy(alpha = if (isDark) 0.22f else 0.14f), accent.copy(alpha = if (isDark) 0.08f else 0.04f))))
                            .border(1.5.dp, accent, RoundedCornerShape(16.dp))
                    } else {
                        Modifier
                            .background(velvetColors.surface)
                            .border(1.dp, velvetColors.glassBorder, RoundedCornerShape(16.dp))
                    }
                )
                .clickable(
                    interactionSource = sleepInteraction,
                    indication = null,
                ) {
                    try {
                        haptic.tapFeedback()
                    } catch (_: Exception) {}
                    onSleep()
                }
                .padding(horizontal = 6.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    AppIcons.Timer,
                    contentDescription = "Sleep Timer",
                    tint = if (sleepActive) accent else velvetColors.muted,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (sleepActive) sleepLabel(sleep) else "Sleep Timer",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                    ),
                    color = if (sleepActive) (if (isDark) Color.White else velvetColors.text) else velvetColors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
        LaunchedEffect(state) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1000)
            }
        }
        "Sleep " + formatDuration(((state.endsAtMs - now) / 1000).coerceAtLeast(0))
    }
    SleepTimer.State.EndOfSong -> "Sleep: end of song"
    SleepTimer.State.Off -> "Sleep"
}

// ------------------------------------------------------------------ lyrics

private fun currentLine(lines: List<Lyrics.Line>, positionMs: Long): Int =
    lines.indexOfLast { it.timeMs <= positionMs + 300 }

@Composable
private fun FullLyrics(
    state: LyricsState,
    position: Long,
    onRequest: () -> Unit,
    onClose: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        PaperBackground()
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                PanelIconButton(Icons.Default.Close, "Close lyrics", onClick = onClose)
                Column(Modifier.padding(start = 12.dp)) {
                    Text("Lyrics", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        PlayerConnection.current?.title.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = velvetColors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            when (state) {
                LyricsState.Loading -> LoadingBox(Modifier.fillMaxSize())
                LyricsState.Missing -> EmptyHint("No lyrics found for this song.")
                LyricsState.Failed -> ErrorBox("Couldn't reach the lyrics service.", onRetry = onRequest)
                LyricsState.NotRequested -> TextButton(
                    onClick = onRequest,
                    modifier = Modifier.padding(horizontal = 12.dp),
                ) {
                    Text("Look up lyrics")
                }
                is LyricsState.Found -> LyricsText(state.result, position)
            }
        }
    }
}

@Composable
private fun LyricsText(result: Lyrics.Result, position: Long) {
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
                Text(
                    line.text.ifBlank { "♪" },
                    fontSize = 26.sp,
                    lineHeight = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = color,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { PlayerConnection.seekTo(line.timeMs) }
                        .padding(vertical = 8.dp),
                )
            }
        }
    } else {
        Text(
            result.plain,
            fontSize = 22.sp,
            lineHeight = 32.sp,
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        )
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
