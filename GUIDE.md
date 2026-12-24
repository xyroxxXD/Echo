# Echo

Echo is an offline-first music, audiobook and podcast player for Android 8.0 and newer. Local files work without an account. Optional Navidrome support uses the Internet permission. Room stores the library and playback state, DataStore stores preferences, and the Navidrome account has separate encrypted storage.

## Build and run

Use JDK 17, Android SDK Platform 35, Build Tools 34.0.0 and platform-tools. Set ANDROID_HOME or specify sdk.dir in local.properties. The checked-in Gradle 8.10.2 wrapper resolves build plugins and app libraries from Google Maven and Maven Central. Open this directory in Android Studio or run the following commands.

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The debug build uses Android's development signing key. Keep a separate private signing key for distribution. Review the decoder license below before redistributing binaries.

## Updating to 1.8

Back up from **Settings → Drive mode & backup → Back up** before updating. Install the [1.8 APK](https://github.com/xyroxxXD/Echo/raw/refs/heads/main/Echo-debug.apk) over the existing app. Echo 1.8 uses the same package and Room schema as 1.7. No database migration is needed for this update.

Android checks that both APKs use the same signing certificate. A GitHub Actions build may have a different debug key. If Android rejects the update, keep your installed copy and its data.

### Earlier versions

Versions 1.1 through 1.3 use the same schema. Updating from 1.0 adds a monthly listening-time table and leaves the existing tables intact. Existing seven-band custom curves are interpolated onto the ten new frequencies.

Version 1.4 moves the database from schema 2 to 4 with Room auto-migrations. It adds tables for decoded waveform peaks, hot cues, early skips and measured tempo and loudness. Existing tables and their data stay as they are. After the update Echo measures tempo and loudness in the background, so the Smart mixes appear once a scan has finished. Lyric offsets saved in 1.3 stay in the database until you next tap −0.5s or +0.5s on a track whose `.lrc` file Echo can write.

Echo 1.5 upgrades schema 4 to 5 in place. The migration adds queue storage and a nullable CUE start time. Echo reads the old playback queue as Main. The package remains `dev.echo`. The SHA-256 fingerprint of the root APK signing certificate is `2d816bb442023749cff210b31ca28fac9b548508dcfa588bccdbc51b3919fb2b`.

Echo 1.7 migrates Room schema 5 to 6, adding download and collection tables.

## Navidrome and downloads

1. Open **Settings → Navidrome**. Use the final HTTPS address of the server including any installation prefix. Leave off the REST endpoint, query strings and credentials. Echo rejects HTTP, redirects and certificates Android does not trust.
2. Enter your username and password. **Connect** checks the Subsonic API before storing credentials. If login fails, verify the address, server account permissions and reverse proxy. Use **Browse server** or **Library → Navidrome**.
3. Browse albums, artists, songs and playlists or search the server. Tap a song to play or open its menu to add it to the queue. Use the grid button on Albums to switch layouts. Scroll near the end of Albums, Songs or search results to fetch another page. If a request fails, use **Retry**. Streaming requests the original audio, so data use depends on the file.
4. Save a single song with the download icon. Inside an album or playlist use **Download** to save the collection in order. Saving the same song twice uses one audio file. A saved collection reflects the list when you downloaded it. Download again after changing the playlist on your server.
5. In **Library → Downloads**, tap **Play offline** for completed songs. Open a collection to play its saved tracks. Echo tries saved audio before streaming. A download stays in app storage until removed or app data is cleared. Android can evict cached artwork separately.
6. **Settings → Cache & storage → Unmetered downloads only** applies to new requests. Android can pause work when storage is low or when network conditions change. A retry restarts the file. Check free space and server permissions if a transfer fails. Echo checks audio with Android’s media extractor, so a format that streams through the fallback decoder may fail download validation.
7. Cancel a transfer or remove a song from **Downloads**. Removing a song affects every saved collection that references it. **Clear all downloads** removes the saved audio. Neither action modifies the server.
8. **Library → Navidrome** opens on **Discover** with recently added, recently played, most played and random albums. **Favorites** shows what you starred on the server. To update the server from Echo, turn on **Send hearts to Navidrome** or **Send plays to Navidrome** in **Settings → Navidrome**. Both are off by default. Echo tries each update once, so changes made offline stay on the phone.

**Privacy on shared devices.** Echo stores one account in an encrypted file protected by Android Keystore. **Sign out** removes that login. Downloaded music, artwork, lyric text, track metadata and playback history can remain in app storage. Clear downloads and the artwork cache separately. Echo’s backup excludes credentials and audio files. Treat exported library files as private because they can include listening history and track references.

**Lyrics.** Open Lyrics while listening to a server track. Echo tries structured lyrics, then plain text by artist and title when available. It caches returned text, and also tries to fetch it after downloading audio. Edits and timing offsets for Navidrome tracks stay in Echo. Only local tracks support writing tags and sidecars.

### Editing Navidrome playlists

- In **Library → Navidrome → Playlists**, tap **New playlist**. Open a playlist to rename or delete it. Confirming deletion removes it from the server for everyone who uses it. The audio files remain.
- From a server song’s menu or its Now Playing options, choose **Add to Navidrome playlist**. Pick a playlist or create one with the song. If the track is already there, choose a specific occurrence to move or remove, or add another copy.
- In a playlist, open the song menu and choose **Move to position**. Enter the desired track number, starting at 1. **Remove from playlist** affects just that occurrence.
- Editing requires a connection and server permission. Echo disables editing for playlists marked read-only and for incomplete track lists. If another client changed the order, review the refreshed list before trying again. After a connection failure, check the server before repeating an edit.
- Downloaded playlists are snapshots. Download again after editing to save the new order. Local playlists are managed separately.

## Player controls

### Listening

- Open the queue icon beside Library sorting or tap **Up next → Switch queue**. Name a queue and add songs. Returning to a queue restores its position, playback speed and shuffle mode. The database keeps positions at intervals during playback and on pause and queue switches. Backups include the active queue, its current track and position. Save other queues as playlists to include their songs in a backup.
- **Insert after latest inserted** places successive selections in tap order after the current song. **Play next** always uses the first position after it. The numbered repeat options count the current play.
- Swipe up on the bottom player bar for lyrics. Two lines with identical LRC timestamps display as a primary and secondary line. Long gaps use the last word or an estimated line duration to show instrumental dots. Tap **Audio info** or the format badge to inspect file metadata and output.
- The timer accepts 1–180 minutes, a local clock time or a track count including the current track. Its fade can last 5, 15, 30 or 60 seconds. A clock time earlier than now means tomorrow.

### Sound

- Open **Audio FX → Equalizer**. Bars extend from 0 dB. The curve plots the selected gains. **Live spectrum** uses decoded PCM. Under **Settings → Player**, enable the mini-player glow and cover pulse individually. Reduce motion disables both.
- Switch to **Parametric EQ** for frequency, gain and Q. Paste a text profile or open a file, then choose **Apply filters**. Peak and shelf filters use PK, LS and HS. A GraphicEQ table is approximated with peaking filters. Echo supports up to 160 filters and a preamp between −12 and +12 dB.
- Enable **Per-device profiles** in **Audio output** and adjust each connected output. Bluetooth profiles use a device identifier when Android exposes one. Devices with the same reported name can share a profile if the address is unavailable. Headset automation is active while the playback service runs.
- The peak limiter acts on the PCM stream after EQ, preamp and bass. Downstream hardware effects and crossfades can still affect levels. The float option uses compatible high-resolution sources when the PCM features are off. Android and the output determine the final format.

### Collection and layout

- Grant folder access for UTF-8 single-file CUE sheets beside the audio. Use a matching filename or one sheet in the directory. Echo reads AUDIO tracks and INDEX 01 at 75 frames per second. Edit track names in the sheet. The original recording remains accessible from existing playlists.
- **Home & library** includes literal separator characters for artists and genres. Turn on featured artist splitting separately. Search handles common one-letter mistakes. Choose whether a song starts alone, with search results, with its album or with its artist.
- **Library → Duplicates** compares titles and duration within 1.5 seconds. Review the paths. Echo does not delete matches. **Often played together** uses nearby plays within 30 minutes. **On this day** checks the same day of the month, plus or minus one day, in earlier months.
- Drag handles to change Home and tab order. Choose a swipe action for each direction. **Cache & storage** shows database and cache sizes, clears rebuildable data and transfers settings or theme presets as JSON.

## Library setup

1. Use **Allow device audio** for audio indexed by MediaStore. On Android 13 and later this requests READ_MEDIA_AUDIO. Earlier versions request READ_EXTERNAL_STORAGE.
2. In **Settings → Local library**, use **Add folder** to grant access to local folders. This is especially important for .lrc files, external covers, editing files on removable storage and audio missing from MediaStore. A system picker can offer read-only providers.
3. Set a folder to Auto, Music, Podcasts / Audiobooks, or Exclude. The most specific rule wins. Enable **Only include selected folders** for a whitelist. Auto checks folder names and a duration threshold of 20 minutes.
4. App startup and content changes while the library observer is running trigger incremental scans when automatic scanning is enabled. **Rescan library** checks source and sidecar timestamps. Unavailable entries keep their play counts, playlists and resume data. A moved or renamed file keeps its history when exactly one missing song has the same length and file size, plus the same title or file name. Otherwise it counts as a new song.
5. The Home feed uses only actual library data. Sections appear as matching content becomes available. Tap an item to play or open it, or long-press for options.
6. Songs tagged "Unknown artist" show an artist guessed from an "Artist - Title" title or file name, and YouTube "Name - Topic" channels show as "Name". This changes only what Echo displays; **Clean up YTDLnis tags** writes the fix into the files.

## Mixes and local radio

- Tap **Play mix** on Home for up to 30 songs. Echo rotates through artists before picking another song by the same artist. The order stays consistent for the same library and date. Tap the sliders next to it to limit the Daily mix to a mood (Calm, Steady or Energetic) or to folders. A folder includes its subfolders. If nothing matches, the mix uses the whole library.
- **Smart mixes** on Home are built from tempo and loudness that Echo measures on the phone. It decodes 30 seconds from the middle of each song at low priority after a scan. **High-Energy** collects songs at 130 BPM or more, **Late Night Chill** slow songs from the quieter half of your library, and **Forgotten Bangers** songs you played at least three times before the last 30 days but not since. A mix with fewer than six songs stays hidden, and Home says so while none can be shown. Loudness is ranked within your library, so a loudly mastered collection still has calm songs.
- Tap the sparkles in **Library → Playlists** to make a smart playlist from rules such as decade, genre, plays or time since the last play. It updates by itself. Hold it to edit or delete it.
- Tap the sparkles on Home to build a mix. Select genres, artists or both. **Favorites** uses hearts, **Replay** favors songs with more plays and **Unplayed** finds songs you haven't heard. Set a limit from 10 to 100 songs. Tap the refresh icon for another order, then play or save the selection.
- Long-press a song and choose **Start local radio**. Echo starts with that track, prioritizes others by the same artist or in the same genre and fills any remaining space from your library. The queue holds up to 30 distinct tracks. Mixes and radio exclude podcasts and unavailable files.
- Browse genres from Search or **Library → Genres**. Search also matches filenames and years. Use the song menu to go straight to an album or artist.

## Cover art

Echo checks the audio file for embedded art, including ID3 APIC frames, FLAC pictures, Opus and Vorbis picture comments, and M4A cover atoms. It can display thumbnails saved by download tools without contacting YouTube.

For a separate image, put `Song.jpg`, `Song.jpeg`, `Song.png` or `Song.webp` beside `Song.opus`. A matching image takes priority over shared `cover.jpg` or `folder.jpg`. On Android devices that restrict image access, choose **Settings → Local library → Add folder** for the parent music folder and rescan. The audio permission alone may hide sidecar images. Files without accessible art get a color and symbol based on their album or artist.

## Personalize Echo

Search Settings for a term like “vinyl”, “crossfade” or “folders” to find its category. Under **Home & library**, choose the opening tab, hide individual Home sections or turn on compact track rows.

In **Settings → Appearance**, choose System, Light, Dark or AMOLED. Toggle **Dynamic artwork colors** independently of that choice. Choose a swatch or type a six-digit hex color for a fixed accent. **Follow artwork** clears the override and enables artwork colors. Echo adjusts the shade to preserve contrast. Choose a layout under **Settings → Player → Now Playing layout**. The blurred backdrop applies to the player and lyrics. Liquid Glass always uses blur.

| Player style | What changes |
| --- | --- |
| Expressive | A large rounded cover, spring-loaded controls and a progress wave that settles on pause |
| Liquid Glass | Blurred cover art, centered titles and translucent buttons |
| Waveform scrubber | A seekable waveform derived from PCM samples on the device |
| Classic | A compact Material 3 transport with a conventional slider |
| Turntable | A spinning record with a tonearm that swings on when playing and lifts off on pause |

Under **Player**, preview rounded, square or rotating vinyl artwork with a Flow, Gradient, Blur or Solid background. Flow moves during playback. Choose a floating, docked or compact mini-player. Toggle haptics, scrolling titles, quality badges and the Up next card individually. Under **Appearance**, **Blurred letterbox for wide artwork** shows video thumbnails in full over a blurred fill, and **App icon** switches the launcher icon between Classic Emerald, Neon Coral, AMOLED Minimal and Retro Vinyl. Android closes Echo's window when the icon changes, but playback continues. **Appearance → Reduce motion** limits transitions, animated backgrounds, record rotation and title scrolling.

Under **Lyrics**, adjust font size, alignment, translations, inactive line contrast and whether the screen stays awake. Tap a timestamped line to seek. Scroll away from the current verse to suspend automatic scrolling. Tap **Follow** to resume.

The waveform appears after Android decodes the audio locally. For files longer than ten minutes Echo samples short windows across the track. The ordinary slider stays available while loading and for formats unsupported by the device's waveform decoder. Playback may still work through the bundled FFmpeg extension.

## Controls

- Swipe the mini-player or artwork sideways to change tracks. Tap the mini-player or drag it up: the player follows your finger and opens when you let go past 15% of the way or flick. Drag the top of the player down to minimize the same way. With **Reduce motion** the player stays put while you drag and snaps open or closed on release.
- Double-tap the left or right edge of the artwork to skip back or ahead 10 seconds. Double-tap the middle to toggle a favorite. Hold to open the queue. Change either gesture or turn it off under **Settings → Player**.
- To loop a passage, long-press the seek bar at the start and choose **Loop from here (A)**, then long-press the end and choose **Loop to here (B)**. **Set A** and **Set B** under **Audio FX → Speed & pitch** do the same at the current position. Echo repeats that section until you choose **Clear loop** or change tracks. Setting a marker suspends crossfading.
- Long-press the seek bar and choose **Add hot cue** to mark a spot. Cues show as colored dots on the bar and as chips below it. Tap a chip to jump there, or long-press it to remove it. Cues are saved per track.
- A jump of ten seconds or more on the seek bar shows a **Jump back to** pill for a few seconds, in case the tap was a mistake. A tap close to a chapter start snaps to it, and chapter starts show as ticks on the bar. Echo reads ID3 chapters, M4A/M4B Nero chapters and Apple-style chapter tracks, and Vorbis `CHAPTERnnn` comments.
- Under **Playback**, choose a fade-in of 250, 500 or 1000 ms, or leave it off. Under **Podcasts**, set **Resume rewind** to hear up to 30 seconds of context when reopening a saved episode.
- Tap **Audio FX** in Now Playing for three tabs. **Equalizer** holds the ten bands, genre presets, presets you save yourself and ReplayGain. **Effects** has reverb (wet mix, room size, decay), bass boost, a wider stereo virtualizer, loudness boost and a volume leveler, plus one-tap looks that set speed, pitch and reverb together: **Slowed + Reverb**, **Nightcore**, **Concert hall** and **Small room**. **Speed & pitch** covers speed, pitch (±12 semitones) and the A-B loop. Sliders apply when you let go.
- **Skip silence** has three levels. **Gentle** only removes long, near-silent pauses, **Normal** removes pauses longer than 0.1 s and **Aggressive** also trims quiet breaths and short gaps. Music speed and per-folder spoken-word speed range from 0.5× to 3×. Pitch applies across the library. DynamicsProcessing provides ten bands on supported devices. Older devices map the curve to their available hardware bands.
- Set crossfade from 0 to 12 seconds. Equal power balances both tracks, DJ keeps each track louder toward its end of the transition, and Linear changes both volumes at a constant rate. Podcast episodes and gapless album transitions skip the overlap. Shuffle keeps its order across a crossfade.
- Open lyrics and tap Share to select up to five lines, then **Create card**. Choose Blurred art, AMOLED dark, Vibrant gradient or Retro vinyl, and whether to show the track, artist and album. **Save to Pictures** stores a 2160 px PNG in Pictures/Echo. **Share PNG** opens the Android share sheet and grants the chosen app temporary access to that image.
- Lyrics with word timings (`<00:12.40>` tags inside a line) fill in word by word as they are sung.
- Tap the pencil on the lyrics screen, or **Add lyrics** on a song without any, to write or fix lyrics. Paste the text, play the song and tap **Stamp line** as each line starts. Tap a line to nudge it by 0.1 s or to stamp again from there, and turn on **Preview** to check. Echo saves a `.lrc` file next to the song when it can write to that folder. Otherwise it writes the lyrics into the file's tags (MP3, FLAC, Ogg and Opus). Word timings inside a line move with it when you nudge or restamp the line.
- Open **Echo Wrapped** using the chart on Home or in the Library sort row. Choose Month, Year or All time and step through periods with the arrows. It shows hours, plays, top tracks and artists, the audio formats you listen to, your current and longest daily streak, and a calendar or heatmap of listening days. The share button makes a 1080×1920 story card. The total counts actual playback time, excluding pauses, buffering and skipped sections. Listening minutes start with version 1.1. Older play counts still contribute to rankings.
- Echo has three home-screen widgets: the **pill player**, a 3×3 **album card** and the **turntable**, whose record spins with the arm on it during playback. All of them have play, pause and skip buttons. Add the **Echo** tile in Quick Settings to play or pause from the shade. With nothing queued it opens Echo.
- **Drive mode** (track options in Now Playing, or **Settings → Drive mode & backup**) is a black screen with large text. Swipe left or right to change tracks, drag up or down for volume, tap to play or pause and double-tap to favorite. The screen stays on until you leave. Turn on **Show the system volume panel** to also see Android's volume slider while you drag.
- Turn on **Shake phone to add 10 minutes** in the sleep timer to extend a running timer without unlocking. Choose the fade duration in the timer sheet.
- **Skip Radar** on Home or in the Library sort row lists songs you skipped in their first ten seconds. Swipe right to keep a song or left to delete the file. Android, or Echo on older versions, asks before anything is deleted.
- To rearrange a local playlist, open it, tap the handle icon at the top and drag the songs. Turn on **Endless queue** in Up next to add similar songs from your library when the last one starts.
- Open the queue below the transport controls. Drag the handle to reorder, swipe a row to remove, or tap a row to play. Long-press tracks or album tiles for Play next and Add to queue.
- Playing an episode queues the remaining unplayed episodes in the same folder in filename order, wrapping to earlier unplayed episodes. Speed is stored by folder. Playback that reaches 95% marks a show episode complete.
- The lyric view uses the matching .lrc file before embedded text. Positive offsets delay highlighting. Tap timed lines to seek. Sidecars continue to override embedded edits. When Echo can't write a song's `.lrc`, tapping −0.5s or +0.5s keeps the offset in Echo and offers **Allow folder**. Granting the folder writes the offset into the file.
- In Library → Playlists, the open-file icon imports M3U/M3U8 playlists in UTF-8, or in Windows-1252 for older `.m3u` files. Importing the same file twice is detected. Unmatched entries are reported. Export through a playlist's options. Relative export uses the local directory of a document selected through Android's external storage provider. Other providers may expose only opaque identifiers, so Echo falls back to absolute paths.
- Long-press an album and choose **Edit album tracks** to select a track. The editor rewrites MP3 ID3v2.3/2.4, FLAC, Ogg Vorbis, Opus and M4A/M4B. M4A edits rewrite only the metadata and check that the audio data is unchanged before replacing the file. Other formats are read-only. **Clean up** fills the fields with a tidied version of the title and artist for review: it removes video tags such as "(Official Video)" or "[HD]", strips " - Topic" and "VEVO" from channel names and splits "Artist - Title". It keeps "(feat. …)", "(Remix)", "(Live)" and similar. **Settings → Local library → Clean up YTDLnis tags** does the same for the whole library, with one Android permission prompt for all selected files. Extended or unsynchronized ID3 tags and unusual multiplexed or chained Ogg layouts can be refused. New cover art is cropped to a centered square and saved as a JPEG of up to 1200 px. Editing needs free space for the original and a working copy. Keep independent backups. Android document providers cannot guarantee atomic writes across crashes or power loss.

## Backup and restore

**Settings → Drive mode & backup → Back up** writes a JSON file with your playlists, play history, listening time, episode positions, hot cues, lyric offsets, favorites, play counts and every setting, including the equalizer. It also saves folder rules and the play queue. **Restore** merges a file into the current library. It matches songs by their ID and then by file path, and skips anything already there, so restoring the same file twice changes nothing. Songs that are missing from this library are counted as skipped. The app icon is not restored, because it depends on this phone. **Only include selected folders** comes back only if an included folder can still be read, so the library never ends up empty; grant restored folders again under **Settings → Local library** when Echo asks. The queue is restored only when nothing is queued. Measured tempo is not included.

## Design references

Echo adapts these interaction ideas to a local library. The app builds queues on the phone and uses local tags and artwork.

| Project reviewed | Adaptation in Echo |
| --- | --- |
| [Metrolist](https://github.com/MetrolistGroup/Metrolist) | Independent artwork, background and mini-player choices |
| [SimpMusic](https://github.com/maxrave-dev/SimpMusic) | Animated lyric presentation, title scrolling and a mix builder |
| [Namida](https://github.com/namidaco/namida) | Searchable settings, artwork gestures and playback fade-in |
| [Auxio](https://github.com/OxygenCobalt/Auxio) | Local genre browsing and links between songs, albums and artists |

## Code map

- `data/local` contains the Room schema, folder scanner, binary tag codecs, settings and Coil artwork fetcher.
- `data/repository` provides library flows, tag transactions, playlist I/O and the playback interface.
- `domain/usecase` handles browsing, search, lyrics, library mutations and queue selection.
- `data/remote` contains the HTTPS Subsonic client, Android Keystore account storage and WorkManager downloads. `playback/ServerSource.kt` resolves opaque track IDs to verified local files or streaming requests.
- `playback` owns the Media3 library service, Android Auto callbacks, audio effects, crossfading, transport state, shake detection, skip logging and the Quick Settings tile.
- `viewmodel`, `ui` and `widget` contain the activity state, Material 3 screens and Glance widgets. `ui/icons` holds Echo's own icon set.
- `AGENTS.md` and `CLAUDE.md` give coding agents the build commands, conventions and rules for this repository.

## Verification

Run `scripts/verify-tags.sh` with FFmpeg and FFprobe installed for generated audio fixtures and decoded SHA-256 comparisons. It exercises MP3, Vorbis, Opus, FLAC and M4A edits (faststart, moov-last and ALAC) as well as WAV format parsing. The regular unit test task includes Robolectric Android 15 tests. The first run downloads the instrumented Android platform from Maven Central.

Before a release, check the following on target devices.

- Update from 1.7 with playlists, history and offsets present. Sign in to Navidrome over HTTPS, reboot, verify the saved login, seek in a stream, fetch lyrics and sign out.
- Save an album and a playlist with repeated tracks, interrupt the network, retry, switch to airplane mode and restart Echo. Verify playback and removal on the device, then confirm the server originals remain intact.
- Compare album, artist and playlist images with the server. Scroll past the first 100 albums in both layouts. Edit a temporary playlist, including repeated songs, then check the new order from a second client.
- Check the 16 kHz slider and lyric timestamps with gesture and three-button navigation. Profile frame times during a cover change and while dragging the mini-player.
- Deny and grant library permission, connect removable storage, select nested folder rules, change a sidecar, edit a backed-up track and validate it with a second player.
- Listen across adjacent album tracks and unrelated tracks, change audio routes during overlap, try EQ with the device's supported effects, and check media volume and sleep fade behavior.
- Pause an episode and restart the app. Check the saved time, speed, completion, queue order and lock-screen controls.
- Verify wired and Bluetooth clicks, noisy route disconnection, foreground notifications, widget updates after process death and Android Auto through a car or Desktop Head Unit.
- Verify scrolling, gestures, large fonts, OLED mode and accessibility on small and large displays.

## Decoder license

The binary includes Jellyfin's **org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1** fallback for devices without suitable platform decoders, including ALAC. Its Maven publication specifies GNU GPL version 3. See [the upstream project](https://github.com/jellyfin/jellyfin-androidx-media) and [the included license](app/src/main/assets/GPL-3.txt). Distribution of a combined application may require GPL-compatible licensing, notices and provision of the complete corresponding source, including the decoder. Review these obligations before publishing. The project does not include release signing credentials.
