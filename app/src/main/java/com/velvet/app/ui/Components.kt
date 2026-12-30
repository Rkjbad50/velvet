package com.velvet.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.launch
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import com.velvet.app.data.CoverMode
import com.velvet.app.data.Playlist
import com.velvet.app.data.PlaylistNameValidator
import java.io.File
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import com.velvet.app.VelvetApp
import com.velvet.app.data.AlbumRef
import com.velvet.app.data.ArtistRef
import com.velvet.app.data.Song
import com.velvet.app.data.StreamResolver
import com.velvet.app.data.formatDuration
import com.velvet.app.data.thumbSized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

// ------------------------------------------------------------------ artwork

/** Album art at the right resolution for its size, over a matte placeholder with smooth crossfade. */
@Composable
fun Artwork(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    corner: Dp = 14.dp,
    placeholder: ImageVector = AppIcons.MusicNote,
    crossfade: Boolean = true,
    memoryCacheKey: String? = null,
) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    val decodePx = (px / 2).coerceAtLeast(60)
    val sizedUrl = remember(url, px) { url?.let { thumbSized(it, px) } }
    var useRawFallback by remember(url) { mutableStateOf(false) }
    val activeUrl = if (useRawFallback) url?.takeIf { it.isNotBlank() } else sizedUrl
    val request = remember(context, activeUrl, decodePx, crossfade, memoryCacheKey) {
        activeUrl?.let { target ->
            ImageRequest.Builder(context)
                .data(target)
                .size(decodePx, decodePx)
                .precision(coil3.size.Precision.INEXACT)
                .apply {
                    if (crossfade) crossfade(VelvetMotion.Duration.ArtworkCrossfade) else crossfade(false)
                    if (memoryCacheKey != null) {
                        memoryCacheKey(memoryCacheKey)
                        placeholderMemoryCacheKey(memoryCacheKey)
                    }
                }
                .build()
        }
    }
    var painterState by remember(request) { mutableStateOf<AsyncImagePainter.State?>(null) }
    val showSkeleton = request != null && (painterState == null || painterState is AsyncImagePainter.State.Loading)
    val showErrorPlaceholder = request == null ||
        painterState is AsyncImagePainter.State.Error ||
        painterState is AsyncImagePainter.State.Empty
    val shimmerBrush = if (showSkeleton) rememberVelvetShimmerBrush() else null

    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(velvetColors.raised),
        contentAlignment = Alignment.Center,
    ) {
        if (shimmerBrush != null) {
            Box(Modifier.fillMaxSize().background(shimmerBrush))
        } else if (showErrorPlaceholder) {
            Icon(placeholder, null, tint = velvetColors.muted, modifier = Modifier.fillMaxSize(0.4f))
        }
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onState = { state ->
                    painterState = state
                    if (state is AsyncImagePainter.State.Error && !useRawFallback && !url.isNullOrBlank() && url != sizedUrl) {
                        useRawFallback = true
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

data class CoverPreset(
    val id: Int,
    val name: String,
    val bgColors: List<Color>,
    val accentA: Color,
    val accentB: Color,
    val style: Int,
) {
    val gradient: Brush get() = Brush.linearGradient(bgColors)
}

object PlaylistCoverPresets {
    val presets = listOf(
        CoverPreset(0, "Sunset Vinyl", listOf(Color(0xFF1A0933), Color(0xFF8E24AA), Color(0xFFFF6D00)), Color(0xFFFFD180), Color(0xFFFF4081), 0),
        CoverPreset(1, "Neon Pulse", listOf(Color(0xFF050A1F), Color(0xFF0E2A66), Color(0xFF00D4FF)), Color(0xFF00F5D4), Color(0xFFB5179E), 1),
        CoverPreset(2, "Velvet Bloom", listOf(Color(0xFF2B0A1A), Color(0xFF9C1948), Color(0xFFFF758F)), Color(0xFFFFC2D4), Color(0xFFFF4D6D), 2),
        CoverPreset(3, "Ocean Echo", listOf(Color(0xFF041C2C), Color(0xFF0B486B), Color(0xFF3B8686)), Color(0xFFA8E6CF), Color(0xFF56CCF2), 3),
        CoverPreset(4, "Solar Eclipse", listOf(Color(0xFF0D0D12), Color(0xFF2D1B0E), Color(0xFF6B3212)), Color(0xFFFFB74D), Color(0xFFFF6E40), 4),
        CoverPreset(5, "Aurora Drift", listOf(Color(0xFF091B26), Color(0xFF134E5E), Color(0xFF2C7744)), Color(0xFF71B280), Color(0xFF64FFDA), 5),
        CoverPreset(6, "Bauhaus Pop", listOf(Color(0xFFF6F1E7), Color(0xFFEBE1CF)), Color(0xFFE63946), Color(0xFF1D3557), 6),
        CoverPreset(7, "Obsidian Prism", listOf(Color(0xFF09090D), Color(0xFF181822), Color(0xFF272736)), Color(0xFFA78BFA), Color(0xFF38BDF8), 7),
        CoverPreset(8, "Vapor Wave", listOf(Color(0xFF240046), Color(0xFF7B2CBF), Color(0xFFFF4D94)), Color(0xFF00F5D4), Color(0xFFFFC300), 8),
        CoverPreset(9, "Matcha Calm", listOf(Color(0xFF1E3A2F), Color(0xFF3E6B52), Color(0xFF7CA982)), Color(0xFFE9F5DB), Color(0xFFC2DFB3), 9),
        CoverPreset(10, "Crimson Horizon", listOf(Color(0xFF14050A), Color(0xFF590D22), Color(0xFFC9184A)), Color(0xFFFF8FA3), Color(0xFFFFCCD5), 10),
        CoverPreset(11, "Indigo Cosmos", listOf(Color(0xFF0B0E2E), Color(0xFF1E2260), Color(0xFF4A3F9E)), Color(0xFFA5B4FC), Color(0xFFF9A8D4), 11),
        CoverPreset(12, "Peach Studio", listOf(Color(0xFFFDE8DC), Color(0xFFF9C5B1), Color(0xFFF09D85)), Color(0xFFD95D39), Color(0xFF5E3023), 12),
        CoverPreset(13, "Soundscape Bars", listOf(Color(0xFF0D1117), Color(0xFF161B22), Color(0xFF1F2937)), Color(0xFF22C55E), Color(0xFF86EFAC), 13),
        CoverPreset(14, "Topographic Ink", listOf(Color(0xFF111827), Color(0xFF1E293B), Color(0xFF334155)), Color(0xFF38BDF8), Color(0xFF818CF8), 14),
        CoverPreset(15, "Glass Orbs", listOf(Color(0xFF311B92), Color(0xFF512DA8), Color(0xFF8E24AA)), Color(0xFF80DEEA), Color(0xFFF48FB1), 15),
        CoverPreset(16, "Golden Terrace", listOf(Color(0xFF2C1E12), Color(0xFF6B4226), Color(0xFFC58940)), Color(0xFFFFE0B2), Color(0xFFFFB74D), 16),
        CoverPreset(17, "Arctic Glass", listOf(Color(0xFFE8F1F8), Color(0xFFCFE0EE), Color(0xFFAECBE2)), Color(0xFF2563EB), Color(0xFF0EA5E9), 17),
    )

    @Composable
    fun RenderPreset(presetId: Int, size: Dp, corner: Dp) {
        val preset = presets.firstOrNull { it.id == presetId } ?: presets[0]
        androidx.compose.foundation.Canvas(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(corner)),
        ) {
            val w = this.size.width
            val h = this.size.height
            val cx = w * 0.5f
            val cy = h * 0.5f
            val minDim = minOf(w, h)
            drawRect(brush = Brush.linearGradient(preset.bgColors))
            when (preset.style % 9) {
                0 -> {
                    // Vinyl disc + glowing warm horizon
                    drawCircle(
                        brush = Brush.radialGradient(listOf(preset.accentA.copy(0.45f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(w * 0.78f, h * 0.22f), radius = minDim * 0.72f),
                        radius = minDim * 0.72f,
                        center = androidx.compose.ui.geometry.Offset(w * 0.78f, h * 0.22f),
                    )
                    drawCircle(Color(0xCC0D0D12), radius = minDim * 0.38f, center = androidx.compose.ui.geometry.Offset(cx, cy))
                    listOf(0.32f, 0.26f, 0.20f).forEach { r ->
                        drawCircle(Color.White.copy(alpha = 0.16f), radius = minDim * r, center = androidx.compose.ui.geometry.Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(width = minDim * 0.009f))
                    }
                    drawCircle(preset.accentB, radius = minDim * 0.125f, center = androidx.compose.ui.geometry.Offset(cx, cy))
                    drawCircle(Color(0xFF0D0D12), radius = minDim * 0.035f, center = androidx.compose.ui.geometry.Offset(cx, cy))
                }
                1 -> {
                    // Glowing mesh orbs + equalizer wave bars
                    drawCircle(brush = Brush.radialGradient(listOf(preset.accentA.copy(0.55f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(w * 0.22f, h * 0.25f), radius = minDim * 0.55f), radius = minDim * 0.55f, center = androidx.compose.ui.geometry.Offset(w * 0.22f, h * 0.25f))
                    drawCircle(brush = Brush.radialGradient(listOf(preset.accentB.copy(0.55f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(w * 0.82f, h * 0.75f), radius = minDim * 0.58f), radius = minDim * 0.58f, center = androidx.compose.ui.geometry.Offset(w * 0.82f, h * 0.75f))
                    val barHeights = listOf(0.22f, 0.42f, 0.30f, 0.58f, 0.48f, 0.34f, 0.20f)
                    val barW = w * 0.055f
                    val gap = w * 0.042f
                    val startX = cx - (barHeights.size * barW + (barHeights.size - 1) * gap) * 0.5f
                    barHeights.forEachIndexed { idx, frac ->
                        val bh = h * frac
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.88f),
                            topLeft = androidx.compose.ui.geometry.Offset(startX + idx * (barW + gap), cy - bh * 0.5f),
                            size = androidx.compose.ui.geometry.Size(barW, bh),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW * 0.5f, barW * 0.5f),
                        )
                    }
                }
                2 -> {
                    // Concentric sonic ripples
                    listOf(0.46f, 0.35f, 0.25f, 0.15f).forEachIndexed { idx, r ->
                        drawCircle(
                            color = (if (idx % 2 == 0) preset.accentA else Color.White).copy(alpha = 0.24f + idx * 0.12f),
                            radius = minDim * r,
                            center = androidx.compose.ui.geometry.Offset(cx, cy),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = minDim * (0.022f - idx * 0.003f)),
                        )
                    }
                    drawCircle(Color.White.copy(alpha = 0.92f), radius = minDim * 0.085f, center = androidx.compose.ui.geometry.Offset(cx, cy))
                }
                3 -> {
                    // Layered topographic wave arcs
                    listOf(0.55f, 0.65f, 0.76f, 0.86f).forEachIndexed { idx, yBase ->
                        val path = androidx.compose.ui.graphics.Path().apply {
                            moveTo(0f, h)
                            lineTo(0f, h * yBase)
                            cubicTo(
                                w * 0.3f, h * (yBase - 0.14f + idx * 0.02f),
                                w * 0.7f, h * (yBase + 0.12f - idx * 0.02f),
                                w, h * (yBase - 0.04f),
                            )
                            lineTo(w, h)
                            close()
                        }
                        drawPath(path, color = (if (idx % 2 == 0) preset.accentA else preset.accentB).copy(alpha = 0.22f + idx * 0.14f))
                    }
                    drawCircle(preset.accentA.copy(alpha = 0.85f), radius = minDim * 0.12f, center = androidx.compose.ui.geometry.Offset(w * 0.72f, h * 0.28f))
                }
                4 -> {
                    // Retro solar eclipse / horizon stripes
                    drawCircle(
                        brush = Brush.verticalGradient(listOf(preset.accentA, preset.accentB)),
                        radius = minDim * 0.30f,
                        center = androidx.compose.ui.geometry.Offset(cx, cy * 0.96f),
                    )
                    listOf(0.52f, 0.60f, 0.68f, 0.75f).forEachIndexed { idx, y ->
                        drawRect(
                            color = preset.bgColors.first().copy(alpha = 0.92f),
                            topLeft = androidx.compose.ui.geometry.Offset(0f, h * y),
                            size = androidx.compose.ui.geometry.Size(w, h * (0.018f + idx * 0.008f)),
                        )
                    }
                }
                5 -> {
                    // Aurora diagonal luminous ribbons
                    listOf(-0.2f to 0.35f, 0.0f to 0.55f, 0.2f to 0.75f).forEachIndexed { idx, (dx, dy) ->
                        drawRoundRect(
                            brush = Brush.horizontalGradient(listOf(Color.Transparent, (if (idx % 2 == 0) preset.accentA else preset.accentB).copy(0.55f), Color.Transparent)),
                            topLeft = androidx.compose.ui.geometry.Offset(w * dx, h * (dy - 0.12f)),
                            size = androidx.compose.ui.geometry.Size(w * 1.4f, h * 0.22f),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(h * 0.11f, h * 0.11f),
                        )
                    }
                    drawCircle(Color.White.copy(0.18f), radius = minDim * 0.26f, center = androidx.compose.ui.geometry.Offset(cx, cy))
                }
                6 -> {
                    // Editorial Bauhaus geometric composition
                    drawCircle(preset.accentA, radius = minDim * 0.27f, center = androidx.compose.ui.geometry.Offset(w * 0.32f, h * 0.34f))
                    drawRoundRect(
                        color = preset.accentB,
                        topLeft = androidx.compose.ui.geometry.Offset(w * 0.44f, h * 0.44f),
                        size = androidx.compose.ui.geometry.Size(w * 0.42f, h * 0.42f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(minDim * 0.06f, minDim * 0.06f),
                    )
                    drawCircle(Color.White.copy(0.9f), radius = minDim * 0.11f, center = androidx.compose.ui.geometry.Offset(w * 0.65f, h * 0.65f))
                    drawRect(
                        color = preset.accentA.copy(0.35f),
                        topLeft = androidx.compose.ui.geometry.Offset(w * 0.14f, h * 0.68f),
                        size = androidx.compose.ui.geometry.Size(w * 0.24f, h * 0.18f),
                    )
                }
                7 -> {
                    // Floating translucent glass prism facets
                    val tri1 = androidx.compose.ui.graphics.Path().apply {
                        moveTo(cx, h * 0.14f)
                        lineTo(w * 0.84f, h * 0.78f)
                        lineTo(w * 0.16f, h * 0.78f)
                        close()
                    }
                    drawPath(tri1, brush = Brush.linearGradient(listOf(preset.accentA.copy(0.65f), preset.accentB.copy(0.45f))))
                    drawPath(tri1, color = Color.White.copy(0.55f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = minDim * 0.015f))
                    val tri2 = androidx.compose.ui.graphics.Path().apply {
                        moveTo(cx, h * 0.32f)
                        lineTo(w * 0.68f, h * 0.68f)
                        lineTo(w * 0.32f, h * 0.68f)
                        close()
                    }
                    drawPath(tri2, color = Color.White.copy(0.22f))
                }
                else -> {
                    // Ambient glowing constellation spheres
                    drawCircle(brush = Brush.radialGradient(listOf(preset.accentA.copy(0.65f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(w * 0.30f, h * 0.35f), radius = minDim * 0.48f), radius = minDim * 0.48f, center = androidx.compose.ui.geometry.Offset(w * 0.30f, h * 0.35f))
                    drawCircle(brush = Brush.radialGradient(listOf(preset.accentB.copy(0.60f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(w * 0.72f, h * 0.68f), radius = minDim * 0.46f), radius = minDim * 0.46f, center = androidx.compose.ui.geometry.Offset(w * 0.72f, h * 0.68f))
                    listOf(
                        Triple(0.22f, 0.24f, 0.025f),
                        Triple(0.76f, 0.28f, 0.018f),
                        Triple(0.52f, 0.48f, 0.032f),
                        Triple(0.28f, 0.74f, 0.020f),
                        Triple(0.80f, 0.70f, 0.026f),
                    ).forEach { (sx, sy, sr) ->
                        drawCircle(Color.White.copy(alpha = 0.85f), radius = minDim * sr, center = androidx.compose.ui.geometry.Offset(w * sx, h * sy))
                    }
                }
            }
        }
    }
}

/** 2×2 collage of the first four distinct covers, preset gradient/icon, track art, or custom uploaded image. */
@Composable
fun PlaylistCover(
    songs: List<Song>,
    size: Dp,
    corner: Dp = 14.dp,
    customCover: String? = null,
    coverMode: CoverMode = CoverMode.AUTO,
    coverRef: String? = null,
) {
    val context = LocalContext.current

    when (coverMode) {
        CoverMode.PRESET -> {
            val presetId = coverRef?.toIntOrNull() ?: 0
            PlaylistCoverPresets.RenderPreset(presetId, size, corner)
            return
        }
        CoverMode.CUSTOM_IMAGE -> {
            if (!coverRef.isNullOrBlank()) {
                val file = File(File(context.filesDir, "covers"), coverRef)
                if (file.exists() && file.length() > 0) {
                    val coverDecodePx = (with(LocalDensity.current) { size.roundToPx() } / 2).coerceAtLeast(60)
                    val coverReq = remember(context, file, coverDecodePx) {
                        ImageRequest.Builder(context)
                            .data(file)
                            .size(coverDecodePx, coverDecodePx)
                            .precision(coil3.size.Precision.INEXACT)
                            .build()
                    }
                    AsyncImage(
                        model = coverReq,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(size)
                            .clip(RoundedCornerShape(corner)),
                    )
                    return
                }
            }
        }
        CoverMode.TRACK_ART -> {
            val trackThumb = songs.find { it.id == coverRef }?.thumb
                ?: coverRef?.takeIf { it.startsWith("http") || it.startsWith("file://") || it.startsWith("/") }
            if (!trackThumb.isNullOrBlank()) {
                Artwork(trackThumb, size, corner = corner, placeholder = AppIcons.QueueMusic)
                return
            }
        }
        CoverMode.AUTO -> {
            // Handled below
        }
    }

    if (customCover != null) {
        if (customCover.startsWith("preset:")) {
            val presetId = customCover.removePrefix("preset:").toIntOrNull() ?: 0
            PlaylistCoverPresets.RenderPreset(presetId, size, corner)
            return
        } else if (customCover.startsWith("file://") || customCover.startsWith("/")) {
            val model = if (customCover.startsWith("file://")) customCover else "file://$customCover"
            val coverDecodePx = (with(LocalDensity.current) { size.roundToPx() } / 2).coerceAtLeast(60)
            val coverReq = remember(context, model, coverDecodePx) {
                ImageRequest.Builder(context)
                    .data(model)
                    .size(coverDecodePx, coverDecodePx)
                    .precision(coil3.size.Precision.INEXACT)
                    .build()
            }
            AsyncImage(
                model = coverReq,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size)
                    .clip(RoundedCornerShape(corner)),
            )
            return
        }
    }

    val thumbs = songs.mapNotNull { it.thumb?.takeIf(String::isNotBlank) }.distinct().take(4)
    if (thumbs.isEmpty()) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(corner))
                .background(velvetColors.raised),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                AppIcons.QueueMusic,
                contentDescription = null,
                tint = velvetColors.accentText,
                modifier = Modifier.size(size * 0.42f),
            )
        }
        return
    }
    if (thumbs.size < 4) {
        Artwork(thumbs.first(), size, corner = corner, placeholder = AppIcons.QueueMusic)
        return
    }
    val half = size / 2
    val px = with(LocalDensity.current) { half.roundToPx() }
    Column(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(corner)),
    ) {
        for (row in 0..1) {
            Row {
                for (col in 0..1) {
                    AsyncImage(
                        model = thumbSized(thumbs[row * 2 + col], px),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(half),
                    )
                }
            }
        }
    }
}

@Composable
private fun IconCover(size: Dp, corner: Dp, fill: Color, icon: ImageVector, tint: Color) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(fill),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.fillMaxSize(0.42f))
    }
}

@Composable
fun LikedCover(size: Dp, corner: Dp = 14.dp) =
    IconCover(size, corner, velvetColors.accent, Icons.Default.Favorite, velvetColors.onAccent)

@Composable
fun DownloadsCover(size: Dp, corner: Dp = 14.dp) =
    IconCover(size, corner, velvetColors.raised, AppIcons.Download, velvetColors.accentText)

private val artColors = com.velvet.app.data.BoundedCache<String, Color>(150)

/** A vivid color pulled from the artwork, for the glows behind it. */
@Composable
fun rememberArtColor(url: String?, fallback: Color = velvetColors.accent): Color {
    val context = LocalContext.current
    var color by remember(url) { mutableStateOf(url?.let { artColors[it] } ?: fallback) }
    LaunchedEffect(url) {
        if (url == null || artColors.containsKey(url)) return@LaunchedEffect
        val extracted = withContext(Dispatchers.Default) { extractColor(context, url) }
        if (extracted != null) {
            artColors[url] = extracted
            color = extracted
        }
    }
    return animateColorAsState(color, tween(700), label = "artColor").value
}

private suspend fun extractColor(context: Context, url: String): Color? = runCatching {
    val request = ImageRequest.Builder(context).data(thumbSized(url, 96)).size(96).allowHardware(false).build()
    val bitmap = (context.imageLoader.execute(request).image as? coil3.BitmapImage)?.bitmap
        ?: return@runCatching null
    val palette = Palette.from(bitmap).generate()
    val argb = palette.getVibrantColor(palette.getLightVibrantColor(palette.getDominantColor(0)))
    if (argb == 0) null else Color(argb)
}.getOrNull()

// ------------------------------------------------------------------ song rows & actions

/** Kept as a zero-overhead modifier so list scrolling never allocates per-row pointer coroutines. */
@Composable
fun Modifier.prefetchOnTouch(songId: String): Modifier = this

/** Opens the song actions sheet; provided by the app root so there's only ever one sheet. */
class SongMenuRequest(
    val song: Song,
    val playlistId: String? = null,
    val queueItemId: String? = null,
    val onMoveUp: (() -> Unit)? = null,
    val onMoveDown: (() -> Unit)? = null,
    val startAtPlaylistPicker: Boolean = false,
)

val LocalSongMenu = staticCompositionLocalOf<(SongMenuRequest) -> Unit> { {} }

/**
 * Renders every credited artist as its own link. Multi-artist subtitles must not collapse into
 * one blob that always opens the first artist.
 */
@Composable
fun ArtistCreditsText(
    song: Song,
    duration: String = "",
    onArtistClick: (ArtistRef) -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color = velvetColors.muted,
) {
    val credits = song.artistCredits.filter { it.name.isNotBlank() }
    if (credits.isEmpty()) {
        Text(
            if (duration.isEmpty()) song.artist else "${song.artist} • $duration",
            style = style,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
        return
    }
    val annotated = buildAnnotatedString {
        credits.forEachIndexed { index, credit ->
            if (index > 0) append(", ")
            val url = credit.url
            if (url.isNullOrBlank()) {
                append(credit.name)
            } else {
                withLink(
                    LinkAnnotation.Clickable(
                        tag = "artist",
                        styles = TextLinkStyles(style = SpanStyle(color = color)),
                    ) {
                        onArtistClick(ArtistRef(url, credit.name))
                    },
                ) {
                    append(credit.name)
                }
            }
        }
        if (duration.isNotEmpty()) append(" • $duration")
    }
    Text(
        text = annotated,
        style = style.copy(color = color),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRow(
    song: Song,
    onClick: () -> Unit,
    playlistId: String? = null,
    trackNumber: Int? = null,
    showArt: Boolean = true,
    sourceHint: String? = null,
    onArtistClick: (() -> Unit)? = null,
    /** Disabled by default across track lists to prevent accidental artist jumps while playing a song. */
    artistSubtitleClickable: Boolean = false,
) {
    val openMenu = LocalSongMenu.current
    val nav = LocalNav.current
    val active = PlayerConnection.current?.id == song.id
    val downloadedIds by VelvetApp.library.downloadedIds.collectAsStateWithLifecycle()
    val downloaded = song.id in downloadedIds

    SwipeableTrack(song = song) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(velvetColors.background)
                .prefetchOnTouch(song.id)
                .combinedClickable(onClick = onClick, onLongClick = { openMenu(SongMenuRequest(song, playlistId)) })
                .padding(start = 20.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (trackNumber != null) {
                Text(
                    trackNumber.toString(),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (active) velvetColors.accentText else velvetColors.muted,
                    modifier = Modifier.widthIn(min = 30.dp),
                )
            }
            if (showArt) Artwork(song.thumb, 54.dp)
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp),
            ) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (active) velvetColors.accentText else velvetColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (downloaded) {
                        Icon(
                            AppIcons.DownloadDone, "Downloaded",
                            tint = velvetColors.accentText,
                            modifier = Modifier
                                .size(15.dp)
                                .padding(end = 3.dp),
                        )
                    }
                    val duration = formatDuration(song.durationSec)
                    if (artistSubtitleClickable && song.artistCredits.any { !it.url.isNullOrBlank() }) {
                        ArtistCreditsText(song, duration, onArtistClick = { ref -> nav.open(Route.Artist(ref)) })
                    } else {
                        Text(
                            if (duration.isEmpty()) song.artist else "${song.artist} • $duration",
                            style = MaterialTheme.typography.bodyMedium,
                            color = velvetColors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (artistSubtitleClickable && onArtistClick != null) {
                                Modifier.clickable(onClick = onArtistClick)
                            } else {
                                Modifier
                            },
                        )
                    }
                }
                if (sourceHint != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        Icon(
                            AppIcons.QueueMusic,
                            contentDescription = null,
                            tint = velvetColors.accentText,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            sourceHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = velvetColors.accentText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            IconButton(onClick = { openMenu(SongMenuRequest(song, playlistId)) }) {
                Icon(Icons.Default.MoreVert, "More", tint = velvetColors.muted)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongActionsSheet(request: SongMenuRequest, onDismiss: () -> Unit) {
    val song = request.song
    val library = VelvetApp.library
    val downloads = VelvetApp.downloads
    val likedIds by library.likedIds.collectAsStateWithLifecycle()
    val downloadedIds by library.downloadedIds.collectAsStateWithLifecycle()
    val progress by downloads.progress.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    val context = LocalContext.current
    val sheetScope = rememberCoroutineScope()
    var pickingPlaylist by remember(request) { mutableStateOf(request.startAtPlaylistPicker) }
    var showingInfo by remember(request) { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<ConfirmRequest?>(null) }
    ConfirmDialog(confirm) { confirm = null }

    val liked = song.id in likedIds
    val downloaded = song.id in downloadedIds
    val downloading = progress.containsKey(song.id)

    VelvetModalSheet(
        onDismissRequest = onDismiss,
    ) { sheet ->
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(song.thumb, 56.dp)
            Column(Modifier.padding(start = 14.dp)) {
                Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(song.artist, style = MaterialTheme.typography.bodyMedium, color = velvetColors.muted)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = velvetColors.rule)

        AnimatedContent(
            targetState = when {
                pickingPlaylist -> 1
                showingInfo -> 2
                else -> 0
            },
            transitionSpec = {
                (slideInVertically(initialOffsetY = { it / 10 }, animationSpec = tween(220, easing = FastOutSlowInEasing)) +
                    fadeIn(tween(200, easing = FastOutSlowInEasing)))
                    .togetherWith(
                        slideOutVertically(targetOffsetY = { -it / 12 }, animationSpec = tween(180, easing = FastOutSlowInEasing)) +
                            fadeOut(tween(160, easing = FastOutSlowInEasing)),
                    )
            },
            label = "songSheetContent",
        ) { mode ->
            Column(Modifier.fillMaxWidth()) {
                when (mode) {
                    1 -> PlaylistPicker(song, onDone = { sheet.dismiss() })
                    2 -> TrackInfoPanel(song, onBack = { showingInfo = false })
                    else -> {
                    SheetAction(
                        if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        if (liked) "Remove from Liked Songs" else "Add to Liked Songs",
                        tint = if (liked) velvetColors.danger else null,
                    ) { sheet.dismissThen { library.toggleLike(song) } }
                    SheetAction(AppIcons.PlaylistAdd, "Add to playlist") { pickingPlaylist = true }
                    SheetAction(AppIcons.SkipNext, "Play next") { sheet.dismissThen { PlayerConnection.playNext(song) } }
                    SheetAction(AppIcons.QueueMusic, "Add to queue") { sheet.dismissThen { PlayerConnection.enqueue(song) } }
                    SheetAction(AppIcons.Radio, "Start song radio") { sheet.dismissThen { PlayerConnection.startRadio(song) } }
                    when {
                        downloaded -> SheetAction(Icons.Default.Delete, "Remove download") {
                            confirm = ConfirmRequest(
                                "Remove download?",
                                "\"${song.title}\" will no longer play offline. You can download it again any time.",
                                "Remove",
                            ) { sheet.dismissThen { downloads.remove(song.id) } }
                        }
                        downloading -> SheetAction(AppIcons.Download, "Downloading…", enabled = false) {}
                        else -> SheetAction(AppIcons.Download, "Download") { sheet.dismissThen { downloads.download(song) } }
                    }
                    val originRegistry = LocalOriginRegistry.current
                    if (song.artistUrl != null) {
                        SheetAction(Icons.Default.Person, "Go to artist") {
                            val artistOrigin = originRegistry?.peekBestOrigin()
                            sheet.dismissThen {
                                nav.open(Route.Artist(ArtistRef(song.artistUrl, song.artist)), origin = artistOrigin)
                            }
                        }
                    } else if (song.artist.isNotBlank()) {
                        SheetAction(Icons.Default.Person, "Go to artist") {
                            val artistOrigin = originRegistry?.peekBestOrigin()
                            sheet.dismissThen {
                                sheetScope.launch {
                                    val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        runCatching {
                                            matchArtistFromCards(song, com.velvet.app.search.VelvetSearch.searchAll(song.artist).artists)
                                        }.getOrNull()
                                    }
                                    if (found != null) nav.open(Route.Artist(found), origin = artistOrigin)
                                    else android.widget.Toast.makeText(context, "Artist not found", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                    if (!song.album.isNullOrBlank()) {
                        SheetAction(AppIcons.Album, "Go to album") {
                            val albumOrigin = originRegistry?.peekBestOrigin()
                            sheet.dismissThen {
                                sheetScope.launch {
                                    val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        runCatching {
                                            val q = "${song.album} ${song.artist}".trim()
                                            matchAlbumFromCards(song, com.velvet.app.search.VelvetSearch.searchAll(q).albums)
                                        }.getOrNull()
                                    }
                                    if (found != null) nav.open(Route.Album(found), origin = albumOrigin)
                                    else android.widget.Toast.makeText(context, "Album not found", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                    SheetAction(Icons.Default.Info, "Track info") { showingInfo = true }
                    SheetAction(Icons.Default.Share, "Share") { sheet.dismissThen { shareSong(context, song) } }
                    if (request.onMoveUp != null) {
                        SheetAction(Icons.Default.KeyboardArrowUp, "Move up") {
                            sheet.dismissThen { request.onMoveUp.invoke() }
                        }
                    }
                    if (request.onMoveDown != null) {
                        SheetAction(Icons.Default.KeyboardArrowDown, "Move down") {
                            sheet.dismissThen { request.onMoveDown.invoke() }
                        }
                    }
                    if (request.playlistId != null) {
                        SheetAction(Icons.Default.Delete, "Remove from this playlist") {
                            confirm = ConfirmRequest(
                                "Remove from playlist?",
                                "\"${song.title}\" will be removed from this playlist.",
                                "Remove",
                            ) {
                                sheet.dismissThen { library.removeFromPlaylist(request.playlistId, song.id) }
                            }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.PlaylistPicker(song: Song, onDone: () -> Unit) {
    val library = VelvetApp.library
    val data by library.data.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }

    SheetAction(Icons.Default.Add, "New playlist") { creating = true }
    LazyColumn(Modifier.heightIn(max = 420.dp)) {
        items(data.playlists, key = { it.id }) { p ->
            val already = p.songs.any { it.id == song.id }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !already) { library.addToPlaylist(p.id, song); onDone() }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlaylistCover(p.songs, 46.dp, customCover = p.customCover, coverMode = p.coverMode, coverRef = p.coverRef)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (already) "Already added" else "${p.songs.size} songs",
                        style = MaterialTheme.typography.bodySmall,
                        color = velvetColors.muted,
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(24.dp))

    if (creating) {
        NamePlaylistDialog("New playlist", onDismiss = { creating = false }) { name ->
            library.createPlaylist(name, listOf(song))
            onDone()
        }
    }
}

@Composable
internal fun SheetAction(
    icon: ImageVector,
    label: String,
    tint: Color? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .captureOriginOnPress(cornerRadiusDp = 16f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .panel(RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = tint ?: velvetColors.accentText, modifier = Modifier.size(20.dp))
        }
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            color = if (enabled) velvetColors.text else velvetColors.muted,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}

fun shareSong(context: Context, song: Song) {
    val text = "${song.title} – ${song.artist}\nhttps://music.youtube.com/watch?v=${song.id}"
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

// ------------------------------------------------------------------ albums & artists

@Composable
fun AlbumCard(
    album: AlbumRef,
    size: Dp = 150.dp,
    fallbackThumbs: List<String> = emptyList(),
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .width(size)
            .captureOriginOnPress(cornerRadiusDp = 26f)
            .clickable(onClick = onClick),
    ) {
        if (!album.thumb.isNullOrBlank()) {
            Artwork(album.thumb, size, corner = 26.dp, placeholder = AppIcons.Album)
        } else if (fallbackThumbs.size >= 4) {
            AlbumCollageCover(thumbs = fallbackThumbs.take(4), size = size, corner = 26.dp)
        } else if (fallbackThumbs.isNotEmpty()) {
            Artwork(fallbackThumbs.first(), size, corner = 26.dp, placeholder = AppIcons.Album)
        } else {
            Artwork(null, size, corner = 26.dp, placeholder = AppIcons.Album)
        }
        // Fixed-height caption block so horizontal LazyRows never jump vertically when cards
        // scroll between 1-line and 2-line titles (or empty subtitles).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(top = 8.dp),
            verticalArrangement = Arrangement.Top,
        ) {
            Text(
                album.title,
                style = MaterialTheme.typography.titleSmall,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                album.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = velvetColors.muted,
                minLines = 1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AlbumCollageCover(thumbs: List<String>, size: Dp, corner: Dp = 26.dp) {
    val half = size / 2
    val px = with(LocalDensity.current) { half.roundToPx() }
    Column(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(velvetColors.raised),
    ) {
        repeat(2) { row ->
            Row {
                repeat(2) { col ->
                    AsyncImage(
                        model = thumbSized(thumbs[row * 2 + col], px),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(half),
                    )
                }
            }
        }
    }
}

@Composable
fun ArtistCircle(artist: ArtistRef, size: Dp = 128.dp, onClick: () -> Unit) {
    Column(
        Modifier
            .width(size)
            .captureOriginOnPress(cornerRadiusDp = size.value * 0.5f)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(velvetColors.accent)
                .padding(3.dp),
        ) {
            Artwork(artist.thumb, size - 6.dp, corner = size / 2, placeholder = Icons.Default.Person)
        }
        Text(
            artist.name,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text("Artist", style = MaterialTheme.typography.bodySmall, color = velvetColors.muted)
    }
}

/** List row for an album, playlist or artist (artists get round art). */
@Composable
fun BrowseRow(
    title: String,
    subtitle: String,
    thumb: String?,
    round: Boolean = false,
    placeholder: ImageVector = AppIcons.Album,
    art: (@Composable () -> Unit)? = null,
    showChevron: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .captureOriginOnPress(cornerRadiusDp = 16f)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (art != null) art() else Artwork(thumb, 58.dp, corner = if (round) 29.dp else 14.dp, placeholder = placeholder)
        Column(Modifier.weight(1f).padding(start = 14.dp, end = if (showChevron) 8.dp else 0.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = velvetColors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showChevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = velvetColors.muted)
    }
}

// ------------------------------------------------------------------ collection pages

/** A scrolling page with a back button that stays put while the content scrolls. */
@Composable
fun BackPage(
    onBack: () -> Unit,
    heading: (@Composable () -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    if (heading != null) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PanelIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = onBack)
                Box(Modifier.weight(1f)) { heading() }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 16.dp),
                content = content,
            )
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            content()
        }
        PanelIconButton(
            Icons.AutoMirrored.Filled.ArrowBack,
            "Back",
            modifier = Modifier.padding(12.dp),
            fill = velvetColors.background,
            onClick = onBack,
        )
    }
}

/** Header for albums, playlists, Liked Songs and Downloads: glowing art, titles, actions, play button. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CollectionHeader(
    title: String,
    subtitle: String,
    meta: String,
    tint: Color,
    art: @Composable () -> Unit,
    playEnabled: Boolean,
    isPlaying: Boolean = false,
    isShuffled: Boolean = false,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    artworkBackdropSize: Dp = 300.dp,
    onTitleClick: (() -> Unit)? = null,
    onTitleLongClick: (() -> Unit)? = null,
    onSubtitleClick: (() -> Unit)? = null,
    topActions: @Composable RowScope.() -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    Column(Modifier.fillMaxWidth()) {
        // the back arrow floats above the page (see BackPage); this row leaves room for it
        Row(
            Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(end = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) { topActions() }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(artworkBackdropSize)
                    .background(Brush.radialGradient(listOf(tint.copy(alpha = 0.55f), Color.Transparent))),
            )
            art()
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            val titleModifier = if (onTitleClick != null || onTitleLongClick != null) {
                Modifier.combinedClickable(
                    onClick = { onTitleClick?.invoke() },
                    onLongClick = { onTitleLongClick?.invoke() },
                )
            } else {
                Modifier
            }
            Text(
                title,
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = titleModifier,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = velvetColors.accentText,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .then(if (onSubtitleClick != null) Modifier.clickable(onClick = onSubtitleClick) else Modifier),
                )
            }
            if (meta.isNotBlank()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.bodyMedium,
                    color = velvetColors.muted,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                actions()
                Spacer(Modifier.weight(1f))
                ShuffleActionButton(
                    isShuffled = isShuffled,
                    enabled = playEnabled,
                    size = 48.dp,
                    onClick = onShuffle,
                )
                PlayCircle(
                    enabled = playEnabled,
                    icon = if (isPlaying) AppIcons.Pause else AppIcons.Play,
                    onClick = onPlay,
                )
            }
        }
    }
}

/**
 * Animated Shuffle button shared across Playlist, Album, Liked, Downloads, and Artist headers.
 * Provides fluid GPU-driven press/pop spring motion, click rotation impulse, active dot badge,
 * and crossfading border/fill/tint between Shuffle OFF and ON.
 */
@Composable
fun ShuffleActionButton(
    isShuffled: Boolean,
    enabled: Boolean = true,
    size: Dp = 48.dp,
    onClick: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current

    var previousShuffled by remember { mutableStateOf(isShuffled) }
    var spinCount by remember { mutableFloatStateOf(0f) }
    val pulseScale = remember { Animatable(1f) }

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.88f else 1.0f,
        animationSpec = VelvetMotion.Springs.TactilePress,
        label = "shufflePressScale",
    )
    val iconRotation by animateFloatAsState(
        targetValue = spinCount * 360f,
        animationSpec = VelvetMotion.Springs.Expressive,
        label = "shuffleIconSpin",
    )
    val dotProgress by animateFloatAsState(
        targetValue = if (isShuffled && enabled) 1f else 0f,
        animationSpec = VelvetMotion.Springs.Interactive,
        label = "shuffleActiveDot",
    )
    val containerColor by animateColorAsState(
        targetValue = if (isShuffled && enabled) velvetColors.accent.copy(alpha = 0.22f) else velvetColors.surface,
        animationSpec = VelvetMotion.fastTween(),
        label = "shuffleFill",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isShuffled && enabled) velvetColors.accent.copy(alpha = 0.85f) else velvetColors.glassBorder,
        animationSpec = VelvetMotion.fastTween(),
        label = "shuffleBorder",
    )
    val iconTint by animateColorAsState(
        targetValue = when {
            !enabled -> velvetColors.muted.copy(alpha = 0.45f)
            isShuffled -> velvetColors.accentText
            else -> velvetColors.text
        },
        animationSpec = VelvetMotion.fastTween(),
        label = "shuffleTint",
    )

    val reduceAnimations = LocalReduceAnimations.current
    LaunchedEffect(isShuffled, reduceAnimations) {
        if (previousShuffled != isShuffled) {
            previousShuffled = isShuffled
            if (!reduceAnimations && !pulseScale.isRunning) {
                pulseScale.animateTo(1.10f, VelvetMotion.Springs.TactilePress)
                pulseScale.animateTo(1.0f, VelvetMotion.Springs.Expressive)
            }
        }
    }

    Box(
        modifier = Modifier
            .size(size)
            .captureOriginOnPress(cornerRadiusDp = size.value * 0.5f)
            .graphicsLayer {
                val combinedScale = pressScale * pulseScale.value
                scaleX = combinedScale
                scaleY = combinedScale
            }
            .clip(RoundedCornerShape(14.dp))
            .background(containerColor)
            .border(
                width = if (isShuffled && enabled) 1.35.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    try {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } catch (_: Exception) {}
                    spinCount += 1f
                    if (!reduceAnimations) {
                        scope.launch {
                            pulseScale.animateTo(1.13f, spring(dampingRatio = 0.58f, stiffness = 620f))
                            pulseScale.animateTo(1.0f, spring(dampingRatio = 0.74f, stiffness = 440f))
                        }
                    }
                    onClick()
                },
            )
            .semantics {
                this.contentDescription = if (isShuffled) "Shuffle is on (tap to reshuffle)" else "Shuffle play"
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.Shuffle,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier
                .size(size * 0.48f)
                .graphicsLayer {
                    rotationZ = iconRotation
                },
        )
        if (dotProgress > 0.02f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 5.dp)
                    .size(5.dp)
                    .graphicsLayer {
                        alpha = dotProgress
                        scaleX = dotProgress
                        scaleY = dotProgress
                    }
                    .clip(CircleShape)
                    .background(velvetColors.accentText),
            )
        }
    }
}

@Composable
fun PlayCircle(
    enabled: Boolean = true,
    size: Dp = 60.dp,
    icon: ImageVector = AppIcons.Play,
    onClick: () -> Unit,
) =
    AccentCircleButton(
        icon = icon,
        contentDescription = if (icon == AppIcons.Pause) "Pause" else "Play",
        size = size,
        enabled = enabled,
        onClick = onClick,
    )

/** Download-all toggle for a list of songs; shows instant haptic + live progress while downloading. */
@Composable
fun DownloadAllButton(songs: List<Song>) {
    val haptic = LocalHapticFeedback.current
    val downloadedIds by VelvetApp.library.downloadedIds.collectAsStateWithLifecycle()
    val progress by VelvetApp.downloads.progress.collectAsStateWithLifecycle()
    val all = songs.isNotEmpty() && songs.all { it.id in downloadedIds }
    val activeProgress = songs.mapNotNull { progress[it.id] }
    val busy = activeProgress.isNotEmpty()
    val avgPct = if (busy) (activeProgress.average().toFloat().coerceIn(0f, 1f)) else 0f
    var confirm by remember { mutableStateOf<ConfirmRequest?>(null) }
    ConfirmDialog(confirm) { confirm = null }

    Box(
        Modifier
            .size(48.dp)
            .panel(RoundedCornerShape(17.dp))
            .clickable(enabled = songs.isNotEmpty()) {
                runCatching { haptic.tapFeedback() }
                if (all) {
                    confirm = ConfirmRequest(
                        "Remove ${songs.size} downloads?",
                        "These songs will no longer play offline. You can download them again any time.",
                        "Remove all",
                    ) { VelvetApp.downloads.removeAll(songs.map { it.id }) }
                } else {
                    VelvetApp.downloads.downloadAll(songs)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            busy && avgPct > 0.01f -> CircularProgressIndicator(
                progress = { avgPct },
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.5.dp,
                color = velvetColors.accentText,
            )
            busy -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = velvetColors.accentText)
            all -> Icon(AppIcons.DownloadDone, "Remove downloads", tint = velvetColors.accentText)
            else -> Icon(AppIcons.Download, "Download all", tint = velvetColors.text)
        }
    }
}

// ------------------------------------------------------------------ misc

@Composable
fun NamePlaylistDialog(
    title: String,
    initial: String = "",
    initialDescription: String = "",
    currentPlaylistId: String? = null,
    existingPlaylists: List<Playlist> = emptyList(),
    allowDescription: Boolean = false,
    onDismiss: () -> Unit,
    onConfirmWithDescription: (name: String, description: String?) -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    var description by remember { mutableStateOf(initialDescription) }
    val validation = PlaylistNameValidator.validate(name, currentPlaylistId, existingPlaylists)
    val isValid = validation is PlaylistNameValidator.ValidationResult.Valid

    fun submit(dialog: VelvetDialogScope) {
        if (isValid) {
            dialog.dismissThen {
                onConfirmWithDescription(name.trim(), description.trim().ifEmpty { null })
                onDismiss()
            }
        }
    }

    VelvetAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
        text = { dialog ->
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text("My playlist") },
                    label = { Text("Name") },
                    singleLine = true,
                    isError = validation is PlaylistNameValidator.ValidationResult.Error,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit(dialog) }),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (validation is PlaylistNameValidator.ValidationResult.Error) {
                        Text(
                            text = validation.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = velvetColors.danger,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Text(
                        text = "${name.length}/${PlaylistNameValidator.MAX_LENGTH}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (name.length > PlaylistNameValidator.MAX_LENGTH) velvetColors.danger else velvetColors.muted,
                    )
                }

                if (allowDescription) {
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        placeholder = { Text("Add an optional description") },
                        label = { Text("Description (optional)") },
                        maxLines = 3,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit(dialog) }),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = { dialog ->
            TextButton(
                enabled = isValid,
                onClick = { submit(dialog) },
            ) {
                Text("Save")
            }
        },
        dismissButton = { dialog ->
            TextButton(onClick = { dialog.dismissThen(onDismiss) }) {
                Text("Cancel", color = velvetColors.muted)
            }
        },
    )
}

@Composable
fun NamePlaylistDialog(
    title: String,
    initial: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    NamePlaylistDialog(
        title = title,
        initial = initial,
        initialDescription = "",
        currentPlaylistId = null,
        existingPlaylists = emptyList(),
        allowDescription = false,
        onDismiss = onDismiss,
        onConfirmWithDescription = { name, _ -> onConfirm(name) },
    )
}

@Composable
fun ScreenHeading(label: String, title: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = velvetColors.accentText)
        Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 10.dp, top = 26.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction) { Text(action, color = velvetColors.accentText) }
    }
}

@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = velvetColors.muted,
        modifier = modifier.padding(horizontal = 20.dp, vertical = 24.dp),
    )
}

@Composable
fun LoadingBox(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(48.dp),
        contentAlignment = Alignment.Center,
    ) { CircularProgressIndicator(Modifier.size(34.dp), color = velvetColors.accentText, strokeWidth = 3.dp) }
}

@Composable
fun ErrorBox(message: String, onRetry: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(message, style = MaterialTheme.typography.bodyLarge, color = velvetColors.muted)
        FilterPill("Retry", onClick = onRetry)
    }
}


/** Shared silky spring motion constants and container primitives mapped cleanly to [VelvetMotion]. */
object VelvetPopupMotion {
    val DialogShape = VelvetMotion.Shape.Dialog
    val SheetShape = VelvetMotion.Shape.Sheet
    val MenuShape = VelvetMotion.Shape.Menu
    val enterSpring = VelvetMotion.Springs.PopupEnter
    val exitSpring = VelvetMotion.Springs.PopupExit
    val sliderSpring = VelvetMotion.Springs.Interactive
}

class VelvetDialogScope internal constructor(
    private val closeHandler: (() -> Unit) -> Unit,
) {
    /** Smoothly animates the dialog out before running [afterAction]. */
    fun dismissThen(afterAction: () -> Unit = {}) {
        closeHandler(afterAction)
    }
}

class VelvetSheetScope internal constructor(
    private val hideHandler: (() -> Unit) -> Unit,
) {
    fun dismiss() = hideHandler {}

    /** Smoothly hides the bottom sheet before running [afterHide]. */
    fun dismissThen(afterHide: () -> Unit) = hideHandler(afterHide)
}

@Composable
private fun VelvetDialogOverlayShell(
    origin: NavOrigin?,
    progressProvider: () -> Float,
    isExiting: Boolean,
    canDismiss: Boolean,
    onRequestClose: () -> Unit,
    content: @Composable () -> Unit,
) {
    val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
    LaunchedEffect(dialogWindow) {
        dialogWindow?.setDimAmount(0f)
        dialogWindow?.setWindowAnimations(0)
    }
    BackHandler(enabled = true) {
        if (canDismiss) onRequestClose()
    }
    var overlayW by remember { mutableFloatStateOf(0f) }
    var overlayH by remember { mutableFloatStateOf(0f) }
    var overlayTopLeftInRoot by remember { mutableStateOf(Offset.Zero) }
    val densityPx = LocalDensity.current.density

    fun currentSpec(): OriginTransformSpec = OriginTransformCalculator.compute(
        origin = origin,
        containerWidth = overlayW,
        containerHeight = overlayH,
        progress = progressProvider(),
        isExiting = isExiting,
        targetCenterX = overlayTopLeftInRoot.x + overlayW * 0.5f,
        targetCenterY = overlayTopLeftInRoot.y + overlayH * 0.5f,
        minStartScale = 0.28f,
        maxStartScale = 0.78f,
        targetCornerDp = 24f,
        targetScrimAlpha = 0.56f,
        fallbackOffsetYPx = 24f * densityPx,
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { c -> if (c.isAttached) overlayTopLeftInRoot = c.positionInRoot() }
            .onSizeChanged { s ->
                overlayW = s.width.toFloat()
                overlayH = s.height.toFloat()
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                if (canDismiss) onRequestClose()
            }
            .systemBarsPadding()
            .displayCutoutPadding()
            .imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        val safeMaxDialogHeight = (maxHeight * 0.88f - 28.dp).coerceIn(220.dp, 640.dp)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = currentSpec().scrimAlpha }
                .background(Color.Black),
        )
        Box(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 14.dp)
                .widthIn(min = 280.dp, max = 420.dp)
                .heightIn(max = safeMaxDialogHeight)
                .fillMaxWidth()
                .graphicsLayer {
                    val spec = currentSpec()
                    translationX = spec.translationX
                    translationY = spec.translationY
                    scaleX = spec.scale
                    scaleY = spec.scale
                    alpha = spec.shellAlpha
                    if (spec.cornerDp >= 1f) {
                        shape = RoundedCornerShape(kotlin.math.round(spec.cornerDp).dp)
                        clip = true
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {},
        ) {
            content()
        }
    }
}

/** Modal dialog container with unified 120Hz spring entrance and reverse exit animation. */
@Composable
fun VelvetAnimatedDialog(
    onDismissRequest: () -> Unit,
    canDismiss: Boolean = true,
    content: @Composable VelvetDialogScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val registry = LocalOriginRegistry.current
    val origin = remember { registry?.consumeBestOrigin() }
    val reduceAnimations = LocalReduceAnimations.current
    val progress = remember { Animatable(if (reduceAnimations) 1f else 0f) }
    var isClosing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (reduceAnimations) progress.snapTo(1f)
        else progress.animateTo(1f, OriginTransformCalculator.windowOpenSpring)
    }

    val closeAndRun: (() -> Unit) -> Unit = { afterAction ->
        if (!isClosing) {
            isClosing = true
            scope.launch {
                if (reduceAnimations) progress.snapTo(0f)
                else progress.animateTo(0f, OriginTransformCalculator.windowCloseSpring)
                afterAction()
            }
        }
    }

    Dialog(
        onDismissRequest = { if (canDismiss) closeAndRun(onDismissRequest) },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogScope = remember(closeAndRun) { VelvetDialogScope(closeAndRun) }
        VelvetDialogOverlayShell(
            origin = origin,
            progressProvider = { progress.value },
            isExiting = isClosing,
            canDismiss = canDismiss,
            onRequestClose = { closeAndRun(onDismissRequest) },
        ) {
            dialogScope.content()
        }
    }
}

/** Nullable-state dialog host so even external dismissal animates out cleanly before unmounting. */
@Composable
fun <T> VelvetDialogHost(
    target: T?,
    onDismissRequest: () -> Unit,
    canDismiss: Boolean = true,
    content: @Composable VelvetDialogScope.(T) -> Unit,
) {
    val registry = LocalOriginRegistry.current
    var active by remember { mutableStateOf(target) }
    var activeOrigin by remember { mutableStateOf<NavOrigin?>(null) }
    var isExiting by remember { mutableStateOf(false) }
    val reduceAnimations = LocalReduceAnimations.current
    val progress = remember { Animatable(0f) }

    LaunchedEffect(target, reduceAnimations) {
        if (target != null) {
            if (active == null) {
                activeOrigin = registry?.consumeBestOrigin()
            }
            active = target
            isExiting = false
            if (reduceAnimations) progress.snapTo(1f)
            else progress.animateTo(1f, OriginTransformCalculator.windowOpenSpring)
        } else if (active != null) {
            isExiting = true
            if (reduceAnimations) progress.snapTo(0f)
            else progress.animateTo(0f, OriginTransformCalculator.windowCloseSpring)
            active = null
            activeOrigin = null
        }
    }

    val current = active ?: return
    val closeAndRun: (() -> Unit) -> Unit = { afterAction ->
        afterAction()
        onDismissRequest()
    }

    Dialog(
        onDismissRequest = { if (canDismiss) onDismissRequest() },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogScope = remember(onDismissRequest) { VelvetDialogScope(closeAndRun) }
        VelvetDialogOverlayShell(
            origin = activeOrigin,
            progressProvider = { progress.value },
            isExiting = isExiting,
            canDismiss = canDismiss,
            onRequestClose = onDismissRequest,
        ) {
            dialogScope.content(current)
        }
    }
}

@Composable
internal fun VelvetAlertDialogCard(
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    Surface(
        shape = VelvetPopupMotion.DialogShape,
        color = velvetColors.surface,
        contentColor = velvetColors.text,
        border = BorderStroke(1.dp, velvetColors.rule),
        shadowElevation = 16.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(22.dp),
        ) {
            title()
            Spacer(Modifier.height(14.dp))
            Box(Modifier.weight(1f, fill = false)) {
                text()
            }
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                dismissButton?.invoke()
                confirmButton()
            }
        }
    }
}

@Composable
fun VelvetAlertDialog(
    onDismissRequest: () -> Unit,
    canDismiss: Boolean = true,
    title: @Composable () -> Unit,
    text: @Composable (VelvetDialogScope) -> Unit,
    confirmButton: @Composable (VelvetDialogScope) -> Unit,
    dismissButton: (@Composable (VelvetDialogScope) -> Unit)? = null,
) {
    VelvetAnimatedDialog(
        onDismissRequest = onDismissRequest,
        canDismiss = canDismiss,
    ) {
        val dialog = this
        VelvetAlertDialogCard(
            title = title,
            text = { text(dialog) },
            confirmButton = { confirmButton(dialog) },
            dismissButton = dismissButton?.let { btn -> { btn(dialog) } },
        )
    }
}

/** Smooth Material 3 bottom sheet with fluid close helper when dismissing via internal actions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VelvetModalSheet(
    onDismissRequest: () -> Unit,
    skipPartiallyExpanded: Boolean = true,
    content: @Composable ColumnScope.(VelvetSheetScope) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded)
    val scope = rememberCoroutineScope()
    var hiding by remember { mutableStateOf(false) }
    val reduceAnimations = LocalReduceAnimations.current
    val reveal = remember { Animatable(if (reduceAnimations) 1f else 0f) }

    val hideAndRun: (() -> Unit) -> Unit = { afterHide ->
        if (!hiding) {
            hiding = true
            scope.launch {
                try {
                    if (reduceAnimations) {
                        reveal.snapTo(0f)
                        sheetState.hide()
                    } else {
                        val revealOut = launch { reveal.animateTo(0f, VelvetPopupMotion.exitSpring) }
                        sheetState.hide()
                        revealOut.join()
                    }
                } finally {
                    afterHide()
                    onDismissRequest()
                }
            }
        }
    }
    val sheetScope = remember { VelvetSheetScope(hideAndRun) }
    val registry = LocalOriginRegistry.current
    val origin = remember { registry?.consumeBestOrigin() }
    var sheetW by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        if (reduceAnimations) reveal.snapTo(1f)
        else reveal.animateTo(1f, VelvetPopupMotion.enterSpring)
    }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        shape = VelvetPopupMotion.SheetShape,
        containerColor = velvetColors.surface,
        tonalElevation = 0.dp,
        scrimColor = Color(0x99000000),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 12.dp, bottom = 10.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(velvetColors.muted.copy(alpha = 0.34f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { sheetW = it.width.toFloat() }
                .graphicsLayer {
                    val p = reveal.value.coerceIn(0f, 1.04f)
                    val clamped = p.coerceIn(0f, 1f)
                    alpha = (0.35f + 0.65f * clamped).coerceIn(0f, 1f)
                    translationY = (1f - p) * 14.dp.toPx()
                    if (origin != null && origin.isValid && sheetW > 0f) {
                        translationX = (origin.centerX - sheetW * 0.5f) * 0.08f * (1f - clamped)
                    }
                    val s = 0.96f + 0.04f * p
                    scaleX = s
                    scaleY = s
                },
        ) {
            content(sheetScope)
        }
    }
}

@Composable
fun VelvetDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        shape = VelvetPopupMotion.MenuShape,
        containerColor = velvetColors.raised,
        tonalElevation = 0.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, velvetColors.glassBorder),
        content = content,
    )
}

/** A destructive action waiting for the user to confirm it. */
class ConfirmRequest(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val action: () -> Unit,
)

/** Asks before anything is deleted; nothing happens unless the user taps the red button. */
@Composable
fun ConfirmDialog(request: ConfirmRequest?, onDismiss: () -> Unit) {
    VelvetDialogHost(target = request, onDismissRequest = onDismiss) { active ->
        VelvetAlertDialogCard(
            title = { Text(active.title, style = MaterialTheme.typography.headlineSmall) },
            text = { Text(active.message, style = MaterialTheme.typography.bodyLarge, color = velvetColors.muted) },
            confirmButton = {
                TextButton(onClick = { active.action(); onDismiss() }) {
                    Text(active.confirmLabel, color = velvetColors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = velvetColors.text)
                }
            },
        )
    }
}

/** Haptics must never crash playback or UI interactions, so the guard lives in one place. */
fun androidx.compose.ui.hapticfeedback.HapticFeedback.tapFeedback() {
    runCatching { performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove) }
}
