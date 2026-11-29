# GlassPort PC Bridge

[日本語](README.ja.md)

GlassPort PC Bridge is an app that connects GlassPort on your phone with your Windows PC on the same Wi‑Fi. When started, it runs in the background and opens its settings page in your browser.

- **TapePort (recordings)**: Fetches the recordings saved by TapePort on your phone (Ogg Opus audio plus a record with the name and length) into a folder on your PC. When the phone joins the same Wi‑Fi, it fetches them automatically.
- **KeyPort (registered APIs)**: Create "registered APIs" (the URL and authentication of a web API to call) on the PC and deliver them to KeyPort on your linked phones.
- **Works with AI agents**: List and fetch recordings, get the audio files, check the phone, and manage registered APIs with a command and a REST API. Results are JSON (see "Use from AI agents").

You link each phone once, in GlassPort's settings under **PC link**.

GlassPort and GlassPort PC Bridge are not official Even Realities products. Even Realities and Even G2 are trademarks of Even Realities.

## Recommended environment

| Item | Details |
| --- | --- |
| PC | Windows 11 (64-bit) |
| Phone | An Android phone with GlassPort 1.1.0 or later, on the same Wi‑Fi as the PC |

Node.js is included in the zip. You don't need to install it separately.

## Install

1. Download `GlassPort-PC-Bridge-<version>-windows.zip`.
2. Right-click the zip, choose **Extract All**, and extract it to any folder.
3. Double-click `GlassPort PC Bridge.exe` in the extracted folder.
   PC Bridge starts in the background, and the settings page (`http://127.0.0.1:8780/`) opens in your browser.

The first time you start it:

- If Windows Firewall asks about "Node.js JavaScript Runtime", check the network your PC is on and click **Allow access** (used to talk to the phone). A home Wi‑Fi is usually a **Private network**.
- If "Windows protected your PC" appears, click **More info** → **Run anyway**.

### Update to a new version

1. Quit PC Bridge with **Quit** on the settings page.
2. Extract the new zip and double-click `GlassPort PC Bridge.exe` in the new folder.
3. Delete the old folder.

Linked phones, registered APIs and settings are kept in `%LOCALAPPDATA%\GlassPortBridge`, so they carry over.

### Uninstall

1. Quit PC Bridge with **Quit** on the settings page.
2. Delete the extracted folder.
3. To also delete linked phones, registered APIs and settings, delete `%LOCALAPPDATA%\GlassPortBridge`.

Fetched recordings stay in the recordings folder (by default `Documents\GlassPort\Recordings`).

## Start and quit

| Action | How |
| --- | --- |
| Start | Double-click `GlassPort PC Bridge.exe`. If it is already running, it just opens the settings page |
| Start without opening the browser | `pc-bridge.cmd start --no-browser` (for AI agents and scripts) |
| Open the settings page | `http://127.0.0.1:8780/` in your browser |
| Quit | **Quit** at the top right of the settings page, or `pc-bridge.cmd stop` |

### Start automatically

To start PC Bridge when you sign in to Windows, put a shortcut in the Startup folder.

1. Right-click `GlassPort PC Bridge.exe` and choose **Show more options** → **Create shortcut**.
2. Press Windows key + R, type `shell:startup`, and press Enter. The Startup folder opens.
3. Move the shortcut from step 1 into the Startup folder.

To start without opening the browser each time, right-click the shortcut, choose **Properties**, and add ` --no-browser` to the end of **Target**.

## Link a phone

1. On the settings page, open **Phones** and click **Add phone**. A 6-digit number appears (valid for 5 minutes).
2. In GlassPort on the phone, tap **Settings** → **PC link** → **Link with a PC**, enter the number, and tap **Link**.
3. The phone appears on **Phones**, one row per phone.

While the phone is on the same Wi‑Fi as the PC, GlassPort on the phone keeps a connection open to PC Bridge. PC Bridge uses it to fetch recordings and deliver registered APIs.

To unlink, click **Unlink** on **Phones**, or tap **Unlink** under **PC link** on the phone.

## Fetch recordings (TapePort)

| How | Details |
| --- | --- |
| Fetch automatically | When on (the default), recordings not fetched yet are fetched as soon as the phone joins the same Wi‑Fi. Turn it on or off with **Fetch automatically** on **TapePort** |
| **Fetch** | **Fetch** on **TapePort**. Available while the phone is on the same Wi‑Fi |
| Command, REST API | `pc-bridge.cmd fetch --wait`, `POST /api/v1/tapeport/fetch?wait=1` (see "Use from AI agents") |

| Item | Details |
| --- | --- |
| Recordings folder | `%USERPROFILE%\Documents\GlassPort\Recordings` by default. Change it with **Change** under **Save folder** on **TapePort**. PC Bridge checks that it can write to the folder before switching; new recordings go to the new folder and earlier ones stay where they are |
| File layout | `<folder>\<date>\<recording id>.opus` and `.json`. The date is the day the recording started. A named recording is saved as `<recording id> <name>.opus` and `.json`, and renaming it renames the files (characters not allowed in file names become `_`). The star (★) is stored as `star` in the `.json` |
| Recordings that arrived | The list on **TapePort** (one row per recording; click a row to play it) |

## Deliver registered APIs (KeyPort)

KeyPort is a GlassPort add-on that lets plugin apps on the phone call web APIs that need authentication without holding the keys themselves. Registered APIs you create in PC Bridge are encrypted and delivered to KeyPort on every linked phone. When you edit a registered API, phones on the same Wi‑Fi get it right away.

Create a registered API with **Add** on **KeyPort** on the settings page. You can also use the command or the REST API (see "Use from AI agents").

### Authentication types

| Type (`auth`) | How it's sent | What you enter | Example APIs |
| --- | --- | --- | --- |
| None (`none`) | No authentication | Nothing | APIs that don't need authentication |
| API key (`apikey`) | Header `<name>: <value>` or query `?<name>=<value>`; several can be combined | For each key: where (header or query), name, value | Cloudflare Access service tokens (headers `CF-Access-Client-Id` and `CF-Access-Client-Secret`), Google Maps Platform (query `key`), OpenWeatherMap (query `appid`) |
| Bearer token (`bearer`) | Header `Authorization: Bearer <token>` | Token | GitHub REST API (personal access token) |
| Basic auth (`basic`) | Header `Authorization: Basic <Base64 of user:password>` | User name, password | Jira Cloud REST API (email address as the user name, API token as the password) |

Tokens, passwords and API key values never appear on the screen or in REST API responses.

For APIs that need a fixed header besides authentication, put it in **Headers to add**.

| API | Authentication | Headers to add |
| --- | --- | --- |
| Notion API | Bearer token (integration token) | `Notion-Version: 2026-03-11` |
| Claude API | API key (header `x-api-key`) | `anthropic-version: 2023-06-01` |

### Headers

| Item | Details |
| --- | --- |
| Headers to add (`headers`) | Fixed names and values. KeyPort adds them to every request. The values aren't secret, so they appear on the screen and in the REST API |
| Headers passed from apps (`passHeaders`) | A list of header names. Of the headers a plugin app sends, only these are passed on. End a name with `*` (like `X-Trace-*`) to match every name with that prefix |
| Headers returned to apps (`returnHeaders`) | A list of header names. Of the response headers, only these are returned to the app (for example `ETag`, `X-RateLimit-*`) |

- Names not allowed in headers to add or headers passed from apps: `Authorization`, `Host`, `Cookie`, `Content-Length`, `Connection`, `Transfer-Encoding`, `Proxy-Authorization`, and the names used by API keys. Headers passed from apps also can't use `X-Relay-Key`, `X-Backend-Token`, `Origin` or `Referer`.
- Names not allowed in headers returned to apps: `Set-Cookie`, `Content-Length`, `Transfer-Encoding`, `Connection`, `Content-Encoding`, `Keep-Alive`, names starting with `Access-Control-`, and names starting with `X-Relay-`.
- The `Content-Type` an app sends with a body is always passed on.

### Response and certificates

| Item | Default | Range | Details |
| --- | --- | --- | --- |
| Connect timeout (`connectSec`) | 10 s | 1–30 s | How long to wait to connect |
| Read timeout (`readSec`) | 15 s | 1–120 s | How long to wait for the response |
| Maximum response size (`maxMb`) | 5 MB | 1–20 MB | Larger responses aren't returned; the result is `502 upstream failed` |
| Cache time (`cacheSec`) | 300 s | 0–86400 s | How long to keep a response that was read. 0 fetches every time |
| Client certificate (`cert`) | None | — | A .p12 file and its password, for servers that require a client certificate (mTLS) |
| Trusted CA (`ca`) | None | — | The CA certificate (PEM), for servers that use a certificate from their own CA |

Certificate contents and passwords never appear on the screen or in REST API responses (only the file name is shown).

### When you allow a plugin app

- When a plugin app wants to use a registered API, KeyPort on the phone asks you (the app's display name, a 6-digit number, and the registered APIs). Apps choose their own display name, so before you tap **Allow**, check that the number matches the one on the app's screen.
- If a plugin app sends its KeyPort key in the URL query (`?_key=`), the key stays wherever the URL is recorded (app logs, browser history). Prefer the `X-Relay-Key` header.
- You can disconnect an allowed app from **Apps** in KeyPort's list on the phone.

## Use from AI agents

You can operate PC Bridge with the command (`pc-bridge.cmd`) and the REST API (`http://127.0.0.1:8780/api/`). Both return JSON, so AI agents that can use a shell (such as Claude Code) and scripts can use them directly.

- The recording list includes the file paths on the PC (`files.audio`, `files.meta`). An AI agent can use the audio file for transcription and so on.
- `fetch --wait` returns after the recordings have been fetched from the phone.
- The REST API and the command work only from this PC.

Examples:

```powershell
# Start PC Bridge without opening the browser (does nothing if it is running)
.\pc-bridge.cmd start --no-browser

# Wait until the recordings on the phone are fetched, then list the recordings that arrived
.\pc-bridge.cmd fetch --wait
.\pc-bridge.cmd recordings

# The same with the REST API
Invoke-RestMethod -Method Post "http://127.0.0.1:8780/api/v1/tapeport/fetch?wait=1"
Invoke-RestMethod http://127.0.0.1:8780/api/v1/tapeport/recordings
```

Result of `recordings`:

```json
[{"id": "20261128-101500", "name": "Meeting", "star": false, "seconds": 1834, "startedAt": 1795849500000,
  "size": 1520384, "receivedAt": 1795851400000, "phone": "Pixel 8", "audio": true, "meta": true,
  "files": {"audio": "C:\\Users\\<user>\\Documents\\GlassPort\\Recordings\\2026-11-28\\20261128-101500 Meeting.opus",
            "meta": "C:\\Users\\<user>\\Documents\\GlassPort\\Recordings\\2026-11-28\\20261128-101500 Meeting.json"}}]
```

### Command

`pc-bridge.cmd` is in the extracted folder. From another folder, use its full path.

```text
pc-bridge.cmd [command] [name or id] [fields]
```

| Command | Details |
| --- | --- |
| `start [--no-browser]` | Start in the background and open the settings page in the browser (`--no-browser` doesn't open it). If it is running, just open the page. With no command, `start` runs |
| `stop` | Quit |
| `recordings` | Recordings that arrived (one row per recording) |
| `pending` | Recordings on the phone not fetched yet |
| `fetch [--wait]` | Fetch recordings (`--wait` waits until they are fetched) |
| `settings [--recordings <folder>] [--auto on\|off]` | View or change the recordings folder (full path) and automatic fetching |
| `phones` | Linked phones (one row per phone) |
| `unpair <phone id>` | Unlink a phone |
| `pair` | Issue a 6-digit number for linking a phone |
| `pc [--name <PC name>]` | This PC's name, certificate public key SHA-256 and IP addresses |
| `list` | Registered APIs |
| `show <name>` | One registered API |
| `add <name> [fields]` | Create a registered API (fails if the name exists) |
| `set <name> [fields]` | Update a registered API (fields you leave out keep their values) |
| `remove <name>` | Delete a registered API |

Registered API fields:

| Field | Details |
| --- | --- |
| `--label <display name>` | Display name |
| `--description <what it does>` | What it does |
| `--url <URL>` | URL |
| `--methods GET,PUT` | Allowed methods (comma-separated) |
| `--rename <new name>` | Rename (`set` only) |
| `--auth none\|apikey\|bearer\|basic` | Authentication type |
| `--key header:<name>`, `--key query:<name>` | API key; can be repeated |
| `--user <user name>` | Basic auth user name |
| `--header "<name>: <value>"` | Header to add; can be repeated. `--header ""` removes all |
| `--pass-header <name>` | Header passed from apps; can be repeated. `--pass-header ""` removes all |
| `--return-header <name>` | Header returned to apps; can be repeated. `--return-header ""` removes all |
| `--connect-timeout <s>`, `--read-timeout <s>` | Connect and read timeouts |
| `--max-mb <MB>` | Maximum response size |
| `--cache-sec <s>` | Cache time |
| `--cert <.p12 file>`, `--no-cert` | Set or remove the client certificate; its password is the last line of `--secret-stdin` |
| `--ca <.pem file>`, `--no-ca` | Set or remove the trusted CA |
| `--secret-stdin` | Read values from standard input: the token (bearer), the password (basic), or one line per `--key` in order (apikey). With `--cert`, the next line is the certificate password |

Tokens, passwords and API key values are passed on standard input, not as arguments, so they don't end up in your command history.

```powershell
# GitHub contents API (Bearer token)
$env:GITHUB_TOKEN | .\pc-bridge.cmd add github --label "Read and write files" --url https://api.github.com/repos/OWNER/REPO/contents --methods GET,PUT --auth bearer --secret-stdin

# Notion: a Bearer token and the header Notion-Version
$env:NOTION_TOKEN | .\pc-bridge.cmd add notes --url https://api.notion.com/v1 --methods GET,POST,PATCH --auth bearer --header "Notion-Version: 2026-03-11" --secret-stdin

# Two API keys (two headers), one value per line
"$env:CF_ID`n$env:CF_SECRET" | .\pc-bridge.cmd add internal --url https://internal.example.com/api --auth apikey --key header:CF-Access-Client-Id --key header:CF-Access-Client-Secret --secret-stdin
```

### REST API

Bodies and responses are JSON. Requests with a body need `Content-Type: application/json`. Calls from other web pages (a different `Origin`, or a `Host` other than `localhost` or `127.0.0.1`) are refused with 403.

Recordings (TapePort):

| Request | Details |
| --- | --- |
| `GET /api/v1/tapeport/recordings` | Recordings that arrived (newest first, one row per recording): `[{"id", "name", "star", "seconds", "startedAt", "size", "receivedAt", "phone", "audio", "meta", "files": {"audio", "meta"}}]`. `audio` and `meta` tell whether the audio and record files exist; `files` has their paths |
| `GET /api/v1/tapeport/recordings/<id>/audio` | The audio (`audio/ogg`). Answers a single `Range` (206) |
| `GET /api/v1/tapeport/recordings/<id>/meta` | The record (`.json`) |
| `GET /api/v1/tapeport/pending` | Recordings on the phone not fetched yet: `{"online": true, "items": [{"phone", "device", "name", "size"}]}` (`.opus` and `.json` are separate rows) |
| `POST /api/v1/tapeport/fetch` | Same as **Fetch**. 202 `{"pending"}`. With `?wait=1`, waits until fetched (up to 10 minutes) and returns 200 `{"fetched", "pending": 0}`. 409 `{"error": "phone not on wifi"}` when the phone isn't on the same Wi‑Fi |
| `GET /api/settings`, `PUT /api/settings` | `{"recordingsDir": "C:\\Recordings", "autoFetch": true}`. A folder that can't be written to returns 400 `notWritable` |

Phones and PC Bridge:

| Request | Details |
| --- | --- |
| `GET /api/phones` | Linked phones (example below) |
| `DELETE /api/phones/<id>` | Unlink a phone |
| `POST /api/pairing` | Issue a 6-digit number for linking a phone (body `{}`): `{"code": "482913", "expiresAt": 1795851000000}` |
| `GET /api/pc`, `PUT /api/pc` | This PC's name, certificate public key SHA-256, IP addresses and version (PUT takes `{"name": "…"}`) |
| `POST /api/stop` | Quit (body `{}`) |

```json
GET /api/phones

[{"id": "vgrPtHko2v6EiGul", "name": "Pixel 8", "created": 1795850000000, "lastSeen": 1795850100000, "online": true,
  "tapeport": {"pending": 1, "lastUpload": 1795850100000}, "keyport": {"receives": true, "lastDeliver": 1795850100000, "upToDate": true}}]
```

Registered APIs (KeyPort):

| Request | Details |
| --- | --- |
| `GET /api/apis` | Registered APIs |
| `GET /api/apis/<name>` | One registered API |
| `PUT /api/apis/<name>` | Create (201) or update (200) |
| `DELETE /api/apis/<name>` | Delete |

| Field | Details |
| --- | --- |
| `id` | The name: lowercase letters, digits and hyphens, up to 40 characters. Sending a value different from the name in the URL renames it |
| `label` | Display name |
| `description` | What it does |
| `baseUrl` | An https URL. KeyPort only calls URLs under it |
| `methods` | Allowed methods: one or more of `GET`, `POST`, `PUT`, `PATCH`, `DELETE` |
| `auth` | `none`, `apikey`, `bearer` or `basic` |
| `keys` | API keys (`apikey`): `[{"in": "header" or "query", "name": "…", "value": "…"}]`, up to 8 |
| `token` | Bearer token (`bearer`) |
| `user`, `password` | Basic auth (`basic`) |
| `headers` | Headers to add: `[{"name": "…", "value": "…"}]`, up to 8 |
| `passHeaders` | Names of headers passed from apps: `["X-Trace-*"]`, up to 16 |
| `returnHeaders` | Names of headers returned to apps: `["ETag", "X-RateLimit-*"]`, up to 16 |
| `connectSec`, `readSec`, `maxMb`, `cacheSec` | Timeouts, maximum size and cache time (integers; ranges in "Response and certificates") |
| `cert` | Client certificate: `{"p12": "<base64 of the .p12>", "password": "…", "label": "client.p12"}`; `null` removes it. Responses show `{"label": "…"}` or `null` |
| `ca` | Trusted CA: `{"pem": "-----BEGIN CERTIFICATE-----…", "label": "ca.pem"}`; `null` removes it. Responses show `{"label": "…"}` or `null` |

When updating, an empty `token`, `password` or API key `value` keeps the saved value (for API keys, the value of the key with the same name at the same position). Fields you don't send (`headers`, `passHeaders`, `returnHeaders`, `cert`, `ca`, the response values) keep their current values.

```http
PUT /api/apis/weather
Content-Type: application/json

{"label": "Weather", "baseUrl": "https://api.openweathermap.org/data/2.5", "methods": ["GET"],
 "auth": "apikey", "keys": [{"in": "query", "name": "appid", "value": "<API key>"}]}
```

```json
HTTP/1.1 201 Created

{"id": "weather", "label": "Weather", "description": "", "baseUrl": "https://api.openweathermap.org/data/2.5",
 "methods": ["GET"], "auth": "apikey", "keys": [{"in": "query", "name": "appid", "hasValue": true}], "hasSecret": true}
```

### Errors

On failure, the REST API returns 4xx with `{"error": "…"}`, and the command exits with code 1 and the same JSON.

| `error` | Status | Meaning |
| --- | --- | --- |
| `id` | 400 | The name has the wrong format |
| `dupId` | 400 | The name is already used |
| `url` | 400 | The URL isn't https |
| `methods` | 400 | No allowed methods |
| `auth` | 400 | Unknown authentication type |
| `token` | 400 | No Bearer token |
| `user`, `password` | 400 | No Basic auth user name or password |
| `keys`, `keyName`, `keyValue` | 400 | No API key, a name with the wrong format, or no value |
| `headers`, `headerName`, `headerValue`, `headerReserved` | 400 | Too many headers to add, a name with the wrong format, a value too long or with a line break, or a name that isn't allowed |
| `passHeaders`, `passName`, `passReserved` | 400 | Too many headers passed from apps, a name with the wrong format, or a name that isn't allowed |
| `returnHeaders`, `returnName`, `returnReserved` | 400 | Too many headers returned to apps, a name with the wrong format, or a name that can't be returned |
| `connectSec`, `readSec`, `maxMb`, `cacheSec` | 400 | Out of range or not an integer |
| `cert` | 400 | The certificate can't be opened (wrong file or password) |
| `ca` | 400 | The file can't be read as a CA certificate |
| `name` | 400 | No PC name |
| `recordingsDir`, `notWritable` | 400 | The recordings folder isn't a full path, or can't be written to |
| `unknown api`, `unknown phone`, `unknown recording` | 404 | No such registered API, phone or recording |
| `method not allowed` | 405 | The method can't be used at that URL |
| `phone not on wifi` | 409 | The phone isn't on the same Wi‑Fi (fetch) |
| `json required` | 415 | A request with a body has no `Content-Type: application/json` |
| `bad origin`, `bad host` | 403 | A request from another page or another host name |
| `timeout` | 504 | Not fetched within 10 minutes (`fetch --wait`) |
| `not running` | — | (Command only) PC Bridge isn't running |
| `port in use` | — | (Command only) Another program is using port 8780 or 8781 |
| `use --secret-stdin` | — | (Command only) A value was passed as an argument |

### Environment variables

| Variable | Default | Details |
| --- | --- | --- |
| `GLASSPORT_BRIDGE_UI_PORT` | `8780` | Port of the settings page and the REST API |
| `GLASSPORT_BRIDGE_PHONE_PORT` | `8781` | Port for the phone |
| `GLASSPORT_BRIDGE_DATA` | `%LOCALAPPDATA%\GlassPortBridge` | Where data is stored |
| `GLASSPORT_BRIDGE_RECORDINGS` | `%USERPROFILE%\Documents\GlassPort\Recordings` | Default recordings folder (a folder set on the settings page comes first) |
| `GLASSPORT_BRIDGE_URL` | `http://127.0.0.1:8780` | Where the command finds PC Bridge |

## Connection and storage

| Item | Details |
| --- | --- |
| Settings page and REST API | `http://127.0.0.1:8780/`. Only usable from this PC |
| Connection with the phone | `https://<PC IP address>:8781/`. Used by phones on the same Wi‑Fi. Allow it in Windows Firewall (see "Install") |
| Encryption with the phone | https. PC Bridge creates its own certificate. GlassPort on the phone records the SHA-256 of the certificate's public key when linking and from then on connects only to the PC with that certificate |
| Encryption of registered APIs | Linking exchanges X25519 keys (ECDH P-256 on Android 11 and earlier); registered APIs are sent with AES-256-GCM using a key derived with HKDF-SHA256 |
| Sending recordings | Sent in 4 MB pieces. Each piece carries an HMAC-SHA256 signature with the linking key (file name, position, size, SHA-256 of the contents, time); PC Bridge checks the signature and the time (within 5 minutes) before writing. When everything has arrived, it checks the SHA-256 of the whole file and moves it to the recordings folder. If the transfer stops, it resumes from where it left off |
| Storage | `%LOCALAPPDATA%\GlassPortBridge\state.dpapi` (linked phones' keys, registered APIs and settings; encrypted with Windows DPAPI, readable only by the same Windows user). Files being received are in `%LOCALAPPDATA%\GlassPortBridge\incoming` |
| Log | `%LOCALAPPDATA%\GlassPortBridge\logs\bridge.log` (start, quit, linking, received recordings, errors). Rotated at 1 MB into `bridge.log.1` and `bridge.log.2`. Tokens, passwords, API key values and recording contents are never written |

### Protocol with the phone

| Endpoint | Details |
| --- | --- |
| `GET /_hello` | PC Bridge's name and id |
| `POST /_pair` | Link (`{"code", "curve", "phoneKey", "phoneName", "addon": "glassport"}`) |
| `POST /_link/poll?device` | Long poll. Body `{"pending": [{"addon", "name", "size"}], "receivers": {"keyport": ["apis"]}, "revs": {"keyport/apis": revision}}`. The answer is `{"pcName", "upload": [{"addon", "name"}], "deliver": [{"addon", "kind", "rev", "iv", "data"}]}`. With nothing to do, it waits 25 seconds and returns empty |
| `POST /_link/unpair?device` | The phone unlinked |
| `GET /_rec/status?device&addon&name[&sha256]` | The position that has arrived (`{"offset", "received"}`). With `sha256`, `received` is false when the stored file has different contents (a resent `.json`) |
| `POST /_rec/upload?device&addon&name&offset` | Write one piece of up to 4 MB (`{"offset"}`) |
| `POST /_rec/done?device&addon&name&size&sha256` | Check the SHA-256 of the whole file and move it to the recordings folder (`{"received": true, "path"}`) |

`addon` is `tapeport` for TapePort and `keyport` for KeyPort (`private.tapeport` and `private.relay` from earlier private versions are also accepted).

`_link` and `_rec` requests carry the headers `X-Rec-Time` (milliseconds) and `X-Rec-Sig`. `X-Rec-Sig` is the hex of `HMAC-SHA256(recording key, "<poll|unpair|status|upload|done>\n<device>\n<name>\n<a>\n<b>\n<c>\n<time>")`, where the recording key is `HMAC-SHA256(shared key, "glassport-rec/1")`. `name` is `<addon>/<file name>` (empty for poll and unpair). `a`, `b`, `c` are: poll — SHA-256 of the body, empty, empty; upload — position, size, SHA-256 of the contents; done — size, SHA-256, empty; status — SHA-256 (or empty), empty, empty. Errors: 401 (signature or time), 404 (phone not linked), 409 (gap in position or wrong size), 413 (over 4 MB), 422 (SHA-256 mismatch; resend from the start).

## Run from source

Besides the zip, you can run it from source with Node.js 18 or later (no extra packages).

```powershell
node pc-bridge.mjs start      # Start (use node pc-bridge.mjs in place of pc-bridge.cmd)
node server.mjs               # Run in the foreground (Ctrl+C to quit)
bash test/run.sh              # Tests (Linux or WSL; needs openssl)
```

## License

MIT License ([LICENSE](LICENSE)). The license of the Node.js included in the zip is in `node\LICENSE`.

Changes are listed in [CHANGELOG.md](CHANGELOG.md).
