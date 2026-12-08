package com.streamdeck.player.parser

/**
 * Splits the URL field of a playlist line into its sources. IPTV lists put CDN mirrors of one channel into a single
 * field separated by `#` (`http://cdn1/a.m3u8#http://cdn2/a.m3u8`), optionally naming each line after a `$`
 * (`http://cdn1/a.m3u8$线路1`). A `#` that is not followed by a URL scheme is an ordinary fragment and is kept.
 */
object StreamSources {
    private val SEPARATOR = Regex("""#(?=\s*[A-Za-z][A-Za-z0-9+.-]*://)""")

    fun split(field: String): List<String> =
        field.split(SEPARATOR)
            .map { stripLineName(it.trim()) }
            .filter { it.isNotEmpty() }
            .distinct()

    /** Drops a trailing `$name` label (no `/`, `=` or `&` after the `$`, so query values containing `$` survive). */
    private fun stripLineName(url: String): String {
        val i = url.lastIndexOf('$')
        if (i <= 0) return url
        val label = url.substring(i + 1)
        return if (label.none { it == '/' || it == '=' || it == '&' }) url.substring(0, i).trim() else url
    }
}
