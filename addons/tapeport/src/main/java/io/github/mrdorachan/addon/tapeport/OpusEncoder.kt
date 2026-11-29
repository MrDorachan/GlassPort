package io.github.mrdorachan.addon.tapeport

import android.media.MediaCodec
import android.media.MediaFormat

/**
 * 16kHz・16bit・モノラルの生の音を、Android の標準の Opus の圧縮（MediaCodec、Android 10 から）で Opus のパケットにする。
 * できたパケットは [onPacket] に渡す（Ogg に書くのは [OggOpusWriter]）。
 */
class OpusEncoder(
    private val sampleRate: Int = 16000,
    bitrate: Int = 24000,
    private val onPacket: (ByteArray) -> Unit,
) : PcmEncoder {
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
    private val info = MediaCodec.BufferInfo()
    private var samplesIn = 0L
    private var ended = false

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    /** 生の音（16bit・リトルエンディアン）を足す */
    override fun feed(pcm: ByteArray) {
        check(!ended)
        var off = 0
        while (off < pcm.size) {
            val idx = codec.dequeueInputBuffer(10_000)
            if (idx < 0) { drain(); continue }
            val buf = codec.getInputBuffer(idx)!!
            buf.clear()
            val n = minOf(buf.remaining() and 1.inv(), pcm.size - off)
            buf.put(pcm, off, n)
            codec.queueInputBuffer(idx, 0, n, samplesIn * 1_000_000L / sampleRate, 0)
            samplesIn += n / 2
            off += n
            drain()
        }
    }

    /** 残りを出し切って終える */
    override fun finish() {
        if (ended) return
        ended = true
        while (true) {
            val idx = codec.dequeueInputBuffer(10_000)
            if (idx >= 0) {
                codec.queueInputBuffer(idx, 0, 0, samplesIn * 1_000_000L / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                break
            }
            drain()
        }
        // 出し切るまで。終わりの印が来ないときも 5 秒で打ち切る（それまでに書けた分は残る）
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!drain(waitUs = 10_000, untilEos = true)) { if (System.nanoTime() > deadline) break }
        codec.stop()
        codec.release()
    }

    /** 出てきたパケットを渡す。終わりの印まで来たら true */
    private fun drain(waitUs: Long = 0, untilEos: Boolean = false): Boolean {
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, waitUs)
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) return false
            if (idx < 0) continue // 形式の変更など
            val buf = codec.getOutputBuffer(idx)!!
            // 頭の設定のかけら（CODEC_CONFIG）は Ogg の OpusHead を自分で書くので使わない
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                val packet = ByteArray(info.size)
                buf.position(info.offset)
                buf.get(packet)
                onPacket(packet)
            }
            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            codec.releaseOutputBuffer(idx, false)
            if (eos) return true
            if (!untilEos && waitUs == 0L) continue
        }
    }
}
