// Adapted in part from Aeri Mobile (https://github.com/grapedjuice/aeri-mobile)
// Copyright (c) grapedjuice — Licensed under GPL-3.0.
package com.velvet.app.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.velvet.app.ui.velvetColors

/** Vertical space absorbed by the 48dp touch target around a heading's text. */
internal val HEADING_ROOM = 8.dp

/**
 * Aeri-style Home section heading.
 * Entire row is tappable to open the full section ([onOpen]); long-press opens Arrange Home ([onArrange]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeHeading(
    title: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 21.sp,
    side: String? = null,
    onArrange: (() -> Unit)? = null,
    onOpen: (() -> Unit)? = null,
) {
    val clickableMod = if (onOpen != null || onArrange != null) {
        Modifier.combinedClickable(
            role = Role.Button,
            onClickLabel = if (onOpen != null) "See all" else null,
            onLongClickLabel = if (onArrange != null) "Arrange Home" else null,
            onLongClick = onArrange,
            hapticFeedbackEnabled = false,
            onClick = { onOpen?.invoke() },
        )
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(clickableMod)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = velvetColors.text,
            fontSize = size,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.03).em,
            lineHeight = 1.15.em,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = side != null),
        )
        if (onOpen != null) {
            if (side == null) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = velvetColors.muted,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Text(
                    text = side,
                    color = velvetColors.muted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 10.dp),
                )
                Spacer(Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = velvetColors.muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
