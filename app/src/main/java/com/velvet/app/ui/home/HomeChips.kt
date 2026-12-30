// Adapted in part from Aeri Mobile (https://github.com/grapedjuice/aeri-mobile)
// Copyright (c) grapedjuice — Licensed under GPL-3.0.
package com.velvet.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velvet.app.ui.readableOnAccent
import com.velvet.app.ui.velvetColors

/** One dynamic mood/filter chip returned by YouTube Music. */
@Immutable
data class HomeChip(
    val title: String,
    val params: String,
    val selected: Boolean = false,
)

/**
 * Horizontal mood chips bar.
 * Designed to stay pinned in place while the feed below swaps smoothly.
 */
@Composable
internal fun HomeChipsRow(
    chips: List<HomeChip>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (chips.isEmpty()) return
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(chips, key = { it.params.ifEmpty { it.title } }) { chip ->
            val bg = if (chip.selected) velvetColors.accent else velvetColors.raised
            val fg = if (chip.selected) readableOnAccent(velvetColors.accent) else velvetColors.text
            Box(
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .clip(CircleShape)
                    .background(bg)
                    .clickable { onPick(chip.params) }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = chip.title,
                    color = fg,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}
