@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.echo.ui

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import dev.echo.data.local.*
import dev.echo.data.repository.BackupFormat
import dev.echo.domain.usecase.*
import dev.echo.playback.*
import kotlin.math.*
import kotlinx.coroutines.*
import org.json.*

val LocalTarget = compositionLocalOf { "" }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.target(label: String): Modifier {
    if (LocalTarget.current != label) return this
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(label) {
        delay(320)
        requester.bringIntoView()
    }
    return bringIntoViewRequester(requester)
        .background(Accent.copy(.12f), RoundedCornerShape(14.dp))
}

private val themeKeys =
    setOf(
            Keys.theme,
            Keys.dynamic,
            Keys.accent,
            Keys.background,
            Keys.coverShape,
            Keys.style,
            Keys.blur,
            Keys.mini,
            Keys.letterbox,
            Keys.party,
            Keys.breathe,
            Keys.reduceMotion,
            Keys.lyricFont,
            Keys.translations,
            Keys.lyricAlign,
            Keys.cardTheme,
        )
        .map { it.name }
        .toSet()

@Composable
fun StoragePanel() {
    val vm = VM.current
    val context = LocalContext.current
    val p = Pref.current
    var sizes by remember { mutableStateOf<List<Long>?>(null) }
    fun refresh(which: String = "") {
        vm.run { sizes = vm.storage(which) }
    }
    LaunchedEffect(Unit) { refresh() }
    Section("Storage on device")
    listOf("Artwork cache", "Waveform peaks", "Database including peaks").forEachIndexed { i, title
        ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title)
                Label(sizes?.get(i)?.let { Formatter.formatFileSize(context, it) } ?: "Measuring…")
            }
            if (i < 2) TextButton({ refresh(if (i == 0) "art" else "peaks") }) { Text("Clear") }
        }
    }
    Label("Cache files rebuild as needed. Clearing them preserves playlists and history.")
    DownloadSpace()
    Section("Settings & theme")
    var themeOnly by remember { mutableStateOf(false) }
    val export =
        rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
            if (uri != null)
                vm.run {
                    withContext(Dispatchers.IO) {
                        val rows = BackupFormat.preferences(p)
                        val safe = JSONArray()
                        for (i in 0 until rows.length()) {
                            val row = rows.getJSONObject(i)
                            val key = row.getString("key")
                            if ((!themeOnly || key in themeKeys) && portableType(key) != null)
                                safe.put(row)
                        }
                        val data =
                            JSONObject()
                                .put("format", if (themeOnly) "echo-theme" else "echo-settings")
                                .put("preferences", safe)
                        context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use {
                            it.write(data.toString(2))
                        }
                    }
                    vm.messages.emit("Preset exported")
                }
        }
    val picker =
        rememberLauncherForActivityResult(OpenDocument()) { uri ->
            if (uri != null)
                vm.run {
                    val rows =
                        withContext(Dispatchers.IO) {
                            val raw =
                                context.contentResolver
                                    .openInputStream(uri)!!
                                    .bufferedReader()
                                    .use { reader ->
                                        val buf = CharArray(8192)
                                        val text = StringBuilder()
                                        while (true) {
                                            val n = reader.read(buf)
                                            if (n < 0) break
                                            text.append(buf, 0, n)
                                            require(text.length <= 2097152) { "Preset too large" }
                                        }
                                        JSONObject(text.toString())
                                    }
                            val format = raw.getString("format")
                            require(format == "echo-settings" || format == "echo-theme") {
                                "Choose an Echo preset"
                            }
                            val data = raw.getJSONArray("preferences")
                            for (i in 0 until data.length()) {
                                val row = data.getJSONObject(i)
                                val key = row.getString("key")
                                require(
                                    (format != "echo-theme" || key in themeKeys) &&
                                        portableType(key) == row.getString("type")
                                ) {
                                    "Invalid setting · $key"
                                }
                                if (key == Keys.peq.name) Apo.read(row.getString("value"))
                                if (key == Keys.lyricFont.name)
                                    require(row.getInt("value") in 20..42)
                            }
                            data
                        }
                    vm.update { BackupFormat.apply(rows, it) }.join()
                    vm.messages.emit("Preset imported")
                }
        }
    Button({
        themeOnly = false
        export.launch("Echo-settings.json")
    }) {
        Text("Export settings")
    }
    OutlinedButton({
        themeOnly = true
        export.launch("Echo-theme.json")
    }) {
        Text("Export theme")
    }
    OutlinedButton({
        picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
    }) {
        Text("Import settings or theme")
    }
    Label("For playlists, listening history and lyric offsets, use Drive mode & backup.")
}

internal val targets =
    mapOf(
        "Local library" to
            listOf(
                "Scan automatically",
                "Only include selected folders",
                "Detect podcasts by folder or length",
                "Tags",
            ),
        "Appearance" to
            listOf(
                "Color mode",
                "Dynamic artwork colors",
                "Accent",
                "Artwork",
                "Blurred letterbox for wide artwork",
                "App icon",
                "Motion",
                "Reduce motion",
            ),
        "Player" to
            listOf(
                "Now Playing layout",
                "Mini-player party mode",
                "Pulse cover to audio",
                "Cover shape",
                "Background",
                "Mini-player",
                "Artwork gestures",
                "Double tap edges to skip 10 seconds",
                "Swipe to change tracks",
                "Haptic feedback",
                "Track information",
                "Scroll long titles",
                "Audio quality badge",
                "Up next card",
            ),
        "Lyrics" to
            listOf(
                "Text",
                "Font size",
                "Show translations",
                "Dim inactive lines",
                "Keep screen awake during lyrics",
            ),
        "Home & library" to
            listOf(
                "Open Echo on",
                "Home sections",
                "Bottom tabs",
                "Track lists",
                "Compact rows",
                "Artist & genre separators",
                "Extract feat. and ft. artists",
                "Search play mode",
                "Swipe right",
                "Swipe left",
            ),
        "Playback" to
            listOf(
                "Audio",
                "Equalizer",
                "Parametric EQ",
                "Live spectrum",
                "ReplayGain",
                "Preamp · dB",
                "Gapless albums",
                "Skip silence",
                "Playback fade-in",
                "Crossfade · seconds",
            ),
        "Podcasts" to
            listOf(
                "Episodes",
                "Hide completed episodes",
                "Rewind · seconds",
                "Forward · seconds",
                "Resume rewind · seconds",
            ),
        "Drive mode & backup" to listOf("Drive mode", "Backup"),
        "Audio output" to
            listOf(
                "Audio output",
                "Per-device profiles",
                "Stereo",
                "Balance",
                "Headphone crossfeed",
                "Mono audio",
                "Peak limiter",
                "Prefer Hi-Res float output",
                "Headset rules",
                "Play on headset connection",
                "Pause at zero volume",
                "Ignore brief podcast ducks",
            ),
        "Cache & storage" to
            listOf(
                "Storage on device",
                "Settings & theme",
                "Offline music",
                "Unmetered downloads only",
            ),
    )

private fun portableType(key: String): String? =
    when (key) {
        "artistSplit",
        "genreSplit",
        "searchPlay",
        "swipeLeft",
        "swipeRight",
        "homeOrder",
        "navOrder",
        "peq",
        "playerBackground",
        "coverShape",
        "miniStyle",
        "doubleTap",
        "holdCover",
        "lyricAlign",
        "startTab",
        "userEq",
        "fxPreset",
        "silenceLevel",
        "cardTheme",
        "theme",
        "playerStyle",
        "fadeCurve",
        "accent",
        "gain",
        "eq",
        "bands",
        "sort" -> "string"
        "dynamicArtwork",
        "wifiOnly",
        "extractFeat",
        "party",
        "breathe",
        "spectrum",
        "parametric",
        "mono",
        "limiter",
        "connectPlay",
        "zeroPause",
        "duckGrace",
        "perDevice",
        "hiRes",
        "skipSwipe",
        "haptic",
        "reduceMotion",
        "scrollTitles",
        "keepAwake",
        "showQuality",
        "lyricTranslations",
        "dimLyrics",
        "showNext",
        "dense",
        "letterbox",
        "edgeSeek",
        "leveler",
        "shakeExtend",
        "cardFooter",
        "blur",
        "oled",
        "gapless",
        "silence",
        "hidePlayed",
        "classify",
        "autoScan",
        "grid" -> "boolean"
        "sleepFade",
        "balance",
        "crossfeed",
        "lyricFont",
        "fadeInMs",
        "resumeBack",
        "bassBoost",
        "virtualizer",
        "loudnessMb",
        "reverbMix",
        "reverbRoom",
        "reverbDecay",
        "musicSpeed",
        "semitones",
        "crossfade",
        "back",
        "forward" -> "int"
        "preamp" -> "float"
        "hiddenHome",
        "dailyFolders",
        "dailyMoods" -> "strings"
        else -> if (key.startsWith("speed:")) "int" else null
    }
