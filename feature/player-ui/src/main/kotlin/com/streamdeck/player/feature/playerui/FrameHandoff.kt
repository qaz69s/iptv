package com.streamdeck.player.feature.playerui

import android.view.SurfaceView
import androidx.media3.ui.PlayerView
import java.lang.ref.WeakReference

/**
 * Bookkeeping around the video view. On the phone there is a single view (see [VideoStage]) that never changes parent,
 * so nothing has to be carried across a surface change any more; what is left:
 * - [onNextAttach] / [fireAttach]: the mini window growing back into the player waits until the page's slot has the
 *   video before it lets go;
 * - [rebind]: after leaving system PiP some devices hand the SurfaceView a fresh surface without the player picking
 *   it up (sound plays on, picture stays black), so the surface is re-asserted on resume.
 */
internal object FrameHandoff {
    private var current: WeakReference<PlayerView>? = null

    /** Called by a video view showing the player. */
    fun attached(view: PlayerView) {
        if (current?.get() === view) return
        current = WeakReference(view)
    }

    fun detached(view: PlayerView) { if (current?.get() === view) current = null }

    /** Run once when the player page's slot has taken the video over (the growing mini window waits for this). */
    var onNextAttach: (() -> Unit)? = null

    /** The player page now shows the video: run the pending [onNextAttach]. */
    fun fireAttach() {
        val l = onNextAttach ?: return
        onNextAttach = null
        l()
    }

    /** The SurfaceView of the current video view. */
    fun currentSurface(): SurfaceView? = current?.get()?.videoSurfaceView as? SurfaceView

    /** Points the player at the current view's surface again. */
    fun rebind() {
        val v = current?.get() ?: return
        val p = v.player ?: return
        val sv = v.videoSurfaceView as? SurfaceView ?: return
        if (sv.holder.surface?.isValid == true) p.setVideoSurfaceView(sv)
    }
}
