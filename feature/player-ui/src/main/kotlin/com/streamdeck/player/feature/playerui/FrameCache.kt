package com.streamdeck.player.feature.playerui

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.PixelCopy
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import com.streamdeck.player.core.player.StartupClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A small still of each recently watched channel, taken from the video surface as the user leaves it (and once it has
 * played a while). Switching back to a channel shows its still at once, softly dimmed, and the live picture fades in
 * over it on its first frame: the switch feels instant even while the stream is still starting.
 */
internal object FrameCache {
    private const val MAX_FRAMES = 24
    private const val WIDTH_PX = 320

    private val frames = LruCache<String, Bitmap>(MAX_FRAMES)
    private val main = Handler(Looper.getMainLooper())
    private val _starting = MutableStateFlow<Bitmap?>(null)

    /** The still of the channel now starting, if one was taken earlier. */
    val starting: StateFlow<Bitmap?> = _starting.asStateFlow()

    /** [key]'s stream is starting: offer its last still (or none; null for a stream that is not a live channel). */
    fun starting(key: String?) {
        _starting.value = key?.let { frames.get(it) }
    }

    /** Copies what the video surface shows now as [key]'s still. Silently does nothing when it can't (DRM, no surface). */
    fun capture(key: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val sv = FrameHandoff.currentSurface() ?: return
        val w = sv.width
        val h = sv.height
        if (w <= 0 || h <= 0 || !sv.holder.surface.isValid) return
        val height = (h.toLong() * WIDTH_PX / w).toInt().coerceAtLeast(1)
        val bmp = runCatching { Bitmap.createBitmap(WIDTH_PX, height, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return
        runCatching {
            PixelCopy.request(sv, bmp, { result -> if (result == PixelCopy.SUCCESS && !bmp.isDark()) frames.put(key, bmp) }, main)
        }
    }

    /** A frame that is (nearly) all black: the surface had no picture yet; not worth keeping. */
    private fun Bitmap.isDark(): Boolean {
        val step = (width / 8).coerceAtLeast(1)
        var bright = 0
        for (x in 0 until width step step) {
            for (y in 0 until height step (height / 6).coerceAtLeast(1)) {
                val c = getPixel(x, y)
                if (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF) > DARK_SUM) bright++
            }
        }
        return bright < 3
    }

    private const val DARK_SUM = 60
}

/**
 * While a new channel loads: its last still when there is one (lightly dimmed), else the previous channel's last frame
 * dimmed so it does not look like a frozen picture. Both fade away as the first live frame arrives.
 */
@Composable
internal fun BoxScope.ZapFrameOverlay() {
    val awaiting by StartupClock.awaitingFrame.collectAsState()
    val still by FrameCache.starting.collectAsState()
    val shot = still
    val stillAlpha by animateFloatAsState(if (awaiting && shot != null) 1f else 0f, tween(STILL_FADE_MS), label = "zapStill")
    val dim by animateFloatAsState(
        when {
            !awaiting -> 0f
            shot != null -> STILL_DIM
            else -> OLD_FRAME_DIM
        },
        label = "zapDim",
    )
    if (shot != null && stillAlpha > 0f) {
        Image(shot.asImageBitmap(), null, Modifier.matchParentSize().graphicsLayer { alpha = stillAlpha }, contentScale = ContentScale.Fit)
    }
    if (dim > 0f) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = dim)))
}

private const val STILL_FADE_MS = 280
private const val STILL_DIM = 0.25f
private const val OLD_FRAME_DIM = 0.7f
