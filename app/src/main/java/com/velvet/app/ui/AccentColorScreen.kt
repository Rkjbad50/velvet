package com.velvet.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velvet.app.VelvetApp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Dedicated Accent Colour page with an interactive HSV Color Wheel & Brightness slider.
 */
@Composable
fun AccentColorScreen(onBack: () -> Unit) {
    val library = VelvetApp.library
    val data by library.data.collectAsStateWithLifecycle()
    val currentColor = VelvetAccents.colorFor(data.accentColor, data.isDarkTheme)

    val initialHsv = remember(data.accentColor, data.isDarkTheme) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(currentColor.toArgb(), it) }
    }
    var hue by remember(data.accentColor) { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember(data.accentColor) { mutableFloatStateOf(initialHsv[1].coerceAtLeast(0.15f)) }
    var value by remember(data.accentColor) { mutableFloatStateOf(initialHsv[2].coerceIn(0.35f, 1f)) }

    val pickedColor = Color.hsv(hue, sat, value)
    val pickedHex = VelvetAccents.toHex(pickedColor)

    val commitColor: (Float, Float, Float) -> Unit = { h, s, v ->
        hue = h
        sat = s
        value = v
        library.setAccentColor(VelvetAccents.toHex(Color.hsv(h, s, v)))
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(if (data.isDarkTheme) Color.Black else velvetColors.background)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp),
    ) {
        SettingsHeading("Accent colour", onBack)

        Text(
            "Drag anywhere on the color wheel to pick your custom accent color.",
            style = MaterialTheme.typography.bodyMedium,
            color = velvetColors.muted,
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp),
        )

        Spacer(Modifier.height(14.dp))

        // Live preview bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(velvetColors.raised)
                .border(1.dp, velvetColors.rule, RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(pickedColor)
                        .border(2.dp, if (data.isDarkTheme) Color.White else velvetColors.text, CircleShape),
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = if (data.accentColor.equals("VELVET", ignoreCase = true)) "VELVET" else pickedHex,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = velvetColors.text,
                    )
                    Text(
                        text = "Selected accent",
                        style = MaterialTheme.typography.bodySmall,
                        color = velvetColors.muted,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(pickedColor)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(
                    text = "Preview",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = readableOnAccent(pickedColor),
                )
            }
        }

        Spacer(Modifier.height(24.dp))

        // Interactive HSV Color Wheel
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 36.dp),
            contentAlignment = Alignment.Center,
        ) {
            val hueStops = remember {
                listOf(
                    Color.Red,
                    Color.Yellow,
                    Color.Green,
                    Color.Cyan,
                    Color.Blue,
                    Color.Magenta,
                    Color.Red,
                )
            }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val updateFromOffset: (Offset) -> Unit = { pos ->
                                val cx = size.width / 2f
                                val cy = size.height / 2f
                                val radius = minOf(cx, cy).coerceAtLeast(1f)
                                val dx = pos.x - cx
                                val dy = pos.y - cy
                                val dist = hypot(dx, dy).coerceAtMost(radius)
                                val angle = ((atan2(dy, dx) * 180f / PI.toFloat()) + 360f) % 360f
                                val newSat = (dist / radius).coerceIn(0.05f, 1f)
                                commitColor(angle, newSat, value)
                            }
                            updateFromOffset(down.position)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                change.consume()
                                updateFromOffset(change.position)
                            }
                        }
                    },
            ) {
                val radius = size.minDimension / 2f
                val center = Offset(size.width / 2f, size.height / 2f)

                drawCircle(
                    brush = Brush.sweepGradient(colors = hueStops, center = center),
                    radius = radius,
                    center = center,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White, Color.Transparent),
                        center = center,
                        radius = radius,
                    ),
                    radius = radius,
                    center = center,
                )
                if (value < 1f) {
                    drawCircle(
                        color = Color.Black.copy(alpha = 1f - value),
                        radius = radius,
                        center = center,
                    )
                }

                // Selector thumb
                val rad = hue * PI.toFloat() / 180f
                val thumbX = center.x + cos(rad) * (sat * radius)
                val thumbY = center.y + sin(rad) * (sat * radius)
                val thumbPos = Offset(thumbX, thumbY)
                drawCircle(color = Color.White, radius = 13.dp.toPx(), center = thumbPos)
                drawCircle(color = pickedColor, radius = 10.dp.toPx(), center = thumbPos)
                drawCircle(
                    color = Color.Black.copy(alpha = 0.28f),
                    radius = 13.dp.toPx(),
                    center = thumbPos,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
        }

        Spacer(Modifier.height(22.dp))

        // Brightness / Value slider
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Brightness",
                    style = MaterialTheme.typography.titleSmall,
                    color = velvetColors.text,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "${(value * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = velvetColors.muted,
                )
            }
            Slider(
                value = value,
                onValueChange = { newV -> commitColor(hue, sat, newV.coerceIn(0.35f, 1f)) },
                valueRange = 0.35f..1f,
                colors = SliderDefaults.colors(
                    thumbColor = pickedColor,
                    activeTrackColor = pickedColor,
                    inactiveTrackColor = velvetColors.rule,
                ),
            )
        }

        Spacer(Modifier.height(10.dp))

        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TextButton(
                onClick = { library.setAccentColor("VELVET") },
            ) {
                Text(
                    "Reset to default Velvet Purple",
                    color = velvetColors.accentText,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
