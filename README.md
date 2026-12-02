# JellySync

Android tablet and Windows apps that keep your Jellyfin media ready to watch offline:

- **Movies:** the newest N unwatched movies added to your server
- **TV:** the next X unwatched episodes of every show you're watching (Jellyfin's Next Up), plus any shows you pin
- **Nightly sync** (around 2am by default, on Wi-Fi and while charging): sends what you watched back to Jellyfin, deletes watched or dropped items, downloads what's new
- **Built-in player** that reports watch progress back to Jellyfin, so the next sync moves on to the following episodes. It also plays DTS/TrueHD audio via FFmpeg.

## Install

Every push to `main` builds a signed APK on GitHub Actions:

- **Releases** → latest `build-N` → `jellysync.apk`
- Open it on the tablet and allow "install unknown apps" for your browser/files app the first time
- New builds install as updates over the old one (same signing key)

## First run

1. Enter your server address, e.g. `http://192.168.1.20:8096`
2. Sign in with Quick Connect or your password
3. Tap **Allow** on the "overnight downloads" banner, so Android doesn't stop the nightly sync to save battery
4. Set your movie count and episodes per show, then tap **Sync now**

## How the sync decides what to keep

1. Pending watch progress from the tablet is sent to Jellyfin first
2. The plan: next episodes for each show (one per show at a time, so every show gets its next episode first), then the newest movies
3. If a storage limit is set, items that don't fit are skipped in that order
4. Anything on the tablet that's not in the plan is deleted, and anything missing is downloaded (interrupted downloads resume)

If the server can't be reached or a request fails, nothing is deleted.

## Building locally

Open the project in Android Studio (JDK 17), or run `./gradlew assembleRelease`.

`keystore/jellysync.jks` is a dedicated signing key for this personal, sideloaded app (password `jellysync`). It is committed so every CI build is signed the same way and installs as an update.

## CI status

The workflow also force-pushes a `ci-status` branch with `STATUS`, `errors.txt`, `build.log`, and the APK from the latest build.

## Windows

The `windows/` folder holds JellySync for Windows (.NET 8 WPF + VLC player). Every push that changes it builds `JellySync-Setup.exe` (Releases → `windows-N`).

- Installs per user, no admin prompt; lives in the system tray
- **Settings → Download folder** can point at any folder, including an external drive. Files are saved as `Movies\Title (Year).mkv` and `TV\Show\Season 01\Show - S01E02 - Title.mkv`
- Nightly sync runs through Windows Task Scheduler ("JellySync Nightly"): it can wake the PC, runs as soon as the PC is next on if it missed the time, and can skip while on battery
- If the download folder's drive isn't connected, the sync changes nothing
- Data and a log file live in `%LOCALAPPDATA%\JellySync`

The tablet app can also save to a USB-C drive: Settings → Storage → **Choose a folder or USB drive…** (Android 11+, asks for "All files access").
