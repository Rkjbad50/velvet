package com.velvet.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * Theme-aware switch colours.
 *
 * Light mode follows the dark theme's structure: a solid accent track, a plain light thumb and
 * no check mark. Dark-mode values are kept exactly as they were before the light-mode fix.
 */
object SettingsToggleColors {

    data class SwitchColors(
        val checkedTrack: Color,
        val checkedThumb: Color,
        val checkedBorder: Color,
        val uncheckedTrack: Color,
        val uncheckedBorder: Color,
        val uncheckedThumb: Color,
        val uncheckedDot: Color,
        val uncheckedIcon: Color,
    )

    fun isLight(surface: Color): Boolean = surface.luminance() >= 0.5f

    fun colors(
        accent: Color,
        onAccent: Color,
        surface: Color,
        lightUncheckedTrack: Color,
        lightUncheckedBorder: Color,
        lightUncheckedThumb: Color,
        lightUncheckedDot: Color,
    ): SwitchColors =
        if (isLight(surface)) {
            SwitchColors(
                checkedTrack = accent,
                checkedThumb = Color.White,
                checkedBorder = Color.Transparent,
                uncheckedTrack = lightUncheckedTrack,
                uncheckedBorder = lightUncheckedBorder,
                uncheckedThumb = lightUncheckedThumb,
                uncheckedDot = lightUncheckedDot,
                uncheckedIcon = lightUncheckedDot,
            )
        } else {
            SwitchColors(
                checkedTrack = accent,
                checkedThumb = onAccent,
                checkedBorder = accent,
                uncheckedTrack = Color(0xFF232328),
                uncheckedBorder = Color(0xFF45454F),
                uncheckedThumb = Color(0xFFE2E2E8),
                uncheckedDot = Color(0xFF6E6E7A),
                uncheckedIcon = Color(0xFF71717A),
            )
        }
}
