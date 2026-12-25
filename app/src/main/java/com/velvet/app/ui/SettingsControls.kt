package com.velvet.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlin.math.roundToInt

@Composable
internal fun SettingsHeading(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PanelIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = onBack)
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.weight(1f).padding(start = 14.dp).semantics { heading() },
        )
    }
}

@Composable
internal fun ConsoleReadout(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier
            .panel(
                RoundedCornerShape(8.dp),
                fill = velvetColors.accent.copy(alpha = 0.14f),
                stroke = velvetColors.accent.copy(alpha = 0.28f),
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelSmall,
        color = velvetColors.accentText,
        textAlign = TextAlign.End,
    )
}

@Composable
internal fun ConsoleKey(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val size = modifier.defaultMinSize(minHeight = 48.dp)
    val padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    if (primary) {
        Button(
            onClick, size, enabled, shape,
            colors = ButtonDefaults.buttonColors(containerColor = velvetColors.accent, contentColor = velvetColors.onAccent),
            contentPadding = padding,
        ) { Text(text, textAlign = TextAlign.Center) }
    } else {
        OutlinedButton(onClick, size, enabled, shape, contentPadding = padding) {
            Text(text, color = if (enabled) velvetColors.text else velvetColors.muted, textAlign = TextAlign.Center)
        }
    }
}

/** Sleek continuous capsule meter unified with the active theme accent (used by EQ, ULT Bass & import). */
@Composable
internal fun ConsoleMeter(
    progress: Float,
    modifier: Modifier = Modifier,
    origin: Float = 0f,
    enabled: Boolean = true,
) {
    val active = if (enabled) velvetColors.accent else velvetColors.track
    val idle = velvetColors.track.copy(alpha = 0.28f)
    Canvas(modifier.height(6.dp)) {
        val radius = CornerRadius(size.height * 0.5f, size.height * 0.5f)
        drawRoundRect(
            color = idle,
            topLeft = Offset.Zero,
            size = Size(size.width, size.height),
            cornerRadius = radius,
        )
        val o = origin.coerceIn(0f, 1f)
        val p = progress.coerceIn(0f, 1f)
        val startFrac = minOf(o, p)
        val endFrac = maxOf(o, p)
        val fillWidth = (endFrac - startFrac) * size.width
        if (fillWidth > 0.5f) {
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - endFrac * size.width else startFrac * size.width
            drawRoundRect(
                color = active,
                topLeft = Offset(left, 0f),
                size = Size(fillWidth, size.height),
                cornerRadius = radius,
            )
        }
        if (o in 0.02f..0.98f) {
            val markerX = if (layoutDirection == LayoutDirection.Rtl) size.width - o * size.width else o * size.width
            drawRoundRect(
                color = active.copy(alpha = 0.55f),
                topLeft = Offset((markerX - 1.dp.toPx()).coerceAtLeast(0f), -1.dp.toPx()),
                size = Size(2.dp.toPx(), size.height + 2.dp.toPx()),
                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
            )
        }
    }
}

@Composable
internal fun HistoryDialog(request: ConfirmRequest?, onDismiss: () -> Unit) {
    VelvetDialogHost(target = request, onDismissRequest = onDismiss) { active ->
        Column(
            Modifier.fillMaxWidth().panel(VelvetPopupMotion.DialogShape).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(active.title, style = MaterialTheme.typography.headlineSmall, color = velvetColors.text)
            Text(active.message, style = MaterialTheme.typography.bodyMedium, color = velvetColors.muted)
            HorizontalDivider(color = velvetColors.rule)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConsoleKey("Cancel", Modifier.weight(1f), onClick = onDismiss)
                ConsoleKey(active.confirmLabel, Modifier.weight(1.3f), primary = true) {
                    active.action()
                    onDismiss()
                }
            }
        }
    }
}
