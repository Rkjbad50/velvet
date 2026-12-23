package com.velvet.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velvet.app.VelvetApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Dedicated Accent Colour page with presets, 512px cached HSV Color Wheel, hex entry,
 * OKLCH contrast adaptation preview, and TalkBack accessibility actions (Phases W1–W3).
 */
@Composable
fun AccentColorScreen(onBack: () -> Unit) {
    val library = VelvetApp.library
    val data by library.data.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current

    fun seedFromStored(stored: String, isDark: Boolean): Triple<Float, Float, Float> {
        val rawArgb = if (stored.startsWith("#")) {
            AccentMath.parseHexOrNull(stored) ?: VelvetAccents.colorFor(stored, isDark).toArgb()
        } else {
            VelvetAccents.colorFor(stored, isDark).toArgb()
        }
        val hsv = AccentMath.argbToHsv(rawArgb)
        return AccentMath.clampHsv(hsv[0], hsv[1], hsv[2])
    }

    val initialSeed = remember { seedFromStored(data.accentColor, data.isDarkTheme) }
    var hue by remember { mutableFloatStateOf(initialSeed.first) }
    var sat by remember { mutableFloatStateOf(initialSeed.second) }
    var value by remember { mutableFloatStateOf(initialSeed.third) }
    var lastCommittedByScreen by remember { mutableStateOf<String?>(data.accentColor) }

    val pickedArgb = AccentMath.hsvToArgb(hue, sat, value)
    val pickedHex = AccentMath.argbToHex(pickedArgb)
    val pickedColor = Color(pickedArgb)

    var hexInput by remember { mutableStateOf(pickedHex) }
    var hexError by remember { mutableStateOf<String?>(null) }

    // Re-seed ONLY when accentColor changes externally (e.g., Reset or Backup restore)
    LaunchedEffect(data.accentColor) {
        if (data.accentColor != lastCommittedByScreen) {
            lastCommittedByScreen = data.accentColor
            val (h, s, v) = seedFromStored(data.accentColor, data.isDarkTheme)
            hue = h
            sat = s
            value = v
            hexInput = AccentMath.argbToHex(AccentMath.hsvToArgb(h, s, v))
            hexError = null
        }
    }

    val throttler = remember { AccentMath.DragCommitThrottler(150L) }
    var isDraggingWheel by remember { mutableStateOf(false) }
    val thumbRadiusDp by animateDpAsState(
        targetValue = if (isDraggingWheel) 16.dp else 13.dp,
        label = "wheelThumbRadius",
    )

    val commitStored: (String) -> Unit = { valueToStore ->
        lastCommittedByScreen = valueToStore
        library.setAccentColor(valueToStore)
    }

    // 512px cached HSV wheel bitmap built once on a background dispatcher
    val wheelBitmap by produceState<ImageBitmap?>(initialValue = null) {
        this.value = withContext(Dispatchers.Default) {
            buildHsvWheelBitmap(512).asImageBitmap()
        }
    }

    val currentAdaptedArgb = remember(pickedHex, pickedArgb, data.isDarkTheme, data.accentColor, lastCommittedByScreen) {
        if (data.accentColor.startsWith("#") || lastCommittedByScreen?.startsWith("#") == true) {
            AccentMath.adaptAccentArgb(
                rawHex = pickedHex,
                dark = data.isDarkTheme,
                surfaceArgb = if (data.isDarkTheme) AccentMath.DARK_SURFACE_ARGB else AccentMath.LIGHT_SURFACE_ARGB,
            )
        } else {
            VelvetAccents.colorFor(data.accentColor, data.isDarkTheme).toArgb()
        }
    }
    val oppositeAdaptedArgb = remember(pickedHex, pickedArgb, data.isDarkTheme, data.accentColor, lastCommittedByScreen) {
        if (data.accentColor.startsWith("#") || lastCommittedByScreen?.startsWith("#") == true) {
            AccentMath.adaptAccentArgb(
                rawHex = pickedHex,
                dark = !data.isDarkTheme,
                surfaceArgb = if (!data.isDarkTheme) AccentMath.DARK_SURFACE_ARGB else AccentMath.LIGHT_SURFACE_ARGB,
            )
        } else {
            VelvetAccents.colorFor(data.accentColor, !data.isDarkTheme).toArgb()
        }
    }
    val isCustomMode = data.accentColor.startsWith("#")
    val wasAdapted = isCustomMode && currentAdaptedArgb != pickedArgb

    Column(
        Modifier
            .fillMaxSize()
            .background(velvetColors.background)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp),
    ) {
        SettingsHeading("Accent colour", onBack)

        // W3.1: Preset swatches row + Custom indicator (48.dp min touch targets)
        val selectionRing = if (data.isDarkTheme) Color.White else velvetColors.text
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VelvetAccents.available.forEach { (name, swatchColor) ->
                val isSelected = data.accentColor.equals(name, ignoreCase = true)
                val checkTint = if (swatchColor.luminance() > 0.55f) VelvetInk else Color.White
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable {
                            try {
                                haptic.tapFeedback()
                            } catch (_: Exception) {}
                            commitStored(name)
                            val (h, s, v) = seedFromStored(name, data.isDarkTheme)
                            hue = h
                            sat = s
                            value = v
                            hexInput = AccentMath.argbToHex(AccentMath.hsvToArgb(h, s, v))
                            hexError = null
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(swatchColor)
                            .then(if (isSelected) Modifier.border(2.5.dp, selectionRing, CircleShape) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Icon(Icons.Default.Check, contentDescription = name, tint = checkTint, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
            // Custom swatch pill
            Box(
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (isCustomMode) velvetColors.accent.copy(alpha = 0.16f) else velvetColors.raised)
                        .border(
                            width = if (isCustomMode) 1.5.dp else 1.dp,
                            color = if (isCustomMode) velvetColors.accent else velvetColors.rule,
                            shape = RoundedCornerShape(18.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(pickedColor)
                            .border(1.dp, selectionRing.copy(alpha = 0.6f), CircleShape),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Custom",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isCustomMode) FontWeight.Bold else FontWeight.Medium,
                        color = if (isCustomMode) velvetColors.accentText else velvetColors.muted,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // W3.6 + W3.7: Interactive cached 512px HSV Color Wheel with TalkBack semantics
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 40.dp),
            contentAlignment = Alignment.Center,
        ) {
            val applyWheelOffset: (Offset, Float, Boolean) -> Unit = { pos, radius, commitNow ->
                val dx = pos.x - radius
                val dy = pos.y - radius
                val dist = hypot(dx, dy).coerceAtMost(radius)
                val angle = ((atan2(dy, dx) * 180f / PI.toFloat()) + 360f) % 360f
                val newSat = (dist / radius).coerceIn(AccentMath.MIN_SAT, 1f)
                val (ch, cs, cv) = AccentMath.clampHsv(angle, newSat, value)
                hue = ch
                sat = cs
                value = cv
                val newHex = AccentMath.argbToHex(AccentMath.hsvToArgb(ch, cs, cv))
                hexInput = newHex
                hexError = null
                val throttled = throttler.onEvent(System.currentTimeMillis(), newHex)
                if (commitNow) {
                    commitStored(newHex)
                } else if (throttled != null) {
                    commitStored(throttled)
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .semantics {
                        contentDescription = "Colour wheel"
                        stateDescription = "hue ${hue.roundToInt()} degrees, saturation ${(sat * 100).roundToInt()} percent"
                        customActions = listOf(
                            CustomAccessibilityAction("Hue plus 5") {
                                val (ch, cs, cv) = AccentMath.clampHsv(hue + 5f, sat, value)
                                hue = ch; sat = cs; value = cv
                                val hex = AccentMath.argbToHex(AccentMath.hsvToArgb(ch, cs, cv))
                                hexInput = hex; commitStored(hex); true
                            },
                            CustomAccessibilityAction("Hue minus 5") {
                                val (ch, cs, cv) = AccentMath.clampHsv(hue - 5f, sat, value)
                                hue = ch; sat = cs; value = cv
                                val hex = AccentMath.argbToHex(AccentMath.hsvToArgb(ch, cs, cv))
                                hexInput = hex; commitStored(hex); true
                            },
                            CustomAccessibilityAction("Saturation plus 5") {
                                val (ch, cs, cv) = AccentMath.clampHsv(hue, sat + 0.05f, value)
                                hue = ch; sat = cs; value = cv
                                val hex = AccentMath.argbToHex(AccentMath.hsvToArgb(ch, cs, cv))
                                hexInput = hex; commitStored(hex); true
                            },
                            CustomAccessibilityAction("Saturation minus 5") {
                                val (ch, cs, cv) = AccentMath.clampHsv(hue, sat - 0.05f, value)
                                hue = ch; sat = cs; value = cv
                                val hex = AccentMath.argbToHex(AccentMath.hsvToArgb(ch, cs, cv))
                                hexInput = hex; commitStored(hex); true
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            isDraggingWheel = true
                            try {
                                haptic.tapFeedback()
                            } catch (_: Exception) {}
                            val radius = (minOf(size.width, size.height) / 2f).coerceAtLeast(1f)
                            applyWheelOffset(down.position, radius, false)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                change.consume()
                                applyWheelOffset(change.position, radius, false)
                            }
                            isDraggingWheel = false
                            throttler.flush()?.let(commitStored)
                                ?: commitStored(AccentMath.argbToHex(AccentMath.hsvToArgb(hue, sat, value)))
                        }
                    },
            ) {
                val radius = size.minDimension / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                val bmp = wheelBitmap
                if (bmp != null) {
                    drawImage(
                        image = bmp,
                        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    )
                }
                if (value < 1f) {
                    drawCircle(
                        color = Color.Black.copy(alpha = 1f - value),
                        radius = radius,
                        center = center,
                    )
                }

                // Selector thumb (13.dp -> 16.dp while dragging)
                val rad = hue * PI.toFloat() / 180f
                val thumbX = center.x + cos(rad) * (sat * radius)
                val thumbY = center.y + sin(rad) * (sat * radius)
                val thumbPos = Offset(thumbX, thumbY)
                val thumbR = thumbRadiusDp.toPx()
                drawCircle(color = Color.White, radius = thumbR, center = thumbPos)
                drawCircle(color = pickedColor, radius = (thumbR - 3.dp.toPx()).coerceAtLeast(2f), center = thumbPos)
                drawCircle(
                    color = Color.Black.copy(alpha = 0.28f),
                    radius = thumbR,
                    center = thumbPos,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        // W3.3: Brightness slider with gradient track from darkest to brightest of current hue/sat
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
                    "${(value * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = velvetColors.muted,
                )
            }
            Spacer(Modifier.height(6.dp))
            val minBrightColor = Color(AccentMath.hsvToArgb(hue, sat, AccentMath.MIN_VALUE))
            val maxBrightColor = Color(AccentMath.hsvToArgb(hue, sat, 1f))
            Box(contentAlignment = Alignment.Center) {
                Canvas(
                    Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .padding(horizontal = 8.dp),
                ) {
                    drawRoundRect(
                        brush = Brush.horizontalGradient(listOf(minBrightColor, maxBrightColor)),
                        cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
                    )
                }
                Slider(
                    value = value,
                    onValueChange = { newV ->
                        val (ch, cs, cv) = AccentMath.clampHsv(hue, sat, newV)
                        hue = ch; sat = cs; value = cv
                        hexInput = AccentMath.argbToHex(AccentMath.hsvToArgb(ch, cs, cv))
                        hexError = null
                    },
                    onValueChangeFinished = {
                        commitStored(AccentMath.argbToHex(AccentMath.hsvToArgb(hue, sat, value)))
                    },
                    valueRange = AccentMath.MIN_VALUE..1f,
                    colors = SliderDefaults.colors(
                        thumbColor = pickedColor,
                        activeTrackColor = Color.Transparent,
                        inactiveTrackColor = Color.Transparent,
                    ),
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // W3.2: Hex input field (#RRGGBB or #RGB)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = hexInput,
                onValueChange = { raw ->
                    val cleaned = raw.trim()
                    hexInput = cleaned
                    val parsed = AccentMath.parseHexOrNull(cleaned)
                    if (parsed != null) {
                        hexError = null
                        val hsv = AccentMath.argbToHsv(parsed)
                        val (ch, cs, cv) = AccentMath.clampHsv(hsv[0], hsv[1], hsv[2])
                        hue = ch; sat = cs; value = cv
                        commitStored(AccentMath.argbToHex(parsed))
                    } else {
                        hexError = "Enter #RRGGBB or #RGB"
                    }
                },
                label = { Text("Hex colour") },
                isError = hexError != null,
                supportingText = hexError?.let { msg -> { Text(msg) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { commitStored("VELVET") }) {
                Text("Reset", color = velvetColors.accentText, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(12.dp))

        // W2.3 + W3.4: Side-by-side live preview cards in current & opposite themes
        if (wasAdapted) {
            Text(
                text = "Applied as ${AccentMath.argbToHex(currentAdaptedArgb)} in this theme",
                style = MaterialTheme.typography.labelMedium,
                color = velvetColors.muted,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ThemePreviewCard(
                label = if (data.isDarkTheme) "Dark (active)" else "Light (active)",
                dark = data.isDarkTheme,
                adaptedAccent = Color(currentAdaptedArgb),
                modifier = Modifier.weight(1f),
            )
            ThemePreviewCard(
                label = if (!data.isDarkTheme) "Dark" else "Light",
                dark = !data.isDarkTheme,
                adaptedAccent = Color(oppositeAdaptedArgb),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ThemePreviewCard(
    label: String,
    dark: Boolean,
    adaptedAccent: Color,
    modifier: Modifier = Modifier,
) {
    val surfaceColor = if (dark) Color(AccentMath.DARK_SURFACE_ARGB) else Color(AccentMath.LIGHT_SURFACE_ARGB)
    val raisedColor = if (dark) Color(0xFF1E2229) else Color(0xFFF0F3F8)
    val textColor = if (dark) Color(0xFFF3F5F8) else Color(0xFF161922)
    val ruleColor = if (dark) Color(0xFF252A33) else Color(0xFFE5E9F0)
    val onAccent = readableOnAccent(adaptedAccent)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(surfaceColor)
            .border(1.dp, ruleColor, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = textColor.copy(alpha = 0.7f))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(adaptedAccent)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text("Play", style = MaterialTheme.typography.labelSmall, color = onAccent, fontWeight = FontWeight.Bold)
            }
            Text("Tab", style = MaterialTheme.typography.labelMedium, color = adaptedAccent, fontWeight = FontWeight.Bold)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Switch(
                checked = true,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = onAccent,
                    checkedTrackColor = adaptedAccent,
                ),
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(adaptedAccent.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text("Chip", style = MaterialTheme.typography.labelSmall, color = adaptedAccent)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(raisedColor)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Text("Mini player", style = MaterialTheme.typography.labelSmall, color = adaptedAccent, maxLines = 1)
        }
    }
}

private fun buildHsvWheelBitmap(sizePx: Int): Bitmap {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    val cx = sizePx / 2f
    val cy = sizePx / 2f
    val radius = sizePx / 2f
    val hueColors = intArrayOf(
        0xFFFF0000.toInt(),
        0xFFFFFF00.toInt(),
        0xFF00FF00.toInt(),
        0xFF00FFFF.toInt(),
        0xFF0000FF.toInt(),
        0xFFFF00FF.toInt(),
        0xFFFF0000.toInt(),
    )
    val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = SweepGradient(cx, cy, hueColors, null)
    }
    canvas.drawCircle(cx, cy, radius, sweepPaint)

    // Use transparent WHITE (0x00FFFFFF) instead of Color.Transparent (0x00000000) so hue rings never grey out
    val radialPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            cx,
            cy,
            radius,
            intArrayOf(0xFFFFFFFF.toInt(), 0x00FFFFFF),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawCircle(cx, cy, radius, radialPaint)
    return bmp
}
