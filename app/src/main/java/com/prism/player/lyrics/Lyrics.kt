package com.prism.player.lyrics

/** 1語ごとのタイミング(拡張LRCの <mm:ss.xx> 形式。カラオケ風表示に使う) */
data class LyricWord(val startMs: Long, val text: String)

data class LyricLine(
    val timeMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList(),
)

data class Lyrics(
    val lines: List<LyricLine>,
    /** タイムスタンプ付きか(false ならスクロール表示のみ) */
    val synced: Boolean,
    /** どこから取得したか(画面に小さく表示) */
    val source: String,
    /** 表示タイミングの補正(+で歌詞を早める) */
    val offsetMs: Long = 0L,
    /** 歌詞か、講演・ラジオなどの文字起こしか(表示の仕方が変わる) */
    val kind: Kind = Kind.LYRICS,
    /** AIで読み取った途中結果か */
    val partial: Boolean = false,
) {
    enum class Kind { LYRICS, TRANSCRIPT }

    /** 再生位置に対応する行番号。同期歌詞でなければ -1 */
    fun indexAt(positionMs: Long): Int {
        if (!synced || lines.isEmpty()) return -1
        val t = positionMs + offsetMs
        var lo = 0
        var hi = lines.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= t) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }

    /** 行内の進み具合 0..1(カラオケ風の塗りに使う) */
    fun progressInLine(index: Int, positionMs: Long): Float {
        if (index < 0 || index >= lines.size) return 0f
        val t = positionMs + offsetMs
        val line = lines[index]
        if (line.words.isNotEmpty()) {
            val chars = line.words.sumOf { it.text.length }.coerceAtLeast(1)
            var acc = 0
            for ((i, w) in line.words.withIndex()) {
                val end = line.words.getOrNull(i + 1)?.startMs ?: lines.getOrNull(index + 1)?.timeMs ?: (w.startMs + 1000)
                if (t < w.startMs) return acc.toFloat() / chars
                if (t < end) {
                    val p = (t - w.startMs).toFloat() / (end - w.startMs).coerceAtLeast(1)
                    return (acc + w.text.length * p) / chars
                }
                acc += w.text.length
            }
            return 1f
        }
        val end = lines.getOrNull(index + 1)?.timeMs ?: (line.timeMs + 5000)
        return ((t - line.timeMs).toFloat() / (end - line.timeMs).coerceAtLeast(1)).coerceIn(0f, 1f)
    }
}

object LrcParser {

    private val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val wordTag = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
    private val offsetTag = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val metaTag = Regex("""^\[(ti|ar|al|au|by|re|ve|length|#):.*]$""", RegexOption.IGNORE_CASE)

    private fun toMs(m: String, s: String, frac: String?): Long {
        val f = when (frac?.length) {
            null, 0 -> 0L
            1 -> frac.toLong() * 100
            2 -> frac.toLong() * 10
            else -> frac.take(3).toLong()
        }
        return m.toLong() * 60_000 + s.toLong() * 1000 + f
    }

    /**
     * LRC テキストを解析。タイムスタンプが1つも無ければ「同期なし歌詞」として返す。
     */
    fun parse(text: String, source: String): Lyrics? {
        val clean = text.replace("﻿", "").replace("\r\n", "\n").replace('\r', '\n')
        if (clean.isBlank()) return null

        var offset = 0L
        val lines = ArrayList<LyricLine>()
        for (raw in clean.lines()) {
            val line = raw.trim()
            offsetTag.find(line)?.let { offset = it.groupValues[1].toLongOrNull() ?: 0L }
            val tags = timeTag.findAll(line).toList()
            if (tags.isEmpty()) continue
            // 先頭に連続するタイムタグだけを時刻として扱う([00:12.00][01:30.00]歌詞 にも対応)
            var end = 0
            val times = ArrayList<Long>()
            for (t in tags) {
                if (t.range.first != end) break
                times += toMs(t.groupValues[1], t.groupValues[2], t.groupValues[3])
                end = t.range.last + 1
            }
            if (times.isEmpty()) continue
            val body = line.substring(end)

            val words = ArrayList<LyricWord>()
            val wm = wordTag.findAll(body).toList()
            if (wm.isNotEmpty()) {
                for ((i, m) in wm.withIndex()) {
                    val segEnd = wm.getOrNull(i + 1)?.range?.first ?: body.length
                    val seg = body.substring(m.range.last + 1, segEnd)
                    if (seg.isNotEmpty()) words += LyricWord(toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3]), seg)
                }
            }
            val plain = body.replace(wordTag, "").trim()
            for (t in times) lines += LyricLine(t, plain, words)
        }

        if (lines.isNotEmpty()) {
            lines.sortBy { it.timeMs }
            // LRCの offset は「+で歌詞を早く出す」
            return Lyrics(lines, synced = true, source = source, offsetMs = offset)
        }

        // 同期なし歌詞
        val plain = clean.lines()
            .map { it.trimEnd() }
            .filterNot { metaTag.matches(it.trim()) }
            .dropWhile { it.isBlank() }
            .dropLastWhile { it.isBlank() }
        if (plain.isEmpty()) return null
        return Lyrics(plain.map { LyricLine(0, it) }, synced = false, source = source)
    }
}
