# SyncTube for developers

The user guide (in Serbian) is in the [README](../README.md).

- `server/`: a small Rust WebSocket server (axum + tokio), meant to run on Render's free tier.
- `client/`: the desktop app for Windows and Linux (egui). It plays audio with **mpv**, resolves YouTube links with **yt-dlp**, and downloads both on first run.
- `android/`: the Android app (Kotlin).
- `shared/`: the protocol and the sync math, shared by the server and the desktop client.

## Run the server locally

```powershell
cargo run --release -p server
```

The server listens on `0.0.0.0:8080`. Set a different port with the `PORT` env var and more logging with `RUST_LOG=debug`. It has two endpoints:

- `GET /health` returns `200 ok`.
- `ws://localhost:8080/ws` is the WebSocket endpoint.

In the client, enter `ws://127.0.0.1:8080/ws` as the server address. Friends on your LAN use `ws://<your-LAN-IP>:8080/ws`, which needs the port allowed in Windows Firewall.

## Deploy the server to Render (free)

1. Create a GitHub repository and push the contents of this folder to it. `Dockerfile` and `render.yaml` must be at the repository root.
   ```powershell
   git init; git add .; git commit -m "SyncTube"
   git branch -M main
   git remote add origin https://github.com/<you>/synctube.git
   git push -u origin main
   ```
2. Sign in at <https://dashboard.render.com> with GitHub.
3. Create the service in one of two ways:
   - **New → Blueprint** (recommended): pick the repository. Render reads `render.yaml` and proposes a free web service called `synctube-server`. Click **Apply**.
   - **New → Web Service**: pick the repository, set **Language** to **Docker** and **Instance type** to **Free**, and set **Health Check Path** to `/health`. Leave everything else at the defaults; Render sets `PORT` itself.
4. Wait for the first build. Compiling Rust takes about 5–15 minutes. When it finishes, the status turns **Live** and the log shows `SyncTube server listening on 0.0.0.0:10000`.
5. Copy the service URL from the top of the page, for example `https://synctube-server-abcd.onrender.com`. The client needs the WebSocket form of that URL, with `wss://` in front and `/ws` at the end:
   ```
   wss://synctube-server-abcd.onrender.com/ws
   ```
   Opening `https://…onrender.com/health` in a browser should show `ok`.

Every push to `main` redeploys automatically.

## Build the client

You need Rust (<https://rustup.rs>) and a Windows linker, from either of these toolchains:

- **MSVC** (default): install "Visual Studio Build Tools" with the *Desktop development with C++* workload.
- **GNU** (no Visual Studio): `rustup toolchain install stable-x86_64-pc-windows-gnu`, then run `rustup override set stable-x86_64-pc-windows-gnu` in this folder. A MinGW-w64 linker (for example from MSYS2) must be on `PATH`.

Then build:

```powershell
cargo build --release -p client
```

The result is `target\release\synctube.exe`.

To bake in your Render URL so friends don't have to type it, use the release script instead:

```powershell
.\build-release.ps1 -ServerUrl wss://synctube-server-abcd.onrender.com/ws
```

The script writes `dist\synctube.exe`.

## What the client does on first run

Friends only need `synctube.exe`. On first launch it does the following:

- Downloads `yt-dlp.exe` (from the official yt-dlp GitHub releases) and `mpv.exe` (the Windows build linked from mpv.io) into `%APPDATA%\SyncTube\bin\`, with a progress bar.
- Runs `yt-dlp -U` on every start, so YouTube fixes arrive automatically.
- Remembers the server address, room, nickname and volume in `%APPDATA%\SyncTube\config.json`.

Logs go to `%APPDATA%\SyncTube\synctube.log`.

If `yt-dlp.exe` or `mpv.exe` is already next to `synctube.exe`, the app uses those copies instead.

Windows SmartScreen may warn about an unsigned exe. Choose *More info → Run anyway*.

## YouTube login internals

In settings, under **YouTube nalog**, a member can use their YouTube login, so:

- Age-restricted songs play for that member, if the account is confirmed as 18+.
- With a YouTube Premium account, songs that offer it play as 256 kbps AAC (format 141) instead of Opus.

There are two ways to give it:

- **Firefox**: pick Firefox and sign in to youtube.com there. The client runs yt-dlp with `--cookies-from-browser firefox`.
- **Brave / Chrome / Edge** (on Windows these lock and encrypt their cookies, so yt-dlp cannot read them directly): install the "Get cookies.txt LOCALLY" extension and allow it in private windows, sign in to youtube.com in a private window, export the cookies and close the private window (YouTube rotates the login in open browser tabs, which soon invalidates an export from a normal window), then click **Uvezi iz Preuzimanja** (or drop the file on the window). The client keeps only the YouTube cookies in `%APPDATA%\SyncTube\youtube-cookies.txt` and runs yt-dlp with `--cookies`, which also saves rotated cookies back. When the login expires, export and import again. On Linux the Chromium browsers can also be picked directly.

Signed in, YouTube only serves streams after its JavaScript challenges are solved, so yt-dlp then needs a JavaScript runtime. The client uses Deno or Node.js if one is installed, and otherwise downloads Deno (about 40 MB) into `%APPDATA%\SyncTube\bin\` the first time a login is set. Until it is there, songs play without the login. Stream URLs from the client yt-dlp then uses are refused for a second or two after they are handed out, so the client waits until they are served before giving them to mpv.

The login stays on that computer and only affects that member's own playback. **Proveri prijavu** checks it by reading the watch history. If the login cannot be read, songs are fetched without it.

A pasted link shows up in the queue immediately. The title comes from YouTube's oEmbed endpoint in about half a second, so the song lands in the shared queue quickly. The adding client then fetches the duration with yt-dlp in the background and reports it to the server with a `Duration` message.

The UI uses the Inter font (SIL Open Font License, see `client/assets/fonts/OFL.txt`). For titles in other scripts (Cyrillic, Korean, Chinese or Japanese), it falls back to the Windows system fonts. Thumbnails are loaded from `i.ytimg.com`.

## Development

```powershell
cargo test --workspace
cargo clippy --workspace --all-targets -- -D warnings
cargo fmt --all
```

`synctube --fake-audio` runs the GUI with a simulated player, so no mpv or yt-dlp is needed.

`synctube-cli` is a headless client for testing sync from a terminal:

```powershell
cargo run -p client --bin synctube-cli -- --server ws://127.0.0.1:8080/ws --room test --name ana --fake-audio
```

Type `add <url>`, `play`, `pause`, `next`, `seek 30`, `status`, `login` (checks `--cookies-from-browser BROWSER`) or `quit`. The CLI prints drift, playback speed and ping every 2 s.

## How sync works

- **Clock sync**: the client sends 8 pings and keeps the one with the lowest round-trip time to estimate the server clock offset, then resyncs every 30 s.
- **Starting a track**: the server waits until every client reports the track is buffered (up to a few seconds), then schedules a start time a short moment in the future. Everyone starts at that server time.
- **Late joiners** seek straight to the current position.
- **Drift correction**: each second the client compares its player position with where it should be.
  - Under 80 ms: nothing happens.
  - 80 ms to 1 s: playback runs at 0.97× or 1.03× until the drift is back within 40 ms.
  - Over 1 s: the client seeks.
- **Failed tracks**: if a track can't be resolved or played, the client retries once, then shows a notice and skips the track.

## Known limitations

- **YouTube changes break playback from time to time.** When that happens, songs fail until yt-dlp publishes a fix. The client runs `yt-dlp -U` on every start, so restarting the app a day later usually fixes it.
- **The first connection is slow on Render's free tier.** The free service sleeps after about 15 minutes without traffic, so the first connection afterwards can take about a minute. The client shows "Budim server…" and keeps retrying for up to 90 s.
- Render's free tier restarts the server occasionally. Rooms live only in memory, so the queue is lost when that happens. Clients reconnect on their own.
- Region-locked videos can't be played. Age-restricted ones play only for members with a YouTube login set (see above); everyone else skips them.

## Releasing

1. Bump `version` under `[workspace.package]` in `Cargo.toml` and build once, so `Cargo.lock` follows (CI builds with `--locked`).
2. Set Android `versionName` to the same version and increase `versionCode` in `android/app/build.gradle.kts`.
3. Write `.github/release-notes/vX.Y.Z.md` (Serbian, for the people who use the app).
4. Commit, tag `vX.Y.Z` (or `vX.Y`), and push the branch and the tag. The `Release` workflow publishes `synctube.exe`, `synctube-linux-x86_64.tar.gz` and `synctube.apk` together.

Running clients find the new release through the GitHub API and offer **Ažuriraj**.

### Android signing

The replacement v0.10.1 APK (versionCode 12) and subsequent GitHub releases use a persistent certificate. Keep an encrypted backup of the original PKCS12 keystore and its password outside the repository. Replacing the key breaks upgrades for existing installs.

The release workflow builds an unsigned APK, then runs `android/sign-release.sh` using the repository secrets `SYNCTUBE_ANDROID_KEYSTORE` (base64 of the original keystore with alias `synctube`) and `SYNCTUBE_ANDROID_PASSWORD`. The script verifies the APK against the pinned public certificate before upload. If a secret is missing, restore it from the original backup.

For local development use `assembleDebug`. A local `assembleRelease` produces an unsigned APK unless you provide `android/keystore.properties`. Never distribute debug builds as updates.
