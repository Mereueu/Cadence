package com.cadence.player.lyrics

/** One line of a song's text. [atMs] is null when the text has no timing. */
data class LyricLine(val atMs: Long?, val text: String)

data class Lyrics(val lines: List<LyricLine>) {
    /** True when the lines can follow the song. */
    val synced: Boolean get() = lines.any { it.atMs != null }

    /** The line being sung at [positionMs], or −1 before the first one. */
    fun lineAt(positionMs: Long): Int {
        var lo = 0
        var hi = lines.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if ((lines[mid].atMs ?: 0L) <= positionMs) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        return found
    }
}

/** Reads LRC text (the usual format for timed lyrics) and plain text. */
object Lrc {
    private val stamp = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val word = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")
    private val info = Regex("""^\[([a-zA-Z#]+):(.*)]$""")

    fun parse(text: String): Lyrics? {
        var shift = 0L
        val timed = ArrayList<LyricLine>()
        val plain = ArrayList<LyricLine>()
        for (raw in text.removePrefix("\uFEFF").lines()) {
            val line = raw.trim()
            val head = info.matchEntire(line)
            if (head != null) {
                // "[offset:+250]" shows every line that much earlier.
                if (head.groupValues[1].equals("offset", ignoreCase = true)) shift = head.groupValues[2].trim().removePrefix("+").toLongOrNull() ?: 0L
                continue
            }
            val times = ArrayList<Long>()
            var at = 0
            while (true) {
                val m = stamp.matchAt(line, at) ?: break
                val (min, sec, part) = m.destructured
                val ms = when (part.length) { 0 -> 0L; 1 -> part.toLong() * 100; 2 -> part.toLong() * 10; else -> part.toLong() }
                times += min.toLong() * 60_000 + sec.toLong() * 1000 + ms
                at = m.range.last + 1
                while (at < line.length && line[at] == ' ') at++
            }
            val words = line.substring(at).replace(word, "").replace(Regex(" {2,}"), " ").trim()
            if (times.isEmpty()) plain += LyricLine(null, words) else times.forEach { timed += LyricLine(it, words) }
        }
        if (timed.isNotEmpty()) {
            return Lyrics(timed.map { it.copy(atMs = (it.atMs!! - shift).coerceAtLeast(0L)) }.sortedBy { it.atMs })
        }
        val trimmed = plain.dropWhile { it.text.isEmpty() }.dropLastWhile { it.text.isEmpty() }
        return if (trimmed.isEmpty()) null else Lyrics(trimmed)
    }

    /** Back to text, so changed timing can be saved. */
    fun write(l: Lyrics): String = l.lines.joinToString("\n") { line ->
        val t = line.atMs ?: return@joinToString line.text
        "[%02d:%02d.%02d]%s".format(java.util.Locale.US, t / 60_000, t / 1000 % 60, t % 1000 / 10, line.text)
    }
}
