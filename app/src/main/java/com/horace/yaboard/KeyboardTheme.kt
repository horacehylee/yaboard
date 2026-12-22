package com.horace.yaboard

import android.content.SharedPreferences
import kotlin.math.roundToInt

// The eight paint roles KeyboardView and its floating sheets use. All values
// are opaque ARGB ints; settings previews and the keyboard itself read the
// same object, so a theme change can never desync them.
data class KeyboardTheme(
    val bg: Int,
    val toolbarBg: Int,
    val pill: Int,
    val pressed: Int,
    val accent: Int,
    val onAccent: Int,
    val text: Int,
    val hint: Int,
    val accentText: Int,
)

// Theme catalog and resolution. Predefined ids: "system" (follows the
// system's dark mode), "light", "dark", the "color_" entries, and "custom"
// (a base skeleton plus a user-picked accent, stored in prefs).
object KeyboardThemes {
    const val DEFAULT_ID = "system"
    val DEFAULT_ACCENT = 0xFF6D96F0.toInt()

    val presets = listOf(
        "system" to "System",
        "light" to "Light",
        "dark" to "Dark",
    )

    data class ColorDef(val id: String, val label: String, val hex: Int)

    val colors = listOf(
        ColorDef("color_slate", "Slate", 0xFF41474D.toInt()),
        ColorDef("color_red", "Red", 0xFFC5221F.toInt()),
        ColorDef("color_orange", "Orange", 0xFFE8710A.toInt()),
        ColorDef("color_yellow", "Yellow", 0xFFF9AB00.toInt()),
        ColorDef("color_green", "Green", 0xFF34A853.toInt()),
        ColorDef("color_teal", "Teal", 0xFF00897B.toInt()),
        ColorDef("color_cyan", "Cyan", 0xFF80DEEA.toInt()),
        ColorDef("color_blue", "Blue", 0xFF1A73E8.toInt()),
        ColorDef("color_indigo", "Indigo", 0xFF5C6BC0.toInt()),
        ColorDef("color_purple", "Purple", 0xFF8E24AA.toInt()),
        ColorDef("color_magenta", "Magenta", 0xFFAD1457.toInt()),
        ColorDef("color_pink", "Pink", 0xFFF48FB1.toInt()),
    )

    // Curated accents for the custom theme dialog; no free-form color wheel.
    val customSwatches = listOf(
        DEFAULT_ACCENT,
        0xFF1A73E8.toInt(), 0xFFC5221F.toInt(), 0xFFE8710A.toInt(),
        0xFFF9AB00.toInt(), 0xFF34A853.toInt(), 0xFF00897B.toInt(),
        0xFF80DEEA.toInt(), 0xFF5C6BC0.toInt(), 0xFF8E24AA.toInt(),
        0xFFAD1457.toInt(), 0xFFF48FB1.toInt(), 0xFF202124.toInt(),
        0xFF5F6368.toInt(), 0xFF8D6E63.toInt(), 0xFFFFFFFF.toInt(),
    )

    fun resolve(prefs: SharedPreferences, isNight: Boolean): KeyboardTheme {
        val id = prefs.getString("theme_id", DEFAULT_ID)
        if (id == "custom") {
            val night = (prefs.getString("custom_base", "dark") ?: "dark") != "light"
            return skeleton(night, prefs.getInt("custom_accent", DEFAULT_ACCENT))
        }
        return palette(id, isNight)
    }

    fun palette(id: String?, isNight: Boolean): KeyboardTheme = when (id) {
        null, "", "system" -> skeleton(isNight, DEFAULT_ACCENT)
        "light" -> skeleton(false, DEFAULT_ACCENT)
        "dark" -> skeleton(true, DEFAULT_ACCENT)
        else -> colors.firstOrNull { it.id == id }?.let { colored(it.hex) } ?: skeleton(isNight, DEFAULT_ACCENT)
    }

    fun label(id: String?): String = when (id) {
        null, "", "system" -> "System"
        "light" -> "Light"
        "dark" -> "Dark"
        "custom" -> "Custom"
        else -> colors.firstOrNull { it.id == id }?.label ?: "System"
    }

    // Light or dark keyboard with a fixed accent; the custom theme resolves
    // here too, which keeps "custom" and the presets mechanically identical.
    // The dark palette is the app's shipped default look; the toolbar band
    // is a darker strip, matched to Gboard's toolbar/key contrast.
    fun skeleton(night: Boolean, accent: Int): KeyboardTheme = if (night) KeyboardTheme(
        bg = 0xFF373A3F.toInt(),
        toolbarBg = 0xFF292E32.toInt(),
        pill = 0xFF575A5F.toInt(),
        pressed = 0xFF5F6366.toInt(),
        accent = accent,
        onAccent = if (luminance(accent) > 0.8f) 0xFF0B0E11.toInt() else 0xFFFFFFFF.toInt(),
        text = 0xFFFFFFFF.toInt(),
        hint = 0xFFB0B1B3.toInt(),
        accentText = lighten(accent, 0.25f),
    ) else KeyboardTheme(
        bg = 0xFFF1F3F4.toInt(),
        toolbarBg = 0xFFE8EAED.toInt(),
        pill = 0xFFFFFFFF.toInt(),
        pressed = 0xFFDADCE0.toInt(),
        accent = accent,
        onAccent = onAccentFor(accent),
        text = 0xFF202124.toInt(),
        hint = 0xFF5F6368.toInt(),
        accentText = darken(accent, 0.1f),
    )

    // Monochrome keyboard tinted by one base color, Gboard "colors" style.
    fun colored(hex: Int): KeyboardTheme = if (luminance(hex) > 0.55f) KeyboardTheme(
        bg = hex,
        toolbarBg = hex,
        pill = lighten(hex, 0.5f),
        pressed = lighten(hex, 0.3f),
        accent = darken(hex, 0.3f),
        onAccent = 0xFFFFFFFF.toInt(),
        text = darken(hex, 0.65f),
        hint = darken(hex, 0.4f),
        accentText = darken(hex, 0.55f),
    ) else KeyboardTheme(
        bg = hex,
        toolbarBg = hex,
        pill = lighten(hex, 0.14f),
        pressed = lighten(hex, 0.3f),
        accent = darken(hex, 0.25f),
        onAccent = 0xFFFFFFFF.toInt(),
        text = 0xFFFFFFFF.toInt(),
        hint = lighten(hex, 0.45f),
        accentText = lighten(hex, 0.6f),
    )

    // Icon/text color for anything drawn on top of an accent fill.
    fun onAccentFor(accent: Int): Int =
        if (luminance(accent) > 0.55f) 0xFF0B0E11.toInt() else 0xFFFFFFFF.toInt()

    fun luminance(color: Int): Float {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
    }

    fun lighten(color: Int, t: Float): Int = mix(color, 0xFFFFFF, t)
    fun darken(color: Int, t: Float): Int = mix(color, 0x000000, t)

    fun mix(a: Int, b: Int, t: Float): Int {
        fun channel(sa: Int, sb: Int): Int = (sa + ((sb - sa) * t)).roundToInt()
        val r = channel((a shr 16) and 0xFF, (b shr 16) and 0xFF)
        val g = channel((a shr 8) and 0xFF, (b shr 8) and 0xFF)
        val b = channel(a and 0xFF, b and 0xFF)
        return 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
    }
}
