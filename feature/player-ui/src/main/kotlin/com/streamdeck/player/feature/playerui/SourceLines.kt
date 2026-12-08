package com.streamdeck.player.feature.playerui

/**
 * Remembered line of a channel, stored as "index<TAB>key". The key is the URL without its volatile query parameters
 * (tokens, signatures, expiry) so the line is still found after the playlist refreshes its tokens; the index is the
 * fallback when no URL matches. Line 0 is stored as null (nothing to remember).
 */
internal object SourceLines {
    private val VOLATILE = setOf(
        "token", "uid", "expire", "expires", "exp", "sign", "signature", "sig", "auth", "auth_key", "key", "t", "ts",
        "time", "wssecret", "wstime", "txsecret", "txtime", "hdnts", "hdnea", "e", "st",
    )

    fun encode(index: Int, url: String): String? = if (index <= 0) null else "$index\t${key(url)}"

    fun pick(pref: String?, sources: List<String>): Int {
        if (pref == null || sources.size < 2) return 0
        val index = pref.substringBefore('\t').toIntOrNull() ?: return 0
        val key = pref.substringAfter('\t', "")
        if (key.isNotEmpty()) {
            val byKey = sources.indexOfFirst { key(it) == key }
            if (byKey >= 0) return byKey
        }
        return if (index in sources.indices) index else 0
    }

    fun key(url: String): String {
        val base = url.substringBefore('?').substringBefore('#')
        val query = url.substringAfter('?', "").substringBefore('#')
        val kept = query.split('&').filter { it.isNotEmpty() && it.substringBefore('=').lowercase() !in VOLATILE }.sorted()
        return if (kept.isEmpty()) base else base + "?" + kept.joinToString("&")
    }
}
