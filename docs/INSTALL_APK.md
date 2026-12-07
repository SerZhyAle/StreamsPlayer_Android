# Install StreamsPlayer from an APK file

StreamsPlayer is on [Google Play](https://play.google.com/store/apps/details?id=com.sza.streamsplayer). For a phone or a
watch without Google Play, the same apps are published as APK files on
[GitHub Releases](https://github.com/SerZhyAle/StreamsPlayer_Android/releases/latest). They are built from the same
source as the Google Play version and signed with the same key.

## Files

Each release carries these files. `<version>` is the version of that release.

| File | What it is |
| --- | --- |
| `StreamsPlayer-phone-<version>.apk` | The phone app, Android 8.0 or later |
| `StreamsPlayer-wear-<version>.apk` | The Wear OS app, Wear OS on Android 9 or later |
| `StreamsPlayer-watchface-<version>.apk` | The watch face, Wear OS 6 or later |
| `<file>.sha256` | The SHA-256 checksum of each file |
| `SHA256SUMS` | All checksums in one file |

## How the APK edition differs from the Google Play edition

- **Phone.** **Settings > General** has the row **Let my watch see my camera**. It starts the camera in advance, so your
  paired watch can open the picture later while the phone stays in your pocket. For this the phone app also declares
  `android.permission.FOREGROUND_SERVICE_CAMERA`. The Google Play edition has no such row: there, the phone asks you to
  confirm each camera request from the watch.
- **Watch.** When your paired phone asks to listen to the watch, the watch opens its listening screen and starts the
  microphone without waiting for **Allow**. The live indicator and **Stop listening** are shown as in the Google Play edition. For
  this the watch app also declares `android.permission.USE_FULL_SCREEN_INTENT`.

Everything else is the same. The [privacy policy](https://serzhyale.github.io/StreamsPlayer_Android/privacy.html)
covers both editions.

## Updates

The phone APK installs over StreamsPlayer from Google Play and keeps your channels and settings, because both carry the
same signature. The app does not update itself: a newer version is a newer file on the
[releases page](https://github.com/SerZhyAle/StreamsPlayer_Android/releases/latest), and **About** in the app links that
page. Obtainium can follow `https://github.com/SerZhyAle/StreamsPlayer_Android` and offer each new release.

## What the warning is

When you open the downloaded file, Android shows:

> For your security, your phone currently isn’t allowed to install unknown apps from this source. You can change this
> in Settings.

After you allow the source, Android asks "Do you want to install this app?", or "Do you want to update this app?" when
StreamsPlayer is already installed. Google Play Protect may also offer to scan the app.

## Why it appears

Android installs apps from outside a store only through an app you allowed to do it, one app at a time. Your browser or
file manager is not allowed by default, so the first file it opens meets this question. The warning is about the
source, not about this file: it appears for every app installed outside a store. The file itself is signed by the
developer. The certificate SHA-256 fingerprint is
`61:CF:02:09:34:0F:65:D1:27:29:1F:AE:DE:EE:64:E9:98:EC:C5:DF:A4:B9:F0:4A:79:E0:84:CB:22:F1:F4:97`, the same as the
Google Play version, and Android refuses an update signed with any other key.

## What to click

1. Open the downloaded `StreamsPlayer-phone-<version>.apk`.
2. In the warning, tap **Settings**, turn on the switch for that one app (your browser or file manager), and go back.
3. Tap **Install**, or **Update** when StreamsPlayer is already installed. If Google Play Protect offers to scan the
   app, let it scan.
4. To close the door again, turn the same switch off. StreamsPlayer stays installed.

The watch has no browser for this. Install the watch app and the watch face from a computer with
[adb](https://developer.android.com/tools/adb): turn on **ADB debugging** and **Wireless debugging** in the watch's
**Developer options**, connect with `adb pair` and `adb connect` to the address the watch shows, run
`adb install StreamsPlayer-wear-<version>.apk` (and the same for the watch face), and turn both switches off again when
the install is done.

## What the app never does

- It has no telemetry: no analytics, no crash reporting, no advertising and no tracking. The developer receives none of
  your data.
- It creates no account and does not ask for your contacts, your location, your photos or files, or your phone number.
- It does not record what it plays or broadcasts. The one recording it makes is the one you ask for when you listen
  to your own watch from the phone, and it stays on the phone.
- It does not install other apps and does not update itself.

The [privacy policy](https://serzhyale.github.io/StreamsPlayer_Android/privacy.html) lists every permission and every
connection.

## Check the file

Compare the checksum with the `.sha256` file of the release:

- Windows PowerShell: `Get-FileHash StreamsPlayer-phone-<version>.apk -Algorithm SHA256`
- macOS: `shasum -a 256 StreamsPlayer-phone-<version>.apk`
- Linux: `sha256sum StreamsPlayer-phone-<version>.apk`

Check the signature with `apksigner verify --print-certs StreamsPlayer-phone-<version>.apk` from the Android SDK build
tools: the certificate SHA-256 digest must be `61cf0209340f65d127291faedeee64e998ecc5dfa4b9f04a79e084cb22f1f497`.

## Questions

Open an [issue](https://github.com/SerZhyAle/StreamsPlayer_Android/issues) or write to sza@ukr.net.
