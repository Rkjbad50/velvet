// Adapted in part from Aeri Mobile (https://github.com/grapedjuice/aeri-mobile)
// Copyright (c) grapedjuice — Licensed under GPL-3.0.
package com.velvet.app.ui.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.velvet.app.ui.velvetColors

private val CHIP_WIDTHS = intArrayOf(78, 92, 66, 104, 84, 90)

/**
 * Shimmer skeleton matching the user's actual dynamic Home section order.
 */
@Composable
internal fun HomeSkeleton(
    showChips: Boolean,
    parts: List<PartKind>,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "homeSkeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "homeSkeletonPulse",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(pulse),
    ) {
        if (showChips) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 4.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (w in CHIP_WIDTHS) {
                    Bone(Modifier.size(w.dp, 36.dp), CircleShape)
                }
            }
        }
        parts.forEachIndexed { index, kind ->
            val topGap = if (index == 0) 6.dp else 22.dp
            Spacer(Modifier.height(topGap))
            when (kind) {
                PartKind.TopPlaylists -> TopPlaylistsBones()
                PartKind.CdNowPlaying -> Bone(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .height(92.dp),
                    RoundedCornerShape(22.dp),
                )
                PartKind.Dial -> {
                    TitleBone(share = 0.34f)
                    DialBones()
                }
                PartKind.Followed -> {
                    TitleBone(share = 0.44f)
                    CardStripBones(112.dp, round = true)
                }
                PartKind.TopSongs -> {
                    TitleBone(share = 0.42f)
                    TopSongsBones()
                }
                PartKind.Mixes -> {
                    TitleBone(share = 0.38f)
                    CardStripBones(172.dp, round = false)
                }
                PartKind.QuickPlay -> {
                    TitleBone(share = 0.36f)
                    CardStripBones(220.dp, round = false)
                }
                PartKind.Because, PartKind.Community, PartKind.Forgotten, PartKind.Artists, PartKind.Shelf -> {
                    TitleBone(share = 0.40f)
                    CardStripBones(144.dp, round = false)
                }
            }
        }
    }
}

@Composable
private fun Bone(modifier: Modifier, shape: Shape = RoundedCornerShape(10.dp)) {
    Box(
        modifier
            .clip(shape)
            .background(velvetColors.raised),
    )
}

@Composable
private fun TitleBone(share: Float) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
    ) {
        Bone(
            Modifier
                .fillMaxWidth(share)
                .height(20.dp),
            RoundedCornerShape(6.dp),
        )
    }
}

@Composable
private fun TopPlaylistsBones() {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(2) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Bone(Modifier.weight(1f).height(56.dp), RoundedCornerShape(14.dp))
                Bone(Modifier.weight(1f).height(56.dp), RoundedCornerShape(14.dp))
            }
        }
    }
}

@Composable
private fun DialBones() {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(3) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(3) {
                    Bone(Modifier.weight(1f).height(104.dp), RoundedCornerShape(16.dp))
                }
            }
        }
    }
}

@Composable
private fun CardStripBones(size: Dp, round: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val shape = if (round) CircleShape else RoundedCornerShape(16.dp)
        repeat(3) {
            Column(Modifier.width(size)) {
                Bone(Modifier.size(size), shape)
                Spacer(Modifier.height(8.dp))
                Bone(Modifier.fillMaxWidth(0.8f).height(12.dp), RoundedCornerShape(4.dp))
                Spacer(Modifier.height(5.dp))
                Bone(Modifier.fillMaxWidth(0.55f).height(10.dp), RoundedCornerShape(4.dp))
            }
        }
    }
}

@Composable
private fun TopSongsBones() {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(3) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Bone(Modifier.size(18.dp, 22.dp), RoundedCornerShape(4.dp))
                Spacer(Modifier.width(12.dp))
                Bone(Modifier.size(54.dp), RoundedCornerShape(12.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Bone(Modifier.fillMaxWidth(0.7f).height(13.dp), RoundedCornerShape(4.dp))
                    Bone(Modifier.fillMaxWidth(0.45f).height(11.dp), RoundedCornerShape(4.dp))
                }
            }
        }
    }
}
