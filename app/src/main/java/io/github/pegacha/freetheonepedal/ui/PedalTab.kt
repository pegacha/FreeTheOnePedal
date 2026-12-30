package io.github.pegacha.freetheonepedal.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.pegacha.freetheonepedal.R
import io.github.pegacha.freetheonepedal.protocol.Parameter
import io.github.pegacha.freetheonepedal.protocol.PedalState
import io.github.pegacha.freetheonepedal.protocol.PedalStatus
import io.github.pegacha.freetheonepedal.protocol.ValueKey
import java.time.LocalDate
import kotlin.math.roundToInt

// These aren't preset parameters, so their numbers mean nothing.
private val masterVolume = Parameter.Range(-1, "Master volume", 0f, 10f, decimals = 1)
private val inputTrim = Parameter.Range(-1, "Input trim", PedalState.InputTrimRange.start, PedalState.InputTrimRange.endInclusive, decimals = 1, unit = "dB")
private val tempo = Parameter.Range(-1, "Tempo", PedalState.TempoRange.start, PedalState.TempoRange.endInclusive, decimals = 1, unit = "BPM")
internal val tuning = Parameter.Range(-1, "Reference", PedalState.TuningRange.first.toFloat(), PedalState.TuningRange.last.toFloat(), unit = "Hz")

/** Everything that belongs to the pedal rather than to a preset. */
@Composable
fun PedalTab(
    viewModel: MainViewModel,
    status: PedalStatus,
    onOpenLibrary: () -> Unit,
) {
    val state = status.state ?: return
    TabContent {
        Section(title = "Levels", icon = R.drawable.ic_level) {
            status.masterVolume?.let { volume -> RangeRow(masterVolume, volume) { viewModel.setValue(ValueKey.MasterVolume, it) } }
            SettledRangeRow(inputTrim, state.inputTrim) { value -> viewModel.changeState { it.withInputTrim(value) } }
            SwitchRow("Cabinets off", state.cabBypass) { on -> viewModel.changeState { it.withCabBypass(on) } }
            SwitchRow("USB direct monitoring", state.directMonitor) { on -> viewModel.changeState { it.withDirectMonitor(on) } }
        }
        TempoSection(viewModel, status, state)
        Section(title = "Tuner", icon = R.drawable.ic_tuner) {
            SettledRangeRow(tuning, state.tuningReference.toFloat()) { value -> viewModel.changeState { it.withTuningReference(value.roundToInt()) } }
            SwitchRow("Sound while tuning", state.tunerThru) { on -> viewModel.changeState { it.withTunerThru(on) } }
        }
        BackupSection(viewModel, onOpenLibrary)
        NamSection(viewModel)
    }
}

@Composable
private fun TempoSection(viewModel: MainViewModel, status: PedalStatus, state: PedalState) {
    val active = status.active
    fun set(bpm: Float) = if (state.tempoFromPreset) viewModel.setValue(ValueKey.PresetTempo, bpm) else viewModel.changeState { it.withTempo(bpm) }

    Section(title = "Tempo", icon = R.drawable.ic_tempo) {
        ChoiceChips(listOf(false, true), state.tempoFromPreset, { if (it) "Each preset's own" else "One for all" }) { fromPreset ->
            if (fromPreset != state.tempoFromPreset) viewModel.changeState { it.withTempoFromPreset(fromPreset) }
        }
        if (!state.tempoFromPreset || active != null) {
            SettledRangeRow(tempo, if (state.tempoFromPreset) active!!.tempo else state.tempo, ::set)
        }
        TapButton(::set)
    }
}

/** Sets the tempo to the average of the last few taps. */
@Composable
private fun TapButton(onTempo: (Float) -> Unit) {
    var taps by remember { mutableStateOf(emptyList<Long>()) }
    Button(onClick = {
        val now = SystemClock.elapsedRealtime()
        // Too long a pause starts a new count.
        taps = (if (taps.isEmpty() || now - taps.last() > 2000) emptyList() else taps.takeLast(4)) + now
        if (taps.size >= 3) {
            val bpm = 60_000f * (taps.size - 1) / (taps.last() - taps.first()).coerceAtLeast(1)
            onTempo(tempo.round(bpm))
        }
    }) { Text("Tap") }
}

@Composable
private fun BackupSection(viewModel: MainViewModel, onOpenLibrary: () -> Unit) {
    val save = rememberSaver(viewModel::backUp)
    val open = rememberFileOpener(viewModel::openBackup)
    Section(title = "Backup", icon = R.drawable.ic_backup) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { save("TONEX ONE ${LocalDate.now()}.$PRESET_FILE_EXTENSION") }, modifier = Modifier.weight(1f)) { Text("Back up") }
            OutlinedButton(onClick = open, modifier = Modifier.weight(1f)) { Text("Restore") }
        }
        NavigationRow("Library", R.drawable.ic_library, onOpenLibrary)
    }
}

@Composable
private fun NamSection(viewModel: MainViewModel) {
    var asking by remember { mutableStateOf(false) }
    Section(title = "NAM firmware", icon = R.drawable.ic_connection) {
        Button(onClick = { asking = true }) { Text("Switch to NAM") }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Switch to the NAM firmware?") },
            text = { Text("Turn your amp down first.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        asking = false
                        viewModel.startNam()
                    },
                ) { Text("Switch") }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
        )
    }
}
