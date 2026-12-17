package com.streamdeck.player.feature.playerui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.streamdeck.player.core.designsystem.FocusSurface
import com.streamdeck.player.core.designsystem.SdMotion

/**
 * The player's visual language, in one place, so the portrait page, the landscape overlay, the gesture pills and the
 * mini window all look like one product:
 * - on the picture everything is white on smoky glass ([Chrome.Glass] + a [Chrome.Hairline] edge), never a theme colour
 *   that fights the video;
 * - scrims are eased gradients ([TopScrim] / [BottomScrim]) — several stops so there is no visible band edge;
 * - one icon button ([ChromeIconButton], 48 dp touch / 24 dp glyph) and one centre cluster ([CenterPlayControls]);
 * - controls come and go with [chromeEnterTop] / [chromeExitTop] (and the bottom pair): a short fade with a few dp of
 *   travel towards their edge, entering slower than they leave.
 */
internal object Chrome {
    val Glass = Color.Black.copy(alpha = 0.42f)
    val GlassStrong = Color.Black.copy(alpha = 0.62f)
    val Hairline = Color.White.copy(alpha = 0.12f)
    val OnGlass = Color.White
    val OnGlassMuted = Color.White.copy(alpha = 0.72f)
    val Pill = RoundedCornerShape(50)
    val Card = RoundedCornerShape(16.dp)
    val IconBox = 48.dp
    val IconGlyph = 24.dp
    val Travel = 12.dp
}

/** Top scrim: dark at the edge, gone by ~70 % of its height, eased (no band). */
internal val TopScrim = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.66f),
    0.35f to Color.Black.copy(alpha = 0.38f),
    0.7f to Color.Black.copy(alpha = 0.08f),
    1f to Color.Transparent,
)

/** Bottom scrim, the mirror of [TopScrim], a little stronger for the time bar and text. */
internal val BottomScrim = Brush.verticalGradient(
    0f to Color.Transparent,
    0.3f to Color.Black.copy(alpha = 0.1f),
    0.65f to Color.Black.copy(alpha = 0.45f),
    1f to Color.Black.copy(alpha = 0.78f),
)

/** Whole-picture scrim of the portrait controls: top and bottom darkened for the icons, the middle left clear. */
internal val PictureScrim = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.55f),
    0.3f to Color.Black.copy(alpha = 0.18f),
    0.5f to Color.Black.copy(alpha = 0.12f),
    0.7f to Color.Black.copy(alpha = 0.18f),
    1f to Color.Black.copy(alpha = 0.6f),
)

internal fun chromeEnterTop(): EnterTransition =
    fadeIn(SdMotion.enter(SdMotion.SHORT_MS + 60)) + slideInVertically(SdMotion.enter()) { -it / 6 }

internal fun chromeExitTop(): ExitTransition =
    fadeOut(SdMotion.exit()) + slideOutVertically(SdMotion.exit()) { -it / 8 }

internal fun chromeEnterBottom(): EnterTransition =
    fadeIn(SdMotion.enter(SdMotion.SHORT_MS + 60)) + slideInVertically(SdMotion.enter()) { it / 6 }

internal fun chromeExitBottom(): ExitTransition =
    fadeOut(SdMotion.exit()) + slideOutVertically(SdMotion.exit()) { it / 8 }

internal fun chromeEnterCenter(): EnterTransition =
    fadeIn(SdMotion.enter(SdMotion.SHORT_MS + 60)) + scaleIn(SdMotion.spatialSnappy(), initialScale = 0.86f)

internal fun chromeExitCenter(): ExitTransition = fadeOut(SdMotion.exit()) + scaleOut(SdMotion.exit(), targetScale = 0.92f)

/** Glass pill background with a hairline edge, the base of every pill and chip on the picture. */
internal fun Modifier.glass(shape: androidx.compose.ui.graphics.Shape = Chrome.Pill, strong: Boolean = false): Modifier =
    this.background(if (strong) Chrome.GlassStrong else Chrome.Glass, shape).border(1.dp, Chrome.Hairline, shape)

/** The one icon button on the picture: 48 dp touch target, 24 dp white glyph, press dip and focus ring from [FocusSurface]. */
@Composable
internal fun ChromeIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glyph: Dp = Chrome.IconGlyph,
    tint: Color = Chrome.OnGlass,
) {
    FocusSurface(onClick = onClick, modifier = modifier.size(Chrome.IconBox), shape = CircleShape, container = Color.Transparent, contentDescription = label) {
        Icon(icon, null, tint = tint, modifier = Modifier.align(Alignment.Center).size(glyph))
    }
}

/**
 * Centre of the picture: a large play / pause with 回看 on its left (and an equal spacer on the right, so play / pause
 * sits exactly in the middle). The play / pause glyph morphs (scale + cross-fade) instead of swapping.
 */
@Composable
internal fun CenterPlayControls(
    playing: Boolean,
    onTogglePause: () -> Unit,
    canStartOver: Boolean,
    onStartOver: () -> Unit,
    modifier: Modifier = Modifier,
    large: Boolean = false,
) {
    val main = if (large) 76.dp else 64.dp
    val mainGlyph = if (large) 44.dp else 38.dp
    val side = if (large) 56.dp else 48.dp
    val sideGlyph = if (large) 30.dp else 26.dp
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (large) 40.dp else 28.dp)) {
        CenterButton(side, canStartOver, stringResource(R.string.catchup_action), onStartOver) { tint ->
            Icon(Icons.Default.Replay, null, tint = tint, modifier = Modifier.size(sideGlyph))
        }
        CenterButton(main, true, stringResource(if (playing) R.string.pause else R.string.play), onTogglePause) { tint ->
            AnimatedContent(
                targetState = playing,
                transitionSpec = {
                    (fadeIn(SdMotion.enter(SdMotion.SHORT_MS)) + scaleIn(SdMotion.spatialSnappy(), initialScale = 0.6f)) togetherWith
                        (fadeOut(SdMotion.exit(SdMotion.SHORT_MS - 40)) + scaleOut(SdMotion.exit(SdMotion.SHORT_MS - 40), targetScale = 0.6f))
                },
                contentAlignment = Alignment.Center,
                label = "playPause",
            ) { isPlaying ->
                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = tint, modifier = Modifier.size(mainGlyph))
            }
        }
        Box(Modifier.size(side))
    }
}

@Composable
private fun CenterButton(box: Dp, enabled: Boolean, label: String, onClick: () -> Unit, content: @Composable (Color) -> Unit) {
    // Unavailable (no 回看 for this channel): the slot stays so play / pause keeps its centre, but nothing is drawn —
    // a greyed-out button on the picture reads as broken, not as “not here”.
    if (!enabled) {
        Box(Modifier.size(box))
        return
    }
    // A soft dark disc, no outline: enough to read on a bright frame without looking like a sticker.
    FocusSurface(
        onClick = onClick, shape = CircleShape, container = Color.Black.copy(alpha = 0.32f),
        modifier = Modifier.size(box), contentDescription = label,
    ) {
        Box(Modifier.align(Alignment.Center)) { content(Chrome.OnGlass) }
    }
}

/** Small round “pop” used when a toggle flips (favourite star): a quick overshoot back to rest. */
@Composable
internal fun Modifier.popOnChange(key: Any?): Modifier {
    val pop = remember { Animatable(1f) }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(key) {
        if (first[0]) { first[0] = false; return@LaunchedEffect }
        pop.snapTo(0.72f)
        pop.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.42f, stiffness = 520f))
    }
    return this.graphicsLayer { scaleX = pop.value; scaleY = pop.value }
}

/** Fades whatever [content] shows in and out (with the last content kept while it leaves). */
@Composable
internal fun <T : Any> FadeSwap(value: T?, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val latest = remember { arrayOfNulls<Any>(1) }
    if (value != null) latest[0] = value
    AnimatedVisibility(
        visible = value != null,
        modifier = modifier,
        enter = fadeIn(SdMotion.enter(SdMotion.SHORT_MS + 40)) + scaleIn(SdMotion.spatialSnappy(), initialScale = 0.94f),
        exit = fadeOut(SdMotion.exit()),
    ) {
        @Suppress("UNCHECKED_CAST")
        (latest[0] as? T)?.let { content(it) }
    }
}

/** Spacing between a glass chip's edge and its text. */
internal val ChipPadding = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
