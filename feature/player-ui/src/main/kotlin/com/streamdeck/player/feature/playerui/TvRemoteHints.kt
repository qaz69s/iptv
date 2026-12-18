package com.streamdeck.player.feature.playerui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.streamdeck.player.core.designsystem.ChannelLogo

/** TV safe area: overscan on some sets crops ~5 % of each edge, so chrome stays inside these insets. */
internal val TvSafeHorizontal = 48.dp
internal val TvSafeVertical = 27.dp

/**
 * Banner at the top while ▲▼ zap through channels: number, logo, name and what is on. The stream only switches
 * once the keys go quiet, so this is what the remote is pointing at, not yet what plays.
 */
@Composable
internal fun BoxScope.ZapBanner(preview: ZapPreview?, tags: StreamTags? = null) {
    FadeSwap(preview, Modifier.align(Alignment.TopCenter).padding(top = TvSafeVertical)) { z ->
        val c = z.channel
        Row(
            Modifier.glass(Chrome.Card, strong = true).padding(horizontal = 22.dp, vertical = 12.dp).widthIn(max = 640.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            c.number?.let { Text(it.toString(), color = Chrome.OnGlass, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold) }
            ChannelLogo(c.logoUrl, c.name, 44.dp)
            Column {
                Text(c.name, color = Chrome.OnGlass, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                z.nowTitle?.let { Text(it, color = Chrome.OnGlassMuted, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                // Once the stream is playing: HDR / Dolby Vision, resolution, codec, bitrate.
                if (tags != null && !tags.isEmpty) {
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        tags.highlighted.forEach { StreamTag(it, highlighted = true) }
                        tags.plain.forEach { StreamTag(it, highlighted = false) }
                    }
                }
            }
        }
    }
}

/** Remote number entry: the digits, and under them the channel they point at (or that there is none). */
@Composable
internal fun BoxScope.NumberHint(typed: String, match: NumberMatch?) {
    val shown = typed.ifEmpty { match?.takeIf { it.channel == null }?.number?.toString().orEmpty() }
    FadeSwap(shown.takeIf { it.isNotEmpty() }, Modifier.align(Alignment.Center)) { digits ->
        Column(
            Modifier.glass(Chrome.Card, strong = true).padding(horizontal = 28.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(digits, color = Chrome.OnGlass, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            val m = match?.takeIf { it.number.toString() == digits.trimStart('0').ifEmpty { "0" } }
            when {
                m == null -> Unit
                m.channel != null -> Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChannelLogo(m.channel.logoUrl, m.channel.name, 28.dp)
                    Text(m.channel.name, color = Chrome.OnGlass, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp))
                }
                else -> Text(stringResource(R.string.no_channel_number, m.number), color = Chrome.OnGlassMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

/** “Press BACK again to exit”, shown at the bottom after the first BACK on the bare TV player. */
@Composable
internal fun BoxScope.ExitHint(visible: Boolean) {
    FadeSwap(if (visible) Unit else null, Modifier.align(Alignment.BottomCenter).padding(bottom = TvSafeVertical + 24.dp)) {
        Text(
            stringResource(R.string.press_back_again), color = Chrome.OnGlass, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.glass(Chrome.Pill, strong = true).padding(horizontal = 24.dp, vertical = 10.dp),
        )
    }
}
