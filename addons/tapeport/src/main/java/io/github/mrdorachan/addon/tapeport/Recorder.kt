package io.github.mrdorachan.addon.tapeport

import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 1 回の録音。生の音を受け取って Opus にし、`<置き場>/active/<id>.opus` に書き続ける。
 * 止めたら `done/` に移し、横に数のファイル（`<id>.json`）を書く。
 */
class Recorder(
    private val root: File,
    val source: String,
    val clientStartedAt: Long?,
    /** 前の録音の id（GlassPort の再起動のあとの続き。Pocket Tape が /start の continues で渡す） */
    val continues: String? = null,
    /** これより前の時刻の id にしない（前の録音の始めた時刻＋1 秒。消した録音とも id がぶつからないように） */
    notBefore: Long = 0,
    encoderFactory: ((ByteArray) -> Unit) -> PcmEncoder,
) {
    val startedAt: Long
    val id: String

    init {
        // 同じ秒に始めた録音（続き・置き換え・送って消した録音）と名前がぶつからないよう、空いている秒まで進める
        var t = maxOf(System.currentTimeMillis(), notBefore)
        while (true) {
            val name = idOf(t)
            if (!File(File(root, "active"), "$name.opus").exists() && !File(File(root, "done"), "$name.opus").exists()) break
            t += 1000
        }
        startedAt = t
        id = idOf(t)
    }
    private val activeDir = File(root, "active").apply { mkdirs() }
    val file = File(activeDir, "$id.opus")
    private val out = BufferedOutputStream(FileOutputStream(file), 64 * 1024)
    private val writer = OggOpusWriter(out)
    private val encoder: PcmEncoder

    var pcmBytes = 0L; private set
    var chunks = 0; private set
    var gaps = 0; private set
    var longestGapMs = 0L; private set
    var lastAudioAt = startedAt; private set

    init {
        writer.start()
        encoder = encoderFactory { writer.writePacket(it) }
    }

    @Synchronized
    fun add(pcm: ByteArray) {
        val now = System.currentTimeMillis()
        val gap = now - lastAudioAt
        // 送る側は 1 秒前後ごとに送る。3 秒を超えてあいたら途切れに数える
        if (chunks > 0 && gap > 3000) {
            gaps += 1
            longestGapMs = maxOf(longestGapMs, gap)
        }
        lastAudioAt = now
        chunks += 1
        pcmBytes += pcm.size
        encoder.feed(pcm)
    }

    val seconds: Double get() = pcmBytes / 32000.0

    /**
     * 止めて、done/ の .opus と .json を返す。
     * 圧縮か書き込みが失敗しても、書けたページまでを done/ に移して .json を書く（incomplete、stopReason に失敗）。
     */
    @Synchronized
    fun stop(reason: String, clientStats: JSONObject?): Pair<File, File> {
        val ok = runCatching { encoder.finish() }.isSuccess and
            runCatching { writer.finish() }.isSuccess
        runCatching { out.close() }
        val meta = sidecar(if (ok) reason else "$reason+error", clientStats, incomplete = !ok)
        if (!ok) meta.put("seconds", Math.round(OggOpusReader.durationOf(file) * 10) / 10.0)
        return Recorder.finalize(root, file, meta)
    }

    private fun sidecar(reason: String, clientStats: JSONObject?, incomplete: Boolean) = JSONObject()
        .put("id", id)
        .put("app", "Pocket Tape")
        .put("source", source)
        .put("startedAt", iso(startedAt))
        .put("startedAtMs", startedAt)
        .apply { if (clientStartedAt != null) put("clientStartedAtMs", clientStartedAt) }
        .put("endedAt", iso(System.currentTimeMillis()))
        .put("seconds", Math.round(seconds * 10) / 10.0)
        .put("format", "opus 24kbps mono 16kHz in ogg")
        .put("stopReason", reason)
        .put("incomplete", incomplete)
        .apply { if (continues != null) put("continues", continues) }
        .put("received", JSONObject()
            .put("chunks", chunks)
            .put("gaps", gaps)
            .put("longestGapSec", longestGapMs / 1000.0))
        .put("client", clientStats ?: JSONObject())

    companion object {
        fun idOf(ms: Long): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(ms))

        fun parseId(id: String): Long? =
            runCatching { SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(id)?.time }.getOrNull()

        fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date(ms))

        /** active/ のファイルを done/ に移し、数のファイルを書く */
        fun finalize(root: File, active: File, meta: JSONObject): Pair<File, File> {
            val done = File(root, "done").apply { mkdirs() }
            val target = File(done, active.name)
            if (!active.renameTo(target)) {
                active.copyTo(target, overwrite = true)
                active.delete()
            }
            val json = File(done, active.nameWithoutExtension + ".json")
            writeAtomic(json, meta.toString(2))
            return target to json
        }

        /** 一時ファイルに書いてから名前を変える（途中で落ちても前の中身か新しい中身のどちらかが残る） */
        fun writeAtomic(file: File, text: String) {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
            }
        }

        /** 前に落ちたときの止めていない録音の情報（長さは書けたページの granule から、始めた時刻は id から） */
        private fun recoveredMeta(f: File): JSONObject {
            val id = f.nameWithoutExtension
            val meta = JSONObject()
                .put("id", id)
                .put("app", "Pocket Tape")
                .put("stopReason", "recovered")
                .put("incomplete", true)
                .put("endedAt", iso(f.lastModified()))
                .put("seconds", Math.round(OggOpusReader.durationOf(f) * 10) / 10.0)
            parseId(id)?.let { meta.put("startedAtMs", it).put("startedAt", iso(it)) }
            return meta
        }

        /** 前に落ちたときの、止めていない録音を拾う（Ogg はページごとに書いてあるので、そこまでは聞ける） */
        fun recoverLeftovers(root: File): List<Pair<File, File>> {
            val out = ArrayList<Pair<File, File>>()
            // active/ に残った録音（止める前に落ちた）
            File(root, "active").listFiles { f -> f.name.endsWith(".opus") }.orEmpty().forEach { f ->
                runCatching { finalize(root, f, recoveredMeta(f)) }.onSuccess { out += it }
            }
            // done/ に移したあと .json を書く前に落ちた録音
            val done = File(root, "done")
            done.listFiles { f -> f.name.endsWith(".opus") }.orEmpty().forEach { f ->
                val json = File(done, f.nameWithoutExtension + ".json")
                if (!json.exists()) runCatching { writeAtomic(json, recoveredMeta(f).toString(2)); out += f to json }
            }
            // 書きかけの一時ファイル
            done.listFiles { f -> f.name.endsWith(".json.tmp") }.orEmpty().forEach { it.delete() }
            return out
        }
    }
}

/** 生の音を圧縮するもの（端末では [OpusEncoder]。試験では差し替える） */
interface PcmEncoder {
    fun feed(pcm: ByteArray)
    fun finish()
}
