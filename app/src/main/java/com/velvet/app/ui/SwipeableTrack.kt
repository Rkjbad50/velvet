package com.velvet.app.ui

import android.widget.Toast
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.velvet.app.VelvetApp
import com.velvet.app.data.Song
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Provides the app-level [SnackbarHostState] so [SwipeableTrack] can show "Change" actions. */
val LocalSwipeSnackbar = compositionLocalOf<SnackbarHostState?> { null }

internal enum class SwipeAction { NONE, QUEUE, LIKE_OR_PLAYLIST }

/** Pure decision rule for [SwipeableTrack] release handling (unit-testable). */
internal fun resolveSwipeAction(
    offsetPx: Float,
    thresholdPx: Float,
    flickThresholdPx: Float,
    velocityPxPerSec: Float,
    minFlickVelocityPxPerSec: Float = 900f,
): SwipeAction {
    val fastRight = velocityPxPerSec >= minFlickVelocityPxPerSec && offsetPx >= flickThresholdPx
    val fastLeft = velocityPxPerSec <= -minFlickVelocityPxPerSec && offsetPx <= -flickThresholdPx
    return when {
        offsetPx >= thresholdPx || fastRight -> SwipeAction.QUEUE
        offsetPx <= -thresholdPx || fastLeft -> SwipeAction.LIKE_OR_PLAYLIST
        else -> SwipeAction.NONE
    }
}

/**
 * Spotify-style horizontal track swipe wrapper:
 * - Right swipe: add to queue with short confirmation.
 * - Left swipe: save to Liked Songs (with "Change" action to open playlist picker);
 *   if already liked, never unlikes — opens the playlist picker directly.
 */
@Composable
fun SwipeableTrack(
    song: Song,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val openMenu = LocalSongMenu.current
    val snackbar = LocalSwipeSnackbar.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val threshold = remember(density) { with(density) { 72.dp.toPx() } }
    val flickThreshold = remember(density) { with(density) { 48.dp.toPx() } }
    val maxOffset = threshold * 1.5f

    var offset by remember(song.id) { mutableFloatStateOf(0f) }
    var crossed by remember(song.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Box(modifier = Modifier.fillMaxWidth().clipToBounds()) {
        if (offset != 0f) {
            val isRight = offset > 0f
            val reached = abs(offset) >= threshold
            val alreadyLiked = !isRight && song.id in VelvetApp.library.likedIds.value
            val bgColor = velvetColors.accent.copy(alpha = if (reached) 0.30f else 0.14f)
            Row(
                modifier = Modifier
                    .matchParentSize()
                    .background(bgColor)
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (isRight) Arrangement.Start else Arrangement.End,
            ) {
                if (isRight) {
                    Icon(AppIcons.QueueMusic, contentDescription = "Add to queue", tint = velvetColors.accentText, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Queue", style = MaterialTheme.typography.labelLarge, color = velvetColors.accentText)
                } else {
                    Text(
                        if (alreadyLiked) "Playlist" else "Like",
                        style = MaterialTheme.typography.labelLarge,
                        color = velvetColors.accentText,
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        if (alreadyLiked) AppIcons.PlaylistAdd else Icons.Default.Favorite,
                        contentDescription = if (alreadyLiked) "Add to playlist" else "Save to Liked Songs",
                        tint = velvetColors.accentText,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offset.roundToInt(), 0) }
                .draggable(
                    state = rememberDraggableState { delta ->
                        val next = (offset + delta).coerceIn(-maxOffset, maxOffset)
                        val nowCrossed = abs(next) >= threshold
                        if (nowCrossed && !crossed) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        crossed = nowCrossed
                        offset = next
                    },
                    orientation = Orientation.Horizontal,
                    enabled = enabled,
                    onDragStopped = { velocity ->
                        val end = offset
                        val action = resolveSwipeAction(
                            offsetPx = end,
                            thresholdPx = threshold,
                            flickThresholdPx = flickThreshold,
                            velocityPxPerSec = velocity,
                        )
                        if (action != SwipeAction.NONE && !crossed) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        crossed = false
                        when (action) {
                            SwipeAction.QUEUE -> {
                                PlayerConnection.enqueue(song)
                                if (snackbar != null) {
                                    scope.launch {
                                        snackbar.currentSnackbarData?.dismiss()
                                        snackbar.showSnackbar("Added to queue", duration = SnackbarDuration.Short)
                                    }
                                } else {
                                    Toast.makeText(context, "Added to queue", Toast.LENGTH_SHORT).show()
                                }
                            }
                            SwipeAction.LIKE_OR_PLAYLIST -> {
                                if (song.id in VelvetApp.library.likedIds.value) {
                                    openMenu(SongMenuRequest(song, startAtPlaylistPicker = true))
                                } else {
                                    VelvetApp.library.toggleLike(song)
                                    if (snackbar != null) {
                                        scope.launch {
                                            snackbar.currentSnackbarData?.dismiss()
                                            val result = snackbar.showSnackbar(
                                                message = "Added to Liked Songs",
                                                actionLabel = "Change",
                                                duration = SnackbarDuration.Short,
                                            )
                                            if (result == SnackbarResult.ActionPerformed) {
                                                openMenu(SongMenuRequest(song, startAtPlaylistPicker = true))
                                            }
                                        }
                                    } else {
                                        Toast.makeText(context, "Added to Liked Songs", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            SwipeAction.NONE -> Unit
                        }
                        scope.launch {
                            animate(
                                initialValue = end,
                                targetValue = 0f,
                                animationSpec = spring(dampingRatio = 0.78f, stiffness = 440f),
                            ) { v, _ -> offset = v }
                        }
                    },
                ),
        ) {
            content()
        }
    }
}
