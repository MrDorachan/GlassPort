# GlassPort

English | [日本語](README.ja.md)

GlassPort is a platform that uses add-ons to extend the phone features that Even Hub plugin apps (apps that run on Even G2) can use. It runs in the background on your Android phone. Plugin apps read phone information by sending requests to the URLs that GlassPort and its add-ons serve.

There are two kinds of add-ons:

- **Official add-ons**: published in this repository. You pick and install them in the app ([Official add-ons](#official-add-ons)).
- **Your own add-ons**: anyone who clones this repository can build the features they need as add-ons and add them to their own GlassPort ([Making your own add-on](#making-your-own-add-on)).

```mermaid
flowchart LR
  subgraph phone["Android phone"]
    hub["Even Hub plugin app<br>(runs inside the Even Realities App)"] -- "GET http://127.0.0.1:8770/…" --> gp["GlassPort"]
    gp --> base["Basic phone information<br>(battery, network, etc.)"]
    gp --> addon["Add-on<br>(TunePort, etc.)"]
    addon --> info["Information add-ons read<br>(song playing, etc.)"]
  end
  hub -- "display" --> g2["Even G2"]
```

This is an unofficial app, not affiliated with Even Realities. Even Realities, Even G2 and Even Hub are trademarks or registered trademarks of Even Realities.

## Install

1. On your phone, open the [latest GlassPort](https://github.com/MrDorachan/GlassPort/releases/latest) page.
2. Under **Assets** at the bottom of the page, tap `GlassPort-(version).apk` to download it.
3. If Chrome shows “File might be harmful”, tap **Download anyway**.
4. Open the downloaded `GlassPort-(version).apk` (from the download notification, or from **Downloads** in your files app).
5. If Android asks to allow “Install unknown apps”, tap **Settings**.
6. Turn on **Allow from this source**. The app it applies to is the one shown (your browser, Download Manager, or your files app).
7. Go back to the previous screen. If the install screen isn’t showing, open `GlassPort-(version).apk` again.
8. Tap **Install**.
9. Open GlassPort and follow the welcome guide to choose the Even Hub plugin apps you use. The add-ons they need are installed.

See the [manual](docs/manual.md) for how to use each screen.

## Information GlassPort returns

GlassPort returns basic phone information without any add-ons.

| URL | Information you get |
| --- | --- |
| `GET http://127.0.0.1:8770/device` | The phone’s battery level and whether it’s charging, network connection and type, and silent mode |

## Official add-ons

To install an official add-on, open the Add-ons screen (the list-with-+ icon at the bottom), tap **Add add-on**, and pick it under **Official add-ons**. GlassPort reads [`catalog/catalog.json`](catalog/catalog.json) in this repository to show the list, so you don’t need to enter a URL. The add-on files are in [Releases](https://github.com/MrDorachan/GlassPort/releases).

### TunePort

An add-on for showing the song that’s playing in the Even Hub plugin app Tune Glance.

| URL | Information you get |
| --- | --- |
| `GET http://127.0.0.1:8770/media` | The song playing: title, artist, album, length and playback position, whether it’s playing or paused, the player app, and volume |

- Permissions: Notification access (Android shows the song that’s playing only to apps with this permission) and App names (used to show the player app).
- `/media` returns JSON in the same format as [TakeMotions Media Bridge](https://github.com/r-tkbyc/takemotions-media-bridge). Tune Glance also works with Media Bridge. TunePort is a modified version of Media Bridge’s code, so it has a different name.

### TapePort

An add-on for saving recordings made with the Even G2 microphone in the Even Hub plugin app Pocket Tape on this phone. It works on Android 10 or later. It saves the sound it receives from Pocket Tape as Opus files (24 kbps, about 11 MB per hour). You list, play, name, star (★) and delete recordings on Pocket Tape’s phone screen, and check storage, list and delete recordings on the TapePort screen in GlassPort. When GlassPort is linked with a PC in **Settings** → **PC link**, the PC receives the saved recordings.

TapePort URLs work without GlassPort’s access key. They accept requests from plugin apps in the Even app (such as Pocket Tape; Origin `http://127.0.0.1:<port>` or `http://localhost:<port>`) and from apps on this phone other than browsers (requests with neither an Origin nor `Sec-Fetch-Site`).

| URL | What it does |
| --- | --- |
| `GET http://127.0.0.1:8770/tapeport/status` | Whether it can record, whether it’s recording, the length so far, and free space on the phone |
| `POST http://127.0.0.1:8770/tapeport/start` | Starts a new recording and returns its `id` (used as `<id>` in the URLs below) |
| `POST http://127.0.0.1:8770/tapeport/audio?id=<id>` | Adds sound (16 kHz, 16-bit, mono) to a recording |
| `POST http://127.0.0.1:8770/tapeport/stop?id=<id>` | Stops and saves a recording |
| `GET http://127.0.0.1:8770/tapeport/list` | The recordings (date, length, size, name, ★, whether the PC has received it) and a record of recordings sent to the PC and removed from the phone |
| `GET http://127.0.0.1:8770/tapeport/file?id=<id>` | The recording file (Ogg Opus). With `Range`, it returns up to 1 MB at a time (to play and seek, give this URL to an `<audio>` element). Without `Range`, it returns the whole file up to 8 MB |
| `POST http://127.0.0.1:8770/tapeport/meta?id=<id>` | Changes a recording’s name and ★ |
| `POST http://127.0.0.1:8770/tapeport/delete?id=<id>` | Deletes a recording from the phone |
| `POST http://127.0.0.1:8770/tapeport/forget?id=<id>` | Removes a sent recording’s record from the list |

- Permissions: A private folder for its files (to save recordings), Allowing apps to connect (to accept requests from the senders above without the access key), and PC link (to hand recordings to the PC).
- A recording can be up to 12 hours long. When free space on the phone drops below 32 MB while recording, it saves the sound it has received and stops recording.
- Recordings with ★ stay on the phone after the PC receives them. Recordings without ★ are removed from the phone as set in **Delete after the PC receives them** under **Settings** → **PC link**.

### KeyPort

An add-on that lets Even Hub plugin apps call web APIs that need authentication, without holding the keys. Register the web APIs to call (registered APIs: name, display name, URL, allowed methods and authentication) on GlassPort's KeyPort screen, or create them in [GlassPort PC Bridge](#glassport-pc-bridge) and deliver them to the phone. Authentication can be API keys (header or query; several can be combined), a Bearer token, Basic auth, or a client certificate (mTLS).

A plugin app first connects to KeyPort, then sends the key it received in the `X-Relay-Key` header.

1. The app calls `/keyport/_pair/start`, which returns a 6-digit number. The app shows the number on its screen.
2. KeyPort on the phone asks you (the app's display name, the number, and the registered APIs). Apps choose their own display name, so check that the number matches the one on the app's screen before you tap **Allow**.
3. The app reads `/keyport/_pair/<ticket>`, which returns the key once.

| URL | Details |
| --- | --- |
| `GET http://127.0.0.1:8770/keyport/_pair/start?app=<display name>&apis=<name>,<name>` | Ask to connect. Returns `{"code", "ticket", "expiresIn"}` (valid for 2 minutes) |
| `GET http://127.0.0.1:8770/keyport/_pair/<ticket>` | The state of the request (`pending`, `approved`, `denied`, `expired`). Once allowed, returns the key and the registered APIs the app may use, once |
| `GET http://127.0.0.1:8770/keyport/_apis` | The registered APIs this app may use (name, display name, allowed methods) |
| `GET http://127.0.0.1:8770/keyport/<name>/<path>?<query>` | Read under the registered API's URL with its authentication. Responses are kept for each registered API's cache time; `?refresh=1` fetches again |
| `GET http://127.0.0.1:8770/keyport/<name>/<path>?_method=PUT&_body=<base64url of the body>` | Write to the registered API with PUT, POST, PATCH or DELETE (only its allowed methods). The body's Content-Type is `_type` (default `application/json`). Bodies up to 6,000 characters |

- Permissions: network (to call registered APIs) and PC link (to receive registered APIs from PC Bridge).
- To use more registered APIs, the app calls `/keyport/_pair/start` again. The new APIs are added to what was allowed, and the app gets a new key.
- Up to 3 requests can wait at a time. A display name you denied is refused for 1 minute.
- To disconnect an app, tap **Disconnect** next to it under **Connected apps** on KeyPort's screen.
- Errors are JSON with `error`: 401 `key required`, 403 `not allowed`, 404 `unknown api`, 405 `method not allowed`, 414 `too long`, 502 `upstream failed` (if an earlier response is kept, it is returned with 200 and `X-Relay-Cache: stale`).
- Apps that can't send headers can send the key as `?_key=<key>`. The key then stays wherever the URL is recorded (app logs, browser history), so use the header when you can.
- Registered APIs (tokens, passwords, API key values and certificates) are encrypted with a key in the Android Keystore (AES-GCM) and stored on the phone. They never appear in responses to apps, on the screen, or in the log. For connected apps, KeyPort keeps only the SHA-256 of each key.
- KeyPort calls only URLs under each registered API's https URL. It refuses `.` and `..` in paths and doesn't follow redirects. Only the headers listed for each registered API are passed from apps and returned to apps.

## GlassPort PC Bridge

GlassPort PC Bridge is an app that connects GlassPort on your phone with your Windows PC on the same Wi‑Fi. You link a phone once, with a 6-digit number, under **Settings** → **PC link** in GlassPort.

- **TapePort**: Fetches the recordings saved on the phone into a folder on your PC. When the phone joins the same Wi‑Fi, it fetches them automatically.
- **KeyPort**: Create registered APIs on the PC and deliver them to KeyPort on your linked phones.
- **Works with AI agents**: List and fetch recordings, get the audio files, check the phone, and manage registered APIs with a command and a REST API. Results are JSON.

Download `GlassPort-PC-Bridge-1.0.0-windows.zip` from the `pc-bridge-v1.0.0` tag in [Releases](https://github.com/MrDorachan/GlassPort/releases), extract it, and open `GlassPort PC Bridge.exe`. Node.js is included in the zip. See [pc-bridge/README.md](pc-bridge/README.md) for how to use it.

## Making your own add-on

Clone this repository to build the features you need as add-ons and add them to your own GlassPort. Add-ons are Android libraries signed with your own private key. You install them in your GlassPort as **Add-ons from other developers**.

Add-ons from a registered publisher run with the same permissions as GlassPort.

<details>
<summary>How to build</summary>

Building needs Android SDK platform 36. Set the SDK location in `sdk.dir` in `local.properties` or in the `ANDROID_HOME` environment variable.

1. Copy the example folder [`samples/example-addon/`](samples/example-addon) and rename it (e.g. `samples/my-addon/`). Add `include(":samples:my-addon")` to `settings.gradle.kts`.
2. Change `namespace` in `build.gradle.kts` and the package name under `src/` to your own.
3. Edit `manifest.json`.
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
   - `id`: in the form `publisher.name`. Each dot-separated part starts with a lowercase letter, uses only lowercase letters, digits and hyphens (`-`), and is up to 32 characters. The whole `id` is up to 64 characters.
   - `prefixes`: exactly one, `/x/(id)`. Even Hub plugin apps read `http://127.0.0.1:8770/x/(id)/…`.
   - `entry`: the name of the class that implements `Addon`
   - `permissions`: the permissions it uses (`network`, `notification-access`, `package-names`, `files` (a private folder for the add-on’s own files that other add-ons and apps cannot read; `AddonHost.files`), `own-auth` (the add-on checks POST requests itself instead of GlassPort’s key; `Addon.checksOwnKey`), `pc` (hands the add-on’s files to the PC linked in Settings → PC link and receives items from it; `AddonHost.pc`))
4. Respond to requests in `Addon.handle`. `request.path` holds what’s left after the prefix (`""` for `/x/myname.hello` and `/x/myname.hello/`, `"/a"` for `/x/myname.hello/a`). Returning `null` gives a 404.
5. Run `./gradlew :samples:my-addon:packAddon`. The unsigned zip is created in `samples/my-addon/build/addon/`.
6. Build the signing tool `addon-sign` and add it to PATH.
   ```sh
   ./gradlew -p addon-signing :cli:installDist
   export PATH="$PWD/addon-signing/cli/build/install/addon-sign/bin:$PATH"
   ```
7. Create key pairs and a certificate (first time only). `keygen` asks for a new password (12 characters or more) twice. `cert` and `sign` ask for the private key’s password. Never share or publish your private keys (`*.key.pem` in `keys/`) or their passwords.
   ```sh
   addon-sign keygen --out keys/root      # root key (the key pair that identifies the publisher)
   addon-sign keygen --out keys/dev       # signing key pair
   addon-sign cert --root-key keys/root.key.pem --root-id (root key name) --dev-pub keys/dev.pub \
     --developer (publisher) --name (display name) --addons (id) --days 365 --out keys/cert
   ```
   - `--root-id`: any lowercase name, other than the official `root-1` and `root-2`.
   - `--developer`: matching the publisher part of the `id` (`myname` for `myname.hello`) keeps things clear.
   - `--days`: how long the certificate is valid (in days). After it expires, add-ons signed with it can no longer be newly installed or updated. Before it expires, issue a new certificate with `cert` and sign again.
8. Sign it to make the `.addon` file, and check it.
   ```sh
   mkdir -p dist
   addon-sign sign --key keys/dev.key.pem --pub keys/dev.pub --cert keys/cert \
     --in samples/my-addon/build/addon/my-addon-unsigned.zip --out dist/myname.hello-1.0.0.addon
   addon-sign verify --root keys/root.pub --root-id (root key name) --third-party true --in dist/myname.hello-1.0.0.addon
   ```
9. Write the list of add-ons `catalog.json` (see “catalog.json format” below) and put it in `dist/` with the `.addon` file.

</details>

<details>
<summary>Adding it to GlassPort</summary>

Put `catalog.json` and the `.addon` file where the phone can read them, then enter that location in GlassPort.

1. Put `catalog.json` and the `.addon` file in place. Put only `catalog.json` and the `.addon` file in that place. Don’t put `keys/` there.
   - From a computer: on a computer on the same Wi‑Fi as the phone, go to `dist/` and run `python3 -m http.server 8000`.
   - From a public GitHub repository: put `catalog.json` at `catalog/catalog.json` on the `main` branch. Put the `.addon` file in Releases or elsewhere, and write its URL in `url` in `catalog.json`.
2. On GlassPort’s Settings screen (the gear icon at the bottom), tap **Developer options**, turn the switch on, and tap **Turn on** in the confirmation dialog.
3. On the Add-ons screen (the list-with-+ icon at the bottom), tap **Add add-on**, and under **Add-ons from other developers** enter where you put it, then tap **Search**.

   | Where you put it | What to enter |
   | --- | --- |
   | A computer’s web server | `http://(computer’s IP address):8000/catalog.json` (from the Android emulator, `http://10.0.2.2:8000/catalog.json`) |
   | A public GitHub repository | `owner/repo` (reads `catalog/catalog.json` on `main`) |
   | An https web server | The https URL of `catalog.json` |

4. The publisher’s name and public key SHA-256 appear. Check that it matches the value from `addon-sign fingerprint --pub keys/root.pub`, then tap **Install** → **Register and install**.

</details>

<details>
<summary>catalog.json format</summary>

```json
{
  "schema": 1,
  "publisher": { "name": "(the same display name as cert --name)", "rootId": "(root key name)", "rootKey": "(the output of cat keys/root.pub, as is)" },
  "addons": [ { "id": "myname.hello", "version": "1.0.0", "versionCode": 1, "url": "myname.hello-1.0.0.addon",
                "sha256": "(SHA-256 of the .addon)", "size": 0,
                "name": { "en": "…", "ja": "…" }, "summary": { "en": "…", "ja": "…" }, "permissions": [], "minBackend": "1.0.0" } ],
  "apps": []
}
```

- `url`: where the `.addon` file is. A path relative to `catalog.json` works.
- `sha256`, `size`: values of the `.addon` file. Get them with `sha256sum (.addon)` and `stat -c %s (.addon)`.
- `minBackend`: the same value as in `manifest.json`.

</details>

<details>
<summary>Build and tests, GlassPort’s own URLs</summary>

```sh
./gradlew assembleDebug                  # the app (debug build)
./gradlew :addons:tuneglance:packAddon   # TunePort (unsigned zip)
./gradlew -p addon-signing test          # signing tests
```

| URL | Access key | Information you get |
| --- | --- | --- |
| `GET /health` | Not needed | GlassPort’s version (`version`), the names of the URLs it serves (`modules`; `["media","device"]` with TunePort), and whether notification access is allowed (`mediaAccess`). Also returns the same fields as Media Bridge. `modules` lists only GlassPort itself and official add-ons |
| `GET /addons` | Needed | The installed add-ons |

- For `GET /addons` and requests other than GET, send the **Access key** from the Settings screen in the `X-Backend-Token` header (for URLs of add-ons with the `own-auth` permission, the add-on decides; TapePort accepts them without the access key).
- The debug build also loads add-ons signed with the key pair published for tests (`addon-signing/testkeys/`). Emulator tests are in `scripts/addon-test/`.

</details>

## Security

See [SECURITY.md](SECURITY.md) for how to report a vulnerability.

## License

- MIT License ([LICENSE](LICENSE)).
- GlassPort is based on [TakeMotions Media Bridge](https://github.com/r-tkbyc/takemotions-media-bridge) (MIT License). Most of the original code is kept separately in [third_party/media-bridge/](third_party/media-bridge), and parts of it also remain in other files.
- Screen names use the font Archivo Black (SIL Open Font License 1.1, [THIRD_PARTY_LICENSE-archivo-black.txt](THIRD_PARTY_LICENSE-archivo-black.txt)).
- The list of libraries included in the app (NanoHTTPD, AndroidX and others) and the full license texts are in [third_party/licenses/](third_party/licenses). You can also read them under **Full license texts** in the app’s Settings.
