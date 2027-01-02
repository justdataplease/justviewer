package com.justdataplease.justviewer.music

data class LyricLine(val start: Long?, val end: Long?, val text: String)

object Lyrics {
    private val lrc = Regex("""\[(\d{1,4}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val offset = Regex("""(?i)\[offset:\s*([+-]?\d+)]""")
    private val time = Regex("""(?:(\d+):)?(\d{2}):(\d{2})[.,](\d{1,3})""")
    private val markup = Regex("""<[^>]*>""")

    /** LRC can assign several timestamps to one line. SRT and WebVTT have explicit gaps between cues. */
    fun parse(raw: String): List<LyricLine> {
        val lines = raw.removePrefix("\uFEFF").lines()
        val shift = offset.find(raw)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val result = ArrayList<LyricLine>()
        for ((i, line) in lines.withIndex()) {
            if ("-->" in line) {
                val times = time.findAll(line).take(2).map {
                    val (h, m, s, ms) = it.destructured
                    ((h.toLongOrNull() ?: 0) * 3600 + m.toLong() * 60 + s.toLong()) * 1000 + ms.padEnd(3, '0').toLong()
                }.toList()
                if (times.size == 2) {
                    val words = lines.subList(i + 1, lines.size).asSequence().takeWhile { it.isNotBlank() && "-->" !in it }
                        .joinToString("\n").replace(markup, "").trim()
                    if (words.isNotEmpty()) result += LyricLine(times.first(), times.last(), words)
                }
            } else {
                val words = line.replace(lrc, "").replace(markup, "").trim()
                if (words.isEmpty()) continue
                for (match in lrc.findAll(line)) {
                    val (m, s, ms) = match.destructured
                    val start = (m.toLong() * 60 + s.toLong()) * 1000 + ms.padEnd(3, '0').toLong()
                    result += LyricLine((start - shift).coerceAtLeast(0), null, words)
                }
            }
        }
        return if (result.isNotEmpty()) result.sortedBy { it.start }
        // Plain lyrics keep the empty lines between verses.
        else raw.removePrefix("\uFEFF").trim().ifEmpty { return emptyList() }.lines().map { LyricLine(null, null, it.trim()) }
    }

    /**
     * What goes under each of [lines] from a file with their [translation]: the line with the same time, or in plain lyrics
     * the one at the same place. Null when the file doesn't belong to these lyrics.
     */
    fun under(lines: List<LyricLine>, translation: List<LyricLine>): List<String?>? {
        if (lines.firstOrNull()?.start == null && lines.size != translation.size) return null
        val left = translation.groupBy({ it.start }, { it.text }).mapValues { ArrayDeque(it.value) }
        return lines.map { line -> left[line.start]?.removeFirstOrNull()?.takeUnless { it.isEmpty() || it.equals(line.text, ignoreCase = true) } }
            .takeIf { found -> found.any { it != null } }
    }

    fun active(lines: List<LyricLine>, position: Long): Int =
        lines.indexOfLast { it.start != null && it.start <= position && (it.end == null || position < it.end) }
}
