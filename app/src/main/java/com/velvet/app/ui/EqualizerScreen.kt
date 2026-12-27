package com.velvet.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.velvet.app.VelvetApp
import com.velvet.app.playback.AudioFx
import kotlin.math.roundToInt

private val ISO_10_BAND_LABELS = listOf("31", "62", "125", "250", "500", "1K", "2K", "4K", "8K", "16K")
private val ISO_10_BAND_HZ = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

/** Log-frequency interpolation from 10 visual ISO bands to the device's real hardware Equalizer frequencies. */
private fun mapTenBandsToHardware(tenBandsMb: List<Int>, hwCentersHz: List<Int>): List<Int> {
    if (hwCentersHz.isEmpty() || tenBandsMb.isEmpty()) return emptyList()
    if (tenBandsMb.size == hwCentersHz.size) return tenBandsMb
    val logIso = ISO_10_BAND_HZ.map { kotlin.math.ln(it.toDouble()) }
    return hwCentersHz.map { hz ->
        val x = kotlin.math.ln(hz.coerceAtLeast(20).toDouble())
        when {
            x <= logIso.first() -> tenBandsMb.first()
            x >= logIso.last() -> tenBandsMb.last()
            else -> {
                var hi = 1
                while (hi < logIso.lastIndex && logIso[hi] < x) hi++
                val lo = hi - 1
                val span = (logIso[hi] - logIso[lo]).coerceAtLeast(1e-6)
                val frac = ((x - logIso[lo]) / span).coerceIn(0.0, 1.0)
                (tenBandsMb.getOrElse(lo) { 0 } * (1.0 - frac) + tenBandsMb.getOrElse(hi) { 0 } * frac).roundToInt()
            }
        }
    }
}

/** Projects hardware bands into 10 visual ISO positions for initial display. */
private fun mapHardwareToTenBands(hwBandsMb: List<Int>): List<Int> {
    if (hwBandsMb.isEmpty()) return List(10) { 0 }
    if (hwBandsMb.size == 10) return hwBandsMb
    return List(10) { i ->
        val pos = (i.toFloat() / 9f) * (hwBandsMb.size - 1)
        val lo = pos.toInt().coerceIn(0, hwBandsMb.lastIndex)
        val hi = (lo + 1).coerceIn(0, hwBandsMb.lastIndex)
        val frac = pos - lo
        (hwBandsMb[lo] * (1f - frac) + hwBandsMb[hi] * frac).roundToInt()
    }
}

@Composable
fun EqualizerScreen(onBack: () -> Unit) {
    val library = VelvetApp.library
    val data by library.data.collectAsStateWithLifecycle()
    val bands by AudioFx.bands.collectAsStateWithLifecycle()
    val eq = data.eq
    val accent = velvetColors.accent

    val visualBands = remember(bands?.centersHz?.size) {
        mutableStateListOf<Int>().apply {
            addAll(
                if (eq.bandsTen.size == 10) eq.bandsTen
                else mapHardwareToTenBands(eq.bands),
            )
        }
    }
    var isDraggingFader by remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(eq.preset, eq.bandsTen, isDraggingFader) {
        if (isDraggingFader) return@LaunchedEffect
        val target = if (eq.bandsTen.size == 10) eq.bandsTen else mapHardwareToTenBands(eq.bands)
        if (visualBands.toList() != target) {
            visualBands.clear()
            visualBands.addAll(target)
        }
    }
    var lastEqCommitMs by remember { androidx.compose.runtime.mutableLongStateOf(0L) }

    Column(
        Modifier
            .fillMaxSize()
            .background(velvetColors.background)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp),
    ) {
        SettingsHeading("Sound & EQ", onBack)

        // 1. Unified minimal Sound Mode card (Off · ULT Bass · UHQ · Both)
        val activeUhqMode = com.velvet.app.playback.UhqUpscalerProcessor.Mode.fromId(eq.uhqMode)
        val uhqEnabled = activeUhqMode != com.velvet.app.playback.UhqUpscalerProcessor.Mode.OFF
        val currentSongId = PlayerConnection.current?.id
        val currentQuality = remember(currentSongId) {
            currentSongId?.let { com.velvet.app.data.StreamResolver.peek(it)?.quality }
        }
        val activeComboIndex = when {
            eq.ultra && uhqEnabled -> 3
            uhqEnabled -> 2
            eq.ultra -> 1
            else -> 0
        }
        val rememberedUhqMode = com.velvet.app.playback.UhqUpscalerProcessor.Mode.fromId(eq.lastUhqProfile)
            .takeIf { it != com.velvet.app.playback.UhqUpscalerProcessor.Mode.OFF }
            ?: com.velvet.app.playback.UhqUpscalerProcessor.Mode.BIT_AIR
        val lastUhqId = if (uhqEnabled) activeUhqMode.id else rememberedUhqMode.id
        Column(
            Modifier
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(
                    if (activeComboIndex > 0) {
                        Brush.linearGradient(listOf(accent.copy(alpha = 0.20f), velvetColors.surface))
                    } else {
                        Brush.linearGradient(listOf(velvetColors.surface, velvetColors.surface))
                    },
                )
                .border(
                    1.dp,
                    if (activeComboIndex > 0) accent.copy(alpha = 0.45f) else velvetColors.glassBorder,
                    RoundedCornerShape(20.dp),
                )
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Sound Mode",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = velvetColors.text,
                )
                Text(
                    when (activeComboIndex) {
                        3 -> buildString {
                            append("ULT Bass + ${activeUhqMode.label}")
                            if (!currentQuality.isNullOrBlank()) append(" · $currentQuality")
                        }
                        2 -> buildString {
                            append("${activeUhqMode.label} · 32-bit float")
                            if (!currentQuality.isNullOrBlank()) append(" · $currentQuality")
                        }
                        1 -> "Deep sub-bass & vocal punch"
                        else -> "Off · Untouched raw playback"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = velvetColors.muted,
                )
            }

            // Clean 4-segment selector inside a calm tonal rail
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(velvetColors.raised.copy(alpha = 0.72f))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf("Off", "ULT Bass", "UHQ", "Both").forEachIndexed { idx, label ->
                    val selected = activeComboIndex == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) accent.copy(alpha = 0.22f) else Color.Transparent)
                            .clickable {
                                when (idx) {
                                    0 -> library.updateEq {
                                        it.copy(ultra = false, uhqMode = com.velvet.app.playback.UhqUpscalerProcessor.Mode.OFF.id)
                                    }
                                    1 -> library.updateEq {
                                        it.copy(ultra = true, uhqMode = com.velvet.app.playback.UhqUpscalerProcessor.Mode.OFF.id)
                                    }
                                    2 -> library.updateEq {
                                        it.copy(ultra = false, uhqMode = lastUhqId)
                                    }
                                    3 -> library.updateEq {
                                        it.copy(ultra = true, uhqMode = lastUhqId)
                                    }
                                }
                            }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) velvetColors.accentText else velvetColors.muted,
                            maxLines = 1,
                        )
                    }
                }
            }

            // Soft profile sub-row shown only when UHQ or Both is active
            if (uhqEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "UHQ Profile",
                        style = MaterialTheme.typography.labelSmall,
                        color = velvetColors.muted,
                    )
                    Spacer(Modifier.weight(1f))
                    listOf(
                        com.velvet.app.playback.UhqUpscalerProcessor.Mode.BIT_AIR,
                        com.velvet.app.playback.UhqUpscalerProcessor.Mode.STUDIO_VIVID,
                    ).forEach { profile ->
                        val isPicked = activeUhqMode == profile
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isPicked) accent.copy(alpha = 0.16f) else velvetColors.raised.copy(alpha = 0.55f))
                                .clickable {
                                    library.updateEq { it.copy(uhqMode = profile.id, lastUhqProfile = profile.id) }
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                profile.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isPicked) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isPicked) velvetColors.accentText else velvetColors.muted,
                            )
                        }
                    }
                }
            }

            ConsoleMeter(
                progress = when (activeComboIndex) {
                    3 -> 1f
                    1, 2 -> 0.65f
                    else -> 0f
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // 2. Modern 10-Band Equalizer Console
        val manualEnabled = !eq.ultra
        Column(
            Modifier
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(velvetColors.surface)
                .border(1.dp, velvetColors.glassBorder, RoundedCornerShape(20.dp))
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("10-Band Equalizer", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = velvetColors.text)
                    Text(
                        if (!manualEnabled) "Turn off ULT Bass to adjust manually"
                        else if (bands == null) "Play a song once to calibrate hardware DSP"
                        else "ISO 31 Hz – 16 kHz · ${eq.preset}",
                        style = MaterialTheme.typography.bodySmall,
                        color = velvetColors.muted,
                    )
                }
                Switch(
                    checked = eq.enabled,
                    enabled = manualEnabled,
                    onCheckedChange = { on -> library.updateEq { it.copy(enabled = on) } },
                    colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = velvetColors.onAccent),
                )
            }

            // Presets row + Reset
            val info = bands
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AudioFx.presets.forEach { name ->
                    val active = eq.preset == name
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (active) accent else velvetColors.raised)
                            .border(1.dp, if (active) accent else velvetColors.glassBorder, CircleShape)
                            .clickable(enabled = manualEnabled && info != null) {
                                val hwCurve = info?.let { AudioFx.curve(name, it) }.orEmpty()
                                val mapped10 = mapHardwareToTenBands(hwCurve)
                                visualBands.clear()
                                visualBands.addAll(mapped10)
                                library.updateEq { it.copy(preset = name, enabled = true, bands = hwCurve, bandsTen = mapped10) }
                            }
                            .semantics { selected = active }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            name,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) velvetColors.onAccent else velvetColors.text,
                        )
                    }
                }
                if (manualEnabled && eq.enabled) {
                    TextButton(
                        onClick = {
                            val zeros = List(10) { 0 }
                            visualBands.clear()
                            visualBands.addAll(zeros)
                            val hwZeros = List(info?.centersHz?.size ?: 5) { 0 }
                            library.updateEq { it.copy(preset = "Flat", bands = hwZeros, bandsTen = zeros) }
                        },
                    ) {
                        Text("Reset", color = velvetColors.accentText)
                    }
                }
            }

            val minMb = info?.minMb ?: -1500
            val maxMb = info?.maxMb ?: 1500
            val hwCenters = info?.centersHz ?: listOf(60, 230, 910, 3600, 14000)
            val fadersEnabled = manualEnabled && eq.enabled && info != null

            // Vertical 10-band ISO faders
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .padding(top = 6.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ISO_10_BAND_LABELS.forEachIndexed { idx, freq ->
                    val level = visualBands.getOrElse(idx) { 0 }
                    VerticalEqFader(
                        label = freq,
                        valueMb = level,
                        minMb = minMb,
                        maxMb = maxMb,
                        enabled = fadersEnabled,
                        accent = accent,
                        modifier = Modifier.weight(1f),
                        onChange = { nextMb ->
                            isDraggingFader = true
                            if (idx < visualBands.size) visualBands[idx] = nextMb
                            val now = android.os.SystemClock.uptimeMillis()
                            if (now - lastEqCommitMs >= 100L) {
                                lastEqCommitMs = now
                                val snapshotTen = visualBands.toList()
                                val hwLevels = mapTenBandsToHardware(snapshotTen, hwCenters)
                                library.updateEq { it.copy(preset = "Custom", bands = hwLevels, bandsTen = snapshotTen) }
                            }
                        },
                        onChangeFinished = {
                            isDraggingFader = false
                            val snapshotTen = visualBands.toList()
                            val hwLevels = mapTenBandsToHardware(snapshotTen, hwCenters)
                            lastEqCommitMs = android.os.SystemClock.uptimeMillis()
                            library.updateEq { it.copy(preset = "Custom", bands = hwLevels, bandsTen = snapshotTen) }
                        },
                    )
                }
            }
        }

        // 3. Effects card
        Column(
            Modifier
                .padding(20.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(velvetColors.surface)
                .border(1.dp, velvetColors.glassBorder, RoundedCornerShape(20.dp))
                .padding(16.dp),
        ) {
            Text("Audio Effects", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = velvetColors.text)
            val on = manualEnabled && eq.enabled
            SliderRow("Bass boost", eq.bass.toFloat(), 0f..1000f, "${eq.bass / 10}%", on) { v ->
                library.updateEq { it.copy(bass = v.toInt()) }
            }
            SliderRow("3D sound", eq.virtualizer.toFloat(), 0f..1000f, "${eq.virtualizer / 10}%", on) { v ->
                library.updateEq { it.copy(virtualizer = v.toInt()) }
            }
            SliderRow("Loudness", eq.loudness.toFloat(), 0f..1500f, "+%.1f dB".format(eq.loudness / 100f), on) { v ->
                library.updateEq { it.copy(loudness = v.toInt()) }
            }
        }
        Text(
            "Effects apply to VELVET playback. Hardware support varies by device.",
            style = MaterialTheme.typography.bodySmall,
            color = velvetColors.muted,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun VerticalEqFader(
    label: String,
    valueMb: Int,
    minMb: Int,
    maxMb: Int,
    enabled: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onChange: (Int) -> Unit,
    onChangeFinished: () -> Unit = {},
) {
    val span = (maxMb - minMb).coerceAtLeast(1).toFloat()
    val targetFrac = ((valueMb - minMb) / span).coerceIn(0f, 1f)
    val reduceAnimations = LocalReduceAnimations.current
    val smoothFrac by animateFloatAsState(
        targetValue = targetFrac,
        animationSpec = if (reduceAnimations) snap() else spring(dampingRatio = 0.72f, stiffness = 340f),
        label = "eqFader_$label",
    )
    var trackHeightPx by remember { androidx.compose.runtime.mutableFloatStateOf(1f) }

    Column(
        modifier = modifier.fillMaxHeight(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = if (valueMb == 0) "0" else "%+.0f".format(valueMb / 100f),
            fontSize = 9.sp,
            color = if (enabled && valueMb != 0) velvetColors.accentText else velvetColors.muted,
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .width(26.dp)
                .padding(vertical = 6.dp)
                .onSizeChanged { trackHeightPx = it.height.toFloat().coerceAtLeast(1f) }
                .pointerInput(enabled, minMb, maxMb) {
                    if (!enabled) return@pointerInput
                    detectVerticalDragGestures(
                        onDragEnd = { onChangeFinished() },
                        onDragCancel = { onChangeFinished() },
                    ) { change, _ ->
                        change.consume()
                        val frac = (1f - (change.position.y / trackHeightPx)).coerceIn(0f, 1f)
                        val next = (minMb + frac * span).roundToInt().coerceIn(minMb, maxMb)
                        onChange(next)
                    }
                },
            contentAlignment = Alignment.BottomCenter,
        ) {
            // Unfilled rail
            Box(
                Modifier
                    .width(5.dp)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(velvetColors.track.copy(alpha = 0.35f)),
            )
            // Filled active bar
            Box(
                Modifier
                    .width(5.dp)
                    .fillMaxHeight(smoothFrac.coerceAtLeast(0.03f))
                    .clip(CircleShape)
                    .background(if (enabled) accent else velvetColors.track),
            )
        }
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) velvetColors.text else velvetColors.muted,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    enabled: Boolean,
    onChange: (Float) -> Unit,
) {
    val current = value.coerceIn(range)
    val span = range.endInclusive - range.start
    val fill = if (span > 0f) (current - range.start) / span else 0f
    val zero = if (span > 0f) (0f.coerceIn(range) - range.start) / span else 0f
    val interactionSource = remember { MutableInteractionSource() }
    val isDragged by interactionSource.collectIsDraggedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val isActive = isDragged || isPressed
    val animatedFill by animateFloatAsState(
        targetValue = fill,
        animationSpec = if (isDragged) snap() else VelvetPopupMotion.sliderSpring,
        label = "eqFill_$label",
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (isActive) 1.24f else 1f,
        animationSpec = VelvetPopupMotion.sliderSpring,
        label = "eqThumb_$label",
    )
    Column(Modifier.padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(end = 8.dp))
            ConsoleReadout(valueText, Modifier.widthIn(min = 86.dp))
        }
        val sliderState = remember(range) {
            androidx.compose.material3.SliderState(current, 0, range)
        }
        androidx.compose.runtime.LaunchedEffect(current) {
            if (!isActive && sliderState.value != current) {
                sliderState.value = current
            }
        }
        Slider(
            state = sliderState,
            onValueChange = {
                sliderState.value = it
                onChange(it)
            },
            enabled = enabled,
            interactionSource = interactionSource,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = label
                stateDescription = valueText
            },
            thumb = {
                Box(
                    Modifier
                        .size(12.dp, 22.dp)
                        .graphicsLayer {
                            scaleX = thumbScale
                            scaleY = thumbScale
                        }
                        .background(
                            if (enabled) velvetColors.accentText else velvetColors.track,
                            RoundedCornerShape(4.dp),
                        ),
                )
            },
            track = { ConsoleMeter(animatedFill, Modifier.fillMaxWidth(), origin = zero, enabled = enabled) },
        )
    }
}
