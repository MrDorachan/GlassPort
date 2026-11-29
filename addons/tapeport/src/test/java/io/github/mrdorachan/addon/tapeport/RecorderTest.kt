package io.github.mrdorachan.addon.tapeport

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

class RecorderTest {
    /** 20ms の CELT のパケットを返す試験用の圧縮（[failAt] 回目の feed で失敗する） */
    private class FakeEncoder(val onPacket: (ByteArray) -> Unit, val failAt: Int = -1, val failFinish: Boolean = false) : PcmEncoder {
        var n = 0
        override fun feed(pcm: ByteArray) {
            if (++n == failAt) throw IllegalStateException("encoder failed")
            repeat(pcm.size / 640) { onPacket(byteArrayOf((31 shl 3).toByte(), 1, 2, 3)) } // 640 バイト = 20ms
        }
        override fun finish() { if (failFinish) throw IllegalStateException("finish failed") }
    }

    private fun tmpRoot(): File = Files.createTempDirectory("tape").toFile()

    /** 圧縮の終わりで失敗しても、書けた分が done/ に移り、.json が書かれる */
    @Test
    fun stopAfterEncoderFailure() {
        val root = tmpRoot()
        try {
            val r = Recorder(root, "glasses", 123L) { FakeEncoder(it, failFinish = true) }
            r.add(ByteArray(32000 * 3)) // 3 秒
            val (opus, json) = r.stop("stopped", null)
            assertTrue(opus.exists() && json.exists())
            assertFalse(File(File(root, "active"), opus.name).exists())
            val j = JSONObject(json.readText())
            assertEquals("stopped+error", j.getString("stopReason"))
            assertTrue(j.getBoolean("incomplete"))
            assertEquals(123L, j.getLong("clientStartedAtMs"))
        } finally { root.deleteRecursively() }
    }

    /** done/ に移したあと .json を書く前に落ちた録音も、起動のときに拾う。書きかけの一時ファイルは消す */
    @Test
    fun recoverOrphanInDone() {
        val root = tmpRoot()
        try {
            val r = Recorder(root, "glasses", null) { FakeEncoder(it) }
            r.add(ByteArray(32000 * 2))
            val (opus, json) = r.stop("stopped", null)
            json.delete()
            val tmp = File(opus.parentFile, json.name + ".tmp").apply { writeText("{") }
            val got = Recorder.recoverLeftovers(root)
            assertEquals(1, got.size)
            assertTrue(json.exists())
            assertEquals("recovered", JSONObject(json.readText()).getString("stopReason"))
            assertFalse(tmp.exists())
        } finally { root.deleteRecursively() }
    }

    /** 最後のページ（EOS）にはパケットが入り、granule は書いた音の長さ（-1 ではない） */
    @Test
    fun eosPageHasPacketAndGranule() {
        val root = tmpRoot()
        try {
            val r = Recorder(root, "glasses", null) { FakeEncoder(it) }
            r.add(ByteArray(32000 * 3)) // 150 パケット、48000 サンプルごとにページを出す
            val (opus, _) = r.stop("stopped", null)
            val pages = pagesOf(opus)
            val last = pages.last()
            assertTrue("EOS の印", last.flags and 4 != 0)
            assertTrue("EOS のページにパケット", last.packets > 0)
            assertEquals(3L * 48000, last.granule)
            // EOS より前のページの granule は増え続ける
            val g = pages.drop(2).map { it.granule }
            assertEquals(g.sorted(), g)
        } finally { root.deleteRecursively() }
    }

    private class Page(val flags: Int, val granule: Long, val packets: Int)

    private fun pagesOf(f: File): List<Page> {
        val out = ArrayList<Page>()
        RandomAccessFile(f, "r").use { raf ->
            var pos = 0L
            val head = ByteArray(27)
            while (pos + 27 <= raf.length()) {
                raf.seek(pos); raf.readFully(head)
                val nseg = head[26].toInt() and 0xff
                val lacing = ByteArray(nseg); raf.readFully(lacing)
                var g = 0L
                for (i in 0 until 8) g = g or ((head[6 + i].toLong() and 0xff) shl (8 * i))
                val packets = lacing.count { (it.toInt() and 0xff) < 255 }
                out += Page(head[5].toInt() and 0xff, g, packets)
                pos += 27 + nseg + lacing.sumOf { it.toInt() and 0xff }
            }
        }
        return out
    }
}
