package io.github.pegacha.freetheonepedal.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pegacha.freetheonepedal.R
import io.github.pegacha.freetheonepedal.protocol.Effect
import io.github.pegacha.freetheonepedal.protocol.Effects
import io.github.pegacha.freetheonepedal.protocol.PedalStatus
import io.github.pegacha.freetheonepedal.protocol.Slot
import io.github.pegacha.freetheonepedal.protocol.ValueKey

/** What one needs while playing: which preset sounds, the way to others, and the main knobs. */
@Composable
fun PlayTab(viewModel: MainViewModel, status: PedalStatus) {
    TabContent {
        ActivePresetCard(viewModel, status)
        SlotPicker(viewModel, status)
        status.active?.let { active ->
            Section(title = "Sound", icon = R.drawable.ic_tab_play) {
                listOf(Effects.gain, Effects.bass, Effects.mid, Effects.treble, Effects.volume).forEach { knob ->
                    RangeRow(knob, active.parameters[knob.index]) { viewModel.setValue(ValueKey.parameter(knob.index), it) }
                }
            }
            Section(title = "Effects", icon = R.drawable.ic_effect) {
                EffectSwitches(viewModel, active.parameters)
            }
        }
    }
}

@Composable
private fun ActivePresetCard(viewModel: MainViewModel, status: PedalStatus) {
    val state = status.state ?: return
    HighlightCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LightDot(state.colors[state.activePreset], 14.dp)
            Text(
                "Preset ${state.activePreset + 1}" + status.active?.character?.let { " · $it" }.orEmpty(),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
            )
            if (state.bypass) Text("BYPASSED", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
        Text(
            status.active?.name ?: "Reading…",
            modifier = Modifier.padding(vertical = 8.dp),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val colors = ButtonDefaults.textButtonColors(contentColor = Color.White)
            TextButton(onClick = { viewModel.step(-1) }, colors = colors, modifier = Modifier.semantics { contentDescription = "Previous preset" }) {
                Text("‹", fontSize = 30.sp)
            }
            TextButton(onClick = { viewModel.setBypass(!state.bypass) }, colors = colors, modifier = Modifier.align(Alignment.CenterVertically)) {
                Text(if (state.bypass) "Turn back on" else "Bypass")
            }
            TextButton(onClick = { viewModel.step(1) }, colors = colors, modifier = Modifier.semantics { contentDescription = "Next preset" }) {
                Text("›", fontSize = 30.sp)
            }
        }
    }
}

/** A and B are the footswitch's two presets; Stomp is one preset it turns on and off. */
@Composable
private fun SlotPicker(viewModel: MainViewModel, status: PedalStatus) {
    val state = status.state ?: return
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Slot.entries.forEachIndexed { position, slot ->
            SegmentedButton(
                selected = slot == state.activeSlot,
                onClick = { if (slot != state.activeSlot) viewModel.selectSlot(slot) },
                shape = SegmentedButtonDefaults.itemShape(position, Slot.entries.size),
                icon = {},
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 4.dp)) {
                    Text(slot.label, fontWeight = FontWeight.Bold)
                    Text(
                        status.presets[state.presetIn(slot)]?.name ?: "…",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EffectSwitches(viewModel: MainViewModel, values: List<Float>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Effects.inChainOrder(values).forEach { effect: Effect ->
            val switch = effect.enable ?: return@forEach
            val on = effect.isOn(values)
            FilterChip(
                selected = on,
                onClick = { viewModel.setValue(ValueKey.parameter(switch.index), if (on) 0f else 1f) },
                label = { Text(effect.name) },
            )
        }
    }
}
