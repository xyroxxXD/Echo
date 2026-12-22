# Echo 1.7 · Your Navidrome library, on the go

Connect your own server in **Settings → Navidrome**. Browse albums, artists, songs and playlists, search the server or add a track to your queue. Local playback still works without an account.

- Download a song, album or playlist. Open **Library → Downloads** for progress, retries, removal and offline playback. Set new downloads to use unmetered connections only in **Cache & storage**.
- Choose System, Light, Dark or AMOLED independently of artwork colors. Set a fixed accent or let the cover lead. Echo adjusts color contrast and respects reduced motion.
- Follow synced lyrics with centered lines, optional translations and tap-to-seek. Echo can fetch lyrics from Navidrome when available. Edits to those lyrics stay on your device.
- Updated Guava to 33.7.2-android to address GHSA-xxph-c9ww-hj94.

## Before updating

Echo 1.7 is an Android 8.0+ debug build. Back up your library first. The package is `dev.echo`, version code 8. Room adds download tables during the upgrade from 1.6. Keep your existing installation if Android reports a signing mismatch.

This version adds Internet permission. Use your server’s final HTTPS base address and a trusted certificate. Redirects and cleartext HTTP are blocked. Signing out removes saved credentials and leaves downloaded audio and listening data on this device. Remove downloads separately on shared devices.

## Verification

The 1.7 APK has the same signing certificate as the repository’s 1.6 APK. All 167 automated tests passed. Lint reported zero errors and 22 warnings. The APK passed signature, alignment and archive integrity checks.

**SHA-256** `e009ef42a79dc6d969b33dc226871b9ac19155f1e93cc0818812c0a9e05480c5`

## Testing limits

The automated tests use local fixtures. Live Navidrome compatibility, Android Keystore on hardware, background downloads under battery restrictions, and an in-place install on a physical phone still need device checks.
