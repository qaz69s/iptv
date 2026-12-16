package com.streamdeck.player.core.designsystem

/** Separators between words of a channel name (ASCII and full-width bars, middle dot, slash …). */
private val INITIALS_SPLIT = Regex("[\\s_\\-|·./｜丨]+")

/** Latin words inside a name (“Discovery”, “CCTV1”, “F1”). */
private val LATIN_WORD = Regex("[A-Za-z][A-Za-z0-9+]*")

/** Quality / format tags that say nothing about the channel itself. */
private val TAG_WORDS = setOf("HD", "FHD", "UHD", "SD", "HEVC", "H264", "H265", "HDR", "4K", "8K", "LIVE", "TV")

private fun Char.isCjk(): Boolean {
    val block = Character.UnicodeBlock.of(this)
    return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
        block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
        block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS ||
        block == Character.UnicodeBlock.HIRAGANA ||
        block == Character.UnicodeBlock.KATAKANA ||
        block == Character.UnicodeBlock.HANGUL_SYLLABLES
}

/**
 * Short label for the placeholder block.
 *
 * - A “category｜rest” prefix is dropped (“知性｜Discovery 頻道” → “Discovery 頻道”).
 * - The first Latin word wins: 2–4 characters are shown as-is in upper case (“Sky Sports F1” → “SKY”, “BBC One” → “BBC”),
 *   several longer words give their initials (“National Geographic” → “NG”), a single long word its first 4 letters
 *   (“Discovery” → “DISC”).
 * - Otherwise the first two CJK characters (“湖南卫视” → “湖南”).
 */
fun logoInitials(name: String): String {
    var base = name.trim()
    val bar = base.indexOfFirst { it == '｜' || it == '丨' }
    if (bar > 0 && base.substring(bar + 1).any { it.isLetterOrDigit() }) base = base.substring(bar + 1)

    val cjk = base.filter { it.isCjk() }
    return latinLabel(base) ?: cjk.take(2).ifEmpty { genericLabel(base) }
}

/** Label from the first meaningful Latin word, or null when there is none (single letters don't count). */
private fun latinLabel(base: String): String? {
    val latin = LATIN_WORD.findAll(base).map { it.value }.filter { it.uppercase() !in TAG_WORDS }.toList()
    val first = latin.firstOrNull() ?: return null
    return when {
        first.length in 2..4 -> first.uppercase()
        first.length == 5 && first.any { it.isDigit() } -> first.uppercase() // CCTV1, TVB88 …
        first.length > 4 -> {
            val long = latin.takeWhile { it.length > 1 }.take(3)
            if (long.size >= 2) long.joinToString("") { it.first().toString() }.uppercase() else first.take(4).uppercase()
        }
        else -> null
    }
}

private fun genericLabel(base: String): String {
    val words = base.split(INITIALS_SPLIT).map { w -> w.filter { it.isLetterOrDigit() } }.filter { it.isNotEmpty() }
    if (words.isEmpty()) return "TV"
    val first = words.first()
    return if (first.length in 2..4) {
        first.uppercase()
    } else {
        words.take(3).joinToString("") { it.first().toString() }.uppercase().ifEmpty { "TV" }
    }
}
