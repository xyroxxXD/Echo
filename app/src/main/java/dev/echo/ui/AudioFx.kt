package dev.echo.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.local.*
import dev.echo.playback.*
import kotlin.math.roundToInt

private val tabs = listOf("Equalizer", "Effects", "Speed & pitch", "Output")

/** The Now Playing tune button opens this: equalizer, sound effects, and speed in one sheet. */
@Composable
fun AudioFx(initial: String) {
    var tab by rememberSaveable { mutableStateOf(initial.takeIf { it in tabs } ?: tabs[0]) }
    Column(
        Modifier.fillMaxWidth()
            .fillMaxHeight(.92f)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                )
            )
            .padding(bottom = 12.dp)
    ) {
        Chips(tabs, tab, compact = true) { tab = it }
        Spacer(Modifier.height(10.dp))
        key(tab) {
            Column(Modifier.fillMaxWidth().weight(1f).pageEntrance()) {
                when (tab) {
                    "Equalizer" -> EqualizerSheet()
                    "Effects" -> EffectsPanel()
                    "Output" ->
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
                            OutputPanel { tab = "Equalizer" }
                        }
                    else -> SpeedPanel()
                }
            }
        }
    }
}

/** A slider that writes its preference once, on release, because each change rebuilds effects. */
@Composable
fun FxSlider(
    label: String,
    key: Preferences.Key<Int>,
    default: Int,
    range: IntRange,
    steps: Int = 0,
    format: (Int) -> String = { "$it" },
) {
    val vm = VM.current
    val stored = Pref.current[key] ?: default
    var draft by remember(stored) { mutableFloatStateOf(stored.toFloat()) }
    Row(Modifier.target(label), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Label(format(draft.roundToInt()), color = Accent)
    }
    CompactSlider(
        draft,
        { draft = it },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = steps,
        label = label,
        onValueChangeFinished = { vm.set(key, draft.roundToInt()) },
    )
}

@Composable
private fun EffectsPanel() {
    val vm = VM.current
    val p = Pref.current
    val t = Active.current
    val speedKey = if (t?.podcast == true) Keys.speed(t.folder) else Keys.musicSpeed
    Label("FX deck · one tap sets speed, pitch and reverb", Modifier.padding(start = 20.dp))
    Spacer(Modifier.height(8.dp))
    Chips(fxPresets.keys.toList(), p[Keys.fxPreset] ?: "Off") { name ->
        val fx = fxPresets.getValue(name)
        vm.set(Keys.fxPreset, name)
        fx.speed?.let { vm.set(speedKey, it) }
        fx.semitones?.let { vm.set(Keys.pitch, it) }
        vm.set(Keys.reverbMix, fx.reverb.mix)
        vm.set(Keys.reverbRoom, fx.reverb.room)
        vm.set(Keys.reverbDecay, fx.reverb.decay)
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Section("Reverb")
        FxSlider("Wet mix", Keys.reverbMix, 0, 0..100) { if (it == 0) "Off" else "$it %" }
        FxSlider("Room size", Keys.reverbRoom, 50, 0..100) { "$it %" }
        FxSlider("Decay", Keys.reverbDecay, 1500, 100..7000) { "%.1f s".format(it / 1000f) }
        Section("Sound")
        FxSlider(
            "Bass boost",
            Keys.bassBoost,
            if (p[Keys.preset] == "Bass Boost") 350 else 0,
            0..1000,
        ) {
            if (it == 0) "Off" else "${it / 10} %"
        }
        FxSlider(
            "Virtualizer · wider stereo",
            Keys.virtualizer,
            if (p[Keys.preset] == "Electronic") 200 else 0,
            0..1000,
        ) {
            if (it == 0) "Off" else "${it / 10} %"
        }
        FxSlider("Loudness boost", Keys.loudness, 0, 0..1000) {
            if (it == 0) "Off" else "+%.1f dB".format(it / 100f)
        }
        Toggle("Volume leveler", Keys.leveler)
        Text(
            "Compresses loud peaks and lifts quiet passages so tracks play at a more even level. " +
                "For tag-based normalization use ReplayGain on the Equalizer tab.",
            color = Dim,
            fontSize = 14.sp,
        )
        Text(
            "Effects depend on what your phone's audio driver supports. Some may have no effect on your device.",
            Modifier.padding(top = 10.dp),
            color = Dim,
            fontSize = 14.sp,
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SpeedPanel() {
    val vm = VM.current
    val t = Active.current
    if (t == null) {
        Text("Play something to change its speed and pitch.", Modifier.padding(20.dp), color = Dim)
        return
    }
    val key = if (t.podcast) Keys.speed(t.folder) else Keys.musicSpeed
    fun choose(value: Int) {
        vm.audio.setQueueSpeed(value)
        vm.set(key, value)
    }
    val now = vm.audio.state.collectAsStateWithLifecycle()
    val speed by now.select { it.speed }
    var draft by remember(speed) { mutableFloatStateOf(speed.toFloat()) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Label(if (t.podcast) "Speed · " + t.folder + " · saved for this show" else "Music speed")
        Title("${draft.roundToInt()/20f}×")
        CompactSlider(
            draft,
            { draft = it },
            valueRange = 10f..60f,
            steps = 49,
            label = "Playback speed",
            onValueChangeFinished = { choose(draft.roundToInt()) },
        )
        Row {
            TextButton(onClick = { choose((speed - 1).coerceAtLeast(10)) }) { Text("−0.05×") }
            TextButton(
                onClick = {
                    choose(20)
                    vm.set(Keys.pitch, 0)
                }
            ) {
                Text("Reset")
            }
            TextButton(onClick = { choose((speed + 1).coerceAtMost(60)) }) { Text("+0.05×") }
        }
        Adjust("Pitch · semitones", Pref.current[Keys.pitch] ?: 0, -12..12) {
            vm.set(Keys.pitch, it)
        }
        LoopPanel()
        if (!t.podcast) FadeSettings()
        SilenceSettings()
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun SilenceSettings() {
    val vm = VM.current
    val p = Pref.current
    Toggle("Skip silence", Keys.silence)
    if (p[Keys.silence] == true) {
        val level = SilenceLevel.of(p)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SilenceLevel.entries.forEach {
                FilterChip(it == level, { vm.set(Keys.silenceLevel, it.name) }, { Text(it.label) })
            }
        }
        Label(level.detail)
    }
}
