@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.streamdeck.player.feature.channels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamdeck.player.core.database.ChannelListItem
import com.streamdeck.player.core.designsystem.ChannelLogo
import com.streamdeck.player.core.designsystem.LogoSize
import com.streamdeck.player.core.designsystem.PrefetchChannelLogos
import com.streamdeck.player.core.designsystem.ClockText
import com.streamdeck.player.core.designsystem.EmptyState
import com.streamdeck.player.core.designsystem.FocusSurface
import com.streamdeck.player.core.designsystem.LiveBadge
import com.streamdeck.player.core.designsystem.LoadingState
import com.streamdeck.player.core.designsystem.ProgramTime
import com.streamdeck.player.core.designsystem.SdProgress
import com.streamdeck.player.core.designsystem.SdTheme
import com.streamdeck.player.core.designsystem.backdropGlow
import com.streamdeck.player.core.designsystem.formatClock
import com.streamdeck.player.core.designsystem.rememberNow
import com.streamdeck.player.core.designsystem.R as DR
import kotlinx.coroutines.delay

/**
 * TV home (design 4). The hero follows the focused card; rows are favourites, recently watched and every
 * group. [onOpenGuide] opens the per-channel programme list (navigation is owned by the app module).
 */
@Composable
fun TvHomeScreen(
    onPlay: (ChannelListItem) -> Unit,
    onOpenGuide: (channelId: Long) -> Unit,
    onAddPlaylist: () -> Unit,
    vm: TvHomeViewModel = hiltViewModel(),
) {
    val playlists by vm.playlistList.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val total by vm.total.collectAsStateWithLifecycle()
    val rows by vm.rows.collectAsStateWithLifecycle()
    var heroId by rememberSaveable { mutableStateOf<Long?>(null) }
    // The card focus is on; the hero follows it only once focus settles, so a fast run along a row doesn't flash.
    var focusedId by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(focusedId) {
        val id = focusedId ?: return@LaunchedEffect
        if (heroId != null) delay(HERO_SETTLE_MS)
        heroId = id
    }
    // Card that had focus when the player opened ("row_channel"), focused again on the way back.
    var lastFocusKey by rememberSaveable { mutableStateOf<String?>(null) }
    val restoreFocus = remember { FocusRequester() }
    val p = SdTheme.palette
    val all = rows.orEmpty().flatMap { it.items }
    // Warm the logo cache: the first cards of every row, then the rest, so moving along a row never waits on a decode.
    val logoUrls = remember(rows) {
        val r = rows.orEmpty()
        (r.flatMap { it.items.take(LOGO_PREFETCH_HEAD) } + r.flatMap { it.items.drop(LOGO_PREFETCH_HEAD) })
            .mapNotNull { it.channel.logoUrl }.distinct().take(LOGO_PREFETCH_MAX)
    }
    PrefetchChannelLogos(logoUrls, LogoSize.Tile)
    val hero = all.firstOrNull { it.channel.id == heroId } ?: all.firstOrNull()
    val watchFocus = remember { FocusRequester() }
    var initialFocusDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(hero != null) {
        if (hero == null) return@LaunchedEffect
        if (!initialFocusDone) {
            initialFocusDone = true
            runCatching { watchFocus.requestFocus() }
        } else if (lastFocusKey != null) {
            // Back from the player: land on the card that was opened, not on the hero button.
            delay(RESTORE_FOCUS_DELAY_MS)
            runCatching { restoreFocus.requestFocus() }.onFailure { runCatching { watchFocus.requestFocus() } }
        }
    }

    Box(Modifier.fillMaxSize().backdropGlow()) {
        when {
            playlists == null || (playlists?.isNotEmpty() == true && rows == null) -> LoadingState()
            playlists?.isEmpty() == true -> EmptyState(stringResource(R.string.no_playlists), actionLabel = stringResource(R.string.add_playlist), onAction = onAddPlaylist)
            all.isEmpty() -> EmptyState(stringResource(R.string.no_channels))
            else -> Column(Modifier.fillMaxSize()) {
                // Only reserve the programme title / progress space when this list has a guide at all: without one the
                // hero stays compact and more rows of channels fit on screen.
                val hasGuide = all.any { it.nowTitle != null || it.nowStart != null }
                hero?.let { Hero(it, hasGuide, watchFocus, { h -> lastFocusKey = null; onPlay(h) }, vm::toggleFavorite, onOpenGuide) }
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 56.dp, end = 32.dp, bottom = 32.dp, top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    items(rows.orEmpty(), key = { it.key }) { row ->
                        Column {
                            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(bottom = 10.dp)) {
                                Text(row.title ?: stringResource(row.titleRes ?: R.string.all_channels), style = MaterialTheme.typography.titleLarge, color = p.textPrimary)
                                row.count?.let { Text(it.toString(), color = p.textTertiary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp, bottom = 2.dp)) }
                            }
                            LazyRow(
                                // ▲▼ between rows return to the card last focused in that row.
                                Modifier.focusRestorer(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp),
                            ) {
                                items(row.items, key = { "${row.key}_${it.channel.id}" }) { item ->
                                    val key = "${row.key}_${item.channel.id}"
                                    TvChannelCard(
                                        item,
                                        onClick = { lastFocusKey = key; onPlay(it) },
                                        onFocused = { focusedId = it.channel.id; lastFocusKey = key },
                                        modifier = if (key == lastFocusKey) Modifier.focusRequester(restoreFocus) else Modifier,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.align(Alignment.TopEnd).padding(top = 27.dp, end = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            active?.let { Text(stringResource(R.string.tv_playlist_info, it.name, total), color = p.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 14.dp)) }
            ClockText(MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun Hero(
    item: ChannelListItem,
    hasGuide: Boolean,
    watchFocus: FocusRequester,
    onPlay: (ChannelListItem) -> Unit,
    onFavorite: (ChannelListItem) -> Unit,
    onOpenGuide: (Long) -> Unit,
) {
    val c = item.channel
    val p = SdTheme.palette
    val now by rememberNow()
    Column(Modifier.padding(start = 56.dp, top = 32.dp, end = 32.dp).widthIn(max = 640.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChannelLogo(c.logoUrl, c.name, LogoSize.Header)
            Text(listOfNotNull(c.number?.toString(), c.name).joinToString("  "), color = p.textSecondary, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 12.dp))
            LiveBadge(small = true)
        }
        // With a guide every block keeps a fixed height (two title lines, the progress slot), so moving between channels never
        // moves the buttons or the rows below: only the words change.
        if (hasGuide) {
            Box(Modifier.padding(top = 12.dp).height(HERO_TITLE_HEIGHT), contentAlignment = Alignment.BottomStart) {
                // The big line is the programme on now; without a guide it would only repeat the header's channel name.
                item.nowTitle?.let { Text(
                    it, color = p.textPrimary, fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.ExtraBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                ) }
            }
        }
        Text(c.groupName, color = p.textSecondary, style = MaterialTheme.typography.bodyLarge, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
        if (hasGuide) {
            Column(Modifier.height(HERO_PROGRESS_HEIGHT)) {
                if (item.nowStart != null && item.nowEnd != null) {
                    SdProgress(ProgramTime.progress(item.nowStart, item.nowEnd, now), Modifier.width(350.dp).padding(top = 14.dp))
                    Row(Modifier.width(350.dp).padding(top = 8.dp)) {
                        Text("${formatClock(item.nowStart ?: 0)} – ${formatClock(item.nowEnd ?: 0)}", color = p.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        ProgramTime.minutesLeft(item.nowEnd, now)?.let { Text(stringResource(DR.string.ds_minutes_left, it), color = p.textSecondary, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
        }
        Row(Modifier.padding(top = if (hasGuide) 4.dp else 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HeroButton(Icons.Default.PlayArrow, stringResource(R.string.watch_now), Modifier.focusRequester(watchFocus)) { onPlay(item) }
            HeroButton(
                if (item.isFavorite) Icons.Default.Star else Icons.Outlined.StarOutline,
                stringResource(if (item.isFavorite) R.string.favorited else R.string.favorite),
            ) { onFavorite(item) }
            HeroButton(Icons.AutoMirrored.Filled.List, stringResource(R.string.guide)) { onOpenGuide(c.id) }
        }
    }
}

@Composable
private fun HeroButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(12.dp), container = SdTheme.palette.cardHigh, focusFill = true, focusScale = 1.04f, contentDescription = label) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = LocalContentColor.current)
            Text(label, color = LocalContentColor.current, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

/** Focus has to rest this long on a card before the hero switches to it. */
private const val HERO_SETTLE_MS = 280L
private const val LOGO_PREFETCH_HEAD = 12
private const val LOGO_PREFETCH_MAX = 300
private val HERO_TITLE_HEIGHT = 88.dp
private val HERO_PROGRESS_HEIGHT = 56.dp
private const val RESTORE_FOCUS_DELAY_MS = 60L
