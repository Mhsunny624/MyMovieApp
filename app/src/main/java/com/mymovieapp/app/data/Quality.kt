package com.mymovieapp.app.data

/** A short label like "4K · HDR" worked out from file names (no need to open the files). */
fun qualityBadge(names: List<String>, heights: List<Int> = emptyList()): String? {
    val hMax = heights.maxOrNull() ?: 0
    val res = when { hMax >= 2000 -> "4K"; hMax >= 1000 -> "1080p"; hMax >= 700 -> "720p"; hMax > 0 -> "SD"; else -> null }
    var best: String? = null
    var bestScore = 0
    for (n0 in names) {
        val n = n0.lowercase()
        val k4 = Regex("""2160p|\b4k\b|\buhd\b""").containsMatchIn(n)
        val dv = Regex("""dolby[ ._-]?vision|\bdv\b|\bdovi\b""").containsMatchIn(n)
        val hdr = Regex("""hdr10\+?|\bhdr\b""").containsMatchIn(n)
        val atmos = n.contains("atmos")
        val parts = ArrayList<String>()
        if (k4) parts.add("4K")
        if (dv) parts.add("DV") else if (hdr) parts.add("HDR")
        if (atmos) parts.add("Atmos")
        val score = (if (k4) 4 else 0) + (if (dv) 2 else if (hdr) 1 else 0) + (if (atmos) 1 else 0)
        if (parts.isNotEmpty() && score > bestScore) { bestScore = score; best = parts.joinToString(" · ") }
    }
    if (res == null) return best
    val tags = best?.split(" · ")?.filter { it != "4K" }.orEmpty()
    return (listOf(res) + tags).joinToString(" · ")
}
