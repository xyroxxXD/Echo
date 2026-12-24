@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)

package dev.echo.ui

import android.app.RecoverableSecurityException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.*
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.local.*
import dev.echo.domain.usecase.*
import dev.echo.playback.*
import dev.echo.ui.icons.Add
import dev.echo.ui.icons.Close
import dev.echo.ui.icons.CreateNewFolder
import dev.echo.ui.icons.Remove
import dev.echo.ui.icons.Sync
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

@Composable
fun AccessButton() {
    val context = LocalContext.current
    val vm = VM.current
    var granted by remember { mutableStateOf(context.canRead()) }
    val request =
        rememberLauncherForActivityResult(RequestPermission()) {
            granted = it
            if (it) vm.refresh()
            else vm.messages.tryEmit("Choose a folder to grant access to specific files.")
        }
    OutlinedButton(onClick = { if (granted) vm.refresh() else request.launch(readPermission) }) {
        Icon(Icons.Rounded.Sync, null)
        Text(if (granted) " Rescan library" else " Allow device audio")
    }
}

@Composable
fun Toggle(label: String, key: Preferences.Key<Boolean>, default: Boolean = false) {
    val vm = VM.current
    val value = Pref.current[key] ?: default
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth()
            .target(label)
            .pressMotion(source, .983f)
            .toggleable(
                value = value,
                interactionSource = source,
                indication = LocalIndication.current,
                role = Role.Switch,
            ) {
                vm.set(key, it)
            }
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = null)
    }
}

@Composable
fun Adjust(label: String, value: Int, range: IntRange, step: Int = 1, change: (Int) -> Unit) {
    Row(Modifier.target(label), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Btn(Icons.Rounded.Remove, "Decrease") { change((value - step).coerceIn(range)) }
        Text("$value", fontWeight = FontWeight.Bold, color = Accent)
        Btn(Icons.Rounded.Add, "Increase") { change((value + step).coerceIn(range)) }
    }
}

/**
 * Keeps access to a folder picked with OpenDocumentTree across restarts: read-write when the
 * provider allows it, otherwise read-only. Returns false, with a message, when it gives neither.
 */
fun takeFolder(
    context: android.content.Context,
    vm: dev.echo.viewmodel.MainViewModel,
    uri: Uri,
): Boolean {
    val cr = context.contentResolver
    return runCatching {
            cr.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        .recoverCatching {
            cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        .onFailure { vm.messages.tryEmit("This provider did not grant persistent access.") }
        .isSuccess
}

@Composable
fun Section(title: String) {
    Title(title, Modifier.target(title).padding(top = 22.dp, bottom = 12.dp), 21)
}

@Composable
fun SettingsScreen() {
    val nav = Nav.current
    val vm = VM.current
    val prefs = Pref.current
    val rules by vm.rules.collectAsStateWithLifecycle()
    val status by vm.scan.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var accent by remember { mutableStateOf(prefs[Keys.accent].orEmpty()) }
    val picker =
        rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
            if (uri != null && takeFolder(context, vm, uri)) vm.tree(uri, Mode.AUTO)
        }
    var page by remember { mutableStateOf(if (nav.setupLibrary) "Local library" else "") }
    var target by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    fun back() {
        if (page.isNotBlank() && !nav.setupLibrary) page = ""
        else {
            nav.settings = false
            nav.setupLibrary = false
        }
    }
    BackHandler { back() }
    var cleaner by remember { mutableStateOf(false) }
    if (cleaner) {
        CleanerScreen { cleaner = false }
        return
    }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()
    ) {
        Top(page.ifBlank { "Settings" }, ::back)
        val indexScroll = rememberScrollState()
        CompositionLocalProvider(LocalTarget provides target) {
            AnimatedContent(
                page,
                transitionSpec = {
                    val sign = if (targetState.isEmpty()) -1 else 1
                    if (!prefs.motionEnabled())
                        EnterTransition.None togetherWith ExitTransition.None
                    else
                        (fadeIn(tween(190)) + slideInHorizontally { sign * it / 6 }) togetherWith
                            (fadeOut(tween(130)) + slideOutHorizontally { -sign * it / 8 })
                },
                label = "Settings page",
            ) { section ->
                Column(
                    Modifier.fillMaxSize()
                        .verticalScroll(if (section == "") indexScroll else rememberScrollState())
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 42.dp)
                ) {
                    when (section) {
                        "" ->
                            SettingsIndex(query, { query = it }) {
                                focus.clearFocus()
                                page = it.substringBefore("|")
                                target = it.substringAfter("|", "")
                                if (
                                    target in
                                        listOf(
                                            "Equalizer",
                                            "Parametric EQ",
                                            "Live spectrum",
                                            "ReplayGain",
                                            "Preamp · dB",
                                        )
                                )
                                    nav.sheet = "Equalizer"
                            }
                        "Navidrome" -> ServerSettings()
                        "Local library" -> {

                            Text(
                                "${trackCount(DB.current.tracks.size)} on this device",
                                color = Dim,
                            )
                            AccessButton()
                            if (status.busy)
                                Text("Scanning · ${status.count} files", color = Accent)
                            status.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            Toggle("Scan automatically", Keys.automatic, true)
                            Toggle("Only include selected folders", Keys.whitelist)
                            Toggle("Detect podcasts by folder or length", Keys.classify, true)
                            Text(
                                "Auto detects podcast and audiobook folders or audio over 20 minutes. A more specific folder rule takes priority.",
                                color = Dim,
                                fontSize = 13.sp,
                            )
                            Button(onClick = { picker.launch(null) }) {
                                Icon(Icons.Rounded.CreateNewFolder, null)
                                Text(" Add folder")
                            }
                            rules.forEach { rule ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(rule.path, Modifier.weight(1f), fontSize = 14.sp)
                                    Btn(Icons.Rounded.Close, "Remove folder rule") {
                                        vm.rule(rule, true)
                                    }
                                }
                                val options =
                                    mapOf(
                                        "Auto" to Mode.AUTO,
                                        "Music" to Mode.MUSIC,
                                        "Podcasts / Audiobooks" to Mode.PODCAST,
                                        "Exclude" to Mode.EXCLUDE,
                                    )
                                Chips(
                                    options.keys.toList(),
                                    options.keys.first { options[it] == rule.mode },
                                ) {
                                    vm.rule(rule.copy(mode = options.getValue(it)))
                                }
                            }
                            Section("Tags")
                            OutlinedButton(onClick = { cleaner = true }) {
                                Text("Clean up YTDLnis tags")
                            }
                        }
                        "Appearance" -> {
                            Section("Color mode")

                            Choices(listOf("System", "Light", "Dark", "AMOLED"), prefs.baseMode()) {
                                vm.set(Keys.dynamic, prefs.dynamicArtwork())
                                vm.set(Keys.theme, it)
                            }
                            Toggle("Dynamic artwork colors", Keys.dynamic, prefs.dynamicArtwork())
                            Text(
                                "Tint backgrounds and controls from the playing cover. A fixed accent takes priority for controls.",
                                color = Dim,
                            )
                            Row(
                                Modifier.fillMaxWidth()
                                    .padding(top = 14.dp)
                                    .clip(CardShape)
                                    .background(Tint.current)
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Art(Active.current, Modifier.size(52.dp))
                                Names(
                                    Active.current?.title ?: "Theme preview",
                                    prefs.baseMode() + " · " + prefs.playerStyle(),
                                    Modifier.weight(1f).padding(horizontal = 10.dp),
                                )
                                Icon(
                                    Icons.Rounded.PlayArrow,
                                    null,
                                    Modifier.size(36.dp)
                                        .background(Accent, CircleShape)
                                        .padding(6.dp),
                                    tint = OnAccent,
                                )
                            }
                            Section("Accent")
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                listOf(
                                        "B4F59D" to "Mint",
                                        "7DCFFF" to "Sky",
                                        "C4A7FF" to "Iris",
                                        "FF99B5" to "Rose",
                                        "FFBE75" to "Apricot",
                                    )
                                    .forEach { (hex, name) ->
                                        IconButton({
                                            accent = hex
                                            vm.set(Keys.accent, hex)
                                        }) {
                                            Box(
                                                Modifier.size(35.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        Color(
                                                            android.graphics.Color.parseColor(
                                                                "#" + hex
                                                            )
                                                        )
                                                    )
                                                    .semantics { contentDescription = name },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (prefs[Keys.accent] == hex)
                                                    Icon(
                                                        Icons.Rounded.Check,
                                                        null,
                                                        tint = Color.Black,
                                                    )
                                            }
                                        }
                                    }
                            }
                            OutlinedTextField(
                                accent,
                                {
                                    accent =
                                        it.filter { c ->
                                                c.isDigit() || c.uppercaseChar() in 'A'..'F'
                                            }
                                            .take(6)
                                },
                                Modifier.fillMaxWidth(),
                                prefix = { Text("#") },
                                singleLine = true,
                                label = { Text("Fixed accent · RRGGBB") },
                            )
                            Row {
                                TextButton(
                                    enabled = accent.matches(Regex("[0-9A-Fa-f]{6}")),
                                    onClick = { vm.set(Keys.accent, accent) },
                                ) {
                                    Text("Use custom color")
                                }
                                TextButton(
                                    onClick = {
                                        vm.set(Keys.dynamic, true)
                                        accent = ""
                                        vm.set(Keys.accent, "")
                                    }
                                ) {
                                    Text("Follow artwork")
                                }
                            }

                            Section("Artwork")
                            Toggle("Blurred letterbox for wide artwork", Keys.letterbox)
                            Text(
                                "Shows wide covers, such as video thumbnails, in full over a blurred fill instead of cropping them to a square.",
                                color = Dim,
                                fontSize = 14.sp,
                            )

                            Section("App icon")
                            AppIconPicker()

                            Section("Motion")
                            Toggle("Reduce motion", Keys.reduceMotion)
                            Text(
                                "Limits animated backgrounds, transitions, scrolling titles and record rotation.",
                                color = Dim,
                                fontSize = 14.sp,
                            )
                        }
                        "Player" -> {
                            Section("Now Playing layout")
                            Choices(
                                listOf(
                                    "Expressive",
                                    "Liquid Glass",
                                    "SoundCloud",
                                    "Turntable",
                                    "Classic",
                                ),
                                prefs.playerStyle(),
                            ) {
                                vm.set(Keys.style, it)
                            }

                            Text(
                                when (prefs.playerStyle()) {
                                    "Expressive" -> "Rounded cover · animated wave"
                                    "Liquid Glass" -> "Always blurred · translucent controls"
                                    "SoundCloud" -> "Audio waveform · drag to seek"
                                    "Turntable" -> "Spinning record · tonearm lifts when paused"
                                    else -> "Classic Material 3 · straight seek bar"
                                },
                                Modifier.padding(top = 6.dp, bottom = 16.dp),
                                fontSize = 14.sp,
                                color = Dim,
                            )

                            PlayerPreferences()
                        }
                        "Home & library" -> HomeSettings()
                        "Audio output" -> OutputPanel()
                        "Cache & storage" -> StoragePanel()
                        "Drive mode & backup" -> DriveAndBackupSettings()
                        "Lyrics" -> LyricPreferences()
                        "Playback" -> {
                            Section("Audio")
                            Toggle("Gapless albums", Keys.gapless, true)
                            FadeSettings()
                            Toggle("Endless queue", Keys.endless)
                            Text(
                                "When the last song starts, Echo adds similar songs from your library.",
                                color = Dim,
                                fontSize = 13.sp,
                            )
                            Toggle("Skip silence", Keys.silence)
                            OutlinedButton(onClick = { nav.sheet = "Equalizer" }) {
                                Text("Equalizer & ReplayGain")
                            }

                            Section("Playback fade-in")
                            Choices(
                                listOf("Off", "250 ms", "500 ms", "1000 ms"),
                                (prefs[Keys.fadeIn] ?: 0).let { if (it == 0) "Off" else "$it ms" },
                            ) {
                                vm.set(Keys.fadeIn, it.substringBefore(" ").toIntOrNull() ?: 0)
                            }
                        }
                        "Podcasts" -> {
                            Section("Episodes")
                            Toggle("Hide completed episodes", Keys.hide)
                            Adjust("Rewind · seconds", prefs[Keys.back] ?: 15, 5..120, 5) {
                                vm.set(Keys.back, it)
                            }
                            Adjust("Forward · seconds", prefs[Keys.forward] ?: 30, 5..120, 5) {
                                vm.set(Keys.forward, it)
                            }
                            Adjust(
                                "Resume rewind · seconds",
                                prefs[Keys.resumeBack] ?: 0,
                                0..30,
                                5,
                            ) {
                                vm.set(Keys.resumeBack, it)
                            }
                            Text(
                                "Rewinds slightly when reopening a saved episode.",
                                color = Dim,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EqualizerSheet() {
    val vm = VM.current
    val p = Pref.current
    val levels = p.levels()
    val mine = p.userPresets()
    val selected = p[Keys.preset] ?: "Flat"
    var naming by remember { mutableStateOf(false) }
    if (p[Keys.parametric] != true)
        Chips(presets.keys.toList() + mine.keys.sorted() + "Custom", selected, compact = true) {
            vm.set(Keys.preset, it)
        }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Toggle("Live spectrum", Keys.spectrum)
        if (p[Keys.spectrum] == true) ReactiveSpectrum()
        Toggle("Parametric EQ", Keys.parametric)
        if (p[Keys.parametric] == true) ParametricPanel() else GraphicPanel(levels)
        if (p[Keys.parametric] != true)
            Row {
                if (selected == "Custom")
                    TextButton(onClick = { naming = true }) { Text("Save as preset") }
                if (selected in mine)
                    TextButton(
                        onClick = {
                            vm.set(Keys.bands, levels.joinToString(","))
                            vm.set(Keys.userEq, p.withUserPreset(selected, null))
                            vm.set(Keys.preset, "Custom")
                        }
                    ) {
                        Text("Delete “$selected”")
                    }
            }
        Adjust("Preamp · dB", p[Keys.preamp]?.toInt() ?: 0, -12..12) {
            vm.set(Keys.preamp, it.toFloat())
        }
        Section("ReplayGain")
        Chips(listOf("Off", "Track", "Album"), p[Keys.gain] ?: "Off") { vm.set(Keys.gain, it) }
        Spacer(Modifier.height(24.dp))
    }
    if (naming) {
        var name by remember { mutableStateOf("") }
        val clean = name.trim()
        val taken = clean in presets || clean == "Custom"
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Save preset") },
            text = {
                OutlinedTextField(
                    name,
                    { name = it.take(24) },
                    label = { Text("Preset name") },
                    singleLine = true,
                    isError = taken,
                    supportingText = { if (taken) Text("That name is a built-in preset") },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = clean.isNotEmpty() && !taken,
                    onClick = {
                        vm.set(Keys.userEq, p.withUserPreset(clean, levels))
                        vm.set(Keys.preset, clean)
                        naming = false
                    },
                ) {
                    Text("Save")
                }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun TagScreen(t: Track) {
    val vm = VM.current
    val nav = Nav.current
    var original by remember(t.id) { mutableStateOf<Map<String, String>?>(null) }
    var values by remember(t.id) { mutableStateOf(mapOf<String, String>()) }
    var busy by remember { mutableStateOf(false) }
    var art by remember { mutableStateOf<Cover?>(null) }
    var error by remember { mutableStateOf("") }
    val context = LocalContext.current
    val uri = Uri.parse(t.uri)
    val choose =
        rememberLauncherForActivityResult(GetContent()) { picked ->
            if (picked != null)
                vm.run {
                    try {
                        art = vm.tags.cover(picked)
                    } catch (e: Exception) {
                        error = e.message ?: "Invalid image"
                    }
                }
        }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(art) {
        val jpeg = art?.jpeg
        preview =
            if (jpeg == null) null
            else
                withContext(Dispatchers.Default) {
                    android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                        ?.asImageBitmap()
                }
    }
    LaunchedEffect(t.id) {
        runCatching { vm.tags.read(t) }
            .onSuccess {
                original = it
                values = it
            }
            .onFailure { error = it.message ?: "Cannot read file" }
    }
    var consent by remember { mutableStateOf<android.content.IntentSender?>(null) }
    fun write() {
        busy = true
        error = ""
        vm.run {
            try {
                vm.tags.save(t, original.orEmpty(), values, art)
                nav.editor = null
                vm.messages.tryEmit("Tags saved")
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException)
                    consent = e.userAction.actionIntent.intentSender
                else error = e.message ?: "Unable to write file"
            } finally {
                busy = false
            }
        }
    }
    val request =
        rememberLauncherForActivityResult(StartIntentSenderForResult()) {
            if (it.resultCode == android.app.Activity.RESULT_OK) write()
            else error = "Write access declined"
        }
    val legacy =
        rememberLauncherForActivityResult(RequestPermission()) {
            if (it) write() else error = "Write access declined"
        }
    LaunchedEffect(consent) {
        consent?.let {
            request.launch(IntentSenderRequest.Builder(it).build())
            consent = null
        }
    }
    BackHandler { if (!busy) nav.editor = null }
    val supported = writable(t.path)
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()
    ) {
        Top("Edit tags", { if (!busy) nav.editor = null }) {
            TextButton(
                enabled =
                    supported && !busy && original != null && (values != original || art != null),
                onClick = {
                    when {
                        uri.authority != "media" -> write()
                        Build.VERSION.SDK_INT >= 30 ->
                            consent =
                                MediaStore.createWriteRequest(context.contentResolver, listOf(uri))
                                    .intentSender
                        Build.VERSION.SDK_INT <= 28 ->
                            legacy.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        else -> write()
                    }
                },
            ) {
                Text(if (busy) "Saving…" else "Save")
            }
        }
        if (error.isNotBlank())
            Text(error, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val image = preview
            if (image == null) Art(t, Modifier.size(144.dp))
            else Image(image, "New artwork", Modifier.size(144.dp))
            if (supported)
                Row {
                    TextButton(enabled = !busy, onClick = { choose.launch("image/*") }) {
                        Text("Replace cover art")
                    }
                    TextButton(
                        enabled = original != null && !busy,
                        onClick = {
                            val changes =
                                EditTags.cleanup(
                                    values["TITLE"].orEmpty(),
                                    values["ARTIST"].orEmpty(),
                                )
                            if (changes.isEmpty()) vm.messages.tryEmit("Nothing to clean up")
                            values = values + changes
                        },
                    ) {
                        Text("Clean up")
                    }
                }
            else
                Text(
                    "This format is read-only. Tag writing supports MP3, FLAC, Vorbis, Opus " +
                        "and M4A."
                )
            if (art != null)
                Text(
                    "Cover art is cropped to a square, up to 1200 px.",
                    color = Dim,
                    fontSize = 13.sp,
                )
            if (t.sidecar != null)
                Text("The .lrc file takes priority over embedded lyrics.", color = Dim)
            editableFields.forEach { (key, label) ->
                OutlinedTextField(
                    values[key].orEmpty(),
                    { values = values + (key to it) },
                    Modifier.padding(vertical = 5.dp).fillMaxWidth(),
                    label = { Text(label) },
                    enabled = original != null && supported && !busy,
                    singleLine = key != "LYRICS",
                    minLines = if (key == "LYRICS") 5 else 1,
                )
            }
        }
    }
}

@Composable
fun FadeSettings() {
    val prefs = Pref.current
    val vm = VM.current
    Adjust("Crossfade · seconds", prefs[Keys.fade] ?: 0, 0..12) { vm.set(Keys.fade, it) }
    if ((prefs[Keys.fade] ?: 0) > 0) {
        Chips(listOf("Equal power", "DJ", "Linear"), prefs[Keys.curve] ?: "Equal power") {
            vm.set(Keys.curve, it)
        }
        if (prefs[Keys.gapless] != false) Label("Gapless albums skip crossfade")
    }
}

@Composable
fun Choices(options: List<String>, selected: String, set: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { value ->
                    val source = remember {
                        androidx.compose.foundation.interaction.MutableInteractionSource()
                    }
                    Surface(
                        interactionSource = source,
                        selected = value == selected,
                        onClick = { set(value) },
                        modifier = Modifier.weight(1f).pressMotion(source, .95f),
                        shape = CardShape,
                        color = if (value == selected) Accent else Raised,
                        contentColor = if (value == selected) OnAccent else Ink,
                    ) {
                        Text(
                            when (value) {
                                "Artwork" -> "Dynamic artwork"
                                "AMOLED" -> "AMOLED black"
                                "Expressive" -> "Material 3 Expressive"
                                "Liquid Glass" -> "Liquid Glass"
                                "SoundCloud" -> "Waveform scrubber"
                                "Turntable" -> "Vinyl turntable"
                                "Classic" -> "Classic"
                                else -> value
                            },
                            Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
                            textAlign = TextAlign.Center,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                        )
                    }
                }
            }
        }
    }
}
