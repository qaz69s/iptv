package com.streamdeck.player.core.designsystem

import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import com.streamdeck.player.core.datastore.LogoShape

/** Logo plate shape chosen in settings, provided by [StreamDeckTheme]. */
val LocalLogoShape = staticCompositionLocalOf { LogoShape.ROUNDED }

/** Plate behind white / light logos on a transparent background. */
internal val LOGO_PLATE_DARK = Color(0xFF1E2230)

/** Plate behind dark logos on a transparent background. */
internal val LOGO_PLATE_LIGHT = Color(0xFFF2F3F5)

/**
 * Plate colours derived from the logo image, cached per URL so long lists don't run Palette again on every bind.
 * Values are ARGB ints; thread-safe ([LruCache] is synchronised).
 */
internal object LogoColorCache {
    private val cache = LruCache<String, Int>(600)

    fun get(url: String): Color? = cache.get(url)?.let { Color(it) }

    fun put(url: String, color: Color) {
        cache.put(url, color.toArgb())
    }
}

/**
 * Picks a plate colour for a decoded logo. Runs off the main thread (pixel sampling + Palette).
 *
 * - Logo with its own opaque background → the dominant colour, so the plate continues the logo seamlessly.
 * - Transparent logo with white / light content → dark neutral plate.
 * - Transparent logo with dark content → light neutral plate.
 * - Transparent, colourful logo → a very light tint of its vibrant colour (keeps contrast, still feels “branded”).
 */
internal fun computeLogoPlate(source: Bitmap): Color {
    val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && source.config == Bitmap.Config.HARDWARE) {
        source.copy(Bitmap.Config.ARGB_8888, false) ?: return LOGO_PLATE_DARK
    } else {
        source
    }
    val w = bmp.width
    val h = bmp.height
    if (w <= 0 || h <= 0) return LOGO_PLATE_DARK

    // Sample a coarse grid (≤ 32×32) for coverage and brightness of the visible pixels.
    val step = maxOf(1, maxOf(w, h) / 32)
    var total = 0
    var opaque = 0
    var lumSum = 0.0
    var light = 0
    var dark = 0
    var satSum = 0.0
    val hsl = FloatArray(3)
    var y = 0
    while (y < h) {
        var x = 0
        while (x < w) {
            val c = bmp.getPixel(x, y)
            total++
            if ((c ushr 24) >= 0x80) {
                opaque++
                val lum = ColorUtils.calculateLuminance(c)
                lumSum += lum
                if (lum > 0.8) light++
                if (lum < 0.12) dark++
                ColorUtils.colorToHSL(c, hsl)
                satSum += hsl[1]
            }
            x += step
        }
        y += step
    }
    if (opaque == 0) return LOGO_PLATE_DARK

    val coverage = opaque.toFloat() / total
    val meanLum = lumSum / opaque
    val meanSat = satSum / opaque
    val palette = Palette.from(bmp).maximumColorCount(12).clearFilters().generate()

    // The logo brings its own background: continue it.
    if (coverage > 0.85f) {
        val dominant = palette.dominantSwatch?.rgb ?: return LOGO_PLATE_DARK
        return Color(dominant)
    }

    val lightShare = light.toFloat() / opaque
    val darkShare = dark.toFloat() / opaque
    return when {
        lightShare > 0.55f || (meanLum > 0.7 && meanSat < 0.25) -> LOGO_PLATE_DARK
        darkShare > 0.55f || (meanLum < 0.2 && meanSat < 0.35) -> LOGO_PLATE_LIGHT
        else -> {
            val accent = palette.vibrantSwatch?.rgb ?: palette.dominantSwatch?.rgb
            if (accent == null) {
                if (meanLum > 0.5) LOGO_PLATE_DARK else LOGO_PLATE_LIGHT
            } else if (meanLum > 0.6) {
                // light-ish colourful logo: deep tint keeps it readable
                Color(ColorUtils.blendARGB(accent, 0xFF1E2230.toInt(), 0.82f))
            } else {
                Color(ColorUtils.blendARGB(accent, 0xFFF2F3F5.toInt(), 0.88f))
            }
        }
    }
}
