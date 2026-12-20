<p align="center">
  <img src="docs/media/echo.svg" alt="Echo — Music and podcasts, offline. Android 8.0 and up." width="100%">
</p>

<p align="center">
  <strong>Echo 1.6 · Music, podcasts and audiobooks, offline on Android</strong>
</p>

<p align="center">
  Drag the mini-player up to follow the lyrics. Tap a line to hear it again.<br>
  Switch to your podcast queue and pick up where you left off.
</p>

<p align="center">
  <a href="https://github.com/xyroxxXD/Echo/raw/refs/heads/main/Echo-debug.apk"><img src="docs/media/download.svg" width="260" alt="Download Echo APK"></a><br>
  <sub>Version 1.6 · Android 8.0+ · 28.2 MiB · Debug build for testing</sub>
</p>

<p align="center">
  <a href="#screenshots">Screenshots</a> &nbsp; · &nbsp;
  <a href="#get-started">Get started</a> &nbsp; · &nbsp;
  <a href="GUIDE.md">Player guide</a> &nbsp; · &nbsp;
  <a href="GUIDE.md#build-and-run">Build from source</a>
</p>

<br>

<p align="center">
  <img src="docs/media/mix.png" width="31%" alt="Echo Home with Daily mix and Smart mixes.">
  <img src="docs/media/player.png" width="31%" alt="Now Playing in Turntable view, with the audio format and playback controls.">
  <img src="docs/media/lyrics.png" width="31%" alt="Synced lyrics with a translation, intro countdown and seek bar.">
</p>

## What’s new in Echo 1.6

- **Drag to open.** Pull the mini-player up to see Now Playing. Drag down to return to your library. Echo’s new icons carry through both views.
- **Keep the music going.** This update fixes a playback crash with audio effects off and keeps your shuffle order intact across crossfades.
- **Play from your home screen.** Play, pause and skip from any of the three widgets. The turntable spins while the music plays.
- **Find your place.** Jump to Apple-style chapters in M4A and M4B files. Edit a synced lyric line without losing its word timings.
- **Bring your queue along.** Backups now include folder rules and the active queue. Restore fills an empty queue and leaves an existing one alone.

[Read the 1.6 guide](GUIDE.md#echo-16-controls) · [Check update compatibility](GUIDE.md#updating-to-16)

## Your collection, on your phone

Echo plays music, podcasts, and audiobooks from the folders you choose. It works in airplane mode, needs no account, and doesn’t request Android’s Internet permission.

| When you want to… | Try this in Echo |
| --- | --- |
| **Switch between activities** | Open Saved queues in Library. Each queue remembers the track, position, speed and shuffle setting. |
| **Tune your headphones** | Import an AutoEQ profile in Audio FX or adjust the parametric EQ. Save separate settings for each output device. |
| **Hear something different** | Play the [Daily mix](GUIDE.md#mixes-and-local-radio) on Home and tune it by mood or folder, or try the **Smart mixes**: High-Energy, Late Night Chill and Forgotten Bangers, built from tempo and loudness that Echo measures on the phone. |
| **Start with one song** | Long-press it and choose **Start local radio** for a queue drawn from the rest of your music. |
| **Choose a player** | Open [Settings → Player → Now Playing layout](GUIDE.md#personalize-echo) for Turntable, Material 3 Expressive, Liquid Glass, Waveform scrubber or Classic. Drag the mini player up and the player follows your finger. |
| **Make it yours** | Pick one of four launcher icons under **Appearance → App icon**, choose a background, customize gestures and decide which sections appear on Home. |
| **Sing along** | Lyrics with word timings fill in word by word. No lyrics yet? Tap **Add lyrics**, paste the words and tap along to sync each line. |
| **Practice a chorus** | Long-press the seek bar to set a loop from A to B, or drop colored hot cues and tap one to jump back to it. |
| **Skip around a podcast** | Open the chapter list of MP3, M4A and Opus episodes, including Apple-style chapter tracks, and pick how hard **Skip silence** trims pauses. |
| **Share a lyric** | Select up to five lines and make a card in one of four styles, then share it or save it to Pictures. |
| **Look back** | Open Echo Wrapped from Home for listening hours, top tracks and artists, streaks and a calendar by month, year or all time. |
| **Shape the sound** | Use ten EQ bands and saved presets, reverb, bass boost and a volume leveler, or one-tap looks like **Slowed + Reverb** and **Nightcore**. |
| **Hear an album all the way through** | Keep the tracks gapless, then crossfade between albums for up to 12 seconds. |
| **Find that one verse** | Search embedded lyrics or matching `.lrc` files. Tap a timed line to jump to it. Sync fixes in half-second steps are written back to the `.lrc` file, word timings included. |
| **Catch up on a show** | Resume an episode from Home, see time left, and let Echo queue the next unplayed episode. |
| **Fall asleep to a book** | Choose a 5, 15, 30 or 60 second fade. Shake to add ten minutes when enabled. |
| **Drive** | Open **Drive mode** for big text and whole-screen gestures: swipe to skip, drag for volume, tap to pause. |
| **Control it from anywhere** | Add the pill player, album card or turntable widget, or the Echo tile in Quick Settings. |
| **Tidy up your collection** | Edit tags in MP3, FLAC, Ogg, Opus and M4A files, strip "(Official Video)" junk and "- Topic" channel names from downloads in one go, and clear out songs you always skip with **Skip Radar**. |
| **Keep your history safe** | Back up playlists, play history, hot cues, folder rules, the queue and settings to a JSON file, and merge it back on a new phone. |

**Audio formats:** FLAC, MP3, M4A, AAC, Opus, Ogg Vorbis, WAV, ALAC

## Screenshots

<p align="center">
  <img src="docs/media/screens/player-drag.png" width="31%" alt="Dragging the player open over an album.">
  <img src="docs/media/screens/widgets.png" width="31%" alt="Turntable and pill widgets on the Android home screen.">
  <img src="docs/media/settings.png" width="31%" alt="Searchable settings for playback, audio output, appearance and more.">
</p>

<details>
<summary>Explore more screens, including earlier player layouts</summary>
<br>

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/media/screens/search-lyrics.png" width="240" alt="Search for 'a borrowed tune' finds Porch Light under Lyrics."><br>
      Lyrics search
    </td>
    <td align="center" width="33%">
      <img src="docs/media/screens/lyrics.png" width="240" alt="Full-screen synced lyrics with the current line in white and sync offset buttons."><br>
      Synced lyrics
    </td>
    <td align="center" width="33%">
      <img src="docs/media/screens/home.png" width="240" alt="Home with albums and a podcast episode under Continue Listening."><br>
      Home
    </td>
  </tr>
  <tr>
    <td align="center">
      <img src="docs/media/screens/speed.png" width="240" alt="Speed sheet set to 1.25x for the podcast folder."><br>
      Podcast speed
    </td>
    <td align="center">
      <img src="docs/media/screens/sleep.png" width="240" alt="Sleep timer sheet with 5 to 60 minutes or the end of the current track, and a shake-to-extend switch."><br>
      Sleep timer
    </td>
    <td align="center">
      <img src="docs/media/screens/tags.png" width="240" alt="Tag editor with title, artist, album, track number, year and genre fields."><br>
      Tag editor
    </td>
  </tr>
</table>

### Listening tools

<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/media/screens/karaoke.png" width="240" alt="Lyrics screen with the word 'Every' lit in green while the rest of the line waits."><br>
      Word-by-word lyrics
    </td>
    <td align="center" width="33%">
      <img src="docs/media/screens/smart-mixes.png" width="240" alt="Home with the Daily mix, High-Energy and Late Night Chill mixes and the Skip Radar card."><br>
      Smart mixes
    </td>
    <td align="center" width="33%">
      <img src="docs/media/screens/audio-fx.png" width="240" alt="Audio FX sheet with the Slowed + Reverb look selected and reverb sliders."><br>
      Audio FX
    </td>
  </tr>
  <tr>
    <td align="center">
      <img src="docs/media/screens/stats.png" width="240" alt="Echo Wrapped for December 2026 with hours, plays, streaks and a calendar."><br>
      Listening stats
    </td>
    <td align="center">
      <img src="docs/media/screens/chapters.png" width="240" alt="Chapter list for a podcast episode: Cold open, Paper maps, Listener mail and Outro."><br>
      Podcast chapters
    </td>
    <td align="center">
      <img src="docs/media/screens/skip-radar.png" width="240" alt="Skip Radar card for a song skipped once, with Delete, Play and Keep buttons."><br>
      Skip Radar
    </td>
  </tr>
  <tr>
    <td align="center">
      <img src="docs/media/screens/card-studio.png" width="240" alt="Lyric card studio with the Retro vinyl style and a footer with the track and artist."><br>
      Lyric cards
    </td>
    <td align="center">
      <img src="docs/media/screens/cleaner.png" width="240" alt="Tag cleaner turning 'Night Ferry [Official Audio]' by 'Mara Vey - Topic' into 'Night Ferry' by 'Mara Vey', with checkboxes."><br>
      Tag cleaner
    </td>
    <td align="center">
      <img src="docs/media/screens/drive.png" width="240" alt="Drive mode: a black screen with a large pause icon, the song title and gesture hints."><br>
      Drive mode
    </td>
  </tr>
</table>

<details>
<summary>More screens</summary>
<br>
<p align="center">
  <img src="docs/media/screens/album.png" width="240" alt="Album page for Glass Harbor with Play and Shuffle buttons and a track list.">
  &nbsp;&nbsp;
  <img src="docs/media/screens/library.png" width="240" alt="Library albums sorted by Recently Added; untagged downloads are grouped under their YTDLnis folder.">
</p>
</details>

</details>

<sub>Screenshots use a sample library of invented artists and generated audio.</sub>

## Get started

**Updating an existing installation?** Back up in **Settings → Drive mode & backup** first. Android checks the signing key. The root APK uses the same key as the previous root build. GitHub Actions creates its own debug keys. If Android rejects an update, keep the installed copy and its data.

1. [Download the debug APK](https://github.com/xyroxxXD/Echo/raw/refs/heads/main/Echo-debug.apk) on your Android device and open it to install. This is a development build.
2. Open Echo and tap **Allow device audio**, or choose **Set up library → Add folder** to pick individual folders.
3. Mark spoken-word folders as **Podcasts / Audiobooks**. For synced lyrics, place `Song.lrc` beside `Song.flac` and grant access to that folder.

## A look inside Echo

<p align="center">
  <img src="docs/media/screens/smart-mixes.png" width="30%" alt="Smart mixes on Home.">
  <img src="docs/media/featured.png" width="30%" alt="Home filtered to Podcasts, with a resume card showing the time left and a play button.">
  <img src="docs/media/library.png" width="30%" alt="Library with four color-coded smart playlists and a playlist collage.">
</p>

<details>
<summary>First launch</summary>

<p align="center">
  <img src="docs/media/home.png" width="30%" alt="Echo Home with All, Music, and Podcasts filters and buttons to set up the library or allow device audio.">
</p>

</details>

<details>
<summary>Verify the download</summary>

The SHA-256 checksum for the version 1.6 debug APK is

```text
ebd1bd45a3748b07b61aee20a29223e118169810de17477e0706b0710c65dc37
```

</details>

## Build and contribute

Echo uses Kotlin, Jetpack Compose, Room, and Media3. The [developer guide](GUIDE.md#build-and-run) covers the Android toolchain, project structure, tests, and [decoder licensing](GUIDE.md#decoder-license).

[Report a bug](https://github.com/xyroxxXD/Echo/issues/new) with your Android version, audio format, and steps to reproduce it. Please leave private file paths and personal recordings out of public reports.

<p align="center">
  <a href="docs/media/share.png">Share Echo</a> &nbsp; · &nbsp; <a href="docs/announcement.txt">Short announcement</a>
</p>
