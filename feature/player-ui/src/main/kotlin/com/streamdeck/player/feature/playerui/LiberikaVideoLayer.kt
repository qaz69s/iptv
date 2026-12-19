package com.streamdeck.player.feature.playerui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.streamdeck.player.core.player.LiberikaEngine

/**
 * The picture of the liberika engine: its own SurfaceView, shown over ExoPlayer's view only while liberika plays.
 * Media-overlay z-order puts it above ExoPlayer's surface and still below the app's controls.
 */
@Composable
fun LiberikaVideoLayer(modifier: Modifier = Modifier) {
    val active by LiberikaEngine.active.collectAsState()
    if (!active) return
    AndroidView(
        factory = { c ->
            SurfaceView(c).apply {
                setZOrderMediaOverlay(true)
                isFocusable = false
                isClickable = false
                holder.addCallback(object : SurfaceHolder.Callback {
                    // Attached once the size is known (surfaceChanged always follows creation).
                    override fun surfaceCreated(holder: SurfaceHolder) = Unit

                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                        LiberikaEngine.attachSurface(holder.surface, w, h)
                    }

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        LiberikaEngine.detachSurface(holder.surface)
                    }
                })
            }
        },
        modifier = modifier,
    )
}
