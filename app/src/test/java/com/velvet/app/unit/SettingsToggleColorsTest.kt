package com.velvet.app.unit

import androidx.compose.ui.graphics.Color
import com.velvet.app.ui.SettingsToggleColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsToggleColorsTest {

    @Test
    fun lightSurfaceIsDetectedFromLuminance() {
        assertTrue(SettingsToggleColors.isLight(Color(0xFFFAF6EE)))
        assertTrue(!SettingsToggleColors.isLight(Color(0xFF141416)))
    }

    @Test
    fun lightOffUsesVisibleThumbOnFilledTrackWithThemeTokens() {
        val lightSurface = Color(0xFFFAF6EE)
        val trackFill = Color(0xFFEFE7DA)
        val outline = Color(0xFFC8BCAE)
        val thumb = Color.White
        val dot = Color(0xFF686056)
        val accent = Color(0xFF9333EA)

        val toggle = SettingsToggleColors.colors(
            accent = accent,
            onAccent = Color.White,
            surface = lightSurface,
            lightUncheckedTrack = trackFill,
            lightUncheckedBorder = outline,
            lightUncheckedThumb = thumb,
            lightUncheckedDot = dot,
        )

        assertEquals("solid accent track", accent, toggle.checkedTrack)
        assertEquals("plain white checked thumb", Color.White, toggle.checkedThumb)
        assertEquals("no checked border", Color.Transparent, toggle.checkedBorder)
        assertEquals("filled unchecked track", trackFill, toggle.uncheckedTrack)
        assertEquals("gray outline token", outline, toggle.uncheckedBorder)
        assertEquals("visible white unchecked thumb", thumb, toggle.uncheckedThumb)
        assertEquals("medium gray dot", dot, toggle.uncheckedDot)
        assertNotEquals("thumb must differ from track", toggle.uncheckedTrack, toggle.uncheckedThumb)
    }

    @Test
    fun darkModeKeepsTheExactExistingValues() {
        val darkSurface = Color(0xFF141416)
        val accent = Color(0xFFB066FE)
        val onAccent = Color(0xFF101010)

        val toggle = SettingsToggleColors.colors(
            accent = accent,
            onAccent = onAccent,
            surface = darkSurface,
            lightUncheckedTrack = Color(0xFFEFE7DA),
            lightUncheckedBorder = Color(0xFFC8BCAE),
            lightUncheckedThumb = Color.White,
            lightUncheckedDot = Color(0xFF686056),
        )

        assertEquals(accent, toggle.checkedTrack)
        assertEquals(onAccent, toggle.checkedThumb)
        assertEquals(accent, toggle.checkedBorder)
        assertEquals(Color(0xFF232328), toggle.uncheckedTrack)
        assertEquals(Color(0xFF45454F), toggle.uncheckedBorder)
        assertEquals(Color(0xFFE2E2E8), toggle.uncheckedThumb)
        assertEquals(Color(0xFF6E6E7A), toggle.uncheckedDot)
        assertEquals(Color(0xFF71717A), toggle.uncheckedIcon)
    }
}
