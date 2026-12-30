package io.github.pegacha.freetheonepedal.ui

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.freetheonepedal.R
import io.github.pegacha.freetheonepedal.nam.NamSettings
import io.github.pegacha.freetheonepedal.nam.NamStatus
import io.github.pegacha.freetheonepedal.nam.Note
import io.github.pegacha.freetheonepedal.protocol.PedalStatus
import io.github.pegacha.freetheonepedal.sound.listen
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val InTune = Color(0xFF3DDC84)
private const val CLOSE_ENOUGH = 3f

/** Of the widest band's stripes, a second and a cent. */
private const val STROBE_SPEED = 0.06f

/** The NAM firmware hears the string itself; with IK's the phone listens to the pedal over USB. The microphone works with any, and alone. */
@Composable
fun TunerScreen(viewModel: MainViewModel, status: PedalStatus, nam: NamStatus, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    var heard by remember { mutableStateOf<Float?>(null) }
    var source by remember { mutableStateOf<String?>(null) }

    val connected = nam.ready || status.ready
    val chosen by viewModel.tunerMicrophone.collectAsStateWithLifecycle()
    val phoneReference by viewModel.phoneReference.collectAsStateWithLifecycle()
    val microphone = chosen || !connected
    val phoneListens = microphone || !nam.ready

    if (phoneListens && allowed) {
        LaunchedEffect(microphone) {
            heard = null
            source = null
            try {
                listen(context, microphone).collect {
                    heard = it.pitch
                    source = if (it.fromPedal) "Pedal" else "Microphone"
                }
            } catch (e: IOException) {
                Log.w("FreeTheOnePedal", e)
                source = e.message
            }
        }
    }
    val pitch = if (phoneListens) heard else nam.pitch
    val reference = when {
        nam.ready -> nam.settings[NamSettings.tunerReference.id]?.toFloat()
        connected -> status.state?.tuningReference?.toFloat()
        else -> phoneReference.toFloat()
    } ?: 440f

    // The last note stays for a moment: a string isn't clear all the time.
    var shown by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(pitch) {
        if (pitch == null) delay(1500)
        shown = pitch
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = { ScreenHeader("Tuner") { TextButton(onClick = onBack) { Text("Back") } } },
    ) { padding ->
        TabContent(Modifier.padding(padding)) {
            val strobe by viewModel.tunerStrobe.collectAsStateWithLifecycle()
            ChoiceChips(listOf(false, true), strobe, { if (it) "Strobe" else "Needle" }, viewModel::setTunerStrobe)
            Panel { Reading(shown?.let { Note.of(it, reference) }, shown, strobe) }
            Section(title = "Settings", icon = R.drawable.ic_tuner) {
                if (connected) {
                    SwitchRow("Microphone", chosen) {
                        viewModel.setTunerMicrophone(it)
                        if (it && !allowed) ask.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
                if (phoneListens && !allowed) Button(onClick = { ask.launch(Manifest.permission.RECORD_AUDIO) }) { Text("Allow the microphone") }
                if (phoneListens) source?.let { InfoRow("Input", it) }
                if (nam.ready) {
                    SwitchRow("Mute", nam.settings[NamSettings.TUNER] != 2) { viewModel.setTuner(true, muted = it) }
                    RangeRow(NamSettings.tunerReference.range, reference) { viewModel.setNamValue(NamSettings.tunerReference.id, it.roundToInt()) }
                } else {
                    SettledRangeRow(tuning, reference) { value ->
                        val hz = value.roundToInt()
                        if (connected) viewModel.changeState { it.withTuningReference(hz) } else viewModel.setPhoneReference(hz)
                    }
                }
            }
        }
    }
}

@Composable
private fun Reading(note: Note?, pitch: Float?, strobe: Boolean) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val color = when {
        note == null -> quiet
        abs(note.cents) <= CLOSE_ENOUGH -> InTune
        else -> MaterialTheme.colorScheme.primary
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.Bottom) {
        Text(note?.name ?: "–", fontSize = 112.sp, fontWeight = FontWeight.Bold, color = color)
        Text(note?.octave?.toString().orEmpty(), Modifier.padding(bottom = 22.dp), fontSize = 28.sp, color = quiet)
    }
    if (strobe) Strobe(note?.cents, color) else Needle(note?.cents, color)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(note?.let { (if (strobe) "%+.1f cents" else "%+.0f cents").format(it.cents) }.orEmpty(), color = quiet)
        Text(pitch?.let { "%.1f Hz".format(it) }.orEmpty(), color = quiet)
    }
}

/** Bands that drift right when sharp and left when flat, slower the closer it is, and stand still in tune. */
@Composable
private fun Strobe(cents: Float?, color: Color) {
    val speed by rememberUpdatedState((cents ?: 0f) * STROBE_SPEED)
    var phase by remember { mutableFloatStateOf(0f) }
    if (cents != null) {
        LaunchedEffect(Unit) {
            var before = withInfiniteAnimationFrameNanos { it }
            while (true) {
                withInfiniteAnimationFrameNanos {
                    phase = (phase + speed * (it - before) / 1e9f).mod(1f)
                    before = it
                }
            }
        }
    }
    val shade = if (cents == null) color.copy(alpha = 0.3f) else color
    Canvas(Modifier.fillMaxWidth().height(132.dp).clipToBounds()) {
        val gap = 6.dp.toPx()
        val height = (size.height - 2 * gap) / 3
        for (band in 0..2) {
            val period = size.width / 3 / (1 shl band)
            val start = (phase * size.width / 3).mod(period) - period
            var x = start
            while (x < size.width) {
                drawRect(shade, Offset(x, band * (height + gap)), Size(period / 2, height))
                x += period
            }
        }
    }
}

@Composable
private fun Needle(cents: Float?, color: Color) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val at by animateFloatAsState(cents ?: 0f, label = "needle")
    Canvas(Modifier.fillMaxWidth().height(72.dp)) {
        fun x(cents: Float) = size.width * (0.5f + cents / 110)
        for (mark in -50..50 step 10) {
            val tall = if (mark == 0) 1f else 0.5f
            drawLine(if (mark == 0) InTune else quiet.copy(alpha = 0.6f), Offset(x(mark.toFloat()), size.height * (1 - tall) / 2), Offset(x(mark.toFloat()), size.height * (1 + tall) / 2), 2.dp.toPx(), StrokeCap.Round)
        }
        if (cents != null) drawLine(color, Offset(x(at), 0f), Offset(x(at), size.height), 6.dp.toPx(), StrokeCap.Round)
    }
}
