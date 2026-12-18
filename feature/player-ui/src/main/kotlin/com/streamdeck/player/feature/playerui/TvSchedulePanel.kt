package com.streamdeck.player.feature.playerui

import com.streamdeck.player.core.designsystem.SdMotion
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamdeck.player.core.data.Program
import com.streamdeck.player.core.designsystem.FocusSurface
import com.streamdeck.player.core.designsystem.SdTheme
import com.streamdeck.player.core.designsystem.formatClock
import com.streamdeck.player.core.designsystem.rememberNow
import kotlinx.coroutines.delay

/**
 * TV 节目单 drawer on the right (▶ from the control bar or the green key): today's programmes of the playing channel,
 * focus starting on the one on air. OK plays it live or as catch-up when the archive allows; BACK closes.
 */
@Composable
fun BoxScope.TvSchedulePanel(
    visible: Boolean,
    channelName: String?,
    schedule: List<Program>,
    canCatchup: (Program, Long) -> Boolean,
    playingCatchupStart: Long?,
    onPlay: (Program) -> Unit,
) {
    AnimatedVisibility(
        visible, enter = fadeIn(SdMotion.enter(SdMotion.MEDIUM_MS)) + slideInHorizontally(SdMotion.enter(SdMotion.MEDIUM_MS)) { it / 4 }, exit = fadeOut(SdMotion.exit(SdMotion.SHORT_MS + 40)) + slideOutHorizontally(SdMotion.exit(SdMotion.SHORT_MS + 40)) { it / 4 },
        modifier = Modifier.align(Alignment.CenterEnd),
    ) {
        val p = SdTheme.palette
        val now by rememberNow(30_000L)
        val state = rememberLazyListState()
        val liveIndex = schedule.indexOfFirst { it.isLive(now) }.takeIf { it >= 0 } ?: 0
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            runCatching { state.scrollToItem((liveIndex - 2).coerceAtLeast(0)) }
            delay(FOCUS_DELAY_MS)
            runCatching { focus.requestFocus() }
        }
        Column(
            Modifier.fillMaxHeight().width(PANEL_WIDTH + 32.dp).padding(start = 16.dp, top = TvSafeVertical, end = TvSafeHorizontal, bottom = TvSafeVertical)
                .background(p.card, RoundedCornerShape(16.dp)).padding(vertical = 12.dp),
        ) {
            Text(
                listOfNotNull(stringResource(R.string.tab_schedule), channelName).joinToString(" · "), color = p.textPrimary,
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            if (schedule.isEmpty()) {
                Text(stringResource(R.string.no_schedule), color = p.textTertiary, modifier = Modifier.padding(16.dp))
            }
            LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(horizontal = 8.dp)) {
                itemsIndexed(schedule, key = { _, it -> it.id }) { i, prog ->
                    val live = prog.isLive(now)
                    val playable = live || canCatchup(prog, now)
                    val current = if (playingCatchupStart != null) prog.start == playingCatchupStart else live
                    FocusSurface(
                        onClick = { if (playable) onPlay(prog) },
                        modifier = Modifier.fillMaxWidth().then(if (i == liveIndex) Modifier.focusRequester(focus) else Modifier),
                        shape = RoundedCornerShape(10.dp), focusFill = true,
                        container = if (current) p.accent.copy(alpha = 0.18f) else androidx.compose.ui.graphics.Color.Transparent,
                        contentDescription = "${formatClock(prog.start)} ${prog.title}",
                    ) { focused ->
                        val secondary = if (focused) p.onFocusFill.copy(alpha = 0.65f) else p.textSecondary
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                formatClock(prog.start), color = if (current && !focused) p.accent else secondary,
                                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(56.dp),
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    prog.title, color = if (playable || focused) LocalContentColor.current else p.textTertiary,
                                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                when {
                                    live -> Text(stringResource(R.string.live_now), color = secondary, style = MaterialTheme.typography.bodySmall)
                                    playable -> Text(stringResource(R.string.catchup_action), color = secondary, style = MaterialTheme.typography.bodySmall)
                                    else -> Box(Modifier)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val PANEL_WIDTH = 420.dp
private const val FOCUS_DELAY_MS = 120L
