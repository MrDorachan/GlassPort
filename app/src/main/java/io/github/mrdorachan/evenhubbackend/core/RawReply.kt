package io.github.mrdorachan.evenhubbackend.core

/**
 * JSON 以外の応答（中継のように、外の API の中身をそのまま返すとき）。
 * [BridgeModule.handleRaw] が返し、[BridgeHttpServer] が CORS などを付けて送る。
 */
class RawReply(
    val status: Int,
    val mime: String,
    val body: ByteArray,
    val headers: Map<String, String> = emptyMap(),
)
