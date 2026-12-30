// Adapted in part from Aeri Mobile (https://github.com/grapedjuice/aeri-mobile)
// Copyright (c) grapedjuice — Licensed under GPL-3.0.
package com.velvet.app.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.velvet.app.data.thumbSized
import com.velvet.app.ui.readableOnAccent
import com.velvet.app.ui.velvetColors
import kotlin.math.roundToInt

private val ROW_HEIGHT = 62.dp

/**
 * Aeri/QueueSheet-style "Arrange Home" bottom sheet with smooth drag-handle reordering
 * (zero per-pixel Compose recomposition via `graphicsLayer { translationY }`) and hide/restore.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArrangeHomeSheet(
    allParts: List<HomePart>,
    setup: HomeSetup,
    onSetupChange: (HomeSetup) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val arranged = HomeParts.arranged(allParts, setup.order)
    val shown = arranged.filterNot { setup.hides(it.name) }
    val latestArranged by rememberUpdatedState(arranged)
    val latestShown by rememberUpdatedState(shown)
    val latestSetup by rememberUpdatedState(setup)
    val latestOnSetupChange by rememberUpdatedState(onSetupChange)

    val density = LocalDensity.current
    val rowPx = remember(density) { with(density) { ROW_HEIGHT.toPx() } }
    val haptic = LocalHapticFeedback.current

    var liftedIndex by remember { mutableIntStateOf(-1) }
    var dragDy by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(shown.map { it.key }) {
        liftedIndex = -1
        dragDy = 0f
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = velvetColors.surface,
        contentColor = velvetColors.text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState(), enabled = liftedIndex < 0)
                .padding(bottom = 28.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Arrange Home",
                    color = velvetColors.text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f),
                )
                if (setup.order.isNotEmpty() || setup.hidden.isNotEmpty()) {
                    TextButton(onClick = { onSetupChange(HomeSetup()) }) {
                        Text("Reset", color = velvetColors.accentText)
                    }
                }
            }
            Text(
                text = "Hold and drag the handle to reorder sections. Tap minus to hide.",
                color = velvetColors.muted,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
            Spacer(Modifier.height(6.dp))

            val count = shown.size
            val targetIndex = if (liftedIndex < 0 || count == 0) -1 else {
                (liftedIndex + (dragDy / rowPx).roundToInt()).coerceIn(0, count - 1)
            }

            Column(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(velvetColors.raised)
                    .animateContentSize(tween(200)),
            ) {
                if (shown.isEmpty()) {
                    Text(
                        text = if (allParts.isEmpty()) "No sections loaded yet." else "All sections are hidden.",
                        color = velvetColors.muted,
                        fontSize = 13.5.sp,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                shown.forEachIndexed { index, part ->
                    key(part.key) {
                        val isLifted = index == liftedIndex
                        val shiftPx = when {
                            liftedIndex < 0 || isLifted -> 0f
                            targetIndex > liftedIndex && index in (liftedIndex + 1)..targetIndex -> -rowPx
                            targetIndex < liftedIndex && index in targetIndex until liftedIndex -> rowPx
                            else -> 0f
                        }
                        val animatedShift by animateFloatAsState(
                            targetValue = shiftPx,
                            animationSpec = if (liftedIndex >= 0) tween(180) else snap(),
                            label = "arrangeShift",
                        )

                        ArrangeItemRow(
                            title = part.title,
                            artUrl = part.artUrl,
                            visible = true,
                            isLifted = isLifted,
                            modifier = Modifier
                                .zIndex(if (isLifted) 5f else 0f)
                                .graphicsLayer {
                                    translationY = if (isLifted) {
                                        dragDy.coerceIn(-index * rowPx, (shown.lastIndex - index) * rowPx)
                                    } else {
                                        animatedShift
                                    }
                                    scaleX = if (isLifted) 1.02f else 1f
                                    scaleY = if (isLifted) 1.02f else 1f
                                }
                                .then(
                                    if (isLifted) {
                                        Modifier
                                            .shadow(8.dp, RoundedCornerShape(14.dp))
                                            .background(velvetColors.surface)
                                    } else {
                                        Modifier
                                    },
                                ),
                            onToggle = {
                                val nextHidden = latestSetup.hidden.filter { it.first != part.name } + (part.name to part.title)
                                latestOnSetupChange(latestSetup.copy(hidden = nextHidden))
                            },
                            dragHandleModifier = Modifier.pointerInput(part.key) {
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        dragDy = 0f
                                        liftedIndex = latestShown.indexOfFirst { it.key == part.key }
                                        runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                                    },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        dragDy += dragAmount
                                    },
                                    onDragEnd = {
                                        val from = liftedIndex
                                        val currentShown = latestShown
                                        val to = if (currentShown.isEmpty() || from < 0) -1 else {
                                            (from + (dragDy / rowPx).roundToInt()).coerceIn(0, currentShown.lastIndex)
                                        }
                                        liftedIndex = -1
                                        dragDy = 0f
                                        if (from >= 0 && to >= 0 && to != from) {
                                            val nextOrder = HomeParts.move(
                                                keys = latestArranged.map { it.key },
                                                shown = currentShown.map { it.key },
                                                order = latestSetup.order,
                                                key = part.key,
                                                to = to,
                                            )
                                            latestOnSetupChange(latestSetup.copy(order = nextOrder))
                                        }
                                    },
                                    onDragCancel = {
                                        liftedIndex = -1
                                        dragDy = 0f
                                    },
                                )
                            },
                        )
                    }
                }
            }

            if (setup.hidden.isNotEmpty()) {
                Text(
                    text = "Hidden",
                    color = velvetColors.muted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 22.dp, top = 16.dp, bottom = 8.dp),
                )
                Column(
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(velvetColors.raised)
                        .animateContentSize(tween(200)),
                ) {
                    setup.hidden.forEach { (name, title) ->
                        val art = allParts.firstOrNull { it.name == name }?.artUrl.orEmpty()
                        ArrangeItemRow(
                            title = title,
                            artUrl = art,
                            visible = false,
                            isLifted = false,
                            onToggle = {
                                onSetupChange(setup.copy(hidden = setup.hidden.filter { it.first != name }))
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArrangeItemRow(
    title: String,
    artUrl: String,
    visible: Boolean,
    isLifted: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    dragHandleModifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .padding(start = 14.dp, end = if (visible) 4.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val btnBg = if (visible) velvetColors.danger else velvetColors.accent
        val btnFg = if (visible) Color.White else readableOnAccent(velvetColors.accent)
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(btnBg)
                .clickable(onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) {
            if (visible) {
                Box(
                    Modifier
                        .size(width = 12.dp, height = 2.5.dp)
                        .clip(CircleShape)
                        .background(btnFg),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Show $title",
                    tint = btnFg,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Box(
            modifier = Modifier
                .size(40.dp)
                .alpha(if (visible) 1f else 0.55f)
                .clip(RoundedCornerShape(10.dp))
                .background(velvetColors.surface),
        ) {
            if (artUrl.isNotBlank()) {
                AsyncImage(
                    model = thumbSized(artUrl, 120),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            color = velvetColors.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .alpha(if (visible) 1f else 0.55f),
        )
        if (visible) {
            // QueueSheet-style triple-bar drag handle with generous 48dp touch area
            Box(
                modifier = dragHandleModifier
                    .size(width = 48.dp, height = ROW_HEIGHT),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val barColor = if (isLifted) velvetColors.accent else velvetColors.muted.copy(alpha = 0.7f)
                    repeat(3) {
                        Box(
                            Modifier
                                .size(width = 18.dp, height = 2.dp)
                                .clip(CircleShape)
                                .background(barColor),
                        )
                    }
                }
            }
        }
    }
}
