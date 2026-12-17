@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.core.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks

enum class TrackKind(val type: Int) { VIDEO(C.TRACK_TYPE_VIDEO), AUDIO(C.TRACK_TYPE_AUDIO), TEXT(C.TRACK_TYPE_TEXT) }

data class TrackOption(val kind: TrackKind, val format: Format, val selected: Boolean, internal val group: Tracks.Group, internal val index: Int)

data class TrackMenu(val kind: TrackKind, val options: List<TrackOption>, val isAuto: Boolean, val isDisabled: Boolean)

/** Quality / audio / subtitle selection on top of Media3 track overrides (spec §4.3 轨道选择). */
object TrackOptions {
    /** Told about every audio / subtitle choice the user makes, so it can be remembered for the channel. */
    @Volatile
    var onUserChoice: ((TrackKind, String) -> Unit)? = null

    /** Saved choice: automatic. */
    const val SAVED_AUTO = "auto"

    /** Saved choice: subtitles off. */
    const val SAVED_OFF = "off"

    private const val SEP = "\u001F"

    internal fun encode(option: TrackOption, indexInType: Int): String =
        listOf("sel", option.format.id.orEmpty(), option.format.language.orEmpty(), option.format.label.orEmpty(), indexInType.toString()).joinToString(SEP)

    /** Applies a choice saved by [onUserChoice] to the tracks now loaded; false when they don't have it (yet). */
    fun restore(player: Player, kind: TrackKind, saved: String): Boolean {
        when (saved) {
            SAVED_AUTO -> { applyAuto(player, kind); return true }
            SAVED_OFF -> { applyDisable(player, kind); return true }
        }
        val parts = saved.split(SEP)
        if (parts.size < 5 || parts[0] != "sel") return false
        val options = menu(player, kind).options
        if (options.isEmpty()) return false
        val (id, lang, label) = Triple(parts[1], parts[2], parts[3])
        val idx = parts[4].toIntOrNull() ?: -1
        val match = options.firstOrNull { id.isNotEmpty() && it.format.id == id && (it.format.language.orEmpty() == lang) }
            ?: options.firstOrNull { (lang.isNotEmpty() || label.isNotEmpty()) && it.format.language.orEmpty() == lang && it.format.label.orEmpty() == label }
            ?: options.firstOrNull { lang.isNotEmpty() && it.format.language.orEmpty() == lang }
            ?: options.getOrNull(idx)
            ?: return true
        applySelect(player, match)
        return true
    }

    fun menu(player: Player, kind: TrackKind): TrackMenu {
        val params = player.trackSelectionParameters
        val options = player.currentTracks.groups
            .filter { it.type == kind.type }
            .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { i -> TrackOption(kind, g.getTrackFormat(i), g.isTrackSelected(i), g, i) } }
        val hasOverride = params.overrides.keys.any { it.type == kind.type }
        return TrackMenu(kind, options, isAuto = !hasOverride, isDisabled = kind.type in params.disabledTrackTypes)
    }

    fun select(player: Player, option: TrackOption) {
        applySelect(player, option)
        val idx = menu(player, option.kind).options.indexOfFirst { it.group == option.group && it.index == option.index }
        onUserChoice?.invoke(option.kind, encode(option, idx))
    }

    fun auto(player: Player, kind: TrackKind) {
        applyAuto(player, kind)
        onUserChoice?.invoke(kind, SAVED_AUTO)
    }

    fun disable(player: Player, kind: TrackKind) {
        applyDisable(player, kind)
        onUserChoice?.invoke(kind, SAVED_OFF)
    }

    private fun applySelect(player: Player, option: TrackOption) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(option.kind.type, false)
            .setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.index))
            .build()
    }

    internal fun applyAuto(player: Player, kind: TrackKind) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(kind.type)
            .setTrackTypeDisabled(kind.type, false)
            .build()
    }

    private fun applyDisable(player: Player, kind: TrackKind) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(kind.type)
            .setTrackTypeDisabled(kind.type, true)
            .build()
    }

    /** Human-readable label without localized words, e.g. "1080p · 4.2 Mbps" or "eng · 5.1". */
    fun label(f: Format): String = when {
        f.height > 0 -> buildString {
            append("${f.height}p")
            if (f.bitrate > 0) append(" · %.1f Mbps".format(f.bitrate / 1_000_000f))
        }
        else -> listOfNotNull(
            f.label,
            f.language?.takeIf { it != C.LANGUAGE_UNDETERMINED },
            f.channelCount.takeIf { it > 0 }?.let { if (it == 6) {
                "5.1"
            } else if (it == 8) {
                "7.1"
            } else {
                "${it}ch"
            } },
            f.codecs,
        ).distinct().joinToString(" · ")
    }
}
