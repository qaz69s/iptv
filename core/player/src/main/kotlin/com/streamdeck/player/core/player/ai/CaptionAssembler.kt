package com.streamdeck.player.core.player.ai

/** What the bilingual subtitle overlay shows: the line being spoken and its translation. */
data class LiveCaptions(val original: String = "", val translated: String = "", val updatedAt: Long = 0L) {
    val isEmpty: Boolean get() = original.isBlank() && translated.isBlank()
}

/**
 * Builds subtitle lines from the streamed transcript fragments of the Live API (input = original speech, output =
 * translation). A line ends at sentence punctuation or at the end of a model turn; the next fragment starts a new line.
 * Long lines keep only their tail so the overlay never grows past two rows. Pure Kotlin; synchronized because
 * fragments arrive on the socket thread while the UI reads snapshots.
 */
class CaptionAssembler(private val maxChars: Int = DEFAULT_MAX_CHARS) {
    private val original = Line()
    private val translated = Line()

    @Synchronized fun appendOriginal(text: String) = original.append(text)

    @Synchronized fun appendTranslated(text: String) = translated.append(text)

    /** End of a model turn: the next fragments start fresh lines. */
    @Synchronized fun endTurn() {
        original.closed = true
        translated.closed = true
    }

    @Synchronized fun clear() {
        original.reset()
        translated.reset()
    }

    @Synchronized fun snapshot(now: Long): LiveCaptions = LiveCaptions(tail(original.text()), tail(translated.text()), now)

    private fun tail(s: String): String {
        val t = s.trim()
        if (t.length <= maxChars) return t
        val cut = t.length - maxChars
        // Prefer starting at a word boundary or after a sentence mark inside the kept window.
        val boundary = (cut until (cut + BOUNDARY_SEARCH).coerceAtMost(t.length)).firstOrNull { t[it].isWhitespace() || t[it] in SENTENCE_END }
        return "…" + t.substring((boundary?.plus(1)) ?: cut).trimStart()
    }

    private class Line {
        private val sb = StringBuilder()
        var closed = false

        fun append(fragment: String) {
            if (fragment.isEmpty()) return
            if (closed) {
                sb.setLength(0)
                closed = false
            }
            sb.append(fragment)
            if (sb.length > MAX_BUFFER) sb.delete(0, sb.length - MAX_BUFFER)
            val last = sb.trimEnd().lastOrNull()
            if (last != null && last in SENTENCE_END) closed = true
        }

        fun text(): String = sb.toString()

        fun reset() {
            sb.setLength(0)
            closed = false
        }
    }

    companion object {
        const val DEFAULT_MAX_CHARS = 84
        private const val MAX_BUFFER = 600
        private const val BOUNDARY_SEARCH = 16
        private val SENTENCE_END = setOf('.', '?', '!', '。', '？', '！', '…')
    }
}
