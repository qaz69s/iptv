package com.streamdeck.player.feature.playerui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamdeck.player.core.datastore.AiCaptionPosition
import com.streamdeck.player.core.datastore.AiLiveSettings
import com.streamdeck.player.core.designsystem.rememberIsTv
import com.streamdeck.player.core.player.ai.AiLiveError
import com.streamdeck.player.core.player.ai.AiLiveStatus
import com.streamdeck.player.core.player.ai.LiveCaptions
import kotlinx.coroutines.delay

/**
 * AI bilingual subtitles drawn over the picture (phone and TV): the original speech in a smaller line above its
 * translation, plus a small status chip while connecting or after an error. Draws nothing while the feature is off.
 * [compact] = the small portrait / PiP video.
 */
@Composable
internal fun AiLiveCaptions(vm: PlayerViewModel, compact: Boolean, modifier: Modifier = Modifier) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val ai = settings.aiLive
    if (!ai.active) return
    val captions by vm.aiCaptions.collectAsStateWithLifecycle()
    val status by vm.aiStatus.collectAsStateWithLifecycle()
    LiveCaptionOverlay(ai, captions, status, compact, rememberIsTv(), modifier)
}

@Composable
internal fun LiveCaptionOverlay(
    ai: AiLiveSettings,
    captions: LiveCaptions,
    status: AiLiveStatus,
    compact: Boolean,
    tv: Boolean,
    modifier: Modifier = Modifier,
) {
    val top = ai.position == AiCaptionPosition.TOP
    val sizeFactor = when {
        compact -> 0.75f
        tv -> 1.3f
        else -> 1f
    }
    val scale = ai.textScale.coerceIn(0.6f, 2f) * sizeFactor
    val bottomPad = when {
        top -> 0.dp
        compact -> 10.dp
        tv -> 56.dp
        else -> 72.dp
    }
    val topPad = when {
        !top -> 0.dp
        compact -> 8.dp
        else -> 48.dp
    }
    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = ai.subtitles && !captions.isEmpty,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(if (top) Alignment.TopCenter else Alignment.BottomCenter)
                .padding(start = 16.dp, end = 16.dp, top = topPad, bottom = bottomPad),
        ) {
            Column(
                Modifier.widthIn(max = if (tv) 1100.dp else 760.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (ai.showOriginal && captions.original.isNotBlank()) {
                    Text(
                        captions.original, color = Color.White.copy(alpha = 0.78f), fontSize = (14f * scale).sp,
                        lineHeight = (18f * scale).sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (captions.translated.isNotBlank()) {
                    Text(
                        captions.translated, color = Color.White, fontSize = (19f * scale).sp, fontWeight = FontWeight.SemiBold,
                        lineHeight = (25f * scale).sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        StatusChip(status, Modifier.align(Alignment.TopStart).padding(if (compact) 8.dp else 16.dp))
    }
}

/** “AI 连接中…” / errors; errors fade out after a few seconds, the next change shows again. */
@Composable
private fun StatusChip(status: AiLiveStatus, modifier: Modifier) {
    val text = statusText(status)
    var visible by remember(status) { mutableStateOf(text != null) }
    LaunchedEffect(status) {
        if (status is AiLiveStatus.Error || status == AiLiveStatus.Active) {
            delay(if (status is AiLiveStatus.Error) ERROR_CHIP_MS else ACTIVE_CHIP_MS)
            visible = false
        }
    }
    AnimatedVisibility(visible && text != null, modifier = modifier, enter = fadeIn(), exit = fadeOut()) {
        val error = status is AiLiveStatus.Error
        Text(
            text.orEmpty(), color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 320.dp)
                .background(if (error) Color(0xCCB3261E) else Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun statusText(status: AiLiveStatus): String? = when (status) {
    AiLiveStatus.Off -> null
    AiLiveStatus.Connecting -> stringResource(R.string.ai_status_connecting)
    AiLiveStatus.Active -> stringResource(R.string.ai_status_active)
    is AiLiveStatus.Reconnecting -> stringResource(R.string.ai_status_reconnecting, status.attempt, status.maxAttempts)
    is AiLiveStatus.Error -> stringResource(status.reason.labelRes())
}

internal fun AiLiveError.labelRes(): Int = when (this) {
    AiLiveError.NO_KEY -> R.string.ai_err_no_key
    AiLiveError.INVALID_KEY -> R.string.ai_err_invalid_key
    AiLiveError.MODEL_UNAVAILABLE -> R.string.ai_err_model
    AiLiveError.QUOTA -> R.string.ai_err_quota
    AiLiveError.OFFLINE -> R.string.ai_err_offline
    AiLiveError.NETWORK -> R.string.ai_err_network
    AiLiveError.SERVER -> R.string.ai_err_server
    AiLiveError.NO_AUDIO -> R.string.ai_err_no_audio
}

private const val ERROR_CHIP_MS = 6_000L
private const val ACTIVE_CHIP_MS = 2_000L
