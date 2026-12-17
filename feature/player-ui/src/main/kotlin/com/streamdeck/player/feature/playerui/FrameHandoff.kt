package com.streamdeck.player.feature.playerui

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.media3.ui.PlayerView
import java.lang.ref.WeakReference

/**
 * Carries the current video picture across a surface change (player ↔ mini window, portrait ↔ full screen).
 *
 * Only one SurfaceView can show the player. When a new video view takes over, the old one goes black at once and the
 * new one stays black until the decoder draws its next frame — which, while paused, never happens. That was the
 * flash on every switch. Before switching we copy the picture off the current surface (PixelCopy, a few ms), and the
 * next video view shows that still on top until its own first frame is drawn.
 */
internal object FrameHandoff {
    private var current: WeakReference<PlayerView>? = null
    private var still: Bitmap? = null
    private var stamp = 0L

    /** Called by a video view when it becomes the one showing the player. */
    fun attached(view: PlayerView) {
        if (current?.get() === view) return
        current = WeakReference(view)
        val l = onNextAttach ?: return
        onNextAttach = null
        // One frame later the new view has its surface (or its still on top) on screen.
        view.post { view.postOnAnimation { l() } }
    }

    /** The shared video view reached the player page: run the pending [onNextAttach]. */
    fun fireAttach() {
        val l = onNextAttach ?: return
        onNextAttach = null
        val v = current?.get()
        if (v != null) v.post { v.postOnAnimation { l() } } else l()
    }

    /** Run once when a different video view takes the player over (the growing mini window waits for this). */
    var onNextAttach: (() -> Unit)? = null

    fun detached(view: PlayerView) { if (current?.get() === view) current = null }

    /** True when [view] is the video view that should be showing the player. */
    fun isCurrent(view: PlayerView): Boolean = current?.get() === view

    /**
     * Points the player at the current view's surface again. After leaving system PiP some devices hand the
     * SurfaceView a fresh surface without the player picking it up: sound plays on, the picture stays black.
     */
    fun rebind() {
        val v = current?.get() ?: return
        val p = v.player ?: return
        when (val sv = v.videoSurfaceView) {
            is android.view.TextureView -> if (sv.isAvailable) p.setVideoTextureView(sv)
            is SurfaceView -> if (sv.holder.surface?.isValid == true) p.setVideoSurfaceView(sv)
        }
    }

    /** Copies the visible picture, then runs [then] (always, also when nothing could be copied). */
    fun capture(then: () -> Unit) {
        (current?.get()?.videoSurfaceView as? android.view.TextureView)?.let { tv ->
            still = if (tv.isAvailable) runCatching { tv.bitmap }.getOrNull() else null
            stamp = SystemClock.uptimeMillis()
            then()
            return
        }
        val sv = current?.get()?.videoSurfaceView as? SurfaceView
        if (android.os.Build.VERSION.SDK_INT < 24 || sv == null || sv.width <= 0 || sv.height <= 0 || !sv.holder.surface.isValid) {
            still = null
            then()
            return
        }
        val bmp = runCatching { Bitmap.createBitmap(sv.width, sv.height, Bitmap.Config.ARGB_8888) }.getOrNull()
        if (bmp == null) { still = null; then(); return }
        if (android.os.Build.VERSION.SDK_INT >= 24) runCatching {
            PixelCopy.request(sv, bmp, { result ->
                still = if (result == PixelCopy.SUCCESS) bmp else null
                stamp = SystemClock.uptimeMillis()
                then()
            }, Handler(Looper.getMainLooper()))
        }.onFailure { still = null; then() }
    }

    /** The picture just copied, without handing it over. */
    fun peek(): Bitmap? = still?.takeIf { SystemClock.uptimeMillis() - stamp < MAX_AGE_MS }

    /** The picture copied just before this switch, handed to the first video view that asks (once). */
    fun take(): Bitmap? {
        val b = still?.takeIf { SystemClock.uptimeMillis() - stamp < MAX_AGE_MS }
        still = null
        return b
    }

    private const val MAX_AGE_MS = 2_000L
}
