package com.velvet.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import com.velvet.app.VelvetApp
import com.velvet.app.data.Song
import com.velvet.app.playback.QueueItem
import com.velvet.app.playback.ShuffleMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class QueueSheetAnchor { Dismiss, Peek, Expanded }

/** Pure settle decision shared by header drag, nested fling and pill toggle. */
internal fun queueSheetAnchor(
    currentHeightPx: Float,
    velocityY: Float,
    peekHeightPx: Float,
    expandedHeightPx: Float,
): QueueSheetAnchor {
    val midPoint = (peekHeightPx + expandedHeightPx) / 2f
    val dismissThreshold = peekHeightPx * 0.5f
    return when {
        velocityY < -400f -> QueueSheetAnchor.Expanded
        velocityY > 600f && currentHeightPx > peekHeightPx + 40f -> QueueSheetAnchor.Peek
        velocityY > 600f -> QueueSheetAnchor.Dismiss
        currentHeightPx > midPoint -> QueueSheetAnchor.Expanded
        currentHeightPx > dismissThreshold -> QueueSheetAnchor.Peek
        else -> QueueSheetAnchor.Dismiss
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun QueueSheet(
    maxHeight: Dp,
    onDismiss: () -> Unit,
) {
    val queueState = PlayerConnection.queueState
    val current = PlayerConnection.current
    val isQueueLocked = PlayerConnection.isQueueLocked
    val libraryData by VelvetApp.library.data.collectAsStateWithLifecycle()
    val isDragReorderEnabled = !isQueueLocked
    val openMenu = LocalSongMenu.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()

    // Strict three-stop queue sheet: HIDDEN 0%, PARTIAL ~68% (initial/rest), EXPANDED ~94% (below status bar).
    val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
    val maxHeightPx = with(density) { maxHeight.toPx() }
    val safeExpandedMax = (maxHeightPx - statusBarTopPx - with(density) { 4.dp.toPx() }).coerceAtLeast(1f)
    val expandedHeightPx = minOf(maxHeightPx * 0.94f, safeExpandedMax)
    val peekHeightPx = (maxHeightPx * 0.68f).coerceAtMost(expandedHeightPx)
    val sheetHeight = remember { Animatable(0f) }
    var activeDragHeightPx by remember { mutableFloatStateOf(Float.NaN) }
    var sheetJob by remember { mutableStateOf<Job?>(null) }
    var sheetTargetAnchor by remember { mutableStateOf(QueueSettleTarget.Peek) }
    var sheetDragStartAnchor by remember { mutableStateOf(QueueSettleTarget.Peek) }
    var activeSession by remember { mutableStateOf<QueueVerticalSession?>(null) }
    var isPointerDown by remember { mutableStateOf(false) }
    var sessionPreFlingHandled by remember { mutableStateOf(false) }

    fun liveHeightPx(): Float = if (!activeDragHeightPx.isNaN()) activeDragHeightPx else sheetHeight.value

    fun animateSheetTo(targetPx: Float, targetAnchor: QueueSettleTarget) {
        val startH = liveHeightPx()
        sheetTargetAnchor = targetAnchor
        activeDragHeightPx = Float.NaN
        sheetJob?.cancel()
        sheetJob = coroutineScope.launch {
            if (abs(sheetHeight.value - startH) > 0.5f) {
                sheetHeight.snapTo(startH)
            }
            sheetHeight.animateTo(
                targetValue = targetPx.coerceIn(0f, expandedHeightPx),
                animationSpec = VelvetMotion.Springs.WindowOpen,
            )
            sheetJob = null
        }
    }

    fun dismissWithAnimation() {
        val startH = liveHeightPx()
        sheetTargetAnchor = QueueSettleTarget.Hidden
        activeSession = null
        sessionPreFlingHandled = false
        activeDragHeightPx = Float.NaN
        sheetJob?.cancel()
        sheetJob = coroutineScope.launch {
            if (abs(sheetHeight.value - startH) > 0.5f) {
                sheetHeight.snapTo(startH)
            }
            sheetHeight.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = 0.84f,
                    stiffness = 460f,
                ),
            )
            sheetJob = null
            onDismiss()
        }
    }

    fun anchorAtHeight(h: Float): QueueSettleTarget =
        QueueScrollPolicy.nearestThreeStopAnchor(h, peekHeightPx, expandedHeightPx)

    fun captureTouchSessionAnchor(): QueueSettleTarget {
        val h = liveHeightPx()
        if (h >= expandedHeightPx - 4f) return QueueSettleTarget.Expanded
        if (sheetJob != null && sheetTargetAnchor != QueueSettleTarget.Hidden) return sheetTargetAnchor
        return if (abs(h - peekHeightPx) <= abs(h - expandedHeightPx)) {
            QueueSettleTarget.Peek
        } else {
            QueueSettleTarget.Expanded
        }
    }

    fun settleSheet(velocityY: Float, startAnchorOverride: QueueSettleTarget? = null) {
        val currentH = liveHeightPx()
        val startAnchor = startAnchorOverride ?: anchorAtHeight(currentH)
        when (
            QueueScrollPolicy.resolveThreeStopAnchor(
                startAnchor = startAnchor,
                currentHeightPx = currentH,
                velocityY = velocityY,
                peekHeightPx = peekHeightPx,
                expandedHeightPx = expandedHeightPx,
                density = density.density,
            )
        ) {
            QueueSettleTarget.Expanded -> animateSheetTo(expandedHeightPx, QueueSettleTarget.Expanded)
            QueueSettleTarget.Peek -> animateSheetTo(peekHeightPx, QueueSettleTarget.Peek)
            QueueSettleTarget.Hidden -> dismissWithAnimation()
        }
    }

    LaunchedEffect(expandedHeightPx, peekHeightPx) {
        if (liveHeightPx() < 1f) {
            // Initial invoke rests at STATE_HALF (~68%), not EXPANDED. Track same sheetJob as other motion.
            animateSheetTo(peekHeightPx, QueueSettleTarget.Peek)
        }
    }

    // Spotify Multi-Select State
    var selectedQids by remember { mutableStateOf(emptySet<String>()) }

    // Smooth Drag-to-Reorder State (zero Compose recomposition per pixel)
    val listState = rememberLazyListState()
    var draggingQid by remember { mutableStateOf<String?>(null) }
    var dragIsUserQueue by remember { mutableStateOf(false) }
    var dragCurrentIndex by remember { mutableIntStateOf(-1) }
    var dragStartIndex by remember { mutableIntStateOf(-1) }
    val dragAbsY = remember { mutableFloatStateOf(0f) }
    var dragStartVersion by remember { mutableLongStateOf(-1L) }
    var dragFingerViewportY by remember { mutableFloatStateOf(-1f) }
    var listWindowLeft by remember { mutableFloatStateOf(0f) }
    var listWindowTop by remember { mutableFloatStateOf(0f) }
    var listViewportHeightPx by remember { mutableFloatStateOf(0f) }

    // Window-space hit-test bounds for every visible `≡` drag handle (plain HashMap to avoid snapshot writes on scroll).
    val handleWindowBounds = remember { HashMap<String, Pair<Rect, Boolean>>() }
    var dragStartWindowY by remember { mutableFloatStateOf(0f) }
    var dragCurrWindowY by remember { mutableFloatStateOf(0f) }
    var dragStartRowTopViewportY by remember { mutableFloatStateOf(0f) }
    var dropSettlingQid by remember { mutableStateOf<String?>(null) }
    var dropSettleStartTopY by remember { mutableFloatStateOf(0f) }
    // Starts at 1f on release frame synchronously so frame 0 NEVER teleports to targetTop before springing!
    var dropSettlingPrimed by remember { mutableStateOf(false) }
    val dropSettlingAnim = remember { Animatable(0f) }
    var dropSettlingJob by remember { mutableStateOf<Job?>(null) }

    var previewUserQueue by remember { mutableStateOf(queueState.userQueue) }
    var previewUpNext by remember { mutableStateOf(queueState.upNext) }

    LaunchedEffect(queueState.userQueue, queueState.upNext, draggingQid, dropSettlingQid) {
        if (draggingQid == null && dropSettlingQid == null) {
            previewUserQueue = queueState.userQueue
            previewUpNext = queueState.upNext
        }
    }

    val holdPreview = draggingQid != null || dropSettlingQid != null
    val displayUserQueue = if (holdPreview && dragIsUserQueue) previewUserQueue else queueState.userQueue
    val displayUpNext = if (holdPreview && !dragIsUserQueue) previewUpNext else queueState.upNext

    LaunchedEffect(displayUserQueue, displayUpNext, isQueueLocked) {
        if (isQueueLocked) {
            if (selectedQids.isNotEmpty()) selectedQids = emptySet()
        } else if (selectedQids.isNotEmpty()) {
            val valid = HashSet<String>(displayUserQueue.size + displayUpNext.size)
            displayUserQueue.forEach { valid.add(it.qid) }
            displayUpNext.forEach { valid.add(it.qid) }
            val filtered = selectedQids.intersect(valid)
            if (filtered != selectedQids) selectedQids = filtered
        }
    }

    BackHandler {
        when {
            draggingQid != null -> {
                draggingQid = null
                dragCurrentIndex = -1
                dragStartIndex = -1
                dragAbsY.floatValue = 0f
                dragFingerViewportY = -1f
                previewUserQueue = queueState.userQueue
                previewUpNext = queueState.upNext
            }
            selectedQids.isNotEmpty() -> selectedQids = emptySet()
            else -> dismissWithAnimation()
        }
    }

    val fallbackRowHeightPx = with(density) { 64.dp.toPx() }
    val autoScrollEdgeZonePx = with(density) { 64.dp.toPx() }

    fun getMeasuredRowHeightPx(): Float {
        val rowInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
            val keyStr = info.key as? String ?: return@firstOrNull false
            !keyStr.startsWith("section_") && !keyStr.startsWith("now_playing_") && !keyStr.startsWith("empty_")
        }
        return rowInfo?.size?.toFloat()?.coerceAtLeast(32f) ?: fallbackRowHeightPx
    }

    fun computeDraggedOffsetY(qid: String): Float {
        if (dropSettlingQid == qid) return dropSettlingAnim.value
        if (draggingQid != qid) return 0f
        val laidOut = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == qid }
        val desiredTopViewport = dragStartRowTopViewportY + (dragCurrWindowY - dragStartWindowY)
        return if (laidOut != null) {
            desiredTopViewport - laidOut.offset.toFloat()
        } else {
            dragAbsY.floatValue - (dragCurrentIndex - dragStartIndex) * getMeasuredRowHeightPx()
        }
    }

    fun resetDragState() {
        draggingQid = null
        dragCurrentIndex = -1
        dragStartIndex = -1
        dragAbsY.floatValue = 0f
        dragFingerViewportY = -1f
        dragStartVersion = -1L
    }

    val onDragStart: (String, Boolean) -> Unit = { qid, inUserQueue ->
        if (isDragReorderEnabled) {
            val initialList = if (inUserQueue) queueState.userQueue else queueState.upNext
            val startIdx = initialList.indexOfFirst { it.qid == qid }
            if (startIdx >= 0) {
                dropSettlingJob?.cancel()
                dropSettlingJob = null
                dropSettlingQid = null
                selectedQids = emptySet()
                previewUserQueue = queueState.userQueue
                previewUpNext = queueState.upNext
                dragIsUserQueue = inUserQueue
                dragStartIndex = startIdx
                dragCurrentIndex = startIdx
                dragAbsY.floatValue = 0f
                dragStartVersion = PlayerConnection.queueManager.queueVersion
                draggingQid = qid
                try { haptic.performHapticFeedback(HapticFeedbackType.LongPress) } catch (_: Exception) {}
            }
        }
    }

    val onDragCancel: () -> Unit = {
        resetDragState()
        previewUserQueue = queueState.userQueue
        previewUpNext = queueState.upNext
    }

    val evaluateDragSwaps: () -> Unit = evaluate@{
        val activeQid = draggingQid ?: return@evaluate
        if (PlayerConnection.queueManager.queueVersion != dragStartVersion) {
            onDragCancel()
            return@evaluate
        }
        val workingList = if (dragIsUserQueue) previewUserQueue else previewUpNext
        if (workingList.size <= 1 || dragCurrentIndex !in workingList.indices) return@evaluate

        val visibleByKey = listState.layoutInfo.visibleItemsInfo.associateBy { it.key }
        val curInfo = visibleByKey[activeQid]
        val rowH = curInfo?.size?.toFloat()?.coerceAtLeast(32f) ?: getMeasuredRowHeightPx()
        val desiredTopViewport = dragStartRowTopViewportY + (dragCurrWindowY - dragStartWindowY)
        val desiredCenterViewport = desiredTopViewport + rowH * 0.5f

        val curIdx = dragCurrentIndex
        val slotTopEstimate = curInfo?.offset?.toFloat() ?: desiredTopViewport
        val deadzone = rowH * 0.04f

        val prevCenter = if (curIdx > 0) {
            val prevKey = workingList[curIdx - 1].qid
            visibleByKey[prevKey]?.let { it.offset + it.size * 0.5f } ?: (slotTopEstimate - rowH * 0.5f)
        } else {
            Float.NEGATIVE_INFINITY
        }
        val nextCenter = if (curIdx < workingList.lastIndex) {
            val nextKey = workingList[curIdx + 1].qid
            visibleByKey[nextKey]?.let { it.offset + it.size * 0.5f } ?: (slotTopEstimate + rowH * 1.5f)
        } else {
            Float.POSITIVE_INFINITY
        }

        val targetIdx = when {
            curIdx > 0 && desiredCenterViewport < prevCenter - deadzone -> curIdx - 1
            curIdx < workingList.lastIndex && desiredCenterViewport > nextCenter + deadzone -> curIdx + 1
            else -> curIdx
        }
        if (targetIdx != curIdx) {
            val updated = workingList.toMutableList()
            val movedItem = updated.removeAt(curIdx)
            updated.add(targetIdx, movedItem)
            if (dragIsUserQueue) previewUserQueue = updated else previewUpNext = updated
            dragCurrentIndex = targetIdx
            haptic.tapFeedback()
        }
    }

    val finishDrag: () -> Unit = {
        val activeQid = draggingQid
        val rowH = getMeasuredRowHeightPx()
        val maxTop = (listViewportHeightPx - rowH * 0.85f).coerceAtLeast(0f)
        val releaseTopY = (dragStartRowTopViewportY + (dragCurrWindowY - dragStartWindowY))
            .coerceIn(-rowH * 0.15f, maxTop)
        val targetIndex = dragCurrentIndex
        val startVersion = dragStartVersion
        resetDragState()
        if (
            activeQid != null &&
            QueueGesturePolicy.canCommitDrag(
                currentVersion = PlayerConnection.queueManager.queueVersion,
                startVersion = startVersion,
                isLocked = isQueueLocked,
                targetIndex = targetIndex,
            )
        ) {
            // OpenCV-measured Spotify drop settle:
            // - Frame 0 locked synchronously at releaseTopY (zero teleport/jerk)
            // - 220ms symmetric AccelerateDecelerate S-curve, ZERO overshoot/bounce
            // - Elevated subtle tint & zIndex stay active strictly until rest frame
            // - Final queue index commits atomically ONCE when settle completes
            dropSettleStartTopY = releaseTopY
            dropSettlingPrimed = false
            dropSettlingJob?.cancel()
            dropSettlingQid = activeQid
            dropSettlingJob = coroutineScope.launch {
                dropSettlingAnim.snapTo(1f)
                dropSettlingPrimed = true
                dropSettlingAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = 220,
                        easing = androidx.compose.animation.core.CubicBezierEasing(0.42f, 0.0f, 0.58f, 1.0f),
                    ),
                )
                if (QueueGesturePolicy.canCommitDrag(
                        currentVersion = PlayerConnection.queueManager.queueVersion,
                        startVersion = startVersion,
                        isLocked = isQueueLocked,
                        targetIndex = targetIndex,
                    )
                ) {
                    PlayerConnection.reorder(activeQid, targetIndex)
                }
                if (dropSettlingQid == activeQid) dropSettlingQid = null
                dropSettlingPrimed = false
                dropSettlingJob = null
            }
        } else {
            previewUserQueue = queueState.userQueue
            previewUpNext = queueState.upNext
        }
    }

    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestEvaluateDragSwaps by rememberUpdatedState(evaluateDragSwaps)
    val latestFinishDrag by rememberUpdatedState(finishDrag)
    val latestOnDragCancel by rememberUpdatedState(onDragCancel)

    // 120Hz frame-synchronized auto-scroll near edges; swapped items stay locked under the finger via computeDraggedOffsetY.
    LaunchedEffect(draggingQid) {
        if (draggingQid == null) return@LaunchedEffect
        var lastNs = withFrameNanos { it }
        while (isActive && draggingQid != null) {
            val nowNs = withFrameNanos { it }
            val dtSec = ((nowNs - lastNs).coerceIn(1_000_000L, 48_000_000L)) / 1_000_000_000f
            lastNs = nowNs
            val viewportH = listViewportHeightPx
            val curY = dragFingerViewportY
            if (curY >= 0f && viewportH > autoScrollEdgeZonePx * 2f) {
                val baseSpeed = when {
                    curY < autoScrollEdgeZonePx ->
                        -QueueGesturePolicy.autoScrollSpeedPx(autoScrollEdgeZonePx - curY, autoScrollEdgeZonePx)
                    curY > viewportH - autoScrollEdgeZonePx ->
                        QueueGesturePolicy.autoScrollSpeedPx(curY - (viewportH - autoScrollEdgeZonePx), autoScrollEdgeZonePx)
                    else -> 0f
                }
                if (abs(baseSpeed) > 0.01f) {
                    val stepPx = baseSpeed * (dtSec * 60f)
                    val scrolled = listState.scrollBy(stepPx)
                    if (abs(scrolled) > 0.01f) {
                        latestEvaluateDragSwaps()
                    }
                }
            }
        }
    }

    // Velocity-independent single-step 3-stop nested scrolling with session start-of-touch locking:
    // 1 touch session = 1 transition (Hidden 0% <-> Peek ~68% <-> Expanded ~94%), locking inner list
    // during Half -> Full and clamping Full -> Half before a separate gesture closes.
    fun atExpanded(): Boolean = liveHeightPx() >= expandedHeightPx - 2f
    fun atPeek(): Boolean = abs(liveHeightPx() - peekHeightPx) <= 4f

    fun ensureTouchSession(): QueueVerticalSession =
        activeSession ?: QueueVerticalSession(
            startAnchor = captureTouchSessionAnchor(),
            startListAtTop = !listState.canScrollBackward,
        ).also {
            activeSession = it
            sessionPreFlingHandled = false
        }

    val sheetNestedScroll = remember(expandedHeightPx, peekHeightPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (draggingQid != null) return Offset.Zero
                val session = if (source == NestedScrollSource.UserInput) {
                    ensureTouchSession().also {
                        if (sheetJob != null) {
                            activeDragHeightPx = liveHeightPx()
                            sheetJob?.cancel()
                            sheetJob = null
                        }
                    }
                } else {
                    activeSession ?: return Offset.Zero
                }
                if (sheetJob != null) return Offset.Zero
                val h = liveHeightPx()
                val step = QueueScrollPolicy.onPreScrollSession(
                    session = session,
                    deltaY = available.y,
                    currentHeightPx = h,
                    peekHeightPx = peekHeightPx,
                    expandedHeightPx = expandedHeightPx,
                )
                if (step.consumedY == 0f) return Offset.Zero
                activeDragHeightPx = step.nextHeightPx
                return Offset(0f, step.consumedY)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (draggingQid != null) return Offset.Zero
                val session = if (source == NestedScrollSource.UserInput) {
                    ensureTouchSession().also {
                        if (sheetJob != null) {
                            activeDragHeightPx = liveHeightPx()
                            sheetJob?.cancel()
                            sheetJob = null
                        }
                    }
                } else {
                    activeSession ?: return Offset.Zero
                }
                if (sheetJob != null) return Offset.Zero
                val h = liveHeightPx()
                val step = QueueScrollPolicy.onPostScrollSession(
                    session = session,
                    availableY = available.y,
                    listAtTopNow = !listState.canScrollBackward,
                    currentHeightPx = h,
                    peekHeightPx = peekHeightPx,
                    expandedHeightPx = expandedHeightPx,
                )
                if (step.consumedY == 0f) return Offset.Zero
                activeDragHeightPx = step.nextHeightPx
                return Offset(0f, step.consumedY)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (draggingQid != null) return Velocity.Zero
                val session = activeSession ?: return Velocity.Zero
                val h = liveHeightPx()
                return when (
                    QueueScrollPolicy.onPreFlingSession(
                        session = session,
                        availableY = available.y,
                        currentHeightPx = h,
                        expandedHeightPx = expandedHeightPx,
                    )
                ) {
                    QueuePostFlingAction.ConsumeAndSettle -> {
                        sessionPreFlingHandled = true
                        settleSheet(available.y, session.startAnchor)
                        Velocity(0f, available.y)
                    }
                    QueuePostFlingAction.ConsumeAndPin -> {
                        sessionPreFlingHandled = true
                        Velocity(0f, available.y)
                    }
                    QueuePostFlingAction.None -> Velocity.Zero
                }
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val session = activeSession
                val alreadySettled = sessionPreFlingHandled
                activeSession = null
                sessionPreFlingHandled = false
                if (draggingQid != null || session == null) return Velocity.Zero
                if (alreadySettled || sheetJob != null) return Velocity.Zero
                val h = liveHeightPx()
                return when (
                    QueueScrollPolicy.onPostFlingSession(
                        session = session,
                        availableY = available.y,
                        listAtTopNow = !listState.canScrollBackward,
                        currentHeightPx = h,
                        peekHeightPx = peekHeightPx,
                        expandedHeightPx = expandedHeightPx,
                    )
                ) {
                    QueuePostFlingAction.ConsumeAndPin -> Velocity(0f, available.y)
                    QueuePostFlingAction.ConsumeAndSettle -> {
                        settleSheet(available.y, session.startAnchor)
                        Velocity(0f, available.y)
                    }
                    QueuePostFlingAction.None -> {
                        if (h > 1f && !atPeek() && !atExpanded()) {
                            settleSheet(0f, session.startAnchor)
                            Velocity(0f, available.y)
                        } else {
                            Velocity.Zero
                        }
                    }
                }
            }
        }
    }

    val (sourceEyebrow, sourceTitle) = remember(
        PlayerConnection.isRadioActive,
        PlayerConnection.isArtistRadioActive,
        PlayerConnection.radioSeedSong?.id,
        PlayerConnection.currentPlaybackContext?.title,
        PlayerConnection.currentPlaylistId,
        current?.id,
    ) {
        PlayerConnection.playbackSourceSummary()
    }
    val activePlaylistId = PlayerConnection.currentPlaylistId
    val activeUserPlaylist = remember(libraryData.playlists, activePlaylistId) {
        if (activePlaylistId.isNullOrBlank()) null
        else libraryData.playlists.firstOrNull { it.id == activePlaylistId }
    }
    val activePlaylistSongIds = remember(activeUserPlaylist) {
        activeUserPlaylist?.songs?.mapTo(HashSet()) { it.id } ?: emptySet()
    }
    val onAddSmartToPlaylist: ((Song) -> Unit)? = remember(activeUserPlaylist, activePlaylistSongIds, context, haptic) {
        activeUserPlaylist?.let { playlist ->
            { song: Song ->
                if (song.id !in activePlaylistSongIds) {
                    VelvetApp.library.addToPlaylist(playlist.id, song)
                    haptic.tapFeedback()
                    Toast.makeText(context, "Added to ${playlist.name}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val sheetShape = remember { RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp) }

    Box(modifier = Modifier.fillMaxSize()) {
        // Scrim behind Spotify queue sheet (drawn directly in draw phase without recomposing QueueSheet)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val alpha = QueueScrollPolicy.scrimAlpha(liveHeightPx(), peekHeightPx, expandedHeightPx)
                    if (alpha > 0f) drawRect(Color.Black.copy(alpha = alpha))
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = ::dismissWithAnimation,
                ),
        )

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .layout { measurable, constraints ->
                    val hPx = liveHeightPx().roundToInt().coerceIn(0, constraints.maxHeight)
                    val placeable = measurable.measure(
                        constraints.copy(minHeight = hPx, maxHeight = hPx),
                    )
                    layout(placeable.width, hPx) {
                        placeable.placeRelative(0, 0)
                    }
                },
            shape = sheetShape,
            color = velvetColors.background,
            border = BorderStroke(1.dp, velvetColors.glassBorder),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Draggable Top Header + Spotify Playback Source Chrome
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(velvetColors.background)
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = rememberDraggableState { delta ->
                                val h = liveHeightPx()
                                val minH = if (sheetDragStartAnchor == QueueSettleTarget.Expanded) peekHeightPx else 0f
                                activeDragHeightPx = (h - delta).coerceIn(minH, expandedHeightPx)
                            },
                            onDragStarted = {
                                sheetDragStartAnchor = captureTouchSessionAnchor()
                                activeDragHeightPx = liveHeightPx()
                                sheetJob?.cancel(); sheetJob = null
                            },
                            onDragStopped = { velocity -> settleSheet(velocity, sheetDragStartAnchor) },
                        ),
                ) {
                    // Subtle Spotify top grab pill
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp, bottom = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(38.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(velvetColors.muted.copy(alpha = 0.34f)),
                        )
                    }

                    // Top Navigation Row: Collapse Arrow | Source Context Title | Lock Queue Toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .clickable(onClick = ::dismissWithAnimation),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowDown,
                                contentDescription = "Close queue",
                                tint = velvetColors.text,
                                modifier = Modifier.size(26.dp),
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = sourceEyebrow,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.9.sp,
                                ),
                                color = velvetColors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(1.dp))
                            Text(
                                text = sourceTitle,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = velvetColors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isQueueLocked) velvetColors.accent.copy(alpha = 0.16f) else Color.Transparent,
                                )
                                .clickable {
                                    PlayerConnection.isQueueLocked = !PlayerConnection.isQueueLocked
                                    if (PlayerConnection.isQueueLocked) {
                                        selectedQids = emptySet()
                                    }
                                    haptic.tapFeedback()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (isQueueLocked) AppIcons.Lock else AppIcons.LockOpen,
                                contentDescription = if (isQueueLocked) "Unlock queue" else "Lock queue",
                                tint = if (isQueueLocked) velvetColors.accent else velvetColors.muted,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }

                    if (current != null) {
                        Text(
                            text = "Now playing",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = velvetColors.text,
                            modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 2.dp),
                        )
                        SpotifyNowPlayingQueueRow(
                            song = current,
                            isPlaying = PlayerConnection.isPlaying,
                            onClick = ::dismissWithAnimation,
                            onMenuClick = { openMenu(SongMenuRequest(current)) },
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(velvetColors.rule.copy(alpha = 0.6f)),
                    )
                }

                // Main Scrollable Spotify Queue Feed inside a rigid stationary wrapper Box
                // (hosts PointerEventPass.Initial reorder drag tracking, floating drag overlay + release settle guard)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                        .onGloballyPositioned { coords ->
                            val pos = coords.positionInWindow()
                            listWindowLeft = pos.x
                            listWindowTop = pos.y
                        }
                        .onSizeChanged { size ->
                            listViewportHeightPx = size.height.toFloat()
                        }
                        .pointerInput(isDragReorderEnabled) {
                            if (!isDragReorderEnabled) return@pointerInput
                            val expandHitPx = with(density) { 2.dp.toPx() }
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                val visibleKeys = listState.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key }
                                val downWinX = listWindowLeft + down.position.x
                                val downWinY = listWindowTop + down.position.y
                                val hit = handleWindowBounds.entries.firstOrNull { (qid, boundsAndSection) ->
                                    qid in visibleKeys &&
                                        boundsAndSection.first.inflate(expandHitPx).contains(Offset(downWinX, downWinY))
                                } ?: return@awaitEachGesture

                                val matchedQid = hit.key
                                val inUserQueue = hit.value.second
                                val rowInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == matchedQid }
                                dragStartRowTopViewportY = rowInfo?.offset?.toFloat()
                                    ?: (down.position.y - fallbackRowHeightPx * 0.5f)
                                dragStartWindowY = downWinY
                                dragCurrWindowY = downWinY
                                dragFingerViewportY = down.position.y.coerceIn(0f, listViewportHeightPx.coerceAtLeast(1f))
                                latestOnDragStart(matchedQid, inUserQueue)
                                if (draggingQid != matchedQid) return@awaitEachGesture
                                down.consume()

                                var completedNormally = false
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                            ?: event.changes.firstOrNull()
                                        if (change == null) {
                                            completedNormally = true
                                            break
                                        }
                                        val winY = listWindowTop + change.position.y
                                        dragCurrWindowY = winY
                                        dragAbsY.floatValue = winY - dragStartWindowY
                                        dragFingerViewportY = change.position.y.coerceIn(0f, listViewportHeightPx.coerceAtLeast(1f))
                                        change.consume()
                                        if (event.changes.size > 1) {
                                            event.changes.forEach { if (it.id != down.id) it.consume() }
                                        }
                                        if (!change.pressed) {
                                            completedNormally = true
                                            break
                                        }
                                        latestEvaluateDragSwaps()
                                    }
                                } finally {
                                    if (completedNormally && draggingQid == matchedQid) {
                                        latestFinishDrag()
                                    } else if (draggingQid == matchedQid) {
                                        latestOnDragCancel()
                                    }
                                }
                            }
                        }
                        .pointerInput(expandedHeightPx, peekHeightPx) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                if (draggingQid != null) {
                                    isPointerDown = false
                                    return@awaitEachGesture
                                }
                                isPointerDown = true
                                sessionPreFlingHandled = false
                                activeSession = QueueVerticalSession(
                                    startAnchor = captureTouchSessionAnchor(),
                                    startListAtTop = !listState.canScrollBackward,
                                )
                                while (true) {
                                    val event = awaitPointerEvent(pass = PointerEventPass.Final)
                                    if (event.changes.none { it.pressed }) {
                                        isPointerDown = false
                                        val capturedSession = activeSession
                                        coroutineScope.launch {
                                            androidx.compose.runtime.withFrameNanos { }
                                            if (!isPointerDown && !listState.isScrollInProgress && draggingQid == null && sheetJob == null) {
                                                val h = liveHeightPx()
                                                if (h > 2f && !atPeek() && !atExpanded() && activeSession == capturedSession) {
                                                    settleSheet(0f, capturedSession?.startAnchor)
                                                }
                                                if (activeSession == capturedSession) {
                                                    activeSession = null
                                                    sessionPreFlingHandled = false
                                                }
                                            }
                                        }
                                        break
                                    }
                                }
                            }
                        },
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .nestedScroll(sheetNestedScroll),
                        contentPadding = PaddingValues(top = 6.dp, bottom = 18.dp),
                    ) {
                        // 1. "Next in queue" (`userQueue`) with Spotify "Clear queue" pill
                        if (displayUserQueue.isNotEmpty()) {
                        item(key = "section_next_in_queue_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 18.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Next in queue",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    color = velvetColors.text,
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(velvetColors.accent.copy(alpha = 0.16f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = displayUserQueue.size.toString(),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = velvetColors.accent,
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                if (!isQueueLocked) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .border(1.dp, velvetColors.glassBorder, RoundedCornerShape(50))
                                            .clickable {
                                                val userQids = displayUserQueue.mapTo(HashSet()) { it.qid }
                                                selectedQids = selectedQids - userQids
                                                PlayerConnection.clearUserQueue()
                                                haptic.tapFeedback()
                                            }
                                            .padding(horizontal = 12.dp, vertical = 5.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "Clear queue",
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = velvetColors.text,
                                        )
                                    }
                                }
                            }
                        }

                        spotifyQueueSectionItems(
                            items = displayUserQueue,
                            isUserQueueSection = true,
                            draggingQid = draggingQid,
                            settlingQid = dropSettlingQid,
                            selectedQids = selectedQids,
                            isQueueLocked = isQueueLocked,
                            isDragEnabled = isDragReorderEnabled,
                            dragOffsetYProvider = ::computeDraggedOffsetY,
                            onHandleBoundsChanged = { qid, rect, inUser ->
                                handleWindowBounds[qid] = rect to inUser
                            },
                            onHandleDispose = { qid ->
                                handleWindowBounds.remove(qid)
                            },
                            onToggleSelect = { qid ->
                                selectedQids = if (qid in selectedQids) selectedQids - qid else selectedQids + qid
                                haptic.tapFeedback()
                            },
                            activePlaylistName = activeUserPlaylist?.name,
                            activePlaylistSongIds = activePlaylistSongIds,
                            onAddSmartToPlaylist = onAddSmartToPlaylist,
                            openMenu = openMenu,
                        )
                    }

                    // 3. "Next from: <Source>" (`upNext`) section
                    if (displayUpNext.isNotEmpty()) {
                        val nextFromTitle = if (
                            !PlayerConnection.isRadioActive &&
                            PlayerConnection.currentPlaybackContext == null &&
                            PlayerConnection.currentPlaylistId.isNullOrBlank() &&
                            queueState.sourceList.size <= 1
                        ) {
                            "Next from: Autoplay"
                        } else {
                            "Next from: $sourceTitle"
                        }
                        item(key = "section_next_from_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 18.dp, end = 16.dp, top = 18.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = nextFromTitle,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    color = velvetColors.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (PlayerConnection.shuffleMode == ShuffleMode.SMART) {
                                    Spacer(Modifier.width(8.dp))
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(velvetColors.accent.copy(alpha = 0.14f))
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            AppIcons.Sparkles,
                                            contentDescription = null,
                                            tint = velvetColors.accent,
                                            modifier = Modifier.size(12.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "Smart",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = velvetColors.accent,
                                        )
                                    }
                                }
                                if (PlayerConnection.isAutoplayLoading) {
                                    Spacer(Modifier.width(8.dp))
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = velvetColors.accent,
                                    )
                                }
                            }
                        }

                        spotifyQueueSectionItems(
                            items = displayUpNext,
                            isUserQueueSection = false,
                            draggingQid = draggingQid,
                            settlingQid = dropSettlingQid,
                            selectedQids = selectedQids,
                            isQueueLocked = isQueueLocked,
                            isDragEnabled = isDragReorderEnabled,
                            dragOffsetYProvider = ::computeDraggedOffsetY,
                            onHandleBoundsChanged = { qid, rect, inUser ->
                                handleWindowBounds[qid] = rect to inUser
                            },
                            onHandleDispose = { qid ->
                                handleWindowBounds.remove(qid)
                            },
                            onToggleSelect = { qid ->
                                selectedQids = if (qid in selectedQids) selectedQids - qid else selectedQids + qid
                                haptic.tapFeedback()
                            },
                            activePlaylistName = activeUserPlaylist?.name,
                            activePlaylistSongIds = activePlaylistSongIds,
                            onAddSmartToPlaylist = onAddSmartToPlaylist,
                            openMenu = openMenu,
                        )
                    } else if (displayUserQueue.isEmpty()) {
                        item(key = "empty_queue_state") {
                            val autoplayEnabled = libraryData.autoplay || PlayerConnection.isRadioActive
                            val isLoadingAutoplay = PlayerConnection.isAutoplayLoading
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                                shape = RoundedCornerShape(16.dp),
                                color = velvetColors.surface,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = when {
                                            !autoplayEnabled -> "Nothing queued next. Turn on Autoplay in Settings for endless music."
                                            isLoadingAutoplay -> "Finding similar songs for your queue..."
                                            else -> "No similar tracks loaded yet"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = velvetColors.muted,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (autoplayEnabled) {
                                        Spacer(Modifier.width(12.dp))
                                        if (isLoadingAutoplay) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp,
                                                color = velvetColors.accent,
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(50))
                                                    .background(velvetColors.accent)
                                                    .clickable { PlayerConnection.onAutoplayToggledOn() }
                                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                            ) {
                                                Text(
                                                    text = "Refresh",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = velvetColors.onAccent,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }

                    // Floating popped-up queue row overlay: renders ABOVE the LazyColumn while dragging or settling
                    // so the held track never clips or slides inside/behind sibling items.
                    val floatingQid = draggingQid ?: dropSettlingQid
                    val floatingItem = remember(floatingQid, displayUserQueue, displayUpNext) {
                        floatingQid?.let { qid ->
                            displayUserQueue.firstOrNull { it.qid == qid }
                                ?: displayUpNext.firstOrNull { it.qid == qid }
                        }
                    }
                    if (floatingItem != null) {
                        FloatingDraggedQueueRow(
                            item = floatingItem,
                            showCheckbox = !isQueueLocked,
                            isSelected = floatingItem.qid in selectedQids,
                            isDragEnabled = isDragReorderEnabled,
                            isActivelyDragging = draggingQid == floatingItem.qid,
                            offsetYProvider = {
                                if (draggingQid == floatingItem.qid) {
                                    val rowH = getMeasuredRowHeightPx()
                                    val maxTop = (listViewportHeightPx - rowH * 0.85f).coerceAtLeast(0f)
                                    (dragStartRowTopViewportY + (dragCurrWindowY - dragStartWindowY))
                                        .coerceIn(-rowH * 0.15f, maxTop)
                                } else {
                                    val laidOut = listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.key == floatingItem.qid }
                                    val targetTop = laidOut?.offset?.toFloat() ?: dropSettleStartTopY
                                    val settleFactor = if (dropSettlingPrimed) dropSettlingAnim.value else 1f
                                    targetTop + (dropSettleStartTopY - targetTop) * settleFactor
                                }
                            },
                        )
                    }
                }

                // Docked Spotify Bottom Bar: Transport Controls OR Multi-Select Action Bar ("Add to queue" / "Remove")
                SpotifyQueueBottomBar(
                    selectedQids = selectedQids,
                    upNextQids = remember(displayUpNext) { displayUpNext.mapTo(HashSet()) { it.qid } },
                    isQueueLocked = isQueueLocked,
                    onClearSelection = { selectedQids = emptySet() },
                    onAddSelectedToQueue = { upNextSelected ->
                        PlayerConnection.moveToUserQueue(upNextSelected)
                        selectedQids = emptySet()
                        haptic.tapFeedback()
                    },
                    onRemoveSelected = {
                        PlayerConnection.removeItems(selectedQids)
                        selectedQids = emptySet()
                        haptic.tapFeedback()
                    },
                )
            }
        }
    }
}

private fun LazyListScope.spotifyQueueSectionItems(
    items: List<QueueItem>,
    isUserQueueSection: Boolean,
    draggingQid: String?,
    settlingQid: String?,
    selectedQids: Set<String>,
    isQueueLocked: Boolean,
    isDragEnabled: Boolean,
    dragOffsetYProvider: (String) -> Float,
    onHandleBoundsChanged: (String, Rect, Boolean) -> Unit,
    onHandleDispose: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
    activePlaylistName: String? = null,
    activePlaylistSongIds: Set<String> = emptySet(),
    onAddSmartToPlaylist: ((Song) -> Unit)? = null,
    openMenu: (SongMenuRequest) -> Unit,
) {
    itemsIndexed(items, key = { _, item -> item.qid }) { index, item ->
        if (!isUserQueueSection) {
            LaunchedEffect(item.song.id, index) {
                withContext(Dispatchers.Default) {
                    VelvetApp.eventRecorderOrNull()?.recordAutoplayCandidateImpression(item.song, index)
                }
            }
        }
        val isDraggingThis = draggingQid == item.qid
        val isSettlingThis = settlingQid == item.qid
        val isSelected = item.qid in selectedQids
        val hasSelection = selectedQids.isNotEmpty()
        SpotifyQueueRow(
            item = item,
            isQueueLocked = isQueueLocked,
            isSelected = isSelected,
            showCheckbox = !isQueueLocked,
            isDragEnabled = isDragEnabled,
            inUserQueue = isUserQueueSection,
            isDragging = isDraggingThis,
            isSettling = isSettlingThis,
            dragOffsetYProvider = { dragOffsetYProvider(item.qid) },
            onHandleBoundsChanged = onHandleBoundsChanged,
            onHandleDispose = onHandleDispose,
            canMoveUp = index > 0,
            canMoveDown = index < items.size - 1,
            onToggleSelect = { onToggleSelect(item.qid) },
            onRowClick = {
                if (hasSelection && !isQueueLocked) {
                    onToggleSelect(item.qid)
                } else {
                    PlayerConnection.jumpToQid(item.qid)
                }
            },
            onMoveToTop = {
                if (isUserQueueSection) {
                    PlayerConnection.moveToTop(item.qid)
                } else {
                    PlayerConnection.moveToUserQueue(listOf(item.qid))
                }
            },
            onRemove = { PlayerConnection.removeItem(item.qid) },
            onMoveUp = { PlayerConnection.reorder(item.qid, index - 1) },
            onMoveDown = { PlayerConnection.reorder(item.qid, index + 1) },
            isSavedInActivePlaylist = item.song.id in activePlaylistSongIds,
            activePlaylistName = activePlaylistName,
            onAddSmartToPlaylist = onAddSmartToPlaylist,
            onMenuClick = {
                openMenu(
                    SongMenuRequest(
                        song = item.song,
                        playlistId = PlayerConnection.currentPlaylistId,
                        queueItemId = item.qid,
                        onMoveUp = if (index > 0 && !isQueueLocked) {
                            { PlayerConnection.reorder(item.qid, index - 1) }
                        } else null,
                        onMoveDown = if (index < items.size - 1 && !isQueueLocked) {
                            { PlayerConnection.reorder(item.qid, index + 1) }
                        } else null,
                    ),
                )
            },
        )
    }
}

@Composable
private fun SpotifyNowPlayingQueueRow(
    song: Song,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onMenuClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Artwork(song.thumb, 48.dp, corner = 6.dp)
            if (isPlaying) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.28f)),
                    contentAlignment = Alignment.Center,
                ) {
                    PlayingEqualizerBars(color = velvetColors.accent)
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = velvetColors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = song.artist,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                color = velvetColors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onMenuClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = "Track options",
                tint = velvetColors.muted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun PlayingEqualizerBars(color: Color) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var active by remember { mutableStateOf(false) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            active = true
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                active = false
            }
        }
    }
    if (!active) {
        Row(
            modifier = Modifier.height(16.dp),
            horizontalArrangement = Arrangement.spacedBy(2.5.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            listOf(0.55f, 0.85f, 0.45f).forEach { fraction ->
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight(fraction)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(color),
                )
            }
        }
        return
    }
    if (LocalReduceAnimations.current) {
        val staticHeights = listOf(0.55f, 0.90f, 0.45f)
        Row(
            modifier = Modifier.height(16.dp),
            horizontalArrangement = Arrangement.spacedBy(2.5.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            staticHeights.forEach { fraction ->
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight(fraction)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(color),
                )
            }
        }
        return
    }
    val transition = rememberInfiniteTransition(label = "eqBars")
    val bar1 by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "b1",
    )
    val bar2 by transition.animateFloat(
        initialValue = 0.9f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(340, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "b2",
    )
    val bar3 by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(490, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "b3",
    )

    Row(
        modifier = Modifier.height(16.dp),
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        val bottomOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .graphicsLayer {
                    scaleY = bar1
                    transformOrigin = bottomOrigin
                }
                .clip(RoundedCornerShape(1.5.dp))
                .background(color),
        )
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .graphicsLayer {
                    scaleY = bar2
                    transformOrigin = bottomOrigin
                }
                .clip(RoundedCornerShape(1.5.dp))
                .background(color),
        )
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .graphicsLayer {
                    scaleY = bar3
                    transformOrigin = bottomOrigin
                }
                .clip(RoundedCornerShape(1.5.dp))
                .background(color),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LazyItemScope.SpotifyQueueRow(
    item: QueueItem,
    isQueueLocked: Boolean,
    isSelected: Boolean,
    showCheckbox: Boolean,
    isDragEnabled: Boolean,
    inUserQueue: Boolean,
    isDragging: Boolean,
    isSettling: Boolean,
    dragOffsetYProvider: () -> Float,
    onHandleBoundsChanged: (String, Rect, Boolean) -> Unit,
    onHandleDispose: (String) -> Unit,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggleSelect: () -> Unit,
    onRowClick: () -> Unit,
    onMoveToTop: () -> Unit,
    onRemove: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    isSavedInActivePlaylist: Boolean = false,
    activePlaylistName: String? = null,
    onAddSmartToPlaylist: ((Song) -> Unit)? = null,
    onMenuClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val minSwipeThresholdPx = with(density) { 85.dp.toPx() }
    val minFlingCommitPx = with(density) { 42.dp.toPx() }

    var rowWidthPx by remember(item.qid) { mutableFloatStateOf(0f) }
    val leftRemoveThresholdPx = QueueSwipePolicy.leftRemoveThresholdPx(rowWidthPx, minSwipeThresholdPx)
    val rightAddThresholdPx = QueueSwipePolicy.rightAddThresholdPx(rowWidthPx, minSwipeThresholdPx)

    // Synchronous float updated on pointer moves + inside Animatable frames for 0-recomposition 120Hz swipe
    val swipeOffsetX = remember(item.qid) { mutableFloatStateOf(0f) }
    val swipeAnim = remember(item.qid) { Animatable(0f) }
    var swipeAnimJob by remember(item.qid) { mutableStateOf<Job?>(null) }

    val latestOnMoveToTop by rememberUpdatedState(onMoveToTop)
    val latestOnRemove by rememberUpdatedState(onRemove)
    val isDraggingState by rememberUpdatedState(isDragging)
    val latestRowWidthPx by rememberUpdatedState(rowWidthPx)
    val latestLeftRemoveThresholdPx by rememberUpdatedState(leftRemoveThresholdPx)
    val latestRightAddThresholdPx by rememberUpdatedState(rightAddThresholdPx)

    DisposableEffect(item.qid) {
        onDispose { onHandleDispose(item.qid) }
    }

    // Structurally invariant modifier tree across drag/idle states so LazyItem animation & pointer nodes never churn.
    val swipeCornerShape = remember { RoundedCornerShape(6.dp) }
    val placementLocked = isDragging || isSettling
    val rowContainerModifier = Modifier
        .fillMaxWidth()
        .clip(swipeCornerShape)
        .animateItem(
            fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
            // OpenCV-measured Spotify sibling cascade: 250ms symmetric AccelerateDecelerate S-curve, zero overshoot
            placementSpec = if (placementLocked) snap() else tween(
                durationMillis = 250,
                easing = androidx.compose.animation.core.CubicBezierEasing(0.42f, 0.0f, 0.58f, 1.0f),
            ),
            fadeOutSpec = tween(durationMillis = 120, easing = FastOutLinearInEasing),
        )

    val underlayDir by remember(item.qid) {
        derivedStateOf {
            val ox = swipeOffsetX.floatValue
            when {
                ox > 1.5f -> 1
                ox < -1.5f -> -1
                else -> 0
            }
        }
    }

    val addUnderlayColor = velvetColors.swipeAdd
    val removeUnderlayColor = velvetColors.danger
    val addOnColor = readableOnAccent(addUnderlayColor)
    val rowSurfaceColor = when {
        isSelected -> velvetColors.accent.copy(alpha = 0.08f)
        item.isSmartRecommended -> androidx.compose.ui.graphics.lerp(velvetColors.background, velvetColors.accent, 0.055f)
        else -> velvetColors.background
    }

    Box(
        modifier = rowContainerModifier
            .onSizeChanged { rowWidthPx = it.width.toFloat() }
            .graphicsLayer {
                // Keep exact slot footprint for smooth list gap animation while the floating overlay is active.
                alpha = if (placementLocked) 0f else 1f
            }
            .drawBehind {
                val ox = swipeOffsetX.floatValue
                if (ox > 0.5f) {
                    val alpha = QueueSwipePolicy.addAlpha(ox, latestRightAddThresholdPx) * 0.92f
                    if (alpha > 0f) drawRect(color = addUnderlayColor.copy(alpha = alpha))
                } else if (ox < -0.5f) {
                    val alpha = QueueSwipePolicy.removeAlpha(ox, latestLeftRemoveThresholdPx) * 0.92f
                    if (alpha > 0f) drawRect(color = removeUnderlayColor.copy(alpha = alpha))
                }
            }
            .pointerInput(item.qid, isQueueLocked) {
                if (isQueueLocked) return@pointerInput
                val slop = viewConfiguration.touchSlop
                val lockSlop = (slop * 0.55f).coerceAtLeast(8f)
                awaitEachGesture {
                    // Wait in Initial pass AFTER parent drag-handle hit test; bail immediately if handle claimed down.
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (down.isConsumed || isDraggingState) return@awaitEachGesture
                    swipeAnimJob?.cancel()
                    swipeAnimJob = null

                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                    var totalDx = 0f
                    var totalDy = 0f
                    var horizontalLocked = false
                    var crossedThresholdHaptic = when {
                        swipeOffsetX.floatValue > 0f -> abs(swipeOffsetX.floatValue) >= latestRightAddThresholdPx
                        swipeOffsetX.floatValue < 0f -> abs(swipeOffsetX.floatValue) >= latestLeftRemoveThresholdPx
                        else -> false
                    }

                    while (true) {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                            ?: break

                        if (!change.pressed || isDraggingState) {
                            if (horizontalLocked) change.consume()
                            break
                        }
                        if (change.isConsumed && !horizontalLocked) break

                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        val delta = change.positionChange()
                        totalDx += delta.x
                        totalDy += delta.y

                        if (!horizontalLocked) {
                            val adx = abs(totalDx)
                            val ady = abs(totalDy)
                            val lock = when {
                                abs(swipeOffsetX.floatValue) > 1.5f && adx > 4f -> QueueSwipePolicy.AxisLock.HORIZONTAL
                                adx >= lockSlop && adx > ady * 1.12f -> QueueSwipePolicy.AxisLock.HORIZONTAL
                                ady >= lockSlop && ady > adx * 1.12f -> QueueSwipePolicy.AxisLock.VERTICAL
                                maxOf(adx, ady) >= slop -> if (adx >= ady) QueueSwipePolicy.AxisLock.HORIZONTAL else QueueSwipePolicy.AxisLock.VERTICAL
                                else -> QueueSwipePolicy.AxisLock.UNDECIDED
                            }
                            when (lock) {
                                QueueSwipePolicy.AxisLock.HORIZONTAL -> {
                                    horizontalLocked = true
                                    change.consume()
                                    val dirThreshold = if (totalDx >= 0f) latestRightAddThresholdPx else latestLeftRemoveThresholdPx
                                    swipeOffsetX.floatValue = (swipeOffsetX.floatValue + delta.x)
                                        .coerceIn(-dirThreshold * 2f, dirThreshold * 2f)
                                }
                                QueueSwipePolicy.AxisLock.VERTICAL -> break
                                QueueSwipePolicy.AxisLock.UNDECIDED -> Unit
                            }
                        } else {
                            change.consume()
                            val cur = swipeOffsetX.floatValue
                            val dirThreshold = if (cur >= 0f) latestRightAddThresholdPx else latestLeftRemoveThresholdPx
                            val thresholdLimit = dirThreshold * 1.15f
                            val nextRaw = cur + delta.x
                            val resisted = if (abs(nextRaw) > thresholdLimit) {
                                cur + delta.x * 0.45f
                            } else {
                                nextRaw
                            }
                            val widthNow = latestRowWidthPx
                            val maxTravel = if (widthNow > 0f) widthNow * 0.92f else 720f
                            val clamped = resisted.coerceIn(-maxTravel, maxTravel)
                            swipeOffsetX.floatValue = clamped

                            val pastThreshold = when {
                                clamped > 0f -> clamped >= latestRightAddThresholdPx
                                clamped < 0f -> abs(clamped) >= latestLeftRemoveThresholdPx
                                else -> false
                            }
                            if (pastThreshold && !crossedThresholdHaptic) {
                                crossedThresholdHaptic = true
                                haptic.tapFeedback()
                            } else if (!pastThreshold && abs(clamped) < dirThreshold * 0.85f) {
                                crossedThresholdHaptic = false
                            }
                        }
                    }

                    if (horizontalLocked) {
                        val curOffset = swipeOffsetX.floatValue
                        val velX = runCatching { velocityTracker.calculateVelocity().x }.getOrDefault(0f)
                        val commitThreshold = if (curOffset >= 0f) latestRightAddThresholdPx else latestLeftRemoveThresholdPx
                        val widthNow = latestRowWidthPx
                        val action = QueueGesturePolicy.resolveSwipeWithVelocity(
                            offsetPx = curOffset,
                            velocityPxPerSec = velX,
                            thresholdPx = commitThreshold,
                            minFlingOffsetPx = minFlingCommitPx,
                        )
                        swipeAnimJob = coroutineScope.launch {
                            swipeAnim.snapTo(curOffset)
                            when (action) {
                                QueueGesturePolicy.SwipeAction.MOVE_TO_TOP -> {
                                    if (!crossedThresholdHaptic) {
                                        haptic.tapFeedback()
                                    }
                                    swipeAnim.animateTo(
                                        targetValue = 0f,
                                        animationSpec = tween(durationMillis = 85, easing = FastOutSlowInEasing),
                                    ) { swipeOffsetX.floatValue = value }
                                    latestOnMoveToTop()
                                }
                                QueueGesturePolicy.SwipeAction.REMOVE -> {
                                    if (!crossedThresholdHaptic) {
                                        haptic.tapFeedback()
                                    }
                                    val exitX = -(if (widthNow > 0f) widthNow * 1.05f else 900f)
                                    swipeAnim.animateTo(
                                        targetValue = exitX,
                                        animationSpec = tween(durationMillis = 105, easing = FastOutLinearInEasing),
                                        initialVelocity = velX.coerceAtMost(-600f),
                                    ) { swipeOffsetX.floatValue = value }
                                    latestOnRemove()
                                }
                                QueueGesturePolicy.SwipeAction.SETTLE -> {
                                    val rebound = QueueGesturePolicy.reboundTargetPx(curOffset, commitThreshold)
                                    if (abs(rebound) > 0.5f) {
                                        swipeAnim.animateTo(
                                            targetValue = rebound,
                                            animationSpec = spring(dampingRatio = 0.72f, stiffness = 1100f),
                                            initialVelocity = velX,
                                        ) { swipeOffsetX.floatValue = value }
                                    }
                                    swipeAnim.animateTo(
                                        targetValue = 0f,
                                        animationSpec = OriginTransformCalculator.queueReboundSpring,
                                    ) { swipeOffsetX.floatValue = value }
                                }
                            }
                            swipeAnimJob = null
                        }
                    }
                }
            },
    ) {
        // Lightweight swipe action hint underlay (drawn behind translated row)
        if (underlayDir != 0) {
            Row(
                modifier = Modifier
                    .matchParentSize()
                    .padding(horizontal = 20.dp)
                    .graphicsLayer {
                        val ox = swipeOffsetX.floatValue
                        alpha = if (ox > 0f) {
                            (0.25f + QueueSwipePolicy.addAlpha(ox, rightAddThresholdPx) * 0.75f).coerceIn(0f, 1f)
                        } else {
                            (0.25f + QueueSwipePolicy.removeAlpha(ox, leftRemoveThresholdPx) * 0.75f).coerceIn(0f, 1f)
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (underlayDir > 0) Arrangement.Start else Arrangement.End,
            ) {
                if (underlayDir > 0) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = null,
                        tint = addOnColor,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (inUserQueue) "Play next" else "Add to queue",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = addOnColor,
                    )
                } else {
                    Text(
                        text = "Remove",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Foreground sliding row (pure GPU translationX, zero relayout during swipe; soft corners preserved)
        QueueRowBody(
            item = item,
            showCheckbox = showCheckbox,
            isSelected = isSelected,
            isDragEnabled = isDragEnabled,
            isDraggingVisual = isDragging,
            checkboxContentDescription = "Selected",
            onToggleSelect = onToggleSelect,
            isSavedInActivePlaylist = isSavedInActivePlaylist,
            activePlaylistName = activePlaylistName,
            onAddSmartToPlaylist = onAddSmartToPlaylist,
            onMenuClick = onMenuClick,
            menuContentDescription = "More options",
            onHandlePositioned = { coords ->
                if (coords.isAttached && !isDraggingState) {
                    onHandleBoundsChanged(item.qid, coords.boundsInWindow(), inUserQueue)
                }
            },
            handleContentDescription = "Drag handle to reorder ${item.song.title}",
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationX = swipeOffsetX.floatValue
                    if (swipeOffsetX.floatValue < -leftRemoveThresholdPx && rowWidthPx > 0f) {
                        val extra = ((-swipeOffsetX.floatValue - leftRemoveThresholdPx) / (rowWidthPx * 0.55f)).coerceIn(0f, 1f)
                        alpha = 1f - extra * 0.45f
                    }
                }
                .clip(swipeCornerShape)
                .background(rowSurfaceColor)
                .combinedClickable(
                    enabled = !isDragging,
                    onClick = onRowClick,
                    onLongClick = onMenuClick,
                )
                .semantics(mergeDescendants = true) {
                    if (showCheckbox) {
                        selected = isSelected
                    }
                    customActions = buildList {
                        if (!isQueueLocked) {
                            add(CustomAccessibilityAction(if (inUserQueue) "Play next" else "Add to queue") { onMoveToTop(); true })
                            add(CustomAccessibilityAction("Remove from queue") { onRemove(); true })
                        }
                        if (canMoveUp && isDragEnabled) {
                            add(CustomAccessibilityAction("Move up in queue") { onMoveUp(); true })
                        }
                        if (canMoveDown && isDragEnabled) {
                            add(CustomAccessibilityAction("Move down in queue") { onMoveDown(); true })
                        }
                    }
                }
                .padding(start = if (showCheckbox) 8.dp else 18.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        )
    }
}

@Composable
private fun QueueRowBody(
    item: QueueItem,
    showCheckbox: Boolean,
    isSelected: Boolean,
    isDragEnabled: Boolean,
    isDraggingVisual: Boolean,
    checkboxContentDescription: String?,
    onToggleSelect: (() -> Unit)?,
    isSavedInActivePlaylist: Boolean = false,
    activePlaylistName: String? = null,
    onAddSmartToPlaylist: ((Song) -> Unit)? = null,
    onMenuClick: (() -> Unit)?,
    menuContentDescription: String?,
    onHandlePositioned: ((LayoutCoordinates) -> Unit)?,
    handleContentDescription: String?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showCheckbox) {
            val checkboxModifier = if (onToggleSelect != null) {
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Checkbox, onClick = onToggleSelect)
            } else {
                Modifier.size(48.dp)
            }
            Box(modifier = checkboxModifier, contentAlignment = Alignment.Center) {
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .size(21.dp)
                            .clip(CircleShape)
                            .background(velvetColors.accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = checkboxContentDescription,
                            tint = velvetColors.onAccent,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(21.dp)
                            .border(1.5.dp, velvetColors.muted.copy(alpha = 0.65f), CircleShape),
                    )
                }
            }
        }

        Artwork(item.song.thumb, 48.dp, corner = 6.dp)

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                text = item.song.title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = velvetColors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.isSmartRecommended) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(velvetColors.accent.copy(alpha = 0.16f))
                            .border(0.5.dp, velvetColors.accent.copy(alpha = 0.34f), RoundedCornerShape(50))
                            .padding(horizontal = 6.dp, vertical = 1.5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            AppIcons.Sparkles,
                            contentDescription = "Smart Shuffle suggestion",
                            tint = velvetColors.accent,
                            modifier = Modifier.size(10.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = "Smart",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.2.sp,
                                lineHeight = 12.sp,
                            ),
                            color = velvetColors.accent,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = item.song.artist,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                    color = velvetColors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (item.isSmartRecommended && onAddSmartToPlaylist != null) {
            val playlistLabel = activePlaylistName ?: "playlist"
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(
                        enabled = !isDraggingVisual && !isSavedInActivePlaylist,
                        role = Role.Button,
                        onClick = { onAddSmartToPlaylist(item.song) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = isSavedInActivePlaylist,
                    transitionSpec = {
                        (fadeIn(tween(150)) + scaleIn(initialScale = 0.72f, animationSpec = tween(180))) togetherWith
                            (fadeOut(tween(110)) + scaleOut(targetScale = 0.72f, animationSpec = tween(110)))
                    },
                    label = "smart_add_to_playlist",
                ) { saved ->
                    if (saved) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(velvetColors.accent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = "Saved to $playlistLabel",
                                tint = velvetColors.onAccent,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .border(1.6.dp, velvetColors.accent.copy(alpha = 0.90f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = "Add to $playlistLabel",
                                tint = velvetColors.accent,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
        }

        val menuModifier = if (onMenuClick != null) {
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(enabled = !isDraggingVisual, role = Role.Button, onClick = onMenuClick)
        } else {
            Modifier.size(48.dp)
        }
        Box(modifier = menuModifier, contentAlignment = Alignment.Center) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = menuContentDescription,
                tint = velvetColors.muted.copy(alpha = 0.78f),
                modifier = Modifier.size(18.dp),
            )
        }

        if (isDragEnabled) {
            val handleModifier = if (onHandlePositioned != null) {
                Modifier
                    .size(width = 44.dp, height = 46.dp)
                    .onGloballyPositioned { coords -> onHandlePositioned(coords) }
            } else {
                Modifier.size(width = 44.dp, height = 46.dp)
            }
            Box(
                modifier = handleModifier.then(
                    if (handleContentDescription != null) {
                        Modifier.semantics { contentDescription = handleContentDescription }
                    } else {
                        Modifier
                    },
                ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.DragHandle,
                    contentDescription = null,
                    tint = if (isDraggingVisual) velvetColors.accent else velvetColors.muted.copy(alpha = 0.85f),
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun FloatingDraggedQueueRow(
    item: QueueItem,
    showCheckbox: Boolean,
    isSelected: Boolean,
    isDragEnabled: Boolean,
    isActivelyDragging: Boolean,
    offsetYProvider: () -> Float,
) {
    val density = LocalDensity.current
    // OpenCV-measured Spotify dragged row state:
    // - Strictly 1.000x scale (zero zoom / zero text shift)
    // - Subtle immediate luminance lift (+~3.5% over surface, #272727 equivalent)
    // - Crisp light 3dp ambient elevation feather (no heavy blur or glowing border)
    // - Active tint persists through both DRAGGING and SETTLING until rest frame
    val activeBg = androidx.compose.ui.graphics.lerp(velvetColors.surface, Color.White, 0.045f)
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(100f)
            .graphicsLayer {
                translationY = offsetYProvider()
                scaleX = 1f
                scaleY = 1f
                shadowElevation = with(density) { 3.dp.toPx() }
                this.shape = shape
                clip = false
            },
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = shape,
            color = activeBg,
        ) {
            QueueRowBody(
                item = item,
                showCheckbox = showCheckbox,
                isSelected = isSelected,
                isDragEnabled = isDragEnabled,
                isDraggingVisual = isActivelyDragging,
                checkboxContentDescription = null,
                onToggleSelect = null,
                onMenuClick = null,
                menuContentDescription = null,
                onHandlePositioned = null,
                handleContentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (showCheckbox) 4.dp else 14.dp,
                        end = 2.dp,
                        top = 7.dp,
                        bottom = 7.dp,
                    ),
            )
        }
    }
}

@Composable
private fun SpotifyQueueBottomBar(
    selectedQids: Set<String>,
    upNextQids: Set<String>,
    isQueueLocked: Boolean,
    onClearSelection: () -> Unit,
    onAddSelectedToQueue: (Set<String>) -> Unit,
    onRemoveSelected: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val hasSelection = selectedQids.isNotEmpty() && !isQueueLocked
    val accent = velvetColors.accent

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        color = velvetColors.raised,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Subtle progress hairline (only in transport mode; subtle divider in selection mode)
            if (!hasSelection) {
                val position = rememberPosition(180)
                val duration = PlayerConnection.durationMs
                val fraction = SeekbarMath.fractionForPosition(position, duration)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .background(velvetColors.track.copy(alpha = 0.45f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fraction)
                            .background(accent),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(velvetColors.rule),
                )
            }

            AnimatedContent(
                targetState = hasSelection,
                transitionSpec = {
                    (fadeIn(VelvetMotion.fastTween(140)) + scaleIn(initialScale = 0.96f, animationSpec = VelvetMotion.fastTween(150)))
                        .togetherWith(fadeOut(VelvetMotion.fastTween(100)) + scaleOut(targetScale = 0.96f, animationSpec = VelvetMotion.fastTween(100)))
                },
                label = "spotifyQueueFooterMode",
            ) { selectionActive ->
                if (selectionActive) {
                    val selectedInUpNext = remember(selectedQids, upNextQids) {
                        selectedQids.intersect(upNextQids)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(68.dp)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable(onClick = onClearSelection)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Clear selection",
                                tint = velvetColors.text,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "${selectedQids.size} selected",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = velvetColors.text,
                            )
                        }

                        Spacer(Modifier.weight(1f))

                        if (selectedInUpNext.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .border(1.dp, velvetColors.glassBorder, RoundedCornerShape(50))
                                    .clickable { onAddSelectedToQueue(selectedInUpNext) }
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                            ) {
                                Text(
                                    text = "Add to queue",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = velvetColors.text,
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(velvetColors.danger)
                                .clickable(onClick = onRemoveSelected)
                                .padding(horizontal = 18.dp, vertical = 9.dp),
                        ) {
                            Text(
                                text = "Remove",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = readableOnAccent(velvetColors.danger),
                            )
                        }
                    }
                } else {
                    // Normal Spotify Queue Transport Bar: Shuffle | Previous | Play/Pause | Next | Repeat
                    val shuffleMode = PlayerConnection.shuffleMode
                    val repeatMode = PlayerConnection.repeatMode
                    val isBuffering = PlayerConnection.isBuffering
                    val isPlaying = PlayerConnection.isPlaying
                    val playVisualState = when {
                        isBuffering -> 2
                        isPlaying -> 1
                        else -> 0
                    }

                    val playPauseInteraction = remember { MutableInteractionSource() }
                    val isPlayPressed by playPauseInteraction.collectIsPressedAsState()
                    val playScale by animateFloatAsState(
                        targetValue = if (isPlayPressed) 0.90f else 1.0f,
                        animationSpec = VelvetMotion.Springs.TactilePress,
                        label = "queuePlayScale",
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(68.dp)
                            .padding(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Shuffle
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable {
                                    haptic.tapFeedback()
                                    PlayerConnection.cycleShuffle(context)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            when (shuffleMode) {
                                ShuffleMode.OFF -> Icon(
                                    AppIcons.Shuffle,
                                    contentDescription = "Shuffle off",
                                    tint = velvetColors.muted,
                                    modifier = Modifier.size(21.dp),
                                )
                                ShuffleMode.STANDARD -> Icon(
                                    AppIcons.Shuffle,
                                    contentDescription = "Shuffle on",
                                    tint = accent,
                                    modifier = Modifier.size(21.dp),
                                )
                                ShuffleMode.SMART -> Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        AppIcons.Shuffle,
                                        contentDescription = "Smart Shuffle on",
                                        tint = accent,
                                        modifier = Modifier.size(21.dp),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 3.dp, y = (-3).dp)
                                            .size(7.dp)
                                            .background(accent, CircleShape),
                                    )
                                }
                            }
                        }

                        // Previous
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable {
                                    haptic.tapFeedback()
                                    PlayerConnection.previous()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                AppIcons.SkipPrevious,
                                contentDescription = "Previous",
                                tint = velvetColors.text,
                                modifier = Modifier.size(28.dp),
                            )
                        }

                        // Center Spotify Circular Play/Pause Button
                        Box(
                            modifier = Modifier
                                .scale(playScale)
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(accent)
                                .clickable(
                                    interactionSource = playPauseInteraction,
                                    indication = null,
                                ) {
                                    haptic.tapFeedback()
                                    PlayerConnection.togglePlay()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            AnimatedContent(
                                targetState = playVisualState,
                                transitionSpec = {
                                    (fadeIn(VelvetMotion.fastTween(130)) + scaleIn(initialScale = 0.88f, animationSpec = VelvetMotion.fastTween(140)))
                                        .togetherWith(fadeOut(VelvetMotion.fastTween(100)) + scaleOut(targetScale = 0.88f, animationSpec = VelvetMotion.fastTween(100)))
                                },
                                label = "queuePlayPauseMorph",
                            ) { state ->
                                when (state) {
                                    2 -> CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        color = velvetColors.onAccent,
                                        strokeWidth = 2.5.dp,
                                    )
                                    1 -> Icon(
                                        AppIcons.Pause,
                                        contentDescription = "Pause",
                                        tint = velvetColors.onAccent,
                                        modifier = Modifier.size(26.dp),
                                    )
                                    else -> Icon(
                                        AppIcons.Play,
                                        contentDescription = "Play",
                                        tint = velvetColors.onAccent,
                                        modifier = Modifier.size(26.dp),
                                    )
                                }
                            }
                        }

                        // Next
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable {
                                    haptic.tapFeedback()
                                    PlayerConnection.next()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                AppIcons.SkipNext,
                                contentDescription = "Next",
                                tint = velvetColors.text,
                                modifier = Modifier.size(28.dp),
                            )
                        }

                        // Repeat
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable {
                                    haptic.tapFeedback()
                                    PlayerConnection.cycleRepeat()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (repeatMode == Player.REPEAT_MODE_ONE) AppIcons.RepeatOne else AppIcons.Repeat,
                                contentDescription = "Repeat",
                                tint = if (repeatMode == Player.REPEAT_MODE_OFF) velvetColors.muted else accent,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
