package com.prism.player.lyrics

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 音楽ファイルに埋め込まれた歌詞を読む。
 *  - MP3 / WAV / AIFF : ID3v2 の USLT(歌詞)・SYLT(同期歌詞)
 *  - FLAC            : Vorbis Comment の LYRICS / UNSYNCEDLYRICS
 *  - OGG / Opus       : Vorbis Comment(同上)
 *  - M4A / MP4 / ALAC : iTunes 形式の ©lyr
 */
object EmbeddedLyricsReader {

    fun read(context: Context, uri: Uri): Lyrics? = runCatching {
        Source.open(context, uri)?.use { src ->
            val head = src.read(0, 12)
            if (head.size < 8) return@use null
            val magic4 = String(head, 0, 4, Charsets.ISO_8859_1)
            when {
                magic4.startsWith("ID3") -> {
                    val (lyr, end) = readId3(src, 0)
                    // FLAC の前に ID3 が付いているケース
                    lyr ?: run {
                        val m = String(src.read(end, 4), Charsets.ISO_8859_1)
                        if (m == "fLaC") readFlac(src, end) else null
                    }
                }
                magic4 == "fLaC" -> readFlac(src, 0)
                magic4 == "OggS" -> readOgg(src)
                magic4 == "RIFF" || magic4 == "FORM" -> readChunkId3(src)
                String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> readMp4(src)
                else -> null
            }
        }
    }.getOrNull()

    // ================================================================= ランダムアクセス

    private abstract class Source : Closeable {
        abstract val size: Long
        abstract fun read(pos: Long, n: Int): ByteArray

        companion object {
            fun open(ctx: Context, uri: Uri): Source? {
                if (uri.scheme == "file") {
                    val raf = RandomAccessFile(uri.path!!, "r")
                    return ChannelSource(raf.channel, raf)
                }
                val pfd = runCatching { ctx.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
                if (pfd != null) {
                    val fis = FileInputStream(pfd.fileDescriptor)
                    val ch = fis.channel
                    if (runCatching { ch.size() }.getOrDefault(0L) > 0L) return ChannelSource(ch, CloseAll(fis, pfd))
                    fis.close(); pfd.close()
                }
                // ランダムアクセスできない場合は先頭 8MB だけメモリに読む
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { input ->
                    val buf = ByteArray(8 shl 20)
                    var total = 0
                    while (total < buf.size) {
                        val r = input.read(buf, total, buf.size - total)
                        if (r < 0) break
                        total += r
                    }
                    buf.copyOf(total)
                } ?: return null
                return MemorySource(bytes)
            }
        }
    }

    private class CloseAll(vararg val items: Closeable) : Closeable {
        override fun close() = items.forEach { runCatching { it.close() } }
    }

    private class ChannelSource(val ch: FileChannel, val owner: Closeable) : Source() {
        override val size: Long = ch.size()
        override fun read(pos: Long, n: Int): ByteArray {
            if (pos >= size || n <= 0) return ByteArray(0)
            val len = minOf(n.toLong(), size - pos).toInt()
            val bb = ByteBuffer.allocate(len)
            var p = pos
            while (bb.hasRemaining()) {
                val r = ch.read(bb, p)
                if (r <= 0) break
                p += r
            }
            return bb.array().copyOf(bb.position())
        }
        override fun close() = owner.close()
    }

    private class MemorySource(val data: ByteArray) : Source() {
        override val size: Long = data.size.toLong()
        override fun read(pos: Long, n: Int): ByteArray {
            if (pos >= size || n <= 0) return ByteArray(0)
            val end = minOf(size, pos + n).toInt()
            return data.copyOfRange(pos.toInt(), end)
        }
        override fun close() {}
    }

    // ================================================================= バイト操作

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun be32(b: ByteArray, i: Int) = (u8(b, i) shl 24) or (u8(b, i + 1) shl 16) or (u8(b, i + 2) shl 8) or u8(b, i + 3)
    private fun be24(b: ByteArray, i: Int) = (u8(b, i) shl 16) or (u8(b, i + 1) shl 8) or u8(b, i + 2)
    private fun le32(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8) or (u8(b, i + 2) shl 16) or (u8(b, i + 3) shl 24)
    private fun syncsafe(b: ByteArray, i: Int) =
        ((u8(b, i) and 0x7F) shl 21) or ((u8(b, i + 1) and 0x7F) shl 14) or ((u8(b, i + 2) and 0x7F) shl 7) or (u8(b, i + 3) and 0x7F)

    /** ID3 の非同期化(0xFF 0x00 → 0xFF)を戻す */
    private fun unsync(b: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(b.size)
        var i = 0
        while (i < b.size) {
            out.write(b[i].toInt())
            if (u8(b, i) == 0xFF && i + 1 < b.size && b[i + 1].toInt() == 0) i++
            i++
        }
        return out.toByteArray()
    }

    // ================================================================= ID3v2

    private class Id3Result(var uslt: String? = null, var sylt: List<LyricLine>? = null)

    /** @return (歌詞, タグの終端位置) */
    private fun readId3(src: Source, at: Long): Pair<Lyrics?, Long> {
        val h = src.read(at, 10)
        if (h.size < 10 || String(h, 0, 3, Charsets.ISO_8859_1) != "ID3") return null to at
        val ver = u8(h, 3)
        val flags = u8(h, 5)
        val size = syncsafe(h, 6)
        val end = at + 10 + size + if (flags and 0x10 != 0) 10 else 0
        if (size <= 0 || size > (64 shl 20)) return null to end
        var tag = src.read(at + 10, size)
        if (ver < 4 && flags and 0x80 != 0) tag = unsync(tag)

        var p = 0
        if (flags and 0x40 != 0 && ver >= 3 && tag.size >= 4) {
            p = if (ver == 3) be32(tag, 0) + 4 else syncsafe(tag, 0)
        }
        val res = Id3Result()
        val idLen = if (ver == 2) 3 else 4
        val hdrLen = if (ver == 2) 6 else 10
        while (p + hdrLen <= tag.size) {
            if (tag[p].toInt() == 0) break // パディング
            val id = String(tag, p, idLen, Charsets.ISO_8859_1)
            val fsize = when (ver) {
                2 -> be24(tag, p + 3)
                3 -> be32(tag, p + 4)
                else -> syncsafe(tag, p + 4)
            }
            val fflags2 = if (ver >= 3) u8(tag, p + 9) else 0
            val start = p + hdrLen
            if (fsize <= 0 || start + fsize > tag.size) break
            var data = tag.copyOfRange(start, start + fsize)
            if (ver == 4) {
                if (fflags2 and 0x01 != 0 && data.size > 4) data = data.copyOfRange(4, data.size) // データ長指示子
                if (fflags2 and 0x02 != 0) data = unsync(data)
            }
            when (id) {
                "USLT", "ULT" -> if (res.uslt == null) res.uslt = parseUslt(data)
                "SYLT", "SLT" -> if (res.sylt == null) res.sylt = parseSylt(data)
            }
            p = start + fsize
        }

        val usltLyrics = res.uslt?.let { LrcParser.parse(it, "埋め込み歌詞") }
        val lyr = when {
            usltLyrics?.synced == true -> usltLyrics
            !res.sylt.isNullOrEmpty() -> Lyrics(res.sylt!!, synced = true, source = "埋め込み同期歌詞")
            else -> usltLyrics
        }
        return lyr to end
    }

    private fun parseUslt(d: ByteArray): String? {
        if (d.size < 5) return null
        val enc = u8(d, 0)
        val descEnd = terminator(d, 4, enc)
        val textStart = descEnd + termLen(enc)
        if (textStart > d.size) return null
        return TextDecoder.decodeId3(enc, d, textStart, d.size).takeIf { it.isNotBlank() }
    }

    private fun parseSylt(d: ByteArray): List<LyricLine>? {
        if (d.size < 7) return null
        val enc = u8(d, 0)
        val format = u8(d, 4) // 1 = MPEGフレーム, 2 = ミリ秒
        if (format != 2) return null
        var p = terminator(d, 6, enc) + termLen(enc)
        val out = ArrayList<LyricLine>()
        while (p < d.size) {
            val tEnd = terminator(d, p, enc)
            val text = TextDecoder.decodeId3(enc, d, p, tEnd)
            p = tEnd + termLen(enc)
            if (p + 4 > d.size) break
            val ms = be32(d, p).toLong() and 0xFFFFFFFFL
            p += 4
            out += LyricLine(ms, text.trim('\n', '\r'))
        }
        return out.sortedBy { it.timeMs }.takeIf { it.isNotEmpty() }
    }

    private fun termLen(enc: Int) = if (enc == 1 || enc == 2) 2 else 1

    private fun terminator(d: ByteArray, from: Int, enc: Int): Int {
        if (enc == 1 || enc == 2) {
            var i = from
            while (i + 1 < d.size) {
                if (d[i].toInt() == 0 && d[i + 1].toInt() == 0) return i
                i += 2
            }
            return d.size
        }
        var i = from
        while (i < d.size && d[i].toInt() != 0) i++
        return i
    }

    /** WAV / AIFF の中の "id3 " チャンク */
    private fun readChunkId3(src: Source): Lyrics? {
        val head = src.read(0, 12)
        val isRiff = String(head, 0, 4, Charsets.ISO_8859_1) == "RIFF"
        var p = 12L
        repeat(64) {
            val ch = src.read(p, 8)
            if (ch.size < 8) return null
            val id = String(ch, 0, 4, Charsets.ISO_8859_1)
            val len = (if (isRiff) le32(ch, 4) else be32(ch, 4)).toLong() and 0xFFFFFFFFL
            if (id.equals("id3 ", true) || id == "ID32") return readId3(src, p + 8).first
            p += 8 + len + (len and 1)
            if (p >= src.size) return null
        }
        return null
    }

    // ================================================================= FLAC / OGG (Vorbis Comment)

    private fun readFlac(src: Source, at: Long): Lyrics? {
        var p = at + 4
        repeat(128) {
            val h = src.read(p, 4)
            if (h.size < 4) return null
            val last = u8(h, 0) and 0x80 != 0
            val type = u8(h, 0) and 0x7F
            val len = be24(h, 1)
            if (type == 4) return parseVorbisComment(src.read(p + 4, len), 0)
            p += 4 + len
            if (last) return null
        }
        return null
    }

    private fun readOgg(src: Source): Lyrics? {
        var p = 0L
        val packets = ArrayList<ByteArray>()
        val cur = java.io.ByteArrayOutputStream()
        var serial = -1
        var budget = 32 shl 20
        while (packets.size < 2 && budget > 0) {
            val h = src.read(p, 27)
            if (h.size < 27 || String(h, 0, 4, Charsets.ISO_8859_1) != "OggS") break
            val pageSerial = le32(h, 14)
            val nseg = u8(h, 26)
            val table = src.read(p + 27, nseg)
            var dataPos = p + 27 + nseg
            val mine = serial == -1 || pageSerial == serial
            if (serial == -1) serial = pageSerial
            for (i in 0 until nseg) {
                val l = u8(table, i)
                if (mine) {
                    cur.write(src.read(dataPos, l))
                    if (l < 255) {
                        packets += cur.toByteArray(); cur.reset()
                        if (packets.size >= 2) break
                    }
                }
                dataPos += l
                budget -= l
            }
            p = p + 27 + nseg + (0 until nseg).sumOf { u8(table, it) }
        }
        val pkt = packets.getOrNull(1) ?: return null
        return when {
            pkt.size > 7 && pkt[0].toInt() == 3 && String(pkt, 1, 6, Charsets.ISO_8859_1) == "vorbis" -> parseVorbisComment(pkt, 7)
            pkt.size > 8 && String(pkt, 0, 8, Charsets.ISO_8859_1) == "OpusTags" -> parseVorbisComment(pkt, 8)
            else -> null
        }
    }

    private fun parseVorbisComment(d: ByteArray, start: Int): Lyrics? {
        var p = start
        if (p + 4 > d.size) return null
        p += 4 + le32(d, p) // vendor
        if (p + 4 > d.size) return null
        val count = le32(d, p); p += 4
        var synced: String? = null
        var plain: String? = null
        for (i in 0 until count) {
            if (p + 4 > d.size) break
            val len = le32(d, p); p += 4
            if (len < 0 || p + len > d.size) break
            val s = String(d, p, len, Charsets.UTF_8)
            p += len
            val eq = s.indexOf('=')
            if (eq <= 0) continue
            val key = s.substring(0, eq).uppercase()
            val value = s.substring(eq + 1)
            when {
                key == "SYNCEDLYRICS" -> synced = value
                key == "LYRICS" || key == "UNSYNCEDLYRICS" || key == "UNSYNCED LYRICS" || key.startsWith("LYRICS") ->
                    if (plain == null) plain = value
            }
        }
        synced?.let { LrcParser.parse(it, "埋め込み同期歌詞") }?.let { return it }
        return plain?.let { LrcParser.parse(it, "埋め込み歌詞") }
    }

    // ================================================================= MP4 / M4A

    private val LYR = "©lyr"
    private val CONTAINERS = setOf("moov", "udta", "meta", "ilst", LYR)

    private fun readMp4(src: Source): Lyrics? {
        val text = findMp4Lyrics(src, 0, src.size, 0) ?: return null
        return LrcParser.parse(text, "埋め込み歌詞")
    }

    private fun findMp4Lyrics(src: Source, start: Long, end: Long, depth: Int): String? {
        if (depth > 6) return null
        var p = start
        while (p + 8 <= end) {
            val h = src.read(p, 16)
            if (h.size < 8) return null
            var size = be32(h, 0).toLong() and 0xFFFFFFFFL
            val type = String(h, 4, 4, Charsets.ISO_8859_1)
            var hdr = 8L
            if (size == 1L && h.size >= 16) {
                size = (be32(h, 8).toLong() shl 32) or (be32(h, 12).toLong() and 0xFFFFFFFFL)
                hdr = 16
            } else if (size == 0L) {
                size = end - p
            }
            if (size < hdr) return null
            when {
                type == "data" && depth > 0 -> {
                    val len = (size - hdr - 8).toInt().coerceIn(0, 4 shl 20)
                    return String(src.read(p + hdr + 8, len), Charsets.UTF_8)
                }
                type in CONTAINERS -> {
                    var childStart = p + hdr
                    if (type == "meta") {
                        // iTunes の meta はフルボックス(version/flags の4バイトが付く)
                        val v = src.read(childStart, 4)
                        if (v.size == 4 && be32(v, 0) == 0) childStart += 4
                    }
                    val found = findMp4Lyrics(src, childStart, p + size, depth + 1)
                    if (found != null) return found
                }
            }
            p += size
        }
        return null
    }
}

/** 日本語ファイルで多い Shift_JIS も自動判定する文字コード変換 */
object TextDecoder {
    private val SJIS: Charset? = runCatching { Charset.forName("MS932") }.getOrNull()
        ?: runCatching { Charset.forName("Shift_JIS") }.getOrNull()
    private val EUCJP: Charset? = runCatching { Charset.forName("EUC-JP") }.getOrNull()

    private fun strict(cs: Charset, b: ByteArray, from: Int, to: Int): String? = try {
        cs.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(b, from, to - from)).toString()
    } catch (_: CharacterCodingException) { null }

    /** BOM・UTF-8・Shift_JIS・EUC-JP の順に試す */
    fun decodeAuto(b: ByteArray, from: Int = 0, to: Int = b.size): String {
        if (to - from >= 3 && u(b[from]) == 0xEF && u(b[from + 1]) == 0xBB && u(b[from + 2]) == 0xBF)
            return String(b, from + 3, to - from - 3, Charsets.UTF_8)
        if (to - from >= 2 && u(b[from]) == 0xFF && u(b[from + 1]) == 0xFE)
            return String(b, from + 2, to - from - 2, Charsets.UTF_16LE)
        if (to - from >= 2 && u(b[from]) == 0xFE && u(b[from + 1]) == 0xFF)
            return String(b, from + 2, to - from - 2, Charsets.UTF_16BE)
        var ascii = true
        for (i in from until to) if (b[i] < 0) { ascii = false; break }
        if (ascii) return String(b, from, to - from, Charsets.US_ASCII)
        strict(Charsets.UTF_8, b, from, to)?.let { return it }
        SJIS?.let { cs -> strict(cs, b, from, to)?.let { return it } }
        EUCJP?.let { cs -> strict(cs, b, from, to)?.let { return it } }
        return String(b, from, to - from, SJIS ?: Charsets.ISO_8859_1)
    }

    fun decodeId3(enc: Int, b: ByteArray, from: Int, to: Int): String {
        if (from >= to) return ""
        return when (enc) {
            1 -> {
                if (to - from >= 2 && u(b[from]) == 0xFE && u(b[from + 1]) == 0xFF) String(b, from + 2, to - from - 2, Charsets.UTF_16BE)
                else if (to - from >= 2 && u(b[from]) == 0xFF && u(b[from + 1]) == 0xFE) String(b, from + 2, to - from - 2, Charsets.UTF_16LE)
                else String(b, from, to - from, Charsets.UTF_16LE)
            }
            2 -> String(b, from, to - from, Charsets.UTF_16BE)
            3 -> String(b, from, to - from, Charsets.UTF_8)
            // 0 = 本来は ISO-8859-1 だが、日本の古いタグは Shift_JIS が多いので自動判定
            else -> decodeAuto(b, from, to)
        }.trimEnd('\u0000')
    }

    private fun u(x: Byte) = x.toInt() and 0xFF
}
