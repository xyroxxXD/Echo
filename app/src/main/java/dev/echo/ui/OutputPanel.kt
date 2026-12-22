@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.echo.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.local.*
import dev.echo.domain.usecase.*
import dev.echo.playback.*
import kotlin.math.*
import kotlinx.coroutines.*

@Composable
fun OutputPanel(openEq: (() -> Unit)? = null) {
    val vm = VM.current
    val now = vm.audio.state.collectAsStateWithLifecycle()
    val name by now.select { it.route }
    Section("Audio output")
    Label("CURRENT DEVICE", color = Accent)
    Title(name)
    Toggle("Per-device profiles", Keys.perDevice)
    Text(
        "When enabled, changes to EQ, bass, preamp and stereo settings follow this output. Unrecognized devices start with your original settings.",
        color = Dim,
        fontSize = 13.sp,
    )
    val nav = Nav.current
    OutlinedButton(openEq ?: { nav.sheet = "Equalizer" }) { Text("Adjust equalizer") }
    Section("Stereo")
    FxSlider("Balance", Keys.balance, 0, -100..100) {
        when {
            it < 0 -> "L " + (-it)
            it > 0 -> "R $it"
            else -> "Center"
        }
    }
    Toggle("Mono audio", Keys.mono)
    FxSlider("Headphone crossfeed", Keys.crossfeed, 0, 0..100) { "$it %" }
    Toggle("Peak limiter", Keys.limiter)
    Text(
        "The limiter applies EQ, bass and preamp before controlling PCM peaks. System effects and overlapping tracks can still change output levels.",
        color = Dim,
        fontSize = 13.sp,
    )
    Toggle("Prefer Hi-Res float output", Keys.hiRes)
    Text(
        "Uses Media3 float output for compatible high-resolution sources. PCM processing and live meters take priority. Actual output depends on Android and the connected device.",
        color = Dim,
        fontSize = 13.sp,
    )
    Section("Headset rules")
    Toggle("Play on headset connection", Keys.connectPlay)
    Toggle("Pause at zero volume", Keys.zeroPause)
    Toggle("Ignore brief podcast ducks", Keys.duckGrace)
    Label("Spoken audio pauses if a duck request lasts over 1.8 s.")
}

@Composable
fun ReactiveSpectrum() {
    val audio = VM.current.audio
    val bins = audio.spectrum.collectAsStateWithLifecycle()
    val color = Accent
    val playing = LocalPlaying.current
    Canvas(
        Modifier.fillMaxWidth()
            .padding(vertical = 8.dp)
            .height(62.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(color.copy(.06f))
    ) {
        if (playing)
            bins.value.forEachIndexed { i, v ->
                val x = (i + .5f) * size.width / 32
                drawLine(
                    color,
                    Offset(x, size.height),
                    Offset(x, size.height * (1 - v)),
                    size.width / 52,
                    StrokeCap.Round,
                )
            }
    }
}

@Composable
fun GraphicPanel(levels: List<Int>) {
    val vm = VM.current
    val color = Accent
    val neutral = Ink.copy(.16f)
    val draft = remember(levels) { levels.map { it.toFloat() }.toMutableStateList() }
    val path = remember { Path() }
    Canvas(Modifier.fillMaxWidth().height(80.dp)) {
        val h = size.height / 2
        val step = size.width / 9
        path.rewind()
        drawLine(neutral, Offset(0f, h), Offset(size.width, h), 1.dp.toPx())
        draft.forEachIndexed { i, g ->
            val y = h * (1 - g / 13)
            if (i == 0) path.moveTo(0f, y)
            else {
                val x = (i - .5f) * step
                path.cubicTo(x, h * (1 - draft[i - 1] / 13), x, y, i * step, y)
            }
        }
        drawPath(path, color, style = Stroke(2.dp.toPx()))
    }
    frequencies.forEachIndexed { i, hz ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(if (hz < 1000) "$hz" else (hz / 1000).toString() + "k", Modifier.width(38.dp))
            CompactSlider(
                draft[i],
                { draft[i] = it.roundToInt().toFloat() },
                Modifier.weight(1f),
                valueRange = -12f..12f,
                onValueChangeFinished = {
                    val encoded = draft.joinToString(",") { it.toInt().toString() }
                    vm.update {
                        it[Keys.bands] = encoded
                        it[Keys.preset] = "Custom"
                    }
                },
                label = "$hz Hz",
                bipolar = true,
            )
            Label(draft[i].toInt().toString() + " dB", Modifier.width(53.dp), color)
        }
    }
}

@Composable
fun ParametricPanel() {
    val vm = VM.current
    val p = Pref.current
    val context = LocalContext.current
    val bands = remember(p[Keys.peq]) { p.filters() }
    var index by remember { mutableIntStateOf(0) }
    val i = index.coerceIn(bands.indices)
    var draft by remember(i, bands) { mutableStateOf(bands[i]) }
    fun save(items: List<Band>) {
        vm.set(Keys.peq, Apo.encode(items))
    }
    fun commit() {
        save(bands.toMutableList().apply { set(i, draft) })
    }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val picker =
        rememberLauncherForActivityResult(OpenDocument()) { uri ->
            if (uri != null)
                vm.run {
                    text =
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openInputStream(uri)!!.bufferedReader().use {
                                reader ->
                                val buf = CharArray(65537)
                                val s = StringBuilder()
                                while (s.length <= 65536) {
                                    val n = reader.read(buf)
                                    if (n < 0) break
                                    s.append(buf, 0, n)
                                }
                                require(s.length <= 65536) { "Profile exceeds 64 KiB" }
                                s.toString()
                            }
                        }
                }
        }
    Section("Parametric EQ")
    Adjust("Band of " + bands.size, i + 1, 1..bands.size) { index = it - 1 }
    Choices(listOf("PK", "LS", "HS"), draft.type) {
        draft = draft.copy(type = it)
        commit()
    }
    Label("PK · peak     LS · low shelf     HS · high shelf")
    Label("Frequency   " + draft.hz.roundToInt() + " Hz")
    CompactSlider(
        ln(draft.hz).toFloat(),
        { draft = draft.copy(hz = exp(it.toDouble()).roundToInt().coerceIn(10, 24000).toDouble()) },
        valueRange = ln(10f)..ln(24000f),
        onValueChangeFinished = ::commit,
    )
    Label("Q   %.2f".format(draft.q))
    CompactSlider(
        ln(draft.q).toFloat(),
        { draft = draft.copy(q = exp(it.toDouble()).coerceIn(.05, 30.0)) },
        valueRange = ln(.05f)..ln(30f),
        onValueChangeFinished = ::commit,
    )
    Label("Gain   %.1f dB".format(draft.gain))
    CompactSlider(
        draft.gain.toFloat(),
        { draft = draft.copy(gain = round(it * 10) / 10.0) },
        valueRange = -30f..30f,
        onValueChangeFinished = ::commit,
    )
    Row {
        TextButton(
            {
                index = bands.size
                save(bands + Band(1000.0, 0.0, 1.0))
            },
            enabled = bands.size < 160,
        ) {
            Text("Add band")
        }
        TextButton(
            {
                save(bands.filterIndexed { j, _ -> i != j })
                index = max(0, i - 1)
            },
            enabled = bands.size > 1,
        ) {
            Text("Remove")
        }
    }
    Section("AutoEQ / Equalizer APO")
    OutlinedTextField(
        text,
        { text = it.take(65536) },
        Modifier.fillMaxWidth(),
        maxLines = 4,
        label = { Text("Paste filters or open a .txt file") },
    )
    Row {
        TextButton({ picker.launch(arrayOf("text/*", "application/octet-stream")) }) {
            Text("Open file")
        }
        Button(
            {
                runCatching { Apo.read(text) }
                    .onSuccess { tuning ->
                        val encoded = Apo.encode(tuning.bands)
                        vm.update { settings ->
                            settings[Keys.peq] = encoded
                            tuning.preamp?.let { settings[Keys.preamp] = it }
                        }
                        index = 0
                        text = ""
                        error = ""
                    }
                    .onFailure { error = it.message ?: "Invalid profile" }
            },
            enabled = text.isNotBlank(),
        ) {
            Text("Apply filters")
        }
    }
    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
}

@Composable
fun Modifier.reactive(cover: Boolean): Modifier {
    val p = Pref.current
    if (
        !p.motionEnabled() ||
            p[if (cover) Keys.breathe else Keys.party] != true ||
            !LocalPlaying.current
    )
        return this
    val energy by VM.current.audio.peaks.collectAsStateWithLifecycle()
    val level = animateFloatAsState(energy, tween(95), label = "PCM energy")
    val color = Accent
    return if (cover)
        graphicsLayer {
            scaleX = 1f + .023f * level.value
            scaleY = scaleX
        }
    else
        drawWithContent {
            drawContent()
            val power = level.value
            for (i in 1..4) drawRoundRect(
                color.copy((.06f + power * .22f) / i),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(22.dp.toPx()),
                style = Stroke((2 + power * 4) * i.dp.toPx()),
            )
        }
}
