package com.streamdeck.player.feature.playerui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessLow
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.streamdeck.player.core.designsystem.SdMotion
import kotlin.math.abs

private val PillShape = RoundedCornerShape(50)
private val PillBackground = Color.Black.copy(alpha = 0.62f)
private const val SPEED_LABEL = "2×"

/**
 * YouTube-style visual feedback for the phone gestures: a ripple arc with sweeping chevrons for double-tap seek,
 * a “2× ▶▶” pill while held, level pills for brightness / volume, a scrub pill, a zoom pill and a play/pause flash.
 * [compact] shrinks everything for the 16:9 video of the portrait detail layout.
 */
@Composable
fun BoxScope.GestureFeedbackOverlay(host: GestureFeedbackHost, compact: Boolean = false) {
    // Read here, in the overlay's own scope: a drag updating the level recomposes only this, never the screen.
    GestureFeedbackOverlay(host.current, compact)
}

@Composable
fun BoxScope.GestureFeedbackOverlay(feedback: GestureFeedback?, compact: Boolean = false) {
    SeekRipple(feedback as? GestureFeedback.Seek, compact)
    SpeedPill(feedback is GestureFeedback.Speed, compact)
    LevelPill(feedback, compact)
    ScrubPill(feedback as? GestureFeedback.Scrub, compact)
    ZoomPill(feedback as? GestureFeedback.Zoom, compact)
    PlayPauseFlash(feedback as? GestureFeedback.PlayPause, compact)
}

/** Keeps the last non-null value so an element can finish its exit animation after the feedback is cleared. */
private class Latest<T : Any> {
    var value: T? = null
}

@Composable
private fun <T : Any> rememberLatest(current: T?): T? {
    val holder = remember { Latest<T>() }
    if (current != null) holder.value = current
    return holder.value
}

// ---------------------------------------------------------------- double-tap seek

@Composable
private fun BoxScope.SeekRipple(seek: GestureFeedback.Seek?, compact: Boolean) {
    val pulse = remember { Animatable(1f) }
    // Every stacked tap changes the total and restarts the ripple.
    LaunchedEffect(seek?.totalMs, seek?.side) {
        if (seek != null) {
            pulse.snapTo(0f)
            pulse.animateTo(1f, tween(durationMillis = 520, easing = FastOutSlowInEasing))
        }
    }
    val shown = rememberLatest(seek) ?: return
    val forward = shown.side > 0
    AnimatedVisibility(
        visible = seek != null,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(300)),
        modifier = Modifier
            .align(if (forward) Alignment.CenterEnd else Alignment.CenterStart)
            .fillMaxHeight()
            .fillMaxWidth(SEEK_AREA_FRACTION),
    ) {
        Box(
            Modifier.fillMaxSize().clipToBounds().drawWithCache {
                // Geometry only changes with the size; each frame of the pulse just redraws with the cached path.
                val arc = seekArcGeometry(forward, size.width, size.height)
                onDrawBehind { drawSeekArc(arc, forward, pulse.value) }
            },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Chevrons(forward = forward, count = 3, glyph = if (compact) 18.dp else 24.dp)
                Text(
                    stringResource(R.string.gesture_seek_seconds, abs(shown.totalMs) / 1000),
                    color = Color.White,
                    style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = if (compact) 2.dp else 6.dp),
                )
            }
        }
    }
}

private const val SEEK_AREA_FRACTION = 0.42f

/** Where the arc crosses the vertical centre, as a share of the area width (from the screen edge). */
private const val ARC_REACH = 0.86f

/** The arc's circle, computed once per size. */
private class SeekArc(val center: Offset, val radius: Float, val clip: Path)

/** A large circle centred beyond the screen edge, so only a soft semicircular arc shows. */
private fun seekArcGeometry(forward: Boolean, w: Float, h: Float): SeekArc? {
    if (w <= 0f || h <= 0f) return null
    val reach = w * ARC_REACH
    // Circle through (reach, h/2) that still covers the corners at the edge: cx solves (reach - cx)² = cx² + (0.6h)².
    val fromEdge = (reach * reach - 0.36f * h * h) / (2f * reach)
    val radius = reach - fromEdge
    val cx = if (forward) w - fromEdge else fromEdge
    val center = Offset(cx, h / 2f)
    return SeekArc(center, radius, Path().apply { addOval(Rect(center, radius)) })
}

/** The lightly darkened arc plus a white ripple growing from the edge with [pulse] (0 → 1 after each tap). */
private fun DrawScope.drawSeekArc(arc: SeekArc?, forward: Boolean, pulse: Float) {
    arc ?: return
    drawCircle(Color.Black.copy(alpha = 0.22f), arc.radius, arc.center)
    drawCircle(Color.White.copy(alpha = 0.08f), arc.radius, arc.center)
    clipPath(arc.clip) {
        val edge = Offset(if (forward) size.width else 0f, size.height / 2f)
        drawCircle(Color.White.copy(alpha = 0.22f * (1f - pulse)), arc.radius * (0.25f + 0.95f * pulse), edge)
    }
}

/** Triangles lighting up one after another (▶▶▶ / ◀◀◀), in a loop. */
@Composable
private fun Chevrons(forward: Boolean, count: Int, glyph: Dp, periodMs: Int = 900) {
    val phase: State<Float> = rememberInfiniteTransition(label = "chevrons").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(periodMs, easing = LinearEasing)),
        label = "chevronPhase",
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            val step = if (forward) i else count - 1 - i
            Box(Modifier.width(glyph * 0.62f).height(glyph), contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.requiredSize(glyph).graphicsLayer {
                        alpha = chevronAlpha(phase.value, step, count)
                        scaleX = if (forward) 1f else -1f
                    },
                )
            }
        }
    }
}

/** Brightest right after the sweep reaches chevron [index], fading over the next 1.5 steps. */
internal fun chevronAlpha(phase: Float, index: Int, count: Int): Float {
    val since = ((phase * count - index) % count + count) % count
    return 0.25f + 0.75f * (1f - since / 1.5f).coerceIn(0f, 1f)
}

// ---------------------------------------------------------------- long press 2×

@Composable
private fun BoxScope.SpeedPill(visible: Boolean, compact: Boolean) {
    val description = stringResource(R.string.hint_speed)
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)) + slideInVertically(tween(200)) { -it / 2 },
        exit = fadeOut(tween(220)),
        modifier = Modifier.align(Alignment.TopCenter).padding(top = if (compact) 10.dp else 24.dp),
    ) {
        Row(
            Modifier
                .background(PillBackground, PillShape)
                .padding(horizontal = 14.dp, vertical = if (compact) 4.dp else 6.dp)
                .semantics { contentDescription = description },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(SPEED_LABEL, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
            Box(Modifier.width(4.dp))
            Chevrons(forward = true, count = 2, glyph = if (compact) 14.dp else 16.dp, periodMs = 700)
        }
    }
}

// ---------------------------------------------------------------- brightness / volume

@Composable
private fun BoxScope.LevelPill(feedback: GestureFeedback?, compact: Boolean) {
    val level = feedback?.takeIf { it is GestureFeedback.Brightness || it is GestureFeedback.Volume }
    val shown = rememberLatest(level) ?: return
    val percent = levelPercent(shown)
    // A spring keeps its speed when the finger retargets it every frame; a short tween restarted from zero and stuttered.
    val progress by animateFloatAsState(percent / 100f, SdMotion.effects(), label = "level")
    val description = if (shown is GestureFeedback.Brightness) {
        stringResource(R.string.hint_brightness, percent)
    } else {
        stringResource(R.string.hint_volume, percent)
    }
    AnimatedVisibility(
        visible = level != null,
        enter = fadeIn(tween(120)) + scaleIn(tween(160), initialScale = 0.85f),
        exit = fadeOut(tween(260)),
        modifier = Modifier.align(Alignment.TopCenter).padding(top = if (compact) 10.dp else 24.dp),
    ) {
        Row(
            Modifier
                .background(PillBackground, PillShape)
                .padding(horizontal = 14.dp, vertical = if (compact) 6.dp else 8.dp)
                .semantics { contentDescription = description },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(levelIcon(shown), contentDescription = null, tint = Color.White, modifier = Modifier.size(if (compact) 18.dp else 20.dp))
            ProgressTrack({ progress }, Modifier.padding(horizontal = 10.dp).width(if (compact) 96.dp else 132.dp))
            Text(
                percent.toString(),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 26.dp),
            )
        }
    }
}

private fun levelPercent(f: GestureFeedback): Int = when (f) {
    is GestureFeedback.Brightness -> f.percent
    is GestureFeedback.Volume -> f.percent
    else -> 0
}.coerceIn(0, 100)

private fun levelIcon(f: GestureFeedback): ImageVector {
    val pct = levelPercent(f)
    return if (f is GestureFeedback.Brightness) {
        when {
            pct < 34 -> Icons.Default.BrightnessLow
            pct < 67 -> Icons.Default.BrightnessMedium
            else -> Icons.Default.BrightnessHigh
        }
    } else {
        when {
            pct == 0 -> Icons.AutoMirrored.Filled.VolumeOff
            pct < 50 -> Icons.AutoMirrored.Filled.VolumeDown
            else -> Icons.AutoMirrored.Filled.VolumeUp
        }
    }
}

@Composable
private fun ProgressTrack(progress: () -> Float, modifier: Modifier) {
    Box(
        modifier
            .height(4.dp)
            .clip(PillShape)
            .background(Color.White.copy(alpha = 0.28f))
            .drawBehind { drawRect(Color.White, size = size.copy(width = size.width * progress().coerceIn(0f, 1f))) },
    )
}

// ---------------------------------------------------------------- horizontal seek drag

@Composable
private fun BoxScope.ScrubPill(scrub: GestureFeedback.Scrub?, compact: Boolean) {
    val shown = rememberLatest(scrub) ?: return
    val delta = (if (shown.deltaMs >= 0) "+" else "-") + formatDuration(abs(shown.deltaMs))
    val description = stringResource(R.string.hint_seek, delta)
    AnimatedVisibility(
        visible = scrub != null,
        enter = fadeIn(tween(120)) + scaleIn(tween(160), initialScale = 0.9f),
        exit = fadeOut(tween(260)),
        modifier = Modifier.align(Alignment.Center),
    ) {
        Column(
            Modifier
                .background(PillBackground, RoundedCornerShape(16.dp))
                .padding(horizontal = 18.dp, vertical = if (compact) 8.dp else 12.dp)
                .semantics { contentDescription = description },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (shown.deltaMs >= 0) Icons.Default.FastForward else Icons.Default.FastRewind,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(if (compact) 18.dp else 22.dp),
                )
                Text(
                    delta,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            val position = shown.positionMs
            if (position != null) {
                val duration = shown.durationMs
                Text(
                    if (duration != null) "${formatDuration(position)} / ${formatDuration(duration)}" else formatDuration(position),
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 2.dp),
                )
                if (duration != null && duration > 0) {
                    val progress by animateFloatAsState(position.toFloat() / duration, SdMotion.effects(), label = "scrub")
                    ProgressTrack({ progress }, Modifier.padding(top = 8.dp).width(if (compact) 120.dp else 168.dp))
                }
            }
        }
    }
}

// ---------------------------------------------------------------- pinch zoom

@Composable
private fun BoxScope.ZoomPill(zoom: GestureFeedback.Zoom?, compact: Boolean) {
    val shown = rememberLatest(zoom) ?: return
    AnimatedVisibility(
        visible = zoom != null,
        enter = fadeIn(tween(120)) + scaleIn(spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.6f),
        exit = fadeOut(tween(220)) + scaleOut(tween(220), targetScale = 1.1f),
        modifier = Modifier.align(Alignment.Center),
    ) {
        Row(
            Modifier.background(PillBackground, PillShape).padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (shown.fill) Icons.Default.ZoomOutMap else Icons.Default.AspectRatio,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(if (compact) 18.dp else 22.dp),
            )
            Text(
                stringResource(if (shown.fill) R.string.hint_zoom_fill else R.string.hint_zoom_fit),
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- play / pause

/** Brief centred icon that scales up while fading out, like YouTube's play/pause flash. */
@Composable
private fun BoxScope.PlayPauseFlash(toggle: GestureFeedback.PlayPause?, compact: Boolean) {
    val shown = rememberLatest(toggle) ?: return
    val anim = remember { Animatable(1f) }
    LaunchedEffect(shown.at) {
        anim.snapTo(0f)
        anim.animateTo(1f, tween(durationMillis = 650, easing = FastOutSlowInEasing))
    }
    val box = if (compact) 56.dp else 76.dp
    Box(
        Modifier
            .align(Alignment.Center)
            .size(box)
            .graphicsLayer {
                val v = anim.value
                scaleX = 0.7f + 0.5f * v
                scaleY = 0.7f + 0.5f * v
                alpha = ((1f - v) * 1.4f).coerceIn(0f, 1f)
            }
            .background(Color.Black.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (shown.playing) Icons.Default.PlayArrow else Icons.Default.Pause,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(box * 0.52f),
        )
    }
}
