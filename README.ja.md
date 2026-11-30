# GlassPort

[English](README.md) | 日本語

GlassPort は、Even Hub のプラグインアプリ（Even G2 で動くアプリ）が使えるスマホの機能を、アドオンで増やすためのプラットフォームです。GlassPort は Android スマホで常駐します。プラグインアプリは、GlassPort とアドオンが受け持つ URL にリクエストして、スマホの情報を読み取ります。

アドオンには 2 種類あります。

- **公式のアドオン**：このリポジトリで公開しているアドオンです。アプリの画面から選んでインストールします（[公式のアドオン](#公式のアドオン)）。
- **自分のアドオン**：このリポジトリをクローンした人が、自分に必要な機能をアドオンとして作り、自分の GlassPort に追加して使うものです（[自分のアドオンを作る](#自分のアドオンを作る)）。

```mermaid
flowchart LR
  subgraph phone["Android スマホ"]
    hub["Even Hub のプラグインアプリ<br>（Even Realities App の中で動く）"] -- "GET http://127.0.0.1:8770/…" --> gp["GlassPort"]
    gp --> base["スマホの基本の情報<br>（電池・ネットワークなど）"]
    gp --> addon["アドオン<br>（TunePort など）"]
    addon --> info["アドオンが読む情報<br>（再生中の曲など）"]
  end
  hub -- "画面の表示" --> g2["Even G2"]
```

非公式のアプリです。Even Realities とは関係ありません。Even Realities、Even G2、Even Hub は Even Realities の商標または登録商標です。

## インストール

1. スマホで [最新の GlassPort](https://github.com/MrDorachan/GlassPort/releases/latest) のページを開きます。
2. ページの下の「Assets」にある `GlassPort-（バージョン）.apk` を押して、ダウンロードします。
3. Chrome が「有害なファイルの可能性があります」と表示したら、［ダウンロードを続行］を押します。
4. ダウンロードした `GlassPort-（バージョン）.apk` を開きます（ダウンロードの通知か、ファイルのアプリの「ダウンロード」から）。
5. 「不明なアプリのインストール」の許可を求められたら、［設定］を押します。
6. 「この提供元のアプリを許可」をオンにします。許可する相手は、表示されたアプリ（ブラウザ、ダウンロード マネージャー、ファイルのアプリのどれか）です。
7. 戻るボタンで前の画面に戻ります。インストールの画面が出ていないときは、もう一度 `GlassPort-（バージョン）.apk` を開きます。
8. ［インストール］を押します。
9. GlassPort を開き、最初の案内に沿って、使う Even Hub のプラグインアプリを選びます。必要なアドオンがインストールされます。

画面ごとの使い方は [マニュアル](docs/manual.ja.md) にあります。

## GlassPort が返す情報

アドオンが無くても、GlassPort はスマホの基本の情報を返します。

| URL | 取得できる情報 |
| --- | --- |
| `GET http://127.0.0.1:8770/device` | スマホの電池の残量と充電中か、ネットワークの接続と種類、マナーモード |

## 公式のアドオン

公式のアドオンは、アドオン管理の画面（下のリストと＋のアイコン）で［アドオンを追加］を押し、「公式のアドオン」からインストールします。GlassPort は、このリポジトリの [`catalog/catalog.json`](catalog/catalog.json) を読んで一覧を出すので、URL の入力は要りません。アドオンのファイルは [Releases](https://github.com/MrDorachan/GlassPort/releases) にあります。

### TunePort

Even Hub のプラグインアプリ Tune Glance で、再生中の曲を表示するためのアドオンです。

| URL | 取得できる情報 |
| --- | --- |
| `GET http://127.0.0.1:8770/media` | 再生中の曲の曲名・アーティスト名・アルバム名、曲の長さと再生位置、再生中か一時停止中か、再生アプリ名、音量 |

- 必要な権限：通知へのアクセス（Android は、この権限を許可したアプリにだけ再生中の曲を見せます）、アプリの名前（再生アプリ名の表示に使います）。
- `/media` は [TakeMotions Media Bridge](https://github.com/r-tkbyc/takemotions-media-bridge) と同じ形の JSON を返します。Tune Glance は Media Bridge でも使えます。TunePort は Media Bridge のコードに手を加えたものなので、別の名前にしています。

### TapePort

Even Hub のプラグインアプリ Pocket Tape で、Even G2 のマイクの録音をこのスマホに保存するためのアドオンです。Android 10 以上で使えます。Pocket Tape から受け取った音を Opus（24kbps、1 時間で約 11MB）のファイルにして保存します。録音の一覧・再生・名前と ★・削除は Pocket Tape のスマホの画面で、保存の状態の確認・録音の一覧・削除は GlassPort の TapePort の画面で行います。GlassPort の［設定］→［PC 連携］で PC と連携しているときは、保存した録音を PC が受け取ります。

TapePort の URL は、GlassPort のアクセスキーなしで使えます。受けるのは、Even アプリの中のプラグインアプリ（Pocket Tape など。Origin が `http://127.0.0.1:<ポート>` か `http://localhost:<ポート>`）と、このスマホのブラウザでないアプリ（Origin も `Sec-Fetch-Site` も付けない要求）からの要求です。

| URL | 内容 |
| --- | --- |
| `GET http://127.0.0.1:8770/tapeport/status` | 録音できるか、録音中か、録音中の長さ、スマホの空き |
| `POST http://127.0.0.1:8770/tapeport/start` | 新しい録音を始める。録音の `id` を返す（下の URL の `<id>` に使う） |
| `POST http://127.0.0.1:8770/tapeport/audio?id=<id>` | 録音に音（16kHz・16bit・モノラル）を足す |
| `POST http://127.0.0.1:8770/tapeport/stop?id=<id>` | 録音を止めて保存する |
| `GET http://127.0.0.1:8770/tapeport/list` | 録音の一覧（日時・長さ・大きさ・名前・★・PC が受け取ったか）と、PC へ送ってスマホから消した録音の記録 |
| `GET http://127.0.0.1:8770/tapeport/file?id=<id>` | 録音のファイル（Ogg Opus）。`Range` を付けると 1MB ずつ返す（再生とシークは `<audio>` にこの URL を渡す）。`Range` の無い要求で丸ごと返すのは 8MB まで |
| `POST http://127.0.0.1:8770/tapeport/meta?id=<id>` | 録音の名前と ★ を変える |
| `POST http://127.0.0.1:8770/tapeport/delete?id=<id>` | 録音をスマホから削除する |
| `POST http://127.0.0.1:8770/tapeport/forget?id=<id>` | PC へ送った録音の記録を一覧から消す |

- 必要な権限：アドオン専用のファイルの置き場（録音の保存）、アプリとの接続の許可（上の相手からの要求を、アクセスキーなしで受ける）、PC 連携（録音を PC に渡す）。
- 1 つの録音は 12 時間まで。録音中にスマホの空きが 32MB より少なくなったときは、受けた音までを保存して録音を止めます。
- ★ を付けた録音は、PC が受け取ったあともスマホに残ります。★ の無い録音は、［設定］→［PC 連携］の「PC が受け取ったあとに消す時期」に従ってスマホから消えます。

### KeyPort

Even Hub のプラグインアプリが、認証が必要な Web API を、鍵を持たずに呼ぶためのアドオンです。呼ぶ Web API（登録 API：呼び出し名・表示名・URL・使える方法・認証）は、GlassPort の KeyPort の画面で登録するか、[GlassPort PC ブリッジ](#glassport-pc-ブリッジ) で作ってスマホに届けます。認証は、API キー（ヘッダーかクエリ。複数を組み合わせられる）、Bearer トークン、Basic 認証、クライアント証明書（mTLS）を使えます。

プラグインアプリは、最初に KeyPort とつなぎ、受け取ったキーをヘッダー `X-Relay-Key` に付けて呼びます。

1. アプリが `/keyport/_pair/start` を呼ぶと、6 桁の番号が返ります。アプリはこの番号を画面に出します。
2. スマホの KeyPort に確認（アプリの表示名・番号・使う登録 API）が出ます。表示名はアプリが自分で名乗るものなので、番号がアプリの画面の番号と同じかを確かめてから［許可する］を押します。
3. アプリが `/keyport/_pair/<ticket>` を読むと、キーが 1 回だけ返ります。

| URL | 内容 |
| --- | --- |
| `GET http://127.0.0.1:8770/keyport/_pair/start?app=<表示名>&apis=<呼び出し名>,<呼び出し名>` | つなぐ求めを出す。`{"code", "ticket", "expiresIn"}` を返す（2 分有効） |
| `GET http://127.0.0.1:8770/keyport/_pair/<ticket>` | 求めの状態（`pending`・`approved`・`denied`・`expired`）。許可されたら、キーと使ってよい登録 API を 1 回だけ返す |
| `GET http://127.0.0.1:8770/keyport/_apis` | このアプリが使ってよい登録 API（呼び出し名・表示名・使える方法） |
| `GET http://127.0.0.1:8770/keyport/<呼び出し名>/<パス>?<クエリ>` | 登録 API の URL の下を、認証を付けて読む。読んだ中身は登録 API ごとの時間だけ覚え、`?refresh=1` で取り直す |
| `GET http://127.0.0.1:8770/keyport/<呼び出し名>/<パス>?_method=PUT&_body=<本文の base64url>` | 登録 API に PUT・POST・PATCH・DELETE で書く（登録 API の使える方法にあるものだけ）。本文の Content-Type は `_type`（既定 `application/json`）。本文は 6,000 文字まで |

- 必要な権限：ネットワーク（登録 API を呼ぶ）、PC 連携（PC ブリッジから登録 API を受け取る）。
- 使う登録 API を増やすときは、アプリがもう一度 `/keyport/_pair/start` を呼びます。許可は前のものに足され、キーは新しくなります。
- 確認待ちは同時に 3 件までです。拒否した表示名は 1 分受け付けません。
- つないだアプリは、KeyPort の画面の「つないだアプリ」で、行の右の［接続を解除］を押すと外せます。
- 誤りは JSON の `error` で返ります：401 `key required`、403 `not allowed`、404 `unknown api`、405 `method not allowed`、414 `too long`、502 `upstream failed`（前に読んだ中身があれば 200 で返し、`X-Relay-Cache: stale` を付けます）。
- ヘッダーを送れないアプリは、キーを `?_key=<キー>` で送れます。URL を記録する所（アプリのログ、ブラウザの履歴）にキーが残るので、できるだけヘッダーで送ります。
- 登録 API（トークン・パスワード・API キーの値・証明書）は、Android キーストアの鍵（AES-GCM）で暗号化してスマホに保存します。アプリへの応答・画面・ログには出ません。つないだアプリのキーは SHA-256 だけを持ちます。
- KeyPort が呼ぶのは、登録 API の https の URL の下だけです。パスの `.`・`..` は断り、リダイレクトはたどりません。アプリから渡すヘッダーとアプリに返すヘッダーは、登録 API ごとの一覧にあるものだけです。

## GlassPort PC ブリッジ

GlassPort PC ブリッジは、同じ Wi‑Fi のスマホの GlassPort と Windows の PC をつなぐアプリです。GlassPort の［設定］→［PC 連携］で、6 桁の番号で 1 回連携します。

- **TapePort**：スマホに保存した録音を、PC のフォルダに取得します。スマホが同じ Wi‑Fi に入ると、自動で取得します。
- **KeyPort**：PC で登録 API を作り、連携しているスマホの KeyPort に届けます。
- **AI エージェントから使える**：録音の一覧・取得・音のファイル、スマホの状態、登録 API を、コマンドと REST API で扱えます。結果は JSON で返ります。

[Releases](https://github.com/MrDorachan/GlassPort/releases) のタグ `pc-bridge-v1.0.0` にある `GlassPort-PC-Bridge-1.0.0-windows.zip` をダウンロードして展開し、`GlassPort PC Bridge.exe` を開きます。Node.js は zip に入っています。使い方は [pc-bridge/README.ja.md](pc-bridge/README.ja.md) にあります。

## 自分のアドオンを作る

このリポジトリをクローンすると、自分に必要な機能をアドオンとして作り、自分の GlassPort に追加して使えます。アドオンは Android のライブラリとして作り、自分の秘密鍵で署名します。自分の GlassPort には、画面の「ほかの開発者のアドオン」としてインストールします。

提供元を登録したアドオンは、GlassPort と同じ権限で動きます。

<details>
<summary>作り方</summary>

ビルドには、Android SDK の platform 36 が必要です。SDK の場所は、`local.properties` の `sdk.dir` か、環境変数 `ANDROID_HOME` に書きます。

1. 見本 [`samples/example-addon/`](samples/example-addon) のフォルダをコピーし、名前を変えます（例 `samples/my-addon/`）。`settings.gradle.kts` に `include(":samples:my-addon")` を足します。
2. `build.gradle.kts` の `namespace` と、`src/` の中のパッケージ名を自分のものに変えます。
3. `manifest.json` を書き換えます。
   ```json
   {
     "schema": 1,
     "type": "addon-manifest",
     "id": "myname.hello",
     "version": "1.0.0",
     "versionCode": 1,
     "minBackend": "1.0.0",
     "prefixes": ["/x/myname.hello"],
     "entry": "myname.hello.HelloAddon",
     "permissions": [],
     "name": { "en": "Hello", "ja": "Hello" },
     "summary": { "en": "…", "ja": "…" }
   }
   ```
   - `id`：`提供元.名前` の形。点で区切ったそれぞれの部分は、英小文字で始まり、英小文字・数字・ハイフン（`-`）だけで、32 文字までです。全体は 64 文字までです。
   - `prefixes`：`/x/（id）` の 1 つだけ。Even Hub のプラグインアプリは `http://127.0.0.1:8770/x/（id）/…` を読み取ります。
   - `entry`：`Addon` を実装したクラスの名前
   - `permissions`：使う権限（`network`・`notification-access`・`package-names`・`files`（そのアドオン専用のファイルの置き場。ほかのアドオンとアプリからは読めない。`AddonHost.files`）・`own-auth`（POST の確かめを、GlassPort の鍵ではなくアドオン自身が行う。`Addon.checksOwnKey`）・`pc`（設定の「PC 連携」で連携した PC に、アドオンのファイルを渡す・PC から届いた物を受け取る。`AddonHost.pc`））
4. `Addon` の `handle` で、リクエストに応答します。`request.path` には `prefixes` を除いた残りが入ります（`/x/myname.hello` と `/x/myname.hello/` は `""`、`/x/myname.hello/a` は `"/a"`）。`null` を返すと 404 になります。
5. `./gradlew :samples:my-addon:packAddon` を実行します。署名前の zip が `samples/my-addon/build/addon/` にできます。
6. 署名ツール `addon-sign` をビルドし、PATH に足します。
   ```sh
   ./gradlew -p addon-signing :cli:installDist
   export PATH="$PWD/addon-signing/cli/build/install/addon-sign/bin:$PATH"
   ```
7. 鍵ペアと証明書を作ります（最初の 1 回だけ）。`keygen` は新しいパスワード（12 文字以上）を 2 回聞きます。`cert` と `sign` は秘密鍵のパスワードを聞きます。秘密鍵（`keys/` の `*.key.pem`）とパスワードは、だれにも渡さず、公開しないでください。
   ```sh
   addon-sign keygen --out keys/root      # ルート鍵（提供元を表す鍵ペア）
   addon-sign keygen --out keys/dev       # 署名用の鍵ペア
   addon-sign cert --root-key keys/root.key.pem --root-id （ルート鍵の名前） --dev-pub keys/dev.pub \
     --developer （提供元） --name （表示名） --addons （id） --days 365 --out keys/cert
   ```
   - `--root-id`：英小文字で自由に決めます。公式の `root-1`・`root-2` とは別の名前にします。
   - `--developer`：`id` の提供元（`myname.hello` なら `myname`）にそろえると分かりやすくなります。
   - `--days`：証明書の期限（日数）です。期限が切れると、その証明書で署名したアドオンの新しいインストールとアップデートができなくなります。期限が切れる前に、`cert` で証明書を出し直して署名し直してください。
8. 署名して `.addon` ファイルを作り、確認します。
   ```sh
   mkdir -p dist
   addon-sign sign --key keys/dev.key.pem --pub keys/dev.pub --cert keys/cert \
     --in samples/my-addon/build/addon/my-addon-unsigned.zip --out dist/myname.hello-1.0.0.addon
   addon-sign verify --root keys/root.pub --root-id （ルート鍵の名前） --third-party true --in dist/myname.hello-1.0.0.addon
   ```
9. アドオンの一覧 `catalog.json`（下の「アドオンの一覧の形」）を書き、`.addon` ファイルと同じ `dist/` に置きます。

</details>

<details>
<summary>GlassPort に追加する</summary>

`catalog.json` と `.addon` ファイルを、スマホから読める場所に置き、その場所を GlassPort に入力します。

1. `catalog.json` と `.addon` ファイルを置きます。配る場所には `catalog.json` と `.addon` ファイルだけを置き、`keys/` は置かないでください。
   - PC から配る：スマホと同じ Wi‑Fi の PC で、`dist/` に移って `python3 -m http.server 8000` を実行します。
   - GitHub の公開リポジトリから配る：`catalog.json` を `main` ブランチの `catalog/catalog.json` に置きます。`.addon` ファイルは Releases などに置き、`catalog.json` の `url` にその URL を書きます。
2. GlassPort の設定の画面（下の歯車のアイコン）で［開発者向けオプション］を押し、スイッチをオンにして、確認のダイアログで［オンにする］を押します。
3. アドオン管理の画面（下のリストと＋のアイコン）で［アドオンを追加］を押し、「ほかの開発者のアドオン」に置いた場所を入力し、［検索］を押します。

   | 置いた場所 | 入力する値 |
   | --- | --- |
   | PC の Web サーバー | `http://（PC の IP アドレス）:8000/catalog.json`（Android エミュレーターからは `http://10.0.2.2:8000/catalog.json`） |
   | GitHub の公開リポジトリ | `owner/repo`（`main` の `catalog/catalog.json` を読みます） |
   | https の Web サーバー | `catalog.json` の https の URL |

4. 提供元の名前と公開鍵の SHA-256 が表示されます。`addon-sign fingerprint --pub keys/root.pub` で出した値と同じであることを確認して、［インストール］→［登録してインストール］を押します。

</details>

<details>
<summary>アドオンの一覧の形（catalog.json）</summary>

```json
{
  "schema": 1,
  "publisher": { "name": "（cert の --name と同じ表示名）", "rootId": "（ルート鍵の名前）", "rootKey": "（cat keys/root.pub の値をそのまま）" },
  "addons": [ { "id": "myname.hello", "version": "1.0.0", "versionCode": 1, "url": "myname.hello-1.0.0.addon",
                "sha256": "（.addon の SHA-256）", "size": 0,
                "name": { "en": "…", "ja": "…" }, "summary": { "en": "…", "ja": "…" }, "permissions": [], "minBackend": "1.0.0" } ],
  "apps": []
}
```

- `url`：`.addon` ファイルの場所。`catalog.json` から見た相対パスで書けます。
- `sha256`・`size`：`.addon` ファイルの値です。`sha256sum （.addon）` と `stat -c %s （.addon）` で出します。
- `minBackend`：`manifest.json` と同じ値にします。

</details>

<details>
<summary>ビルドと試験、GlassPort 本体の URL</summary>

```sh
./gradlew assembleDebug                  # アプリ（debug ビルド）
./gradlew :addons:tuneglance:packAddon   # TunePort（署名前の zip）
./gradlew -p addon-signing test          # 署名の試験
```

| URL | アクセスキー | 取得できる情報 |
| --- | --- | --- |
| `GET /health` | 不要 | GlassPort のバージョン（`version`）、受け持っている URL の名前（`modules`。TunePort があれば `["media","device"]`）、通知へのアクセスが許可されているか（`mediaAccess`）。Media Bridge と同じ項目も返します。`modules` に出るのは本体と公式のアドオンだけです |
| `GET /addons` | 必要 | インストールしているアドオンの一覧 |

- `GET /addons` と、GET 以外のリクエストには、設定の画面の「アクセスキー」を `X-Backend-Token` ヘッダーに付けます（権限 `own-auth` のアドオンの URL は、アドオンが受け方を決めます。TapePort はアクセスキーなしで受けます）。
- debug ビルドは、試験用に公開している鍵ペア（`addon-signing/testkeys/`）で署名したアドオンも読み込みます。エミュレーターでの試験は `scripts/addon-test/` にあります。

</details>

## セキュリティ

脆弱性の報告の方法は [SECURITY.md](SECURITY.md) にあります。

## ライセンス

- MIT ライセンス（[LICENSE](LICENSE)）。
- GlassPort は [TakeMotions Media Bridge](https://github.com/r-tkbyc/takemotions-media-bridge)（MIT ライセンス）を元にしています。元のコードの多くは [third_party/media-bridge/](third_party/media-bridge) に分けてあり、ほかのファイルにも一部が残っています。
- 画面の名前に、フォント Archivo Black（SIL Open Font License 1.1、[THIRD_PARTY_LICENSE-archivo-black.txt](THIRD_PARTY_LICENSE-archivo-black.txt)）を使っています。
- アプリに含むライブラリ（NanoHTTPD、AndroidX など）の一覧とライセンスの全文は [third_party/licenses/](third_party/licenses) にあります。アプリの設定の「ライセンスの全文」でも読めます。
