# GlassPort PC ブリッジの変更の記録

## 次のバージョン

## 1.0.0

（出した日を書く。GlassPort 1.1.0 以降の「PC 連携」と組む）

- Windows 向けの zip で配ります。Node.js が入っているので、展開して `GlassPort PC Bridge.exe` を開くだけで使えます。
- `GlassPort PC Bridge.exe` を開くと、窓を出さずに裏で動き、設定の画面（`http://127.0.0.1:8780/`）をブラウザで開きます。すでに動いていれば、画面だけを開きます。`pc-bridge.cmd start --no-browser` で、ブラウザを開かずに起動します。
- 設定の画面の［終了］と `pc-bridge.cmd stop` で終了します。
- スマホの GlassPort と、設定の［PC 連携］で 6 桁の番号で 1 回連携します。スマホは 1 台 1 行で出ます。
- TapePort：スマホの録音を、［取得］・自動の取得・コマンド・REST API（`/api/v1/tapeport/…`）で PC の保存先のフォルダに取得します。保存先の既定は `ドキュメント\GlassPort\Recordings` で、画面で変えられます（書き込めるかを確かめてから変えます）。届いた録音は 1 つの録音を 1 行で出し、その場で再生できます。
- KeyPort：PC で作った登録 API（Web API の URL と認証）を、連携しているスマホの KeyPort すべてに届けます。
- AI エージェントやスクリプトから、コマンド（`pc-bridge.cmd`）と REST API で使えます。結果は JSON です。
- ログを `%LOCALAPPDATA%\GlassPortBridge\logs\bridge.log` に書きます（1 MB で回し、3 つまで）。
