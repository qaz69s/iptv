package com.streamdeck.player.core.player.ai

import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * 画面同步 helpers (pure Kotlin, unit-tested): how long Gemini takes to answer, and holding its answers back until the
 * picture catches up with the audio the hidden look-ahead player already sent.
 */

/**
 * Estimates the round trip from speech being sent to its translation coming back. An onset is a 100 ms chunk louder
 * than [speechRms] after at least [minQuietMs] of quieter ones; the first translated text / audio after it closes the
 * sample. Background music makes onsets rare, so the estimate falls back to [defaultMs] until there are a few samples.
 */
class LatencyTracker(
    private val defaultMs: Long = DEFAULT_LATENCY_MS,
    private val speechRms: Double = SPEECH_RMS,
    private val minQuietMs: Long = MIN_QUIET_MS,
    private val keep: Int = KEEP,
) {
    private var quietSince = -1L
    private var onsetAt = -1L
    private val samples = ArrayDeque<Long>()

    /** One chunk sent at [now] (elapsed ms) with loudness [rms] (16-bit PCM units). */
    @Synchronized fun onChunk(rms: Double, now: Long) {
        if (rms < speechRms) {
            if (quietSince < 0) quietSince = now
        } else {
            if (quietSince >= 0 && now - quietSince >= minQuietMs && onsetAt < 0) onsetAt = now
            quietSince = -1L
        }
    }

    /** Translated text or audio arrived at [now]. */
    @Synchronized fun onResult(now: Long) {
        if (onsetAt < 0) return
        val d = now - onsetAt
        onsetAt = -1L
        if (d in MIN_SAMPLE_MS..MAX_SAMPLE_MS) {
            samples.addLast(d)
            while (samples.size > keep) samples.removeFirst()
        }
    }

    @Synchronized fun sampleCount(): Int = samples.size

    /** The [p]-th percentile (0–100) of recent samples, or [defaultMs] with fewer than [MIN_SAMPLES]. */
    @Synchronized fun percentile(p: Int): Long {
        if (samples.size < MIN_SAMPLES) return defaultMs
        val sorted = samples.sorted()
        val i = ((p.coerceIn(0, 100) / 100.0) * (sorted.size - 1)).toInt()
        return sorted[i]
    }

    companion object {
        const val DEFAULT_LATENCY_MS = 1_800L
        const val SPEECH_RMS = 700.0
        const val MIN_QUIET_MS = 500L
        const val KEEP = 24
        const val MIN_SAMPLES = 3
        const val MIN_SAMPLE_MS = 150L
        const val MAX_SAMPLE_MS = 8_000L

        /** Root mean square of 16-bit samples. */
        fun rms(samples: ShortArray): Double {
            if (samples.isEmpty()) return 0.0
            var sum = 0.0
            for (s in samples) sum += s.toDouble() * s
            return kotlin.math.sqrt(sum / samples.size)
        }

        /** 自动 lead: the slow answers (p75) plus a margin, kept within 1–4 s. */
        fun autoLeadMs(p75: Long): Long = (p75 + AUTO_MARGIN_MS).coerceIn(MIN_LEAD_MS, MAX_LEAD_MS)

        const val AUTO_MARGIN_MS = 400L
        const val MIN_LEAD_MS = 1_000L
        const val MAX_LEAD_MS = 4_000L
    }
}

/**
 * Runs Gemini's answers after a delay, in arrival order: release times never go backwards, so a shrinking delay never
 * reorders subtitle fragments or dub audio. One thread; [shutdown] drops whatever is still waiting.
 */
class OutputScheduler(private val clock: () -> Long) {
    private val exec = ScheduledThreadPoolExecutor(1) { r -> Thread(r, "SDLiveOut").apply { isDaemon = true } }
    private var lastRelease = 0L

    /** Runs [block] [holdMs] from now (or right after the previous one, if that is later). */
    @Synchronized fun post(holdMs: Long, block: () -> Unit) {
        val now = clock()
        val release = releaseTime(lastRelease, now, holdMs)
        lastRelease = release
        runCatching { exec.schedule({ runCatching(block) }, release - now, TimeUnit.MILLISECONDS) }
    }

    fun shutdown() {
        exec.shutdownNow()
    }

    companion object {
        fun releaseTime(lastRelease: Long, now: Long, holdMs: Long): Long = maxOf(lastRelease, now + holdMs.coerceAtLeast(0L))
    }
}

/** One media segment of an HLS playlist, in µs from the start of the playlist (= the live window). */
data class HlsSeg(val startUs: Long, val durationUs: Long)

/**
 * Maps a position between two players of the same live HLS stream. Their windows start at different segments (each
 * refreshes the playlist on its own), so a position is turned into (media sequence, offset in segment) and back.
 */
object HlsPositionMap {
    /**
     * [fromPosMs] in a window whose first segment has sequence [fromSeq] → the same moment in a window starting at
     * [toSeq]. A segment missing from the target window is estimated with [toTargetDurUs]. Null without segments.
     */
    fun map(fromSeq: Long, fromSegs: List<HlsSeg>, fromPosMs: Long, toSeq: Long, toSegs: List<HlsSeg>, toTargetDurUs: Long): Long? {
        if (fromSegs.isEmpty() || toSegs.isEmpty()) return null
        val posUs = fromPosMs * 1_000
        val i = fromSegs.indexOfLast { it.startUs <= posUs }.coerceAtLeast(0)
        val seq = fromSeq + i
        val offsetUs = posUs - fromSegs[i].startUs
        val j = seq - toSeq
        val startUs = when {
            j in toSegs.indices -> toSegs[j.toInt()].startUs
            j < 0 -> toSegs.first().startUs + j * toTargetDurUs
            else -> toSegs.last().let { it.startUs + it.durationUs } + (j - toSegs.size) * toTargetDurUs
        }
        return (startUs + offsetUs) / 1_000
    }
}
