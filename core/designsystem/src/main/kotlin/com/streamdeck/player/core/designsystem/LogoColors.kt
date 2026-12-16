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
        source.copy(Bitmap.Config.ARGB_8888, false)
    } else {
        source
    }
    val stats = bmp?.takeIf { it.width > 0 && it.height > 0 }?.let { sampleLogo(it) }
    if (bmp == null || stats == null) return LOGO_PLATE_DARK
    val palette = Palette.from(bmp).maximumColorCount(12).clearFilters().generate()
    return if (stats.coverage > 0.85f) {
        // The logo brings its own background: continue it.
        palette.dominantSwatch?.rgb?.let { Color(it) } ?: LOGO_PLATE_DARK
    } else {
        plateForTransparent(stats, palette.vibrantSwatch?.rgb ?: palette.dominantSwatch?.rgb)
    }
}

private class LogoStats(val coverage: Float, val meanLum: Double, val meanSat: Double, val lightShare: Float, val darkShare: Float)

/** Samples a coarse grid (≤ 32×32) for coverage and brightness of the visible pixels; null when fully transparent. */
private fun sampleLogo(bmp: Bitmap): LogoStats? {
    val w = bmp.width
    val h = bmp.height
    val step = maxOf(1, maxOf(w, h) / 32)
    var total = 0
    var opaque = 0
    var lumSum = 0.0
    var light = 0
    var dark = 0
    var satSum = 0.0
    val hsl = FloatArray(3)
    for (y in 0 until h step step) {
        for (x in 0 until w step step) {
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
        }
    }
    if (opaque == 0) return null
    return LogoStats(
        coverage = opaque.toFloat() / total,
        meanLum = lumSum / opaque,
        meanSat = satSum / opaque,
        lightShare = light.toFloat() / opaque,
        darkShare = dark.toFloat() / opaque,
    )
}

private fun plateForTransparent(s: LogoStats, accent: Int?): Color = when {
    s.lightShare > 0.55f || (s.meanLum > 0.7 && s.meanSat < 0.25) -> LOGO_PLATE_DARK
    s.darkShare > 0.55f || (s.meanLum < 0.2 && s.meanSat < 0.35) -> LOGO_PLATE_LIGHT
    accent == null -> if (s.meanLum > 0.5) LOGO_PLATE_DARK else LOGO_PLATE_LIGHT
    // light-ish colourful logo: a deep tint keeps it readable
    s.meanLum > 0.6 -> Color(ColorUtils.blendARGB(accent, 0xFF1E2230.toInt(), 0.82f))
    else -> Color(ColorUtils.blendARGB(accent, 0xFFF2F3F5.toInt(), 0.88f))
}
