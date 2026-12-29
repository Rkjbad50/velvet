package com.velvet.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.os.Build
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.ui.platform.LocalContext
import com.velvet.app.R
import com.velvet.app.VelvetApp
import kotlin.math.max
import kotlin.math.min

internal val VelvetInk = Color(0xFF101010)
internal val VelvetAmber = Color(0xFFF59E0B)

/** WCAG contrast ratio between two colors. */
private fun contrastRatio(a: Color, b: Color): Double {
    val la = a.luminance().toDouble()
    val lb = b.luminance().toDouble()
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
}

/**
 * Readable foreground for accent-filled surfaces. Light accents (e.g. dark-mode Lime/Amber/Cyan)
 * cannot carry white text, so fall back to dark ink whenever white misses 4.5:1.
 */
internal fun readableOnAccent(accent: Color): Color =
    if (contrastRatio(Color.White, accent) >= 4.5) Color.White else VelvetInk

/** Accent palette options for VELVET */
object VelvetAccents {
    val Purple = Color(0xFFB066FE)
    val Emerald = Color(0xFF10B981)
    val Cyan = Color(0xFF06B6D4)
    val Rose = Color(0xFFF43F5E)
    val Amber = Color(0xFFF59E0B)
    val Blue = Color(0xFF3B82F6)
    val Sunset = Color(0xFFFF7A00)
    val Lime = Color(0xFFA3E635)
    val Indigo = Color(0xFF6366F1)
    val Crimson = Color(0xFFFF1744)

    fun colorFor(name: String, dark: Boolean): Color {
        if (name.startsWith("#")) {
            val adaptedArgb = AccentMath.adaptAccentArgb(
                rawHex = name,
                dark = dark,
                surfaceArgb = if (dark) AccentMath.DARK_SURFACE_ARGB else AccentMath.LIGHT_SURFACE_ARGB,
            )
            return Color(adaptedArgb)
        }
        return when (name.uppercase()) {
            "EMERALD" -> if (dark) Color(0xFF34D399) else Color(0xFF059669)
            "CYAN" -> if (dark) Color(0xFF22D3EE) else Color(0xFF0891B2)
            "ROSE" -> if (dark) Color(0xFFFB7185) else Color(0xFFE11D48)
            "AMBER" -> if (dark) Color(0xFFFBBF24) else Color(0xFFB45309)
            "BLUE" -> if (dark) Color(0xFF60A5FA) else Color(0xFF2563EB)
            "SUNSET" -> if (dark) Color(0xFFFF8A50) else Color(0xFFE65100)
            "LIME" -> if (dark) Color(0xFFA3E635) else Color(0xFF65A30D)
            "INDIGO" -> if (dark) Color(0xFF818CF8) else Color(0xFF4F46E5)
            "CRIMSON" -> if (dark) Color(0xFFFF5252) else Color(0xFFDC2626)
            else -> if (dark) Color(0xFFC084FC) else Color(0xFF9333EA) // VELVET Signature Purple
        }
    }

    fun toHex(color: Color): String {
        val r = (color.red * 255f).toInt().coerceIn(0, 255)
        val g = (color.green * 255f).toInt().coerceIn(0, 255)
        val b = (color.blue * 255f).toInt().coerceIn(0, 255)
        return String.format("#%02X%02X%02X", r, g, b)
    }

    val available = listOf(
        "VELVET" to Purple,
        "EMERALD" to Emerald,
        "CYAN" to Cyan,
        "ROSE" to Rose,
        "AMBER" to Amber,
        "BLUE" to Blue,
        "SUNSET" to Sunset,
        "LIME" to Lime,
        "INDIGO" to Indigo,
        "CRIMSON" to Crimson,
    )
}

@Immutable
internal data class VelvetColors(
    val background: Color,
    val surface: Color,
    val raised: Color,
    val pressed: Color,
    val text: Color,
    val muted: Color,
    val accentText: Color,
    val danger: Color,
    val swipeAdd: Color,
    val rule: Color,
    val track: Color,
    val glassBorder: Color,
) {
    val accent = accentText
    val onAccent: Color = readableOnAccent(accent)
}

/** Warm creamy linen and soft ivory palette for Light Mode (no stark #FFFFFF). */
internal object VelvetLightPalette {
    val Background = Color(0xFFF6F0E6) // Warm creamy linen canvas
    val Surface = Color(0xFFFAF6EE)    // Soft warm ivory card (no stark #FFFFFF)
    val Raised = Color(0xFFEFE7DA)     // Warm oat elevated panel
    val Pressed = Color(0xFFE3D8C8)    // Muted warm stone pressed state
    val Text = Color(0xFF1C1917)       // Rich warm espresso charcoal
    val Muted = Color(0xFF686056)      // Warm umber muted text
    val Rule = Color(0xFFE0D7C8)       // Soft cream hairline divider
    val Track = Color(0xFFC8BCAE)      // Warm taupe slider track
    val GlassBorder = Color(0xFFDAD0C0)// Warm sand surface border
}

/** Minimal, fresh & airy Google Material 3 Expressive dark palette. */
internal fun createM3ExpressiveDarkColors(accent: Color) = VelvetColors(
    background = Color(0xFF0E1013),
    surface = Color(0xFF16191E),
    raised = Color(0xFF1E2229),
    pressed = Color(0xFF282D36),
    text = Color(0xFFF3F5F8),
    muted = Color(0xFF9BA3B0),
    accentText = accent,
    danger = Color(0xFFFF6B6B),
    swipeAdd = Color(0xFF22C55E),
    rule = Color(0xFF252A33),
    track = Color(0xFF2F3540),
    glassBorder = Color(0x14FFFFFF),
)

/** Minimal, fresh & airy Google Material 3 Expressive light palette. */
internal fun createM3ExpressiveLightColors(accent: Color) = VelvetColors(
    background = Color(0xFFF8F9FC),
    surface = Color(0xFFFFFFFF),
    raised = Color(0xFFF0F3F8),
    pressed = Color(0xFFE4E9F2),
    text = Color(0xFF161922),
    muted = Color(0xFF5E6675),
    accentText = accent,
    danger = Color(0xFFDC2626),
    swipeAdd = Color(0xFF2E7D32),
    rule = Color(0xFFE5E9F0),
    track = Color(0xFFD6DCE6),
    glassBorder = Color(0x140F172A),
)

private val LocalVelvetColors = staticCompositionLocalOf { createM3ExpressiveDarkColors(VelvetAccents.Purple) }
internal val LocalReduceAnimations = staticCompositionLocalOf { false }

internal val velvetColors: VelvetColors
    @Composable get() = LocalVelvetColors.current

/** Material 3 Expressive tonal card surface helper. */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(20.dp),
    color: Color = velvetColors.surface,
    @Suppress("UNUSED_PARAMETER") borderColor: Color = velvetColors.glassBorder,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(color),
    ) {
        content()
    }
}

private fun VelvetColors.colorScheme(dark: Boolean) =
    (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = accentText,
        onPrimary = onAccent,
        primaryContainer = raised,
        onPrimaryContainer = text,
        inversePrimary = accentText,
        secondary = accentText,
        onSecondary = onAccent,
        secondaryContainer = raised,
        onSecondaryContainer = text,
        tertiary = accentText,
        onTertiary = onAccent,
        tertiaryContainer = raised,
        onTertiaryContainer = text,
        background = background,
        onBackground = text,
        surface = surface,
        surfaceTint = accent,
        onSurface = text,
        inverseSurface = if (dark) Color(0xFFF4F6F9) else VelvetLightPalette.Text,
        inverseOnSurface = if (dark) Color(0xFF0F172A) else VelvetLightPalette.Surface,
        surfaceVariant = raised,
        onSurfaceVariant = muted,
        surfaceContainerLowest = background,
        surfaceContainerLow = background,
        surfaceContainer = surface,
        surfaceContainerHigh = raised,
        surfaceContainerHighest = pressed,
        outline = track,
        outlineVariant = rule,
        error = danger,
    )

internal val SacrificeFont = FontFamily(
    Font(R.font.sacrifice, FontWeight.Bold),
    Font(R.font.sacrifice, FontWeight.Normal),
)

fun getFontFamily(fontName: String): FontFamily = when (fontName.uppercase()) {
    "MONOSPACE" -> FontFamily.Monospace
    else -> FontFamily.Default
}

private fun createTypography(family: FontFamily, isMonospace: Boolean = false) = Typography(
    displaySmall = TextStyle(fontFamily = family, fontSize = 42.sp, lineHeight = 46.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.SemiBold),
    headlineMedium = TextStyle(fontFamily = family, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.SemiBold),
    headlineSmall = TextStyle(fontFamily = family, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = if (isMonospace) FontWeight.SemiBold else FontWeight.Medium),
    titleLarge = TextStyle(fontFamily = family, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = if (isMonospace) FontWeight.SemiBold else FontWeight.Medium),
    titleMedium = TextStyle(fontFamily = family, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = if (isMonospace) FontWeight.SemiBold else FontWeight.Medium),
    titleSmall = TextStyle(fontFamily = family, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = if (isMonospace) FontWeight.SemiBold else FontWeight.Medium),
    bodyLarge = TextStyle(fontFamily = family, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontFamily = family, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontFamily = family, fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontFamily = family, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = if (isMonospace) FontWeight.SemiBold else FontWeight.Medium),
    labelMedium = TextStyle(fontFamily = family, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = if (isMonospace) FontWeight.Medium else FontWeight.Normal),
    labelSmall = TextStyle(fontFamily = family, fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp, fontWeight = if (isMonospace) FontWeight.SemiBold else FontWeight.Normal),
)

@Immutable
data class VelvetThemePreset(
    val id: String,
    val name: String,
    val badge: String,
    val isDark: Boolean,
    val isDynamic: Boolean = false,
    val background: Color,
    val surface: Color,
    val raised: Color,
    val pressed: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val accentHex: String,
    val rule: Color,
    val track: Color,
)

/**
 * 14 predefined themes:
 * 13 curated presets + 1 native Material You theme (`Dynamic Material`).
 */
object VelvetThemes {
    const val DEFAULT_ID = "velvet_aeri"

    val ALL: List<VelvetThemePreset> = listOf(
        VelvetThemePreset(
            id = "velvet_aeri", name = "Aeri", badge = "Dark", isDark = true,
            background = Color(0xFF0C0A0E), surface = Color(0xFF16121A), raised = Color(0xFF211C27), pressed = Color(0xFF2C2534),
            text = Color(0xFFF2F0F5), muted = Color(0xFFB2ACBA), accent = Color(0xFFB066FE), accentHex = "#B066FE",
            rule = Color(0xFF26202C), track = Color(0xFF332B3C),
        ),
        VelvetThemePreset(
            id = "ytm_classic", name = "Classic", badge = "Dark", isDark = true,
            background = Color(0xFF0C0A0E), surface = Color(0xFF18161B), raised = Color(0xFF232028), pressed = Color(0xFF2E2A35),
            text = Color(0xFFF2F0F5), muted = Color(0xFFB2ACBA), accent = Color(0xFFFF3048), accentHex = "#FF3048",
            rule = Color(0xFF2A2630), track = Color(0xFF36313E),
        ),
        VelvetThemePreset(
            id = "dynamic_material", name = "Dynamic Material", badge = "Dynamic", isDark = true, isDynamic = true,
            background = Color(0xFF0F1419), surface = Color(0xFF171E26), raised = Color(0xFF202A34), pressed = Color(0xFF2A3642),
            text = Color(0xFFEBF2F8), muted = Color(0xFF9EB0C2), accent = Color(0xFF67D4FF), accentHex = "#67D4FF",
            rule = Color(0xFF25303C), track = Color(0xFF324150),
        ),
        VelvetThemePreset(
            id = "apple_dark", name = "Apple Music", badge = "Dark", isDark = true,
            background = Color(0xFF000000), surface = Color(0xFF1C1C1E), raised = Color(0xFF2C2C2E), pressed = Color(0xFF3A3A3C),
            text = Color(0xFFFFFFFF), muted = Color(0xFFAEAEB2), accent = Color(0xFFFA2D48), accentHex = "#FA2D48",
            rule = Color(0xFF2C2C2E), track = Color(0xFF3A3A3C),
        ),
        VelvetThemePreset(
            id = "apple_light", name = "Apple Light", badge = "Light", isDark = false,
            background = Color(0xFFF5F5F7), surface = Color(0xFFFFFFFF), raised = Color(0xFFEAEAEF), pressed = Color(0xFFDFDFE6),
            text = Color(0xFF1D1D1F), muted = Color(0xFF6E6E73), accent = Color(0xFFFA233B), accentHex = "#FA233B",
            rule = Color(0xFFE0E0E5), track = Color(0xFFCDCDD4),
        ),
        VelvetThemePreset(
            id = "spotify_noir", name = "Spotifont", badge = "Dark", isDark = true,
            background = Color(0xFF121212), surface = Color(0xFF1E1E1E), raised = Color(0xFF282828), pressed = Color(0xFF333333),
            text = Color(0xFFFFFFFF), muted = Color(0xFFB3B3B3), accent = Color(0xFF1DB954), accentHex = "#1DB954",
            rule = Color(0xFF2A2A2A), track = Color(0xFF3D3D3D),
        ),
        VelvetThemePreset(
            id = "midnight_ocean", name = "Lucid", badge = "Dark", isDark = true,
            background = Color(0xFF07111F), surface = Color(0xFF0F1E33), raised = Color(0xFF162B47), pressed = Color(0xFF1E385C),
            text = Color(0xFFECF4FF), muted = Color(0xFF90A7C4), accent = Color(0xFF38BDF8), accentHex = "#38BDF8",
            rule = Color(0xFF19304E), track = Color(0xFF244066),
        ),
        VelvetThemePreset(
            id = "amoled_pitch", name = "Darky AMOLED", badge = "Dark", isDark = true,
            background = Color(0xFF000000), surface = Color(0xFF111113), raised = Color(0xFF1C1C20), pressed = Color(0xFF27272D),
            text = Color(0xFFF9FAFB), muted = Color(0xFF9CA3AF), accent = Color(0xFFA3E635), accentHex = "#A3E635",
            rule = Color(0xFF222228), track = Color(0xFF30303A),
        ),
        VelvetThemePreset(
            id = "sunset_burn", name = "Burn", badge = "Dark", isDark = true,
            background = Color(0xFF140B0A), surface = Color(0xFF231412), raised = Color(0xFF311C19), pressed = Color(0xFF3F2521),
            text = Color(0xFFFFF1ED), muted = Color(0xFFC4A29B), accent = Color(0xFFFF6B35), accentHex = "#FF6B35",
            rule = Color(0xFF33201C), track = Color(0xFF452C27),
        ),
        VelvetThemePreset(
            id = "warm_linen", name = "Clarity Light", badge = "Light", isDark = false,
            background = Color(0xFFF6F0E6), surface = Color(0xFFFAF6EE), raised = Color(0xFFEFE7DA), pressed = Color(0xFFE3D8C8),
            text = Color(0xFF1C1917), muted = Color(0xFF686056), accent = Color(0xFFB45309), accentHex = "#B45309",
            rule = Color(0xFFE0D7C8), track = Color(0xFFC8BCAE),
        ),
        VelvetThemePreset(
            id = "minimal_frost", name = "Minimal Light", badge = "Light", isDark = false,
            background = Color(0xFFF8FAFC), surface = Color(0xFFFFFFFF), raised = Color(0xFFEEF2F6), pressed = Color(0xFFE2E8F0),
            text = Color(0xFF0F172A), muted = Color(0xFF5B6779), accent = Color(0xFF2563EB), accentHex = "#2563EB",
            rule = Color(0xFFE2E8F0), track = Color(0xFFCBD5E1),
        ),
        VelvetThemePreset(
            id = "indigo_glow", name = "Expressive", badge = "Dark", isDark = true,
            background = Color(0xFF0D0E1B), surface = Color(0xFF17192E), raised = Color(0xFF212440), pressed = Color(0xFF2B3052),
            text = Color(0xFFEEF0FF), muted = Color(0xFFA0A5C8), accent = Color(0xFF818CF8), accentHex = "#818CF8",
            rule = Color(0xFF262A48), track = Color(0xFF353A62),
        ),
        VelvetThemePreset(
            id = "rose_velvet", name = "Recover Rose", badge = "Dark", isDark = true,
            background = Color(0xFF160C11), surface = Color(0xFF24141C), raised = Color(0xFF331C27), pressed = Color(0xFF422432),
            text = Color(0xFFFFEFF4), muted = Color(0xFFC4A0B0), accent = Color(0xFFFB7185), accentHex = "#FB7185",
            rule = Color(0xFF38202C), track = Color(0xFF4B2B3B),
        ),
        VelvetThemePreset(
            id = "emerald_mist", name = "Sustain", badge = "Dark", isDark = true,
            background = Color(0xFF081410), surface = Color(0xFF10241D), raised = Color(0xFF18342A), pressed = Color(0xFF214538),
            text = Color(0xFFECFDF5), muted = Color(0xFF8FB5A6), accent = Color(0xFF34D399), accentHex = "#34D399",
            rule = Color(0xFF1D3B30), track = Color(0xFF285042),
        ),
        VelvetThemePreset(
            id = "catppuccin_mocha", name = "Mocha Pastel", badge = "Dark", isDark = true,
            background = Color(0xFF181825), surface = Color(0xFF1E1E2E), raised = Color(0xFF2A2B3D), pressed = Color(0xFF36384F),
            text = Color(0xFFCDD6F4), muted = Color(0xFFA6ADC8), accent = Color(0xFFCBA6F7), accentHex = "#CBA6F7",
            rule = Color(0xFF313244), track = Color(0xFF45475A),
        ),
        VelvetThemePreset(
            id = "obsidian_copper", name = "Obsidian Copper", badge = "Dark", isDark = true,
            background = Color(0xFF0F0E0D), surface = Color(0xFF191715), raised = Color(0xFF24211E), pressed = Color(0xFF302C27),
            text = Color(0xFFF6F1EB), muted = Color(0xFFB5A99B), accent = Color(0xFFE09F63), accentHex = "#E09F63",
            rule = Color(0xFF2C2722), track = Color(0xFF3D362F),
        ),
        VelvetThemePreset(
            id = "nordic_slate", name = "Nordic Slate", badge = "Dark", isDark = true,
            background = Color(0xFF141920), surface = Color(0xFF1C232C), raised = Color(0xFF252E3A), pressed = Color(0xFF2F3A49),
            text = Color(0xFFE6EDF5), muted = Color(0xFF96A6B8), accent = Color(0xFF64B5F6), accentHex = "#64B5F6",
            rule = Color(0xFF27313E), track = Color(0xFF364354),
        ),
        VelvetThemePreset(
            id = "matcha_cream", name = "Matcha Cream", badge = "Light", isDark = false,
            background = Color(0xFFF3F6F1), surface = Color(0xFFFAFCF9), raised = Color(0xFFE6ECE3), pressed = Color(0xFFD9E2D5),
            text = Color(0xFF1A241C), muted = Color(0xFF566659), accent = Color(0xFF3F7A52), accentHex = "#3F7A52",
            rule = Color(0xFFD7E0D3), track = Color(0xFFBCC9B7),
        ),
        VelvetThemePreset(
            id = "peach_sorbet", name = "Peach Sorbet", badge = "Light", isDark = false,
            background = Color(0xFFFDF4EE), surface = Color(0xFFFFFAF7), raised = Color(0xFFF5E5DA), pressed = Color(0xFFECD5C5),
            text = Color(0xFF2B1C16), muted = Color(0xFF7A5F54), accent = Color(0xFFD95D39), accentHex = "#D95D39",
            rule = Color(0xFFEBDDD3), track = Color(0xFFD8C2B3),
        ),
        VelvetThemePreset(
            id = "lavender_mist", name = "Lavender Mist", badge = "Light", isDark = false,
            background = Color(0xFFF4F2FA), surface = Color(0xFFFBF9FF), raised = Color(0xFFEAE6F5), pressed = Color(0xFFDCD6EE),
            text = Color(0xFF1E1A2E), muted = Color(0xFF635C7A), accent = Color(0xFF6D4AFF), accentHex = "#6D4AFF",
            rule = Color(0xFFDFDAF0), track = Color(0xFFC8C0E0),
        ),
    )

    fun find(id: String?): VelvetThemePreset {
        val normalized = if (id == "vivi_material") "dynamic_material" else id
        return ALL.firstOrNull { it.id == normalized } ?: ALL.first()
    }
}

private fun VelvetThemePreset.toVelvetColors(): VelvetColors = VelvetColors(
    background = background,
    surface = surface,
    raised = raised,
    pressed = pressed,
    text = text,
    muted = muted,
    accentText = accent,
    danger = if (isDark) Color(0xFFFF6B6B) else Color(0xFFDC2626),
    swipeAdd = if (isDark) Color(0xFF22C55E) else Color(0xFF2E7D32),
    rule = rule,
    track = track,
    glassBorder = if (isDark) Color(0x18FFFFFF) else Color(0x140F172A),
)

@Immutable
private data class VelvetThemeConfig(
    val themeId: String,
    val reduceAnimations: Boolean,
)

@Composable
fun VelvetTheme(content: @Composable () -> Unit) {
    val library = VelvetApp.library
    val context = LocalContext.current
    val initialConfig = remember(library) {
        library.data.value.let { VelvetThemeConfig(it.themeId, it.reduceAnimations) }
    }
    val config by remember(library) {
        library.data
            .map { VelvetThemeConfig(it.themeId, it.reduceAnimations) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = initialConfig)

    VelvetMotion.reduced = config.reduceAnimations
    val preset = remember(config.themeId) { VelvetThemes.find(config.themeId) }
    val isDark = preset.isDark
    val colors = remember(preset, context) {
        if (preset.isDynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val dyn = dynamicDarkColorScheme(context)
            VelvetColors(
                background = dyn.background,
                surface = dyn.surfaceContainer,
                raised = dyn.surfaceContainerHigh,
                pressed = dyn.surfaceContainerHighest,
                text = dyn.onBackground,
                muted = dyn.onSurfaceVariant,
                accentText = dyn.primary,
                danger = dyn.error,
                swipeAdd = Color(0xFF22C55E),
                rule = dyn.outlineVariant,
                track = dyn.outline,
                glassBorder = Color(0x18FFFFFF),
            )
        } else {
            preset.toVelvetColors()
        }
    }
    val typography = remember { createTypography(FontFamily.Default, isMonospace = false) }
    val colorScheme = remember(colors, isDark) { colors.colorScheme(dark = isDark) }

    CompositionLocalProvider(
        LocalVelvetColors provides colors,
        LocalReduceAnimations provides config.reduceAnimations,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content,
        )
    }
}

/** Material icons not in material-icons-core (the extended set adds ~10 MB to the APK). */
object AppIcons {
    val Play = icon("M8 5v14l11-7z")
    val Pause = icon("M6 19h4V5H6v14zm8-14v14h4V5h-4z")
    // Spotify-exact crisp transport icons (sharp skip-to-bar triangles, sleek curved shuffle & rounded loop)
    val SkipNext = icon("M5 5.2v13.6c0 .8.9 1.3 1.6.9l9.9-6.8c.5-.4.5-1.4 0-1.8L6.6 4.3C5.9 3.9 5 4.4 5 5.2zM17.5 4.5h2v15h-2z")
    val SkipPrevious = icon("M4.5 4.5h2v15h-2zM19 5.2c0-.8-.9-1.3-1.6-.9l-9.9 6.8c-.5.4-.5 1.4 0 1.8l9.9 6.8c.7.4 1.6-.1 1.6-.9V5.2z")
    val Shuffle = icon(
        "M18.4 4l3.6 3.5-3.6 3.5V8.6h-2.1c-1.1 0-2.1.5-2.7 1.4l-.8 1.2-1.4-2 .5-.7c1-1.5 2.7-2.4 4.4-2.4h2.1V4z" +
            "M2 8.6h3.2c1.8 0 3.4.9 4.4 2.4l3.9 5.8c.6.9 1.6 1.4 2.7 1.4h2.2V20l3.6-3.5-3.6-3.5v2.7h-2.1c-1.1 0-2.1-.5-2.7-1.4L9.7 8.5C8.7 7 7.1 6.1 5.2 6.1H2v2.5z" +
            "M2 15.7h3.2c1.1 0 2.1-.5 2.7-1.4l.8-1.2 1.4 2-.5.7c-1 1.5-2.7 2.4-4.4 2.4H2v-2.5z",
    )
    // Distinct Smart Shuffle icon: clean shuffle arrows + crisp 4-point sparkle star badge
    val SmartShuffle = icon(
        "M10.2 9.4L5.2 4.4 3.8 5.8l5 5 1.4-1.4z" +
            "M14.2 13.6l-1.4 1.4 2.9 2.9L13.8 20H19v-5.2l-1.9 1.9-2.9-3.1z" +
            "M3.8 18.2l1.4 1.4 10.6-10.6-1.4-1.4L3.8 18.2z" +
            "M19.2 1.8l.9 2.3 2.3.9-2.3.9-.9 2.3-.9-2.3-2.3-.9 2.3-.9.9-2.3z",
    )
    val Sparkles = icon("M12 3l1.5 3.5L17 8l-3.5 1.5L12 13l-1.5-3.5L7 8l3.5-1.5zM19 14l1 2.2 2.2 1-2.2 1-1 2.2-1-2.2-2.2-1 2.2-1z")
    val Repeat = icon(
        "M7 6h10.5c1.9 0 3.5 1.6 3.5 3.5v3h-2v-3c0-.8-.7-1.5-1.5-1.5H7v2.4L3 7l4-3.4V6z" +
            "M17 18H6.5C4.6 18 3 16.4 3 14.5v-3h2v3c0 .8.7 1.5 1.5 1.5H17v-2.4L21 17l-4 3.4V18z",
    )
    val RepeatOne = icon(
        "M7 6h10.5c1.9 0 3.5 1.6 3.5 3.5v3h-2v-3c0-.8-.7-1.5-1.5-1.5H7v2.4L3 7l4-3.4V6z" +
            "M17 18H6.5C4.6 18 3 16.4 3 14.5v-3h2v3c0 .8.7 1.5 1.5 1.5H17v-2.4L21 17l-4 3.4V18z" +
            "M12.6 15V9.5h-1.2l-1.6 1v1.1l1.4-.7V15h1.4z",
    )
    val PlayNext = icon("M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z")
    val QueueMusic = icon(
        "M15 6H3v2h12V6zm0 4H3v2h12v-2zM3 16h8v-2H3v2zM17 6v8.18c-.31-.11-.65-.18-1-.18-1.66 0-3 " +
            "1.34-3 3s1.34 3 3 3 3-1.34 3-3V8h3V6h-5z",
    )
    val Library = icon(
        "M20 2H8c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm-2 5h-3v5.5c0 " +
            "1.38-1.12 2.5-2.5 2.5S10 13.88 10 12.5s1.12-2.5 2.5-2.5c.57 0 1.08.19 1.5.51V5h4v2zM4 " +
            "6H2v14c0 1.1.9 2 2 2h14v-2H4V6z",
    )
    val PlaylistAdd = icon("M14 10H2v2h12v-2zm0-4H2v2h12V6zm4 8v-4h-2v4h-4v2h4v4h2v-4h4v-2h-4zM2 16h8v-2H2v2z")
    val MusicNote = icon(
        "M12 3v10.55c-.59-.34-1.27-.55-2-.55-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4V7h4V3h-6z",
    )
    val Download = icon("M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z")
    val DownloadDone = icon("M5 18h14v2H5v-2zm4.6-2.7L5 10.7l2-1.9 2.6 2.6L17 4l2 2-9.4 9.3z")
    val Lyrics = icon("M14 17H4v2h10v-2zm6-8H4v2h16V9zM4 15h16v-2H4v2zM4 5v2h16V5H4z")
    val Timer = icon(
        "M15 1H9v2h6V1zm-4 13h2V8h-2v6zm8.03-6.61l1.42-1.42c-.43-.51-.9-.99-1.41-1.41l-1.42 1.42C16.07 " +
            "4.74 14.12 4 12 4c-4.97 0-9 4.03-9 9s4.02 9 9 9 9-4.03 9-9c0-2.12-.74-4.07-1.97-5.61zM12 " +
            "20c-3.87 0-7-3.13-7-7s3.13-7 7-7 7 3.13 7 7-3.13 7-7 7z",
    )
    val Radio = icon(
        "M12 5c-3.87 0-7 3.13-7 7h2c0-2.76 2.24-5 5-5s5 2.24 5 5h2c0-3.87-3.13-7-7-7zm1 9.29c.88-.39 " +
            "1.5-1.26 1.5-2.29 0-1.38-1.12-2.5-2.5-2.5S9.5 10.62 9.5 12c0 1.02.62 1.9 1.5 2.29v3.3L7.59 " +
            "21 9 22.41l3-3 3 3L16.41 21 13 17.59v-3.3zM12 1C5.93 1 1 5.93 1 12h2c0-4.97 4.03-9 9-9s9 " +
            "4.03 9 9h2c0-6.07-4.93-11-11-11z",
    )
    val Album = icon(
        "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 14.5c-2.49 0-4.5-2.01-" +
            "4.5-4.5S9.51 7.5 12 7.5s4.5 2.01 4.5 4.5-2.01 4.5-4.5 4.5zm0-5.5c-.55 0-1 .45-1 1s.45 1 1 1 " +
            "1-.45 1-1-.45-1-1-1z",
    )
    val Sort = icon("M3 18h6v-2H3v2zM3 6v2h18V6H3zm0 7h12v-2H3v2z")
    val Equalizer = icon("M10 20h4V4h-4v16zm-6 0h4v-8H4v8zM16 9v11h4V9h-4z")
    val History = icon(
        "M13 3c-4.97 0-9 4.03-9 9H1l3.89 3.89.07.14L9 12H6c0-3.87 3.13-7 7-7s7 3.13 7 7-3.13 7-7 " +
            "7c-1.93 0-3.68-.79-4.94-2.06l-1.42 1.42C8.27 19.99 10.51 21 13 21c4.97 0 9-4.03 9-9s-4.03-" +
            "9-9-9zm-1 5v5l4.28 2.54.72-1.21-3.5-2.08V8H12z",
    )
    val Lock = icon(
        "M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zm-6 9c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2zm3.1-9H8.9V6c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2z",
    )
    val LockOpen = icon(
        "M12 17c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm6-9h-1V6c0-2.76-2.24-5-5-5-2.56 0-4.64 1.93-4.95 4.42l1.99.24C10.22 4.03 11 3 12 3c1.66 0 3 1.34 3 3v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2zm0 12H6V10h12v10z",
    )
    val Palette = icon(
        "M12 3c-4.97 0-9 4.03-9 9 0 2.12.74 4.07 1.97 5.61.38.48.96.79 1.6.79h1.79c1.1 0 2 .9 2 2v1.59c0 .78.63 1.41 1.41 1.41H12c4.97 0 9-4.03 9-9s-4.03-9-9-9zm-5.5 9c-.83 0-1.5-.67-1.5-1.5S5.67 9 6.5 9 8 9.67 8 10.5 7.33 12 6.5 12zm3-4C8.67 8 8 7.33 8 6.5S8.67 5 9.5 5s1.5.67 1.5 1.5S10.33 8 9.5 8zm5 0c-.83 0-1.5-.67-1.5-1.5S13.67 5 14.5 5s1.5.67 1.5 1.5S15.33 8 14.5 8zm3 4c-.83 0-1.5-.67-1.5-1.5S16.67 9 17.5 9s1.5.67 1.5 1.5-.67 1.5-1.5 1.5z",
    )
    val Pencil = icon("M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04c.39-.39.39-1.02 0-1.41l-2.34-2.34c-.39-.39-1.02-.39-1.41 0l-1.83 1.83 3.75 3.75 1.83-1.83z")
    val DragHandle = icon("M3 18h18v-2H3v2zm0-5h18v-2H3v2zm0-7v2h18V6H3z")
    val Search = icon("M15.5 14h-.79l-.28-.27C15.41 12.59 16 11.11 16 9.5 16 5.91 13.09 3 9.5 3S3 5.91 3 9.5 5.91 16 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z")
    val GridView = icon("M4 11h5V5H4v6zm0 7h5v-6H4v6zm6 0h5v-6h-5v6zm6 0h5v-6h-5v6zm-6-7h5V5h-5v6zm6-6v6h5V5h-5z")
    // 5-bar rounded soundwave icon for ULT Bass
    val UltBass = icon(
        "M1.5 8.8a1 1 0 0 1 2 0v6.4a1 1 0 0 1 -2 0z" +
            "M6.25 5.4a1 1 0 0 1 2 0v13.2a1 1 0 0 1 -2 0z" +
            "M11 2.4a1 1 0 0 1 2 0v19.2a1 1 0 0 1 -2 0z" +
            "M15.75 5.4a1 1 0 0 1 2 0v13.2a1 1 0 0 1 -2 0z" +
            "M20.5 8.8a1 1 0 0 1 2 0v6.4a1 1 0 0 1 -2 0z",
    )

    private fun icon(path: String): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
            .build()
}
