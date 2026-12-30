// Adapted in part from Aeri Mobile (https://github.com/grapedjuice/aeri-mobile)
// Copyright (c) grapedjuice — Licensed under GPL-3.0.
package com.velvet.app.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.velvet.app.data.thumbSized
import com.velvet.app.ui.readableOnAccent
import com.velvet.app.ui.velvetColors

/**
 * Aeri-style "Arrange Home" bottom sheet: reorder visible sections and hide/restore any section.
 * Persists changes immediately via [onSetupChange].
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = velvetColors.surface,
        contentColor = velvetColors.text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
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
                text = "Reorder or hide sections on your Home screen. Changes save immediately.",
                color = velvetColors.muted,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
            Spacer(Modifier.height(6.dp))

            Column(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(velvetColors.raised)
                    .animateContentSize(tween(220)),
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
                    ArrangeItemRow(
                        title = part.title,
                        artUrl = part.artUrl,
                        visible = true,
                        canMoveUp = index > 0,
                        canMoveDown = index < shown.lastIndex,
                        onToggle = {
                            val nextHidden = setup.hidden.filter { it.first != part.name } + (part.name to part.title)
                            onSetupChange(setup.copy(hidden = nextHidden))
                        },
                        onMoveUp = {
                            val nextOrder = HomeParts.move(
                                keys = arranged.map { it.key },
                                shown = shown.map { it.key },
                                order = setup.order,
                                key = part.key,
                                to = index - 1,
                            )
                            onSetupChange(setup.copy(order = nextOrder))
                        },
                        onMoveDown = {
                            val nextOrder = HomeParts.move(
                                keys = arranged.map { it.key },
                                shown = shown.map { it.key },
                                order = setup.order,
                                key = part.key,
                                to = index + 1,
                            )
                            onSetupChange(setup.copy(order = nextOrder))
                        },
                    )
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
                        .animateContentSize(tween(220)),
                ) {
                    setup.hidden.forEach { (name, title) ->
                        val art = allParts.firstOrNull { it.name == name }?.artUrl.orEmpty()
                        ArrangeItemRow(
                            title = title,
                            artUrl = art,
                            visible = false,
                            canMoveUp = false,
                            canMoveDown = false,
                            onToggle = {
                                onSetupChange(setup.copy(hidden = setup.hidden.filter { it.first != name }))
                            },
                            onMoveUp = {},
                            onMoveDown = {},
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
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggle: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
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
                    modifier = Modifier.fillMaxWidth(),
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
            IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Rounded.KeyboardArrowUp,
                    contentDescription = "Move up",
                    tint = if (canMoveUp) velvetColors.text else velvetColors.muted.copy(alpha = 0.3f),
                )
            }
            IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Move down",
                    tint = if (canMoveDown) velvetColors.text else velvetColors.muted.copy(alpha = 0.3f),
                )
            }
        }
    }
}
