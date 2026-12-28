<p align="center"><img src="docs/aleyo.svg" width="96" alt=""></p>
<h1 align="center">Aleyo for Android</h1>
<p align="center"><b>Wander freely.</b><br>A web browser with ad blocking, fast downloads and torrents built in.</p>
<p align="center"><a href="https://github.com/sharathcm17/aleyo-android/releases/latest"><b>Download the APK</b></a> · <a href="https://github.com/sharathcm17/aleyo-Windows">Aleyo for Windows</a></p>

<p align="center"><img src="docs/light.png" width="250" alt="Start page in the light theme"> <img src="docs/dark.png" width="250" alt="Start page in the dark theme"> <img src="docs/settings.png" width="250" alt="Settings"></p>

*Aleyo* (ಅಲೆಯೋ) is everyday Kannada for "wandering". *Ale* also means "wave".

## What it does

- **Blocks ads and trackers** with Ghostery and the engine's own protection. If a
  site refuses to open while its ads are blocked, Aleyo lets that site through.
- **Downloads faster** where a site limits the speed of each connection, and keeps going while you use other apps.
- **Torrents**: magnet links and `.torrent` files.
- **Private tabs** that leave no history and cannot be captured in screenshots.
- **Light and dark start pages** that match the desktop app.

## Android TV

Aleyo also runs on Android TV. Install `Aleyo-<version>-32bit.apk`: most TVs run 32-bit Android. Aleyo then shows on the TV's home screen.

With the remote:

- The arrows move a pointer over the page, faster while held. OK clicks; hold OK for the link menu.
- Push the pointer past an edge to scroll the page.
- Push up at the top of a page to reach the address bar, tabs and menu. Down, or Back, returns to the page.
- Back goes back a page.

This works by itself on a TV. Settings > TV remote can also switch it on for any device, such as a box with a remote, or off.

## Install

For Android 10 and newer, on 64-bit ARM phones, which is nearly all of them.

1. On your phone, open [Releases](https://github.com/sharathcm17/aleyo-android/releases/latest) and tap the APK.
2. Android asks whether your browser may install apps. Allow it, then tap **Install**.
3. Open Aleyo and accept Ghostery's terms on the page it shows, so that it starts blocking ads.

There is no automatic update yet. Look here about once a month: new versions
also bring security fixes for the web engine.

Pages are shown by GeckoView, the engine of Firefox. The app is written in
Kotlin, and its downloads and torrents are the desktop app's own Rust code.
Android knows it as `app.fernway`, from the name it had before.

# For developers

## How the APK is built

Every push to `main` builds the app. When the run under **Actions** is green,
the APK is under **Releases**. Open that page on your phone and tap the APK.

### Signing key (do this once, before the first build)

Android installs an update only if it is signed with the same key as the app
already on the phone.

1. On GitHub: Settings, Secrets and variables, Actions, New repository secret.
2. Name: `ALEYO_KEY`. Value: everything in `fernway-signing-key.txt`. If you
   already added it as `FERNWAY_KEY`, that works too.
3. Keep that file somewhere safe. Never commit it: whoever has it can make
   updates that your phone accepts as yours.

To make your own key instead:

    keytool -genkeypair -keystore aleyo.p12 -storetype PKCS12 -alias fernway \
      -storepass fernway -keyalg RSA -keysize 4096 -validity 20000 -dname CN=Aleyo
    base64 -w0 aleyo.p12 > my-signing-key.txt

Without the secret the build still works, but each APK gets a throwaway key and
you must uninstall the old app, with its data, before installing the next.

## Build on your own computer

Needs JDK 21, the Android SDK and Rust (https://rustup.rs). Gradle fetches the
Android NDK by itself. Works on Linux and macOS; on Windows use WSL.

    ./gradlew testDebugUnitTest assembleRelease

Other processors: add `-Pabi=armeabi-v7a` or `-Pabi=x86_64`, after
`rustup target add armv7-linux-androideabi` or `x86_64-linux-android`.

## What is inside

| File | What it does |
| --- | --- |
| `Browser.kt` | Tabs, and everything the engine reports about them |
| `Ui.kt`, `Look.kt` | The screens, colours and icons |
| `Prompts.kt` | Questions from pages, permissions, links to other apps |
| `Store.kt` | Settings, history, bookmarks and open tabs, as JSON files |
| `Address.kt` | Address or search? |
| `Downloads.kt`, `DownloadsUi.kt` | The list of downloads and its page |
| `DownloadService.kt` | Keeps downloads running in the background |
| `Ghostery.kt` | Installs, updates and shows the Ghostery ad blocker |
| `Core.kt`, `rust/` | Fast downloads and torrents |
| `tools/scenes.py` | Redraws the home pictures from the desktop app's code |

## Good to know

- Private tabs are not saved and leave no history. Android blocks screenshots of
  them. Sites, your employer and your internet provider can still see visits.
- Ghostery is built in: `app/src/main/assets/ghostery.xpi` is version 10.6.18 as
  published and signed by Ghostery GmbH for Firefox, unchanged. It updates itself
  from addons.mozilla.org. It starts blocking once you accept its terms on the
  page it opens the first time. While on, it sends anonymous statistics about
  trackers to WhoTracks.Me; turn it off under Settings, Privacy.
- "Block trackers" is the engine's own strict tracking protection.
- Files of 5 MB or more use several connections where the site allows it. Files
  behind a login use one, through the browser engine, because it does not hand
  its cookies out. They can still be paused and continued.
- Unfinished downloads continue after a restart: open Downloads, tap Continue.
- Downloads go on while you use other apps. Newer Android versions allow about
  six hours of that a day, then Aleyo pauses them.
- Torrents show your internet address to others and upload while downloading.
  Nothing is contacted before you agree.
- Not here yet: other extensions, notifications from sites, saved passwords, syncing with the desktop.
- Security fixes in the engine arrive only with a new build. Raise the `gecko`
  version in `app/build.gradle.kts` about once a month and push.

## Licence

GPL-3.0-or-later, as on the desktop; see `LICENSE`. Fast downloads are done by
the engine of Mister Download Manager by Ahmed Nefzaoui
(https://github.com/anefzaoui/misterdownloadmanager), unmodified, under
GPL-3.0-or-later; Aleyo is not made or endorsed by its author. Torrents use
`librqbit` by Igor Katson, Apache 2.0. `app/libs` holds the Android half of
`rustls-platform-verifier`, MIT or Apache 2.0. Ghostery is a separate program by
Ghostery GmbH, GPL-3.0, source: https://github.com/ghostery/ghostery-extension;
the name and logo are its trademarks, and it does not endorse Aleyo. Other crates are in `rust/Cargo.lock`. GeckoView is under the
Mozilla Public License 2.0. AndroidX and Jetpack Compose are under Apache 2.0.
