package com.velvet.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import kotlinx.coroutines.android.awaitFrame

/**
 * Freezes exiting route content onto a captured [GraphicsLayer] so the exit transition
 * animates a lightweight snapshot instead of re-composing and re-drawing the whole screen.
 */
@Composable
fun FrozenOnExit(
    frozen: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val layer = rememberGraphicsLayer()
    var isFrozen by remember { mutableStateOf(false) }
    var hasRecorded by remember { mutableStateOf(false) }

    LaunchedEffect(frozen) {
        if (frozen) {
            awaitFrame()
            if (hasRecorded) isFrozen = true
        } else {
            isFrozen = false
            hasRecorded = false
        }
    }

    Box(
        modifier = modifier.drawWithContent {
            if (isFrozen && hasRecorded) {
                drawLayer(layer)
            } else if (frozen) {
                // Record offscreen snapshot only once when route starts exiting, never on interactive frames
                layer.record { this@drawWithContent.drawContent() }
                hasRecorded = true
                drawLayer(layer)
            } else {
                drawContent()
            }
        },
    ) {
        if (!isFrozen || !hasRecorded) content()
    }
}
