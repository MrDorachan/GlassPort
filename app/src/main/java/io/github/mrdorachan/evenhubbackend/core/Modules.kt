package io.github.mrdorachan.evenhubbackend.core

/**
 * 本体が必ず受け持つ機能の一覧（アドオンを入れなくても使える）。
 * /device はスマホの基本の情報。/health と /addons は [BridgeHttpServer] が受け持つ。
 * 再生中の曲（/media）はアドオンの TunePort。
 */
object Modules {
    val all: List<BridgeModule> = listOf(DeviceModule)
}
