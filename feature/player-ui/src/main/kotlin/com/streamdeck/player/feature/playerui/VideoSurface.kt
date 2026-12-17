@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.feature.playerui

import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.streamdeck.player.core.datastore.AspectMode
import com.streamdeck.player.core.datastore.SubtitleStyle
import com.streamdeck.player.core.designsystem.SdMotion
import kotlin.math.max

/** Never zoom more than this to cover (an extreme ratio would leave a sliver of picture). */
private const val MAX_COVER_SCALE = 2.5f

/** Video + subtitles with the six aspect modes of spec §4.3. Our own overlay replaces the stock controller. */
@Composable
fun VideoSurface(player: Player?, aspect: AspectMode, style: SubtitleStyle, modifier: Modifier = Modifier) {
    // Seeded from the player, so a new view (rotation, mini window) is sized right in its very first frame.
    var videoSize by remember { mutableStateOf(player?.videoSize ?: VideoSize.UNKNOWN) }
    // The picture of the view that showed the player just before us, kept on top until our surface has a frame.
    var still by remember { mutableStateOf(FrameHandoff.take()) }
    // HDR / Dolby Vision needs a SurfaceView to reach the display in HDR; everything else uses a TextureView.
    var hdr by remember { mutableStateOf(player?.currentTracks?.isHdrVideo() == true) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) { videoSize = size }
            override fun onRenderedFirstFrame() { still = null }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) { hdr = tracks.isHdrVideo() }
        }
        player?.addListener(l)
        hdr = player?.currentTracks?.isHdrVideo() == true
        videoSize = player?.videoSize ?: VideoSize.UNKNOWN
        onDispose { player?.removeListener(l) }
    }
    // Back in the foreground (also after the PiP window is expanded): re-assert the surface of the view on screen.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, player) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) FrameHandoff.rebind()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val sized = when (aspect) {
            AspectMode.RATIO_16_9 -> Modifier.aspectRatio(16f / 9f)
            AspectMode.RATIO_4_3 -> Modifier.aspectRatio(4f / 3f)
            AspectMode.ORIGINAL -> if (videoSize.width > 0 && videoSize.height > 0) {
                with(density) { Modifier.requiredSize(videoSize.width.toDp(), videoSize.height.toDp()) }
            } else {
                Modifier.fillMaxSize()
            }
            else -> Modifier.fillMaxSize()
        }
        // Fit ↔ fill (pinch, or the aspect setting) is a zoom, not a cut: the picture stays fitted and is scaled up to
        // cover the box on a spring, so a pinch visibly grows into the crop and back.
        val boxRatio = if (constraints.maxHeight > 0) constraints.maxWidth.toFloat() / constraints.maxHeight else 0f
        val videoRatio = if (videoSize.height > 0) videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height else 0f
        val coverScale = if (boxRatio > 0f && videoRatio > 0f) max(videoRatio / boxRatio, boxRatio / videoRatio).coerceAtMost(MAX_COVER_SCALE) else 1f
        // Only the user's switch animates; a new video size or box (rotation, zapping) snaps, so nothing drifts.
        val target = if (aspect == AspectMode.FILL) coverScale else 1f
        val zoom = remember { Animatable(target) }
        val lastAspect = remember { arrayOf(aspect) }
        LaunchedEffect(aspect, target) {
            if (aspect != lastAspect[0]) {
                lastAspect[0] = aspect
                zoom.animateTo(target, SdMotion.spatial())
            } else {
                zoom.snapTo(target)
            }
        }
        val zoomed = sized.graphicsLayer {
            scaleX = zoom.value
            scaleY = zoom.value
        }
        androidx.compose.runtime.key(hdr) {
        AndroidView(
            factory = { c ->
                val layout = if (hdr) R.layout.sd_player_view_hdr else R.layout.sd_player_view
                (android.view.LayoutInflater.from(c).inflate(layout, null, false) as PlayerView).apply {
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    // Keep the last frame while the next channel / mirror loads instead of flashing to black.
                    setKeepContentOnPlayerReset(true)
                    isFocusable = false
                }
            },
            update = { v ->
                // Only a view that newly takes the player becomes the current one; a recomposing older view
                // (the mini window lingering as the handoff) must not claim it back.
                if (v.player !== player) {
                    v.player = player
                    if (player != null) FrameHandoff.attached(v)
                }
                v.resizeMode = when (aspect) {
                    AspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    AspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                }
                v.subtitleView?.apply {
                    setStyle(
                        CaptionStyleCompat(
                            style.textColor, style.backgroundColor, android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null,
                        ),
                    )
                    setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * style.scale)
                }
            },
            // Releasing an old view must never leave the one on screen without its surface.
            onRelease = { FrameHandoff.detached(it); it.player = null; FrameHandoff.rebind() },
            modifier = zoomed,
        )
        }
        still?.let { b ->
            Image(b.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = zoomed)
        }
    }
}

/** The selected video track is HDR (PQ / HLG) or Dolby Vision. */
private fun androidx.media3.common.Tracks.isHdrVideo(): Boolean = groups.any { g ->
    g.type == androidx.media3.common.C.TRACK_TYPE_VIDEO && (0 until g.length).any { i ->
        g.isTrackSelected(i) && g.getTrackFormat(i).let { f ->
            f.sampleMimeType == androidx.media3.common.MimeTypes.VIDEO_DOLBY_VISION ||
                f.codecs?.startsWith("dvh") == true || f.codecs?.startsWith("dva") == true ||
                f.colorInfo?.colorTransfer == androidx.media3.common.C.COLOR_TRANSFER_ST2084 ||
                f.colorInfo?.colorTransfer == androidx.media3.common.C.COLOR_TRANSFER_HLG
        }
    }
}
