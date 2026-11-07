# TakeMotions Media Bridge

[English](#english) | [日本語](#日本語)

## English

The code in this folder is based on [TakeMotions Media Bridge](https://github.com/r-tkbyc/takemotions-media-bridge) (commit [900a26f](https://github.com/r-tkbyc/takemotions-media-bridge/tree/900a26fc9657), MIT License), modified for GlassPort. See [LICENSE](LICENSE).

Most of the code based on Media Bridge is in this folder. Parts of it also remain in other files of GlassPort (such as `core/BridgeHttpServer.kt`, parts of `MainActivity.kt`, and `info_box.xml` and `inner_box.xml` in `res/drawable`).

| Folder | Used by | Contents |
| --- | --- | --- |
| `app/` | GlassPort | `BridgeService` (runs in the background and serves requests), `BootReceiver` (starts it again after a restart), `MediaAccessService` (receives notification access) |
| `tuneport/` | TunePort | `MediaReader` (reads the song that's playing) |

## 日本語

このフォルダのコードは、[TakeMotions Media Bridge](https://github.com/r-tkbyc/takemotions-media-bridge)（コミット [900a26f](https://github.com/r-tkbyc/takemotions-media-bridge/tree/900a26fc9657)、MIT ライセンス）を元にし、GlassPort に合わせて変更したものです。ライセンスは [LICENSE](LICENSE) です。

Media Bridge を元にしたコードの多くはこのフォルダにあり、GlassPort のほかのファイル（`core/BridgeHttpServer.kt`、`MainActivity.kt` の一部、`res/drawable` の `info_box.xml`・`inner_box.xml` など）にも一部が残っています。

| フォルダ | 使う所 | 中身 |
| --- | --- | --- |
| `app/` | GlassPort | `BridgeService`（常駐してリクエストに応答する）、`BootReceiver`（スマホの再起動のあとに立ち上げ直す）、`MediaAccessService`（通知へのアクセスを受ける） |
| `tuneport/` | TunePort | `MediaReader`（再生中の曲を読む） |
