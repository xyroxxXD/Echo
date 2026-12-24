# Echo: notes for coding agents

Echo is an offline-first Android music and podcast player. It plays local files without an
account. The one network feature is the optional connection to the user's own Navidrome server
(`data/remote/`).

## Build and check

```sh
./gradlew assembleDebug          # APK at app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # JVM + Robolectric tests (app/src/test)
./gradlew lintDebug              # must report 0 errors
scripts/verify-tags.sh           # tag-writing round trip, needs ffmpeg
```

Requirements: JDK 17 and the Android SDK (compileSdk 35, minSdk 26). Gradle 8.10.2 runs through the wrapper.

Run all three Gradle tasks before calling a change done. Lint baseline: 0 errors and 21
warnings, most of them "newer dependency available". Don't add new warnings.

## Stack

Kotlin 2.0, Jetpack Compose with Material 3, Hilt, Room, DataStore Preferences, Media3
(ExoPlayer and MediaSession) with the Jellyfin FFmpeg decoder, Coil 2, and Glance widgets.

## Layout (`app/src/main/java/dev/echo`)

- `MainActivity.kt`, `Echo.kt`: the single activity and the Hilt application class.
- `data/local/`:
  - `Database.kt`: Room entities, `LibraryDao` and `EchoDb`.
  - `Preferences.kt`: every DataStore key, in `Keys`.
  - `Scanner.kt`: MediaStore and SAF library scan.
  - `Headers.kt`, `Lossless.kt`, `TagWriter.kt`: hand-written tag readers and writers.
  - `Waveform.kt`: decoded amplitude peaks.
  - `Chapters.kt`: ID3 CHAP, MP4 `chpl` and Vorbis `CHAPTERnnn`.
  - `Mp4Tags.kt`: M4A/M4B `ilst` writer; streams `mdat` and fixes `stco`/`co64` offsets.
  - `Moves.kt`: matches moved or renamed files, so they keep their history.
  - `Tempo.kt`, `Analyzer.kt`: tempo and loudness measurement behind the Smart mixes.
- `data/repository/`: `LibraryRepository` (catalog flow, DAO access, folder watcher),
  `TagRepository`, `PlaylistFiles` (.m3u import and export), `LyricsFiles` (.lrc write-back),
  `Backup` (JSON backup and merging restore), and the `PlaybackRepository` interface.
- `domain/usecase/`: thin use cases (`Library`, `Listen`, `EditTags`, `LyricsParser`), plus
  pure logic for `SmartMixes`, `Stats` and `TagCleaner`.
- `playback/`:
  - `PlaybackService.kt`: owns the ExoPlayer, sleep timer, A-B loop and shake.
  - `Transport.kt`: `Playback`, the bridge from the UI to the service, plus `Now`, the UI state.
  - `Effects.kt`: EQ presets, `FxConfig` and the per-session effect rack.
  - `Crossfade.kt`: crossfade between two players. `ShuffleCarry.kt` carries the shuffle order
    over to the incoming player.
  - `Plays.kt`, `Recovery.kt`: when a song counts as played, and what happens when one fails.
  - `Shake.kt`, `Skips.kt`, `EchoTile.kt`: shake detection, early-skip rule, Quick Settings tile.
- `viewmodel/MainViewModel.kt`: the one ViewModel. UI reads it through `VM.current`.
- `ui/`: Compose screens. The composition locals used everywhere are `VM`, `Nav`, `Pref`,
  `DB` and `Active` (the current track). `Settings.kt` holds the shared controls
  (`Toggle`, `Adjust`, `Section`); `App.kt` holds `Title`, `Label` and `Chips`.
- `ui/PlayerSheet.kt`: the drag-to-open player sheet (`SheetPhysics` decides fling or snap).
- `ui/Motion.kt`: shared animations (page entrances, `MorphIcon`, `TrackChange`, `glide`). Gate
  every new one on `Pref.current.motionEnabled()`. `ui/Reorder.kt` is drag to reorder.
- `ui/icons/`: Echo's own icons, as extension properties named like the Material icons they
  replace. Import each one by name (`import dev.echo.ui.icons.Share`): an explicit import wins
  over the Material wildcard imports, so `Icons.Rounded.Share` draws Echo's icon. `IconsTest`
  checks the set.
- `ui/Glow.kt`: the glow on Home and the per-collection backdrop color (`shelfTint`).
  `ui/ArtistPage.kt`, `ui/FastScroll.kt`, `ui/LyricsCard.kt` and `ui/ServerDiscover.kt` hold one
  feature each. Open a collection from inside another with `nav.push`, so Back returns to it.
- `domain/usecase/SmartLists.kt` and `ui/SmartListEditor.kt`: the user's smart playlists. Their
  rules are JSON in `Keys.smartLists`, so backups include them without a Room change.
- `widget/`: Glance widgets. Read playback state inside `provideContent` with
  `rememberWidgetData`, so a running widget session updates. `Turntable.kt` builds the
  spinning record as RemoteViews.
- `res/`: launcher icons are `activity-alias` entries in the manifest (see `ui/AppIcons.kt`).

## Conventions

- Format like the existing code: 4-space indent, about 100 columns, trailing commas in
  multi-line argument lists. Follow the style of the file you're editing.
- Settings live in DataStore. Add a key to `Keys`; don't add another preferences file.
  Read a key with `Pref.current[Keys.x]` in the UI and write it with `vm.set(key, value)`.
- Effect settings rebuild the audio effect rack, so sliders write once, on release
  (`onValueChangeFinished`). `FxSlider` in `ui/AudioFx.kt` does this.
- Room changes: bump `version`, add an `AutoMigration`, and commit the generated
  `app/schemas/.../N.json`. Never edit an older schema file. Extend `MigrationTest` in
  `UpgradeTest.kt`.
- Keep main-thread disk I/O out of composables. Use `Dispatchers.IO` behind a suspend
  function, as `Waveform.load` and `Chapters.load` do.
- Parse file formats in pure functions and test them with tiny ffmpeg-made fixtures in
  `app/src/test/resources`. Check expected values against `ffprobe`.
- `minSdk` is 26. Guard newer APIs with `Build.VERSION.SDK_INT` checks (e.g.
  `DynamicsProcessing` needs 28; `Modifier.blur` does nothing below 31).
- UI tests in `AndroidTest.kt` find nodes by content description. Rename an icon's
  description and the test must change with it.

## Do not

- Do not change `applicationId` (`dev.echo`) or the signing setup. The maintainer's debug key
  signs the release APK, and updates must install over existing installs.
- Do not commit an `Echo-debug.apk` built on your machine. Only the maintainer rebuilds and
  signs it.
- Do not contact any host except the Navidrome server the user entered. Do not add analytics or
  accounts.
