package io.github.mrdorachan.addon.tapeport

import java.io.OutputStream

/**
 * Opus のパケットを Ogg のファイル（.opus、RFC 7845）に書く。
 *
 * - 頭に OpusHead と OpusTags のページを書き、そのあとは音のパケットを溜めて、およそ 1 秒ごとにページにして書く。
 * - ページを書くたびに [out] を flush するので、途中でアプリが落ちても、そこまでは再生できるファイルが残る。
 * - Android の MediaMuxer の Ogg（API 29）ではなく自前で書くのは、途中で落ちたときに残るものを自分で決めるため。
 *
 * @param inputSampleRate 元の音の速さ（16000）。OpusHead に書くだけで、Opus の中の時刻は常に 48kHz で数える
 * @param preSkip 頭で読み飛ばす 48kHz のサンプル数（libopus の既定 312）
 */
class OggOpusWriter(
    private val out: OutputStream,
    private val inputSampleRate: Int = 16000,
    private val channels: Int = 1,
    private val preSkip: Int = 312,
    private val vendor: String = "TapePort",
    private val serial: Int = 0x52656350, // "RecP"
    /** これだけ溜まったらページにする（48kHz のサンプル数。48000 = 1 秒） */
    private val flushEvery: Long = 48000,
) {
    private var sequence = 0
    private var granule = 0L
    private val pending = ArrayList<ByteArray>()
    /** pending のパケットごとの長さ（48kHz のサンプル数） */
    private val pendingLen = ArrayList<Long>()
    private var pendingSamples = 0L
    private var started = false
    private var closed = false

    /** 書いた音の長さ（48kHz のサンプル数） */
    val samples48k: Long get() = granule + pendingSamples

    fun start() {
        check(!started)
        started = true
        writePage(listOf(opusHead()), granule = 0, bos = true)
        writePage(listOf(opusTags()), granule = 0)
        out.flush()
    }

    /** Opus のパケットを 1 つ足す */
    fun writePacket(packet: ByteArray) {
        check(started && !closed)
        require(packet.isNotEmpty()) { "空のパケット" }
        val n = OpusToc.samples48k(packet).toLong()
        pending += packet
        pendingLen += n
        pendingSamples += n
        // 1 ページの区切りの表は 255 個まで。大きなパケットでもあふれないように早めに出す。
        // 最後の 1 つは残す（終わりの印（EOS）のページにパケットを入れるため。RFC 7845 の 4 章）
        val segments = pending.sumOf { it.size / 255 + 1 }
        if (pendingSamples >= flushEvery || segments > 200) flushAllBut(1)
    }

    /** 溜めている分のうち、最後の [keep] 個を残してページにする */
    private fun flushAllBut(keep: Int) {
        val n = pending.size - keep
        if (n <= 0) return
        val packets = pending.subList(0, n).toList()
        val samples = pendingLen.subList(0, n).sum()
        granule += samples
        pendingSamples -= samples
        writePage(packets, granule)
        pending.subList(0, n).clear()
        pendingLen.subList(0, n).clear()
        out.flush()
    }

    /** 溜めている分をページにして書く */
    fun flush(eos: Boolean = false) {
        if (pending.isEmpty() && !eos) return
        granule += pendingSamples
        pendingSamples = 0
        // パケットの終わらないページの granule は -1（RFC 3533）。パケットの無い EOS のページもこれにする
        writePage(pending.toList(), if (pending.isEmpty()) -1L else granule, eos = eos)
        pending.clear()
        pendingLen.clear()
        out.flush()
    }

    /** 終わりの印（EOS）を付けて閉じる。[out] は閉じない */
    fun finish() {
        if (closed) return
        flush(eos = true)
        closed = true
    }

    private fun opusHead(): ByteArray {
        val b = ByteArray(19)
        "OpusHead".toByteArray(Charsets.US_ASCII).copyInto(b, 0)
        b[8] = 1 // 版
        b[9] = channels.toByte()
        le16(b, 10, preSkip)
        le32(b, 12, inputSampleRate)
        le16(b, 16, 0) // 出力の音量の補正
        b[18] = 0 // チャンネルの並び（モノラル・ステレオ）
        return b
    }

    private fun opusTags(): ByteArray {
        val v = vendor.toByteArray(Charsets.UTF_8)
        val b = ByteArray(8 + 4 + v.size + 4)
        "OpusTags".toByteArray(Charsets.US_ASCII).copyInto(b, 0)
        le32(b, 8, v.size)
        v.copyInto(b, 12)
        le32(b, 12 + v.size, 0) // ほかのタグは無し
        return b
    }

    private fun writePage(packets: List<ByteArray>, granule: Long, bos: Boolean = false, eos: Boolean = false) {
        val lacing = ArrayList<Int>()
        for (p in packets) {
            var n = p.size
            while (n >= 255) { lacing += 255; n -= 255 }
            lacing += n
        }
        require(lacing.size <= 255) { "1 ページに入りきらない" }
        val bodySize = packets.sumOf { it.size }
        val page = ByteArray(27 + lacing.size + bodySize)
        "OggS".toByteArray(Charsets.US_ASCII).copyInto(page, 0)
        page[4] = 0
        page[5] = ((if (bos) 2 else 0) or (if (eos) 4 else 0)).toByte()
        le64(page, 6, granule)
        le32(page, 14, serial)
        le32(page, 18, sequence++)
        // 22..25 は CRC（あとで入れる）
        page[26] = lacing.size.toByte()
        lacing.forEachIndexed { i, v -> page[27 + i] = v.toByte() }
        var pos = 27 + lacing.size
        for (p in packets) { p.copyInto(page, pos); pos += p.size }
        le32(page, 22, OggCrc.of(page))
        out.write(page)
    }

    private fun le16(b: ByteArray, at: Int, v: Int) {
        b[at] = v.toByte(); b[at + 1] = (v shr 8).toByte()
    }

    private fun le32(b: ByteArray, at: Int, v: Int) {
        for (i in 0 until 4) b[at + i] = (v shr (8 * i)).toByte()
    }

    private fun le64(b: ByteArray, at: Int, v: Long) {
        for (i in 0 until 8) b[at + i] = (v shr (8 * i)).toByte()
    }
}

/** 書いた Ogg Opus のファイルを読む側（強制終了のあとに拾った録音の長さ） */
object OggOpusReader {
    /**
     * 最後まで書けたページの granule から、音の長さ（秒）を出す。途中で切れた最後のページは数えない。
     * 頭で読み飛ばす分（OpusHead の pre-skip）を引く。読めなければ 0。
     */
    fun durationOf(file: java.io.File): Double = runCatching {
        java.io.RandomAccessFile(file, "r").use { f ->
            val size = f.length()
            var pos = 0L
            var preSkip = 0
            var last = 0L
            val head = ByteArray(27)
            while (pos + 27 <= size) {
                f.seek(pos)
                f.readFully(head)
                if (String(head, 0, 4, Charsets.US_ASCII) != "OggS") break
                val nseg = head[26].toInt() and 0xff
                if (pos + 27 + nseg > size) break
                val lacing = ByteArray(nseg)
                f.readFully(lacing)
                val bodyLen = lacing.sumOf { it.toInt() and 0xff }
                if (pos + 27 + nseg + bodyLen > size) break
                var g = 0L
                for (i in 0 until 8) g = g or ((head[6 + i].toLong() and 0xff) shl (8 * i))
                if (pos == 0L && bodyLen >= 12) {
                    val b = ByteArray(12)
                    f.readFully(b)
                    if (String(b, 0, 8, Charsets.US_ASCII) == "OpusHead") preSkip = (b[10].toInt() and 0xff) or ((b[11].toInt() and 0xff) shl 8)
                }
                if (g >= 0) last = g
                pos += 27 + nseg + bodyLen
            }
            maxOf(0L, last - preSkip) / 48000.0
        }
    }.getOrDefault(0.0)
}

/** Ogg のページの CRC（多項式 0x04c11db7、反転しない） */
internal object OggCrc {
    private val table = IntArray(256) { i ->
        var r = i shl 24
        repeat(8) { r = if (r and 0x80000000.toInt() != 0) (r shl 1) xor 0x04c11db7 else r shl 1 }
        r
    }

    fun of(data: ByteArray): Int {
        var crc = 0
        for (b in data) crc = (crc shl 8) xor table[((crc ushr 24) xor (b.toInt() and 0xff)) and 0xff]
        return crc
    }
}

/** Opus のパケットの頭の 1 バイト（TOC）から、そのパケットの長さを 48kHz のサンプル数で出す（RFC 6716 の 3.1） */
internal object OpusToc {
    fun samples48k(packet: ByteArray): Int {
        val toc = packet[0].toInt() and 0xff
        val config = toc shr 3
        val frame = when {
            config < 12 -> intArrayOf(480, 960, 1920, 2880)[config and 3] // SILK：10・20・40・60ms
            config < 16 -> intArrayOf(480, 960)[config and 1] // ハイブリッド：10・20ms
            else -> intArrayOf(120, 240, 480, 960)[config and 3] // CELT：2.5・5・10・20ms
        }
        val count = when (toc and 3) {
            0 -> 1
            1, 2 -> 2
            else -> if (packet.size > 1) packet[1].toInt() and 0x3f else 1
        }
        return frame * count
    }
}
