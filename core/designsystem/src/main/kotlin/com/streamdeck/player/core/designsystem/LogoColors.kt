package com.streamdeck.player.core.designsystem

import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import com.streamdeck.player.core.datastore.LogoShape

/** Logo plate shape chosen in settings, provided by [StreamDeckTheme]. */
val LocalLogoShape = staticCompositionLocalOf { LogoShape.ROUNDED }

/** Deep neutral plate behind white logos that bring no colour of their own. */
internal val LOGO_PLATE_DARK = Color(0xFF1E2230)

/** Near-white plate: the light-mode neutral, and the plate behind dark-ink logos in dark mode. */
internal val LOGO_PLATE_LIGHT = Color(0xFFF6F7F9)

/** How a decoded logo wants its plate. */
internal sealed interface LogoPlate {
    /** Theme neutral: near-white in light mode, an elevated dark surface in dark mode, with a hairline border. */
    data object Neutral : LogoPlate

    /** Dark-ink logo: near-white in both modes so it stays readable on a dark screen. */
    data object Light : LogoPlate

    /** Mostly white / light logo (needs contrast), or a logo with its own opaque background: a solid colour. */
    data class Solid(val color: Color) : LogoPlate
}

/** Plates derived from the logo image, cached per URL so long lists don't sample again on every bind (thread-safe). */
internal object LogoPlateCache {
    private val cache = LruCache<String, LogoPlate>(600)

    fun get(url: String): LogoPlate? = cache.get(url)

    fun put(url: String, plate: LogoPlate) {
        cache.put(url, plate)
    }
}

/**
 * Picks the plate for a decoded logo. Runs off the main thread (pixel sampling + Palette).
 *
 * - Logo with its own opaque background → that background (edge colour), so the plate continues it seamlessly.
 * - Transparent logo that is mostly white / light → a solid, deep brand colour (its own accent darkened), or a deep
 *   neutral when it has no colour; never a washed-out pastel tint.
 * - Transparent logo with dark ink → near-white in both modes.
 * - Anything else → the theme neutral.
 */
internal fun computeLogoPlate(source: Bitmap): LogoPlate {
    val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && source.config == Bitmap.Config.HARDWARE) {
        source.copy(Bitmap.Config.ARGB_8888, false)
    } else {
        source
    }
    val stats = bmp?.takeIf { it.width > 0 && it.height > 0 }?.let { sampleLogo(it) }
    if (bmp == null || stats == null) return LogoPlate.Neutral
    if (stats.coverage > 0.85f) {
        // The logo brings its own background: continue it.
        return LogoPlate.Solid(stats.edge?.let { Color(it) } ?: LOGO_PLATE_DARK)
    }
    val palette = Palette.from(bmp).maximumColorCount(12).clearFilters().generate()
    val accent = palette.vibrantSwatch?.rgb ?: palette.darkVibrantSwatch?.rgb ?: palette.dominantSwatch?.rgb
    return classifyPlate(stats, accent)
}

private fun classifyPlate(s: LogoStats, accent: Int?): LogoPlate = when {
    s.lightShare > 0.55f || (s.meanLum > 0.7 && s.meanSat < 0.25) -> LogoPlate.Solid(brandPlate(accent))
    s.meanLum > 0.62 -> LogoPlate.Solid(brandPlate(accent))
    s.darkShare > 0.5f || s.meanLum < 0.2 -> LogoPlate.Light
    else -> LogoPlate.Neutral
}

/** A deep, saturated version of the logo's accent that white artwork reads well on; a deep neutral without one. */
internal fun brandPlate(accent: Int?): Color {
    if (accent == null) return LOGO_PLATE_DARK
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(accent, hsl)
    if (hsl[1] < 0.3f) return LOGO_PLATE_DARK
    hsl[1] = hsl[1].coerceIn(0.45f, 0.85f)
    hsl[2] = hsl[2].coerceAtMost(0.4f)
    var c = Color(ColorUtils.HSLToColor(hsl))
    // White on it needs at least ~4.5:1.
    while (c.luminance() > 0.18f && hsl[2] > 0.12f) {
        hsl[2] -= 0.04f
        c = Color(ColorUtils.HSLToColor(hsl))
    }
    return c
}

private class LogoStats(
    val coverage: Float,
    val meanLum: Double,
    val meanSat: Double,
    val lightShare: Float,
    val darkShare: Float,
    /** Average colour of the opaque pixels on the border, null when the border is transparent. */
    val edge: Int?,
)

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
        edge = edgeColor(bmp, step),
    )
}

/** Mean colour of the opaque border pixels (the logo's own background colour). */
private fun edgeColor(bmp: Bitmap, step: Int): Int? {
    var r = 0L
    var g = 0L
    var b = 0L
    var n = 0
    fun add(c: Int) {
        if ((c ushr 24) < 0xF0) return
        r += (c shr 16) and 0xFF
        g += (c shr 8) and 0xFF
        b += c and 0xFF
        n++
    }
    for (x in 0 until bmp.width step step) {
        add(bmp.getPixel(x, 0))
        add(bmp.getPixel(x, bmp.height - 1))
    }
    for (y in 0 until bmp.height step step) {
        add(bmp.getPixel(0, y))
        add(bmp.getPixel(bmp.width - 1, y))
    }
    if (n == 0) return null
    return (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
}

// ---------------------------------------------------------------- placeholder

/**
 * Stable two-stop gradient for the no-logo placeholder, seeded from the channel name: a saturated hue, darkened until
 * white initials read well on it (luminance ≤ ~0.2), sliding ~30° towards a deeper second stop.
 */
fun logoPlaceholderGradient(name: String): Pair<Color, Color> {
    val seed = name.trim().lowercase().hashCode()
    val hue = ((seed and 0x7FFFFFFF) % 360).toFloat()
    val sat = 0.52f + ((seed ushr 12) and 0xF) / 100f
    var light = 0.5f
    var start = Color.hsl(hue, sat, light)
    while (start.luminance() > 0.2f && light > 0.2f) {
        light -= 0.03f
        start = Color.hsl(hue, sat, light)
    }
    val endHue = (hue + 32f) % 360f
    val endSat = (sat + 0.08f).coerceAtMost(1f)
    var endLight = (light - 0.12f).coerceAtLeast(0.1f)
    var end = Color.hsl(endHue, endSat, endLight)
    // The second stop is always the deeper one (hues towards yellow read lighter at the same lightness).
    while (end.luminance() > start.luminance() * 0.85f && endLight > 0.1f) {
        endLight = (endLight - 0.03f).coerceAtLeast(0.1f)
        end = Color.hsl(endHue, endSat, endLight)
    }
    return start to end
}

/** Font size (in dp) that fits [label] into a plate of [widthDp] × [heightDp] with some breathing room. */
fun logoInitialsSize(label: String, widthDp: Float, heightDp: Float): Float {
    val ems = label.sumOf { c ->
        when {
            c.code >= 0x2E80 -> 1.0
            c.isUpperCase() || c.isDigit() -> 0.68
            else -> 0.56
        }
    }.toFloat().coerceAtLeast(1f)
    return minOf(heightDp * 0.42f, widthDp * 0.76f / ems)
}
