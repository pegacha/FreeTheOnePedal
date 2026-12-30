package io.github.pegacha.freetheonepedal.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.freetheonepedal.R
import io.github.pegacha.freetheonepedal.protocol.Effect
import io.github.pegacha.freetheonepedal.protocol.Effects
import io.github.pegacha.freetheonepedal.protocol.Parameter
import io.github.pegacha.freetheonepedal.protocol.PedalStatus
import io.github.pegacha.freetheonepedal.protocol.ValueKey
import kotlin.math.roundToInt

/** Every parameter of the active preset, one effect at a time, picked from the chain as it sounds. */
@Composable
fun EditTab(viewModel: MainViewModel, status: PedalStatus) {
    val active = status.active
    if (active == null) {
        TabContent { Text("Reading the preset…") }
        return
    }
    val original by viewModel.original.collectAsStateWithLifecycle()
    var chosen by rememberSaveable { mutableStateOf(Effect.Id.AMP) }
    val values = active.parameters
    val effect = Effects.all.first { it.id == chosen }

    TabContent {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(active.name, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val before = original[active.index]
            if (before != null && !before.sameSettings(active)) {
                TextButton(onClick = viewModel::undoChanges) { Text("Undo all") }
            }
        }
        Chain(values, chosen) { chosen = it }
        EffectEditor(effect, values) { parameter, value -> viewModel.setValue(ValueKey.parameter(parameter.index), value) }
    }
}

@Composable
private fun Chain(values: List<Float>, chosen: Effect.Id, onPick: (Effect.Id) -> Unit) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val colors = MaterialTheme.colorScheme
        Effects.inChainOrder(values).forEachIndexed { position, effect ->
            if (position > 0) Text("›", color = colors.onSurfaceVariant)
            val on = effect.isOn(values)
            val shape = RoundedCornerShape(16.dp)
            Surface(
                modifier = Modifier
                    .clip(shape)
                    .clickable { onPick(effect.id) }
                    .semantics { stateDescription = if (on) "On" else "Off" },
                shape = shape,
                color = if (on) colors.primaryContainer else colors.surfaceContainer,
                contentColor = if (on) colors.onPrimaryContainer else colors.onSurfaceVariant,
                border = BorderStroke(if (effect.id == chosen) 2.dp else 1.dp, if (effect.id == chosen) colors.primary else hairlineColor()),
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(effect.name, fontWeight = FontWeight.Bold)
                    Text(
                        if (!on) "Off" else effect.currentModel(values)?.name ?: "On",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun EffectEditor(effect: Effect, values: List<Float>, onChange: (Parameter, Float) -> Unit) {
    Section(title = effect.name, icon = R.drawable.ic_tab_edit) {
        effect.enable?.let { ParameterRow(it, values, onChange) }
        effect.post?.let { ParameterRow(it, values, onChange) }
        effect.model?.let { choice ->
            ChoiceChips(choice.options.indices.toList(), values[choice.index].roundToInt(), { choice.options[it] }) { onChange(choice, it.toFloat()) }
        }
        effect.parameters.forEach { ParameterRow(it, values, onChange) }
        effect.currentModel(values)?.let { model ->
            model.sync?.let { ParameterRow(it, values, onChange) }
            val synced = model.sync?.let { values[it.index] >= 0.5f } == true
            model.parameters.forEach { parameter ->
                // Following the tempo, the division stands in for the rate or time.
                ParameterRow(if (synced && parameter == model.free) model.division!! else parameter, values, onChange)
            }
        }
    }
}

@Composable
private fun ParameterRow(parameter: Parameter, values: List<Float>, onChange: (Parameter, Float) -> Unit) {
    val value = values[parameter.index]
    when (parameter) {
        is Parameter.Switch -> SwitchRow(parameter.label, value >= 0.5f) { onChange(parameter, if (it) 1f else 0f) }
        is Parameter.Choice -> MenuRow(parameter.label, parameter.options, value.roundToInt()) { onChange(parameter, it.toFloat()) }
        is Parameter.Range -> RangeRow(parameter, value) { onChange(parameter, it) }
    }
}
