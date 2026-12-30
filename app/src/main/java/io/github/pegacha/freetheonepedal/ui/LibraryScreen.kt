package io.github.pegacha.freetheonepedal.ui

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.freetheonepedal.library.LibraryPreset
import io.github.pegacha.freetheonepedal.protocol.PedalStatus

private enum class Shelf(val label: String) { SAVED("Yours"), REPLACED("Replaced on the pedal") }

/** The presets kept on the phone. Works without a pedal, except for putting them on one. */
@Composable
fun LibraryScreen(viewModel: MainViewModel, status: PedalStatus, snackbar: SnackbarHostState, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val all by viewModel.libraryPresets.collectAsStateWithLifecycle()
    var shelf by rememberSaveable { mutableStateOf(Shelf.SAVED) }
    var open by remember { mutableStateOf<LibraryPreset?>(null) }
    var placing by remember { mutableStateOf<LibraryPreset?>(null) }
    var deleting by remember { mutableStateOf<LibraryPreset?>(null) }
    var exporting by remember { mutableStateOf<LibraryPreset?>(null) }
    val save = rememberSaver { uri -> exporting?.let { viewModel.export(it, uri) } }
    val import = rememberImporter(viewModel::import)
    val shown = all.filter { (it.replacedAt == null) == (shelf == Shelf.SAVED) }

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { ScreenHeader("Library") { TextButton(onClick = onBack) { Text("Back") } } },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = import, modifier = Modifier.fillMaxWidth()) { Text("Import") }
                    ChoiceChips(Shelf.entries, shelf, { it.label }) { shelf = it }
                }
            }
            if (shown.isEmpty()) {
                item {
                    Panel { Text("Empty") }
                }
            }
            items(shown, key = { it.file.name }) { preset ->
                Panel(Modifier.clip(RoundedCornerShape(24.dp)).clickable { open = preset }) {
                    Text(preset.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            preset.toneModel.takeIf { it.isNotEmpty() && it != preset.name },
                            preset.replacedAt?.let { "was preset ${it + 1}" },
                            DateUtils.getRelativeTimeSpanString(preset.savedAt).toString(),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    open?.let { preset ->
        AlertDialog(
            onDismissRequest = { open = null },
            title = { Text(preset.name) },
            text = {
                fun act(action: () -> Unit): () -> Unit = {
                    open = null
                    action()
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (preset.toneModel.isNotEmpty()) Text(preset.toneModel)
                    Button(onClick = act { placing = preset }, enabled = status.ready, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text("Put on the pedal")
                    }
                    OutlinedButton(
                        onClick = act {
                            exporting = preset
                            save(exportName(preset.name))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Export") }
                    OutlinedButton(onClick = act { deleting = preset }, modifier = Modifier.fillMaxWidth()) { Text("Delete") }
                }
            },
            confirmButton = { TextButton(onClick = { open = null }) { Text("Close") } },
        )
    }
    placing?.takeIf { status.ready }?.let { preset ->
        PlaceDialog("Put ${preset.name} at", status, onDismiss = { placing = null }) { viewModel.putOnPedal(preset, it) }
    }
    deleting?.let { preset ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${preset.name}?") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    viewModel.delete(preset)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}
