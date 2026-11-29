# GlassPort PC ブリッジ

[English](README.md)

GlassPort PC ブリッジは、同じ Wi‑Fi のスマホの GlassPort と Windows の PC をつなぐアプリです。起動すると裏で動き、設定の画面をブラウザで開きます。

- **TapePort（録音）**：スマホの TapePort が保存した録音（Ogg Opus の音と、名前・長さの記録）を、PC のフォルダに取得します。スマホが同じ Wi‑Fi に入ると、自動で取得します。
- **KeyPort（登録 API）**：PC で「登録 API」（呼び出す Web API の URL と認証）を作り、連携しているスマホの KeyPort に届けます。
- **AI エージェントから使える**：録音の一覧・取得・音のファイル、スマホの状態、登録 API を、コマンドと REST API で扱えます。結果は JSON で返ります（「AI エージェントから使う」）。

スマホとの連携は、GlassPort の設定の［PC 連携］で 1 台 1 回です。

GlassPort と GlassPort PC ブリッジは、Even Realities の公式の製品ではありません。Even Realities と Even G2 は Even Realities の商標です。

## 推奨動作環境

| 項目 | 内容 |
| --- | --- |
| PC | Windows 11（64 ビット） |
| スマホ | GlassPort 1.1.0 以降を入れた Android のスマホ。PC と同じ Wi‑Fi につなぐ |

Node.js は zip に入っています。別にインストールしなくても動きます。

## インストール

1. `GlassPort-PC-Bridge-<バージョン>-windows.zip` をダウンロードする。
2. zip を右クリックし、［すべて展開］で好きなフォルダに展開する。
3. 展開したフォルダの `GlassPort PC Bridge.exe` をダブルクリックする。
   PC ブリッジが裏で起動し、ブラウザで設定の画面（`http://127.0.0.1:8780/`）が開きます。

初めて起動したとき：

- Windows のファイアウォールの確認（「Node.js JavaScript Runtime」）が出たら、PC がつないでいるネットワークにチェックを入れて［アクセスを許可する］を押します（スマホとの通信に使います）。家の Wi‑Fi は、ふつう**プライベート ネットワーク**です。
- 「Windows によって PC が保護されました」と出たら、［詳細情報］→［実行］を押します。

### 新しいバージョンにする

1. 画面の［終了］で PC ブリッジを終了する。
2. 新しい zip を展開し、新しいフォルダの `GlassPort PC Bridge.exe` をダブルクリックする。
3. 前のフォルダを削除する。

連携したスマホ・登録 API・設定は `%LOCALAPPDATA%\GlassPortBridge` にあるので、そのまま使えます。

### アンインストール

1. 画面の［終了］で PC ブリッジを終了する。
2. 展開したフォルダを削除する。
3. 連携したスマホ・登録 API・設定も消すときは、`%LOCALAPPDATA%\GlassPortBridge` を削除する。

取得した録音は、保存先のフォルダ（既定は `ドキュメント\GlassPort\Recordings`）に残ります。

## 起動と終了

| 操作 | やり方 |
| --- | --- |
| 起動する | `GlassPort PC Bridge.exe` をダブルクリック。すでに動いていれば、設定の画面だけを開きます |
| ブラウザを開かずに起動する | `pc-bridge.cmd start --no-browser`（AI エージェントやスクリプトから使うとき） |
| 設定の画面を開く | ブラウザで `http://127.0.0.1:8780/` |
| 終了する | 設定の画面の右上の［終了］、または `pc-bridge.cmd stop` |

### 自動で起動したいとき

Windows にサインインしたときに起動するには、スタートアップのフォルダにショートカットを置きます。

1. `GlassPort PC Bridge.exe` を右クリックし、［その他のオプションを確認］→［ショートカットの作成］を押す。
2. Windows キー＋R を押し、`shell:startup` と入力して Enter を押す。スタートアップのフォルダが開きます。
3. 1 で作ったショートカットを、スタートアップのフォルダへ移す。

起動のたびにブラウザを開かないときは、ショートカットを右クリックして［プロパティ］を押し、［リンク先］の最後に ` --no-browser` を足します。

## スマホと連携する

1. 設定の画面の［スマホ］で［スマホを追加］を押す。6 桁の番号が出ます（5 分有効）。
2. スマホの GlassPort で［設定］→［PC 連携］→［PC と連携する］を押し、番号を入力して［連携する］を押す。
3. 連携すると、設定の画面の［スマホ］に 1 台 1 行で出ます。

スマホが PC と同じ Wi‑Fi にいるあいだ、スマホの GlassPort が PC ブリッジにつなぎ続けます。PC ブリッジはそのつながりで、録音の取得と登録 API の受け渡しをします。

連携を解除するときは、設定の画面の［スマホ］の［連携を解除］か、スマホの［PC 連携］の［連携を解除する］を押します。

## 録音を取得する（TapePort）

| 取得のしかた | 内容 |
| --- | --- |
| 自動で取得する | オン（既定）なら、スマホが同じ Wi‑Fi に入ると、まだ取得していない録音をすぐ取得します。［TapePort］の「自動で取得する」で切り替えます |
| ［取得］ | ［TapePort］の［取得］。スマホが同じ Wi‑Fi にいるときに押せます |
| コマンド・REST API | `pc-bridge.cmd fetch --wait`、`POST /api/v1/tapeport/fetch?wait=1`（「AI エージェントから使う」） |

| 項目 | 内容 |
| --- | --- |
| 保存先のフォルダ | 既定は `%USERPROFILE%\Documents\GlassPort\Recordings`。［TapePort］の「保存先のフォルダ」の［変更］で変えます。書き込めるかを確かめてから変え、変えたあとの録音から新しいフォルダに置きます（前の録音はそのまま） |
| ファイルの置き方 | `<保存先>\<日付>\<録音の id>.opus` と `.json`。日付は録音を始めた日です。録音に名前を付けると `<録音の id> <名前>.opus` と `.json` になり、名前を変えるとファイル名も変わります（ファイル名に使えない文字は `_`）。印（★）は `.json` の `star` に入ります |
| 届いた録音 | ［TapePort］の一覧（1 つの録音を 1 行。行を押すと再生） |

## 登録 API を届ける（KeyPort）

KeyPort は、スマホのプラグインアプリが鍵を持たずに認証の要る Web API を呼べるようにする GlassPort のアドオンです。PC ブリッジで作った登録 API は、連携しているスマホの KeyPort すべてに、暗号化して届きます。登録 API を直すと、同じ Wi‑Fi にいるスマホにすぐ届きます。

登録 API は、設定の画面の［KeyPort］で［追加］を押して作ります。コマンドと REST API でも作れます（「AI エージェントから使う」）。

### 認証の種類

| 種類（`auth`） | 送る形 | 入力する項目 | 使う API の例 |
| --- | --- | --- | --- |
| なし（`none`） | 認証を付けない | なし | 認証の要らない API |
| API キー（`apikey`） | ヘッダー `<名前>: <値>`、またはクエリ `?<名前>=<値>`。複数を組み合わせられる | API キーごとに、入れる場所（ヘッダー・クエリ）、名前、値 | Cloudflare Access のサービストークン（ヘッダー `CF-Access-Client-Id` と `CF-Access-Client-Secret`）、Google Maps Platform（クエリ `key`）、OpenWeatherMap（クエリ `appid`） |
| Bearer トークン（`bearer`） | ヘッダー `Authorization: Bearer <トークン>` | トークン | GitHub の REST API（個人用アクセストークン） |
| Basic 認証（`basic`） | ヘッダー `Authorization: Basic <ユーザー名:パスワード の Base64>` | ユーザー名、パスワード | Jira Cloud の REST API（ユーザー名はメールアドレス、パスワードは API トークン） |

トークン・パスワード・API キーの値は、画面にも REST API の応答にも出ません。

認証のほかに決まったヘッダーを求める API は、「付けるヘッダー」に入れます。

| API | 認証 | 付けるヘッダー |
| --- | --- | --- |
| Notion API | Bearer トークン（インテグレーションのトークン） | `Notion-Version: 2026-03-11` |
| Claude API | API キー（ヘッダー `x-api-key`） | `anthropic-version: 2023-06-01` |

### ヘッダー

| 項目 | 内容 |
| --- | --- |
| 付けるヘッダー（`headers`） | 決まった名前と値。KeyPort が毎回相手に付けます。値は秘密ではないので、画面と REST API に出ます |
| アプリから渡すヘッダー（`passHeaders`） | ヘッダーの名前の一覧。プラグインアプリが送ったヘッダーのうち、この一覧にある名前だけを相手に渡します。`X-Trace-*` のように終わりを `*` にすると、頭が同じ名前をまとめて書けます |
| アプリに返すヘッダー（`returnHeaders`） | ヘッダーの名前の一覧。相手の応答のヘッダーのうち、この一覧にある名前だけをアプリに返します（例 `ETag`、`X-RateLimit-*`） |

- 付けるヘッダーとアプリから渡すヘッダーに使えない名前：`Authorization`、`Host`、`Cookie`、`Content-Length`、`Connection`、`Transfer-Encoding`、`Proxy-Authorization`、API キーで付けるヘッダーの名前。アプリから渡すヘッダーには、`X-Relay-Key`、`X-Backend-Token`、`Origin`、`Referer` も使えません。
- アプリに返すヘッダーに使えない名前：`Set-Cookie`、`Content-Length`、`Transfer-Encoding`、`Connection`、`Content-Encoding`、`Keep-Alive`、`Access-Control-` で始まるもの、`X-Relay-` で始まるもの。
- アプリが本文と一緒に送る `Content-Type` は、一覧に関係なく渡します。

### 応答と証明書

| 項目 | 既定 | 範囲 | 内容 |
| --- | --- | --- | --- |
| つなぐまで待つ時間（`connectSec`） | 10 秒 | 1〜30 秒 | 相手につながるまで待つ時間 |
| 読み込みを待つ時間（`readSec`） | 15 秒 | 1〜120 秒 | 相手の応答を待つ時間 |
| 応答の大きさの上限（`maxMb`） | 5 MB | 1〜20 MB | これを超える応答は返さず、`502 upstream failed` にします |
| キャッシュする時間（`cacheSec`） | 300 秒 | 0〜86400 秒 | 読んだ応答を覚えておく時間。0 にすると毎回相手に取りに行きます |
| クライアント証明書（`cert`） | なし | — | 相手がクライアント証明書を求めるとき（mTLS）に使う .p12 のファイルとパスワード |
| 信頼する CA（`ca`） | なし | — | 相手のサーバーが自分の CA で作った証明書を使うときの、CA の証明書（PEM） |

証明書の中身とパスワードは、画面にも REST API の応答にも出ません（ファイルの名前だけを出します）。

### プラグインアプリに使ってよいと許すとき

- プラグインアプリが登録 API を使おうとすると、スマホの KeyPort に確認が出ます（アプリの表示名・6 桁の番号・使う登録 API）。表示名はアプリが自分で名乗るものなので、［許可］の前に、番号がアプリの画面の番号と同じかを確かめます。
- プラグインアプリが KeyPort のキーを URL のクエリ（`?_key=`）で送ると、URL を記録する所（アプリのログ、ブラウザの履歴）にキーが残ります。できるだけヘッダー `X-Relay-Key` で送ります。
- 許可したアプリは、スマホの KeyPort の一覧の「使うアプリ」から［接続を解除］できます。

## AI エージェントから使う

PC ブリッジは、コマンド（`pc-bridge.cmd`）と REST API（`http://127.0.0.1:8780/api/`）で操作できます。どちらも結果を JSON で返すので、Claude Code などシェルを使える AI エージェントやスクリプトから、そのまま使えます。

- 録音の一覧に、PC の中のファイルの場所（`files.audio`・`files.meta`）が入ります。AI エージェントは、その音のファイルを文字起こしなどに使えます。
- `fetch --wait` は、スマホから取得し終えるまで待ってから返ります。
- REST API とコマンドは、この PC の中からだけ使えます。

例：

```powershell
# PC ブリッジを、ブラウザを開かずに起動する（動いていれば何もしない）
.\pc-bridge.cmd start --no-browser

# スマホに残っている録音を取得し終えるまで待ち、届いた録音の一覧を見る
.\pc-bridge.cmd fetch --wait
.\pc-bridge.cmd recordings

# 同じことを REST API で
Invoke-RestMethod -Method Post "http://127.0.0.1:8780/api/v1/tapeport/fetch?wait=1"
Invoke-RestMethod http://127.0.0.1:8780/api/v1/tapeport/recordings
```

`recordings` の結果：

```json
[{"id": "20261128-101500", "name": "打ち合わせ", "star": false, "seconds": 1834, "startedAt": 1795849500000,
  "size": 1520384, "receivedAt": 1795851400000, "phone": "Pixel 8", "audio": true, "meta": true,
  "files": {"audio": "C:\\Users\\<ユーザー>\\Documents\\GlassPort\\Recordings\\2026-11-28\\20261128-101500 打ち合わせ.opus",
            "meta": "C:\\Users\\<ユーザー>\\Documents\\GlassPort\\Recordings\\2026-11-28\\20261128-101500 打ち合わせ.json"}}]
```

### コマンド

`pc-bridge.cmd` は、展開したフォルダにあります。ほかのフォルダから使うときは、フルパスで書きます。

```text
pc-bridge.cmd [コマンド] [呼び出し名・id] [項目]
```

| コマンド | 内容 |
| --- | --- |
| `start [--no-browser]` | 裏で起動し、設定の画面をブラウザで開く（`--no-browser` で開かない）。動いていれば起動せず、画面だけを開く。コマンドを省くと `start` |
| `stop` | 終了する |
| `recordings` | 届いた録音（1 つの録音を 1 行） |
| `pending` | スマホにあって、まだ取得していない録音 |
| `fetch [--wait]` | 録音を取得する（`--wait` で取得し終えるまで待つ） |
| `settings [--recordings <フォルダ>] [--auto on\|off]` | 録音の保存先のフォルダ（フルパス）と、自動で取得するかを見る・変える |
| `phones` | 連携したスマホ（1 台 1 行） |
| `unpair <スマホの id>` | 連携を解除する |
| `pair` | スマホと連携する 6 桁の番号を出す |
| `pc [--name <PC の名前>]` | この PC の名前・証明書の公開鍵の SHA-256・IP アドレス |
| `list` | 登録 API の一覧 |
| `show <呼び出し名>` | 登録 API 1 件 |
| `add <呼び出し名> [項目]` | 登録 API を作る（同じ呼び出し名があれば失敗） |
| `set <呼び出し名> [項目]` | 登録 API を修正する（指定しない項目は今の値のまま） |
| `remove <呼び出し名>` | 登録 API を削除する |

登録 API の項目：

| 項目 | 内容 |
| --- | --- |
| `--label <表示名>` | 表示名 |
| `--description <何をするか>` | 何をするか |
| `--url <URL>` | URL |
| `--methods GET,PUT` | 使える方法（カンマ区切り） |
| `--rename <新しい呼び出し名>` | 呼び出し名を変える（`set` だけ） |
| `--auth none\|apikey\|bearer\|basic` | 認証の種類 |
| `--key header:<名前>`・`--key query:<名前>` | API キー。何度でも書ける |
| `--user <ユーザー名>` | Basic 認証のユーザー名 |
| `--header "<名前>: <値>"` | 付けるヘッダー。何度でも書ける。`--header ""` で全部外す |
| `--pass-header <名前>` | アプリから渡すヘッダー。何度でも書ける。`--pass-header ""` で全部外す |
| `--return-header <名前>` | アプリに返すヘッダー。何度でも書ける。`--return-header ""` で全部外す |
| `--connect-timeout <秒>`・`--read-timeout <秒>` | つなぐまで・読み込みを待つ時間 |
| `--max-mb <MB>` | 応答の大きさの上限 |
| `--cache-sec <秒>` | キャッシュする時間 |
| `--cert <.p12 のファイル>`・`--no-cert` | クライアント証明書を設定する・外す。パスワードは `--secret-stdin` の最後の行 |
| `--ca <.pem のファイル>`・`--no-ca` | 信頼する CA を設定する・外す |
| `--secret-stdin` | 値を標準入力から読む。Bearer はトークン、Basic はパスワード、API キーは `--key` の順に 1 行に 1 つ。`--cert` があれば、その次の行が証明書のパスワード |

トークン・パスワード・API キーの値は、コマンドの履歴に残らないよう、引数ではなく標準入力から渡します。

```powershell
# GitHub の contents API（Bearer トークン）
$env:GITHUB_TOKEN | .\pc-bridge.cmd add github --label "ファイルを読む・書く" --url https://api.github.com/repos/OWNER/REPO/contents --methods GET,PUT --auth bearer --secret-stdin

# Notion：Bearer トークンと、付けるヘッダー Notion-Version
$env:NOTION_TOKEN | .\pc-bridge.cmd add notes --url https://api.notion.com/v1 --methods GET,POST,PATCH --auth bearer --header "Notion-Version: 2026-03-11" --secret-stdin

# API キーを 2 つ（ヘッダー 2 つ）。値は 1 行に 1 つずつ
"$env:CF_ID`n$env:CF_SECRET" | .\pc-bridge.cmd add internal --url https://internal.example.com/api --auth apikey --key header:CF-Access-Client-Id --key header:CF-Access-Client-Secret --secret-stdin
```

### REST API

本文と応答は JSON です。本文のある要求には `Content-Type: application/json` を付けます。ほかのウェブページからの呼び出し（`Origin` が違う、`Host` が `localhost`・`127.0.0.1` でない）は 403 で断ります。

録音（TapePort）：

| 要求 | 内容 |
| --- | --- |
| `GET /api/v1/tapeport/recordings` | 届いた録音（新しい順。1 つの録音を 1 行）：`[{"id", "name", "star", "seconds", "startedAt", "size", "receivedAt", "phone", "audio", "meta", "files": {"audio", "meta"}}]`。`audio`・`meta` は音・記録のファイルがあるか、`files` はそのパス |
| `GET /api/v1/tapeport/recordings/<id>/audio` | 音（`audio/ogg`）。`Range` の 1 つの範囲に答えます（206） |
| `GET /api/v1/tapeport/recordings/<id>/meta` | 記録（`.json`） |
| `GET /api/v1/tapeport/pending` | スマホにあって、まだ取得していない録音：`{"online": true, "items": [{"phone", "device", "name", "size"}]}`（`.opus` と `.json` は別の行） |
| `POST /api/v1/tapeport/fetch` | ［取得］と同じ。202 `{"pending"}`。`?wait=1` なら取得し終えるまで待ち（10 分まで）200 `{"fetched", "pending": 0}`。スマホが同じ Wi‑Fi にいなければ 409 `{"error": "phone not on wifi"}` |
| `GET /api/settings`・`PUT /api/settings` | `{"recordingsDir": "C:\\Recordings", "autoFetch": true}`。書き込めないフォルダは 400 `notWritable` |

スマホと PC ブリッジ：

| 要求 | 内容 |
| --- | --- |
| `GET /api/phones` | 連携したスマホ（下の例） |
| `DELETE /api/phones/<id>` | 連携を解除する |
| `POST /api/pairing` | スマホと連携する 6 桁の番号を出す（本文は `{}`）：`{"code": "482913", "expiresAt": 1795851000000}` |
| `GET /api/pc`・`PUT /api/pc` | この PC の名前・証明書の公開鍵の SHA-256・IP アドレス・バージョン（PUT は `{"name": "…"}`） |
| `POST /api/stop` | 終了する（本文は `{}`） |

```json
GET /api/phones

[{"id": "vgrPtHko2v6EiGul", "name": "Pixel 8", "created": 1795850000000, "lastSeen": 1795850100000, "online": true,
  "tapeport": {"pending": 1, "lastUpload": 1795850100000}, "keyport": {"receives": true, "lastDeliver": 1795850100000, "upToDate": true}}]
```

登録 API（KeyPort）：

| 要求 | 内容 |
| --- | --- |
| `GET /api/apis` | 登録 API の一覧 |
| `GET /api/apis/<呼び出し名>` | 登録 API 1 件 |
| `PUT /api/apis/<呼び出し名>` | 作る（201）・修正する（200） |
| `DELETE /api/apis/<呼び出し名>` | 削除する |

| 項目 | 内容 |
| --- | --- |
| `id` | 呼び出し名。英小文字・数字・ハイフンで 40 文字まで。URL の呼び出し名と違う値を送ると、呼び出し名を変える |
| `label` | 表示名 |
| `description` | 何をするか |
| `baseUrl` | https の URL。KeyPort はこの URL の下だけを呼ぶ |
| `methods` | 使える方法。`GET`・`POST`・`PUT`・`PATCH`・`DELETE` から 1 つ以上 |
| `auth` | `none`・`apikey`・`bearer`・`basic` |
| `keys` | API キー（`apikey`）：`[{"in": "header" か "query", "name": "…", "value": "…"}]`。8 つまで |
| `token` | Bearer トークン（`bearer`） |
| `user`・`password` | Basic 認証（`basic`） |
| `headers` | 付けるヘッダー：`[{"name": "…", "value": "…"}]`。8 つまで |
| `passHeaders` | アプリから渡すヘッダーの名前：`["X-Trace-*"]`。16 まで |
| `returnHeaders` | アプリに返すヘッダーの名前：`["ETag", "X-RateLimit-*"]`。16 まで |
| `connectSec`・`readSec`・`maxMb`・`cacheSec` | 応答を待つ時間・大きさの上限・キャッシュする時間（整数。「応答と証明書」の範囲） |
| `cert` | クライアント証明書：`{"p12": "<.p12 の base64>", "password": "…", "label": "client.p12"}`。`null` で外す。応答では `{"label": "…"}` か `null` |
| `ca` | 信頼する CA：`{"pem": "-----BEGIN CERTIFICATE-----…", "label": "ca.pem"}`。`null` で外す。応答では `{"label": "…"}` か `null` |

修正のとき、`token`・`password`・API キーの `value` を空にすると、保存している値をそのまま使います（API キーは、同じ位置で名前が同じものの値）。送らなかった項目（`headers`・`passHeaders`・`returnHeaders`・`cert`・`ca`・応答の値）は、今の値のままです。

```http
PUT /api/apis/weather
Content-Type: application/json

{"label": "天気", "baseUrl": "https://api.openweathermap.org/data/2.5", "methods": ["GET"],
 "auth": "apikey", "keys": [{"in": "query", "name": "appid", "value": "<API キー>"}]}
```

```json
HTTP/1.1 201 Created

{"id": "weather", "label": "天気", "description": "", "baseUrl": "https://api.openweathermap.org/data/2.5",
 "methods": ["GET"], "auth": "apikey", "keys": [{"in": "query", "name": "appid", "hasValue": true}], "hasSecret": true}
```

### 誤り

失敗したときは、REST API は 4xx と `{"error": "…"}` を、コマンドは終了コード 1 と同じ JSON を返します。

| `error` | 状態 | 内容 |
| --- | --- | --- |
| `id` | 400 | 呼び出し名の形が違う |
| `dupId` | 400 | 同じ呼び出し名がある |
| `url` | 400 | URL が https でない |
| `methods` | 400 | 使える方法が無い |
| `auth` | 400 | 認証の種類が違う |
| `token` | 400 | Bearer トークンが無い |
| `user`・`password` | 400 | Basic 認証のユーザー名・パスワードが無い |
| `keys`・`keyName`・`keyValue` | 400 | API キーが無い・名前の形が違う・値が無い |
| `headers`・`headerName`・`headerValue`・`headerReserved` | 400 | 付けるヘッダーが多すぎる・名前の形が違う・値が長すぎるか改行がある・使えない名前 |
| `passHeaders`・`passName`・`passReserved` | 400 | アプリから渡すヘッダーが多すぎる・名前の形が違う・使えない名前 |
| `returnHeaders`・`returnName`・`returnReserved` | 400 | アプリに返すヘッダーが多すぎる・名前の形が違う・返せない名前 |
| `connectSec`・`readSec`・`maxMb`・`cacheSec` | 400 | 範囲の外か、整数でない |
| `cert` | 400 | 証明書を開けない（ファイルかパスワードが違う） |
| `ca` | 400 | CA の証明書として読めない |
| `name` | 400 | PC の名前が無い |
| `recordingsDir`・`notWritable` | 400 | 保存先のフォルダがフルパスでない・書き込めない |
| `unknown api`・`unknown phone`・`unknown recording` | 404 | 登録 API・スマホ・録音が無い |
| `method not allowed` | 405 | その URL で使えない方法 |
| `phone not on wifi` | 409 | スマホが同じ Wi‑Fi にいない（取得） |
| `json required` | 415 | 本文のある要求に `Content-Type: application/json` が無い |
| `bad origin`・`bad host` | 403 | ほかのページ・ほかのホスト名からの要求 |
| `timeout` | 504 | 10 分たっても取得し終わらない（`fetch --wait`） |
| `not running` | — | （コマンドだけ）PC ブリッジが動いていない |
| `port in use` | — | （コマンドだけ）ポート 8780 か 8781 をほかのソフトが使っている |
| `use --secret-stdin` | — | （コマンドだけ）値を引数で渡した |

### 環境変数

| 環境変数 | 既定 | 内容 |
| --- | --- | --- |
| `GLASSPORT_BRIDGE_UI_PORT` | `8780` | 設定の画面と REST API のポート |
| `GLASSPORT_BRIDGE_PHONE_PORT` | `8781` | スマホとの通信のポート |
| `GLASSPORT_BRIDGE_DATA` | `%LOCALAPPDATA%\GlassPortBridge` | 保存の場所 |
| `GLASSPORT_BRIDGE_RECORDINGS` | `%USERPROFILE%\Documents\GlassPort\Recordings` | 録音の保存先のフォルダの既定（画面で変えた値が先） |
| `GLASSPORT_BRIDGE_URL` | `http://127.0.0.1:8780` | コマンドがつなぐ PC ブリッジの場所 |

## 通信と保存

| 項目 | 内容 |
| --- | --- |
| 設定の画面と REST API | `http://127.0.0.1:8780/`。この PC の中からだけ使えます |
| スマホとの通信 | `https://<PC の IP アドレス>:8781/`。同じ Wi‑Fi のスマホから使います。Windows のファイアウォールで許可します（「インストール」） |
| スマホとの通信の暗号化 | https。証明書は PC ブリッジが作ります。スマホの GlassPort は連携のときに証明書の公開鍵の SHA-256 を記録し、その後はその証明書の PC にだけ接続します |
| 登録 API の暗号化 | 連携で X25519（Android 11 までは ECDH の P-256）の鍵を交換し、HKDF-SHA256 で作った鍵の AES-256-GCM で送ります |
| 録音の送り | 4 MB ずつ送ります。1 回ごとに、連携で作った鍵の HMAC-SHA256 の署名（ファイル名・位置・大きさ・中身の SHA-256・時刻）を付け、PC ブリッジは署名と時刻（前後 5 分まで）を確かめてから書きます。全部届いたら全体の SHA-256 を照合し、合えば保存先に移します。途中で切れたら、届いている位置から続けて送ります |
| 保存 | `%LOCALAPPDATA%\GlassPortBridge\state.dpapi`（連携したスマホの鍵・登録 API・設定。Windows の DPAPI で暗号化し、同じ Windows ユーザーだけが読めます）。送りの途中のファイルは `%LOCALAPPDATA%\GlassPortBridge\incoming` |
| ログ | `%LOCALAPPDATA%\GlassPortBridge\logs\bridge.log`（起動・終了・連携・録音の受け取り・誤り）。1 MB で `bridge.log.1`・`bridge.log.2` に回します。トークン・パスワード・API キーの値・録音の中身は書きません |

### スマホとの通信の決まり

| 口 | 内容 |
| --- | --- |
| `GET /_hello` | PC ブリッジの名前と id |
| `POST /_pair` | 連携（`{"code", "curve", "phoneKey", "phoneName", "addon": "glassport"}`） |
| `POST /_link/poll?device` | 待ち受け。本文 `{"pending": [{"addon", "name", "size"}], "receivers": {"keyport": ["apis"]}, "revs": {"keyport/apis": 版}}`。返事は `{"pcName", "upload": [{"addon", "name"}], "deliver": [{"addon", "kind", "rev", "iv", "data"}]}`。指示が無ければ 25 秒待って空で返します |
| `POST /_link/unpair?device` | スマホで連携を解除した |
| `GET /_rec/status?device&addon&name[&sha256]` | PC に届いている位置（`{"offset", "received"}`）。`sha256` を渡すと、同じ名前を受け取り済みでも中身が違えば `received` は false（`.json` の送り直し） |
| `POST /_rec/upload?device&addon&name&offset` | 4 MB までの 1 回分を書く（`{"offset"}`） |
| `POST /_rec/done?device&addon&name&size&sha256` | 全体の SHA-256 を照合して保存先に移す（`{"received": true, "path"}`） |

`addon` は、TapePort が `tapeport`、KeyPort が `keyport` です（前の非公開の版の `private.tapeport`・`private.relay` も受けます）。

`_link` と `_rec` の要求には、頭に `X-Rec-Time`（ミリ秒）と `X-Rec-Sig` を付けます。`X-Rec-Sig` は `HMAC-SHA256(録音用の鍵, "<poll|unpair|status|upload|done>\n<device>\n<name>\n<a>\n<b>\n<c>\n<時刻>")` の 16 進で、録音用の鍵は `HMAC-SHA256(共通の鍵, "glassport-rec/1")` です。`name` は `<addon>/<ファイル名>`（poll と unpair は空）、`a`・`b`・`c` は、poll が本文の SHA-256・空・空、upload が位置・大きさ・中身の SHA-256、done が大きさ・SHA-256・空、status が SHA-256（無ければ空）・空・空です。誤りは 401（署名・時刻）、404（連携していないスマホ）、409（位置が飛んでいる・大きさが違う）、413（4 MB を超える）、422（SHA-256 が違う。はじめから送り直す）です。

## ソースから動かす

zip のほかに、Node.js 18 以上でソースから動かせます（追加のパッケージは要りません）。

```powershell
node pc-bridge.mjs start      # 起動（コマンドは pc-bridge.cmd の代わりに node pc-bridge.mjs）
node server.mjs               # 前で動かす（Ctrl+C で終了）
bash test/run.sh              # 試験（Linux か WSL。openssl が要ります）
```

## ライセンス

MIT ライセンスです（[LICENSE](LICENSE)）。zip に入っている Node.js のライセンスは `node\LICENSE` にあります。

変更の記録は [CHANGELOG.md](CHANGELOG.md) にあります。
