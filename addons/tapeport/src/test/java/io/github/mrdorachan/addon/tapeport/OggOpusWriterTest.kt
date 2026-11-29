package io.github.mrdorachan.addon.tapeport

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream

class OggOpusWriterTest {
    /** Opus の TOC から長さを出す（20ms の CELT と、2 フレームの SILK） */
    @Test
    fun tocSamples() {
        assertEquals(960, OpusToc.samples48k(byteArrayOf((31 shl 3).toByte())))
        assertEquals(1920, OpusToc.samples48k(byteArrayOf(((1 shl 3) or 1).toByte(), 0)))
    }

    /** 強制終了のあとに拾った録音の長さ：最後まで書けたページの granule から、pre-skip を引く */
    @Test
    fun durationOfTruncated() {
        val f = File.createTempFile("tape", ".opus")
        try {
            FileOutputStream(f).use { fos ->
                val w = OggOpusWriter(fos)
                w.start()
                repeat(150) { w.writePacket(byteArrayOf((31 shl 3).toByte(), 1, 2, 3)) } // 20ms × 150 = 3 秒
                w.flush()
            }
            assertEquals((3 * 48000 - 312) / 48000.0, OggOpusReader.durationOf(f), 1e-9)
            // 最後のページの途中で切れたファイル：その前のページまで（ページは最後のパケットを 1 つ残して出すので、49 パケットずつ。147 パケット＝2.94 秒）
            val bytes = f.readBytes()
            f.writeBytes(bytes.copyOf(bytes.size - 5))
            assertEquals((147 * 960 - 312) / 48000.0, OggOpusReader.durationOf(f), 1e-9)
        } finally {
            f.delete()
        }
    }

    /**
     * 環境変数 PACKETS（長さ 4 バイト＋中身の並び）のパケットを Ogg に書いて OUT に出す。
     * 出したファイルは ffprobe・ffmpeg で読めるか（CRC と長さ）を外で確かめる。
     */
    @Test
    fun writeFromPackets() {
        // PACKETS と OUT が無いときは飛ばす（飛ばしたことが試験の結果に出る）
        val src = System.getenv("PACKETS")
        val outPath = System.getenv("OUT")
        org.junit.Assume.assumeTrue("PACKETS と OUT を指定したときだけ動かす", src != null && outPath != null)
        val out = File(outPath!!)
        FileOutputStream(out).use { fos ->
            val w = OggOpusWriter(fos)
            w.start()
            DataInputStream(File(src!!).inputStream().buffered()).use { din ->
                while (din.available() > 0) {
                    val n = din.readInt()
                    val p = ByteArray(n)
                    din.readFully(p)
                    w.writePacket(p)
                }
            }
            w.finish()
        }
    }
}
