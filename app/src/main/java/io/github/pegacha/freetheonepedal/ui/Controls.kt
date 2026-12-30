package io.github.pegacha.freetheonepedal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.pegacha.freetheonepedal.protocol.LedColor
import io.github.pegacha.freetheonepedal.protocol.Parameter
import io.github.pegacha.freetheonepedal.protocol.PedalStatus
import io.github.pegacha.freetheonepedal.protocol.Slot

/** A labelled slider. Tapping its value lets the user type one. */
@Composable
fun RangeRow(range: Parameter.Range, value: Float, onDone: () -> Unit = {}, onChange: (Float) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(range.label, modifier = Modifier.weight(1f))
            Text(
                range.format(value),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClickLabel = "Type a value") { typing = true }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
            )
        }
        Slider(
            value = value.coerceIn(range.min, range.max),
            onValueChange = { moved ->
                val rounded = range.round(moved)
                if (range.differs(rounded, value)) onChange(rounded)
            },
            onValueChangeFinished = onDone,
            valueRange = range.min..range.max,
            modifier = Modifier.semantics { contentDescription = range.label },
        )
    }
    if (typing) {
        TextDialog(
            title = range.label,
            initial = range.format(value).removeSuffix(range.unit).trim(),
            hint = "${range.format(range.min)} to ${range.format(range.max)}",
            number = true,
            onDismiss = { typing = false },
        ) { text ->
            text.replace(',', '.').toFloatOrNull()?.let {
                onChange(range.round(it.coerceIn(range.min, range.max)))
                onDone()
            }
        }
    }
}

/** For what is written with the pedal's whole state: it follows the finger, and is sent when let go. */
@Composable
fun SettledRangeRow(range: Parameter.Range, value: Float, onSettled: (Float) -> Unit) {
    var moving by remember(value) { mutableStateOf(value) }
    RangeRow(range, moving, onDone = { if (range.differs(moving, value)) onSettled(moving) }) { moving = it }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceChips(options: List<T>, selected: T?, label: (T) -> String, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            FilterChip(selected = option == selected, onClick = { onPick(option) }, label = { Text(label(option)) })
        }
    }
}

/** A labelled value that opens a menu, for longer lists. */
@Composable
fun MenuRow(label: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Box {
            TextButton(onClick = { open = true }) { Text((options.getOrNull(selected) ?: "–") + " ▾") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEachIndexed { index, option ->
                    DropdownMenuItem(
                        text = { Text(option, fontWeight = if (index == selected) FontWeight.Bold else null) },
                        onClick = {
                            open = false
                            onPick(index)
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun TextDialog(title: String, initial: String, hint: String? = null, number: Boolean = false, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    fun done() {
        onDismiss()
        onDone(text.text)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                supportingText = hint?.let { { Text(it) } },
                singleLine = true,
                // The plain number keyboard of some phones has no minus sign.
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (number) KeyboardType.Text else KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions { done() },
                modifier = Modifier.focusRequester(focus),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton(onClick = ::done, enabled = text.text.isNotBlank()) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Choosing one of the pedal's 20 places to write to. */
@Composable
fun PlaceDialog(title: String, status: PedalStatus, except: Int? = null, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(status.presets.indices.filter { it != except }) { index ->
                    PresetLine(
                        index, status,
                        Modifier.clickable {
                            onDismiss()
                            onPick(index)
                        },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A preset in a list: its light, number and name, and the slots it is in. */
@Composable
fun PresetLine(index: Int, status: PedalStatus, modifier: Modifier = Modifier) {
    val details = status.presets[index]
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LightDot(status.state?.colors?.get(index), 14.dp)
        Text(
            "${index + 1}",
            modifier = Modifier.width(24.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
        )
        Column(Modifier.weight(1f)) {
            Text(details?.name ?: "Reading…", fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            details?.character?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val state = status.state
        Slot.entries.filter { state?.presetIn(it) == index }.forEach { slot ->
            val active = slot == state?.activeSlot
            Text(
                if (slot == Slot.STOMP) "S" else slot.label,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelMedium,
                color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun LightDot(color: LedColor?, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(color?.onScreen() ?: Color.Transparent)
            .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape),
    )
}

/** The colours of the pedal's lights. [chosen] and what is picked are places in [PedalLights]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LightPicker(chosen: Int?, onPick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PedalLights.forEachIndexed { index, light ->
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .border(2.dp, if (index == chosen) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                    .padding(4.dp)
                    .clip(CircleShape)
                    .background(light.screen)
                    .clickable { onPick(index) }
                    .semantics { contentDescription = light.name },
            )
        }
    }
}
