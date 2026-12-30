package io.github.pegacha.freetheonepedal.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.pegacha.freetheonepedal.R
import io.github.pegacha.freetheonepedal.protocol.LedColor
import io.github.pegacha.freetheonepedal.protocol.MAX_NAME_LENGTH
import io.github.pegacha.freetheonepedal.protocol.PRESET_COUNT
import io.github.pegacha.freetheonepedal.protocol.PedalStatus
import io.github.pegacha.freetheonepedal.protocol.Slot

const val PRESET_FILE_EXTENSION = "freetheonepedal"

/** Android's own file types know neither `.txp` nor ours, so the name is all that tells. */
private const val ANY_FILE = "*/*"
private const val OWN_FILE = "application/octet-stream"

fun exportName(name: String) = name.replace(Regex("[^A-Za-z0-9 ._-]"), "_").trim().ifEmpty { "preset" } + ".$PRESET_FILE_EXTENSION"

/** Opens Android's file picker for presets to take into the library. */
@Composable
fun rememberImporter(onPicked: (List<Uri>) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) onPicked(it) }
    return { launcher.launch(arrayOf(ANY_FILE)) }
}

@Composable
fun rememberFileOpener(onPicked: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(onPicked) }
    return { launcher.launch(arrayOf(ANY_FILE)) }
}

/** Opens Android's file picker for a place to save to; call the result with a file name. */
@Composable
fun rememberSaver(onPicked: (Uri) -> Unit): (String) -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(OWN_FILE)) { it?.let(onPicked) }
    return launcher::launch
}

/** The pedal's 20 presets and what can be done with each. */
@Composable
fun PresetsTab(viewModel: MainViewModel, status: PedalStatus, onOpenLibrary: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<Int?>(null) }
    var renaming by rememberSaveable { mutableStateOf<Int?>(null) }
    var copying by rememberSaveable { mutableStateOf<Int?>(null) }
    var exporting by rememberSaveable { mutableStateOf<Int?>(null) }
    val save = rememberSaver { uri -> exporting?.let { viewModel.export(it, uri) } }
    val import = rememberImporter {
        viewModel.import(it)
        onOpenLibrary()
    }

    TabContent {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onOpenLibrary, modifier = Modifier.weight(1f)) { Text("Library") }
            OutlinedButton(onClick = import, modifier = Modifier.weight(1f)) { Text("Import .txp") }
        }
        Section(title = "On the pedal", icon = R.drawable.ic_tab_presets) {
            Column {
                repeat(PRESET_COUNT) { index ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    PresetLine(
                        index, status,
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = status.presets[index] != null) { open = index },
                    )
                }
            }
        }
    }

    open?.let { index ->
        PresetSheet(
            index, status,
            onDismiss = { open = null },
            onPlay = { viewModel.play(index, it) },
            onColor = { viewModel.setColor(index, it) },
            onRename = { renaming = index },
            onCopy = { copying = index },
            onSave = { viewModel.saveToLibrary(index) },
            onExport = {
                exporting = index
                save(exportName(status.presets[index]?.name.orEmpty()))
            },
        )
    }
    renaming?.let { index ->
        TextDialog(
            title = "Rename preset ${index + 1}",
            initial = status.presets[index]?.name.orEmpty(),
            hint = "Up to $MAX_NAME_LENGTH characters",
            onDismiss = { renaming = null },
        ) { viewModel.rename(index, it) }
    }
    copying?.let { index ->
        PlaceDialog("Copy ${status.presets[index]?.name} to", status, except = index, onDismiss = { copying = null }) { viewModel.copy(index, it) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PresetSheet(
    index: Int,
    status: PedalStatus,
    onDismiss: () -> Unit,
    onPlay: (Slot) -> Unit,
    onColor: (LedColor) -> Unit,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onSave: () -> Unit,
    onExport: () -> Unit,
) {
    val state = status.state ?: return
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "${index + 1} · ${status.presets[index]?.name.orEmpty()}",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            Text("Play it in", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Slot.entries.forEach { slot ->
                    val action = {
                        onDismiss()
                        onPlay(slot)
                    }
                    if (state.presetIn(slot) == index) {
                        Button(action, Modifier.weight(1f)) { Text(slot.label) }
                    } else {
                        OutlinedButton(action, Modifier.weight(1f)) { Text(slot.label) }
                    }
                }
            }

            Text("Light", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            LightPicker(PedalLights.indexOfFirst { it.led == state.colors[index] }) { onColor(PedalLights[it].led) }

            Column {
                listOf(
                    "Rename" to onRename,
                    "Copy to another place" to onCopy,
                    "Save to the library" to onSave,
                    "Export to a file" to onExport,
                ).forEach { (label, action) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                onDismiss()
                                action()
                            }
                            .padding(vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { Text(label, style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
    }
}
