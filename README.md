<p align="center">
  <img src="docs/media/echo.svg" alt="Echo · Music and podcasts, offline" width="100%">
</p>

# Echo 2.0

Play music, podcasts and audiobooks on Android. Start with files on your phone, or connect your own Navidrome server and save albums and playlists for the road.

<p align="center">
  <a href="https://github.com/xyroxxXD/Echo/raw/refs/heads/main/Echo-debug.apk"><img src="docs/media/download.svg" width="260" alt="Download Echo APK"></a><br>
  <sub>Android 8.0+ · 28.6 MiB · Debug build for testing<br>This download is still 1.8. To get 2.0, <a href="#build-from-source">build it from source</a>.</sub>
</p>

[Setup](#get-started) · [Player guide](GUIDE.md) · [Release notes](docs/RELEASE-2.0.md) · [1.7 security review](docs/SECURITY-1.7.md)

## Screenshots

<p align="center">
  <img src="docs/media/home20.png" width="31%" alt="Home with a greeting, Daily mix and recent albums">
  <img src="docs/media/artist20.png" width="31%" alt="Artist page with popular songs">
  <img src="docs/media/smart20.png" width="31%" alt="Smart playlist rules with a live preview">
</p>
<p align="center">
  <img src="docs/media/mix.png" width="31%" alt="Echo Home and mixes">
  <img src="docs/media/player.png" width="31%" alt="Now Playing in Turntable view">
  <img src="docs/media/lyrics.png" width="31%" alt="Full-screen synced lyrics with playback controls">
</p>
<p align="center">
  <img src="docs/media/server.png" width="31%" alt="Connect a Navidrome account">
  <img src="docs/media/appearance.png" width="31%" alt="Appearance settings and accent controls">
  <img src="docs/media/library.png" width="31%" alt="Local library">
</p>

These captures come from Echo’s Android UI tests. The library uses test tracks. The server screen shows the sign-in form.

## What you can do

- **Stream from home.** Browse Navidrome in a compact list or cover grid. Scroll to load more albums, songs and search results.
- **Edit server playlists.** Create a playlist from Now Playing, move a song to an exact position or remove one copy of a repeated track. [How edits work](GUIDE.md#editing-navidrome-playlists)
- **Pack a playlist.** Download individual tracks or whole albums and playlists. Check progress, retry a failed transfer and remove local copies without changing your server.
- **Let playlists fill themselves.** Combine rules for genre, decade, plays and favorites into a smart playlist.
- **Follow the words.** Tap a synced line to jump back. Show translations, adjust timing, or create a shareable lyric card.
- **Choose your colors.** Use System, Light, Dark or AMOLED. Turn artwork colors on or off, pick a fixed accent and choose from five player layouts.
- **Keep your place.** Switch between saved queues, resume podcasts, jump to audiobook chapters and set a sleep timer.
- **Tune the sound.** Adjust a ten-band or parametric EQ, save output profiles, change speed and pitch or crossfade between tracks.

## Get started

1. **Updating Echo?** Make a backup in **Settings → Drive mode & backup** first. Install the APK over the existing app. If Android rejects the update, keep the installed copy and check the [signing details](GUIDE.md#updating-to-18).
2. **Local files** work without signing in. Grant audio access, or use **Settings → Local library → Add folder** to include artwork and sidecar lyrics.
3. **Navidrome is optional.** In **Settings → Navidrome**, enter your server’s final HTTPS base address, username and password. Tap **Connect**, then **Browse server**. Use **Library → Navidrome** to return.
4. **Going offline?** Tap the download icon on a song or **Download** inside an album or playlist. Wait for the songs to finish in **Library → Downloads**, then choose **Play offline**.

Echo requests Internet access for Navidrome. It stores login details on this device using Android Keystore. Signing out leaves saved music and library data accessible to anyone using the app on this device. [Storage, privacy and troubleshooting](GUIDE.md#navidrome-and-downloads)

## Build from source

Use JDK 17, Android SDK Platform 35 and Build Tools 34.0.0. Configure `ANDROID_HOME` or `sdk.dir` in `local.properties`.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`. Local and GitHub Actions builds can use a different debug certificate from the repository APK. See [verification](GUIDE.md#verification) and the [decoder license](GUIDE.md#decoder-license) before redistributing.

<details>
<summary>SHA-256 of Echo-debug.apk</summary>

```text
d40675fab9a88ab12e069664ddba706be7194e3ca9da1654fdb6aba5796690e2
```
</details>
