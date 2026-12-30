package io.github.pegacha.freetheonepedal.ui

import android.content.ActivityNotFoundException
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.freetheonepedal.captures.Capture
import io.github.pegacha.freetheonepedal.captures.CaptureGroup
import io.github.pegacha.freetheonepedal.captures.Kind
import io.github.pegacha.freetheonepedal.nam.NamCapture
import io.github.pegacha.freetheonepedal.nam.NamStatus

/** The captures and cabinets on the phone. */
@Composable
fun CapturesTab(viewModel: MainViewModel, status: NamStatus, onBrowse: () -> Unit, modifier: Modifier = Modifier, top: (@Composable () -> Unit)? = null) {
    val groups by viewModel.captures.collectAsStateWithLifecycle()
    val import = rememberImporter(viewModel::importCaptures)
    var kind by rememberSaveable { mutableStateOf(Kind.NAM) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<Pair<CaptureGroup, Capture>?>(null) }
    var renaming by remember { mutableStateOf<Capture?>(null) }
    var renamingGroup by remember { mutableStateOf<CaptureGroup?>(null) }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (top != null) item { top() }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onBrowse, modifier = Modifier.weight(1f)) { Text("TONE3000") }
                    OutlinedButton(onClick = import, modifier = Modifier.weight(1f)) { Text("Import") }
                }
                ChoiceChips(Kind.entries, kind, { it.label }) { kind = it }
            }
        }
        items(groups.filter { it.kind == kind }, key = { it.key }) { group ->
            val single = group.captures.singleOrNull()
            CaptureCard(
                group.title, group.kind, group.tone, group.captures.size, group.image?.asPicture(), group.avatar?.asPicture(),
                onClick = { if (single != null) chosen = group to single else expanded = group.key.takeIf { it != expanded } },
                onLongClick = { renamingGroup = group },
                more = if (single != null || expanded != group.key) null else {
                    {
                        group.captures.forEach { capture ->
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(onLongClickLabel = "Rename", onLongClick = { renaming = capture }) { chosen = group to capture }
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(capture.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(status.placesOf(capture), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                },
            )
        }
    }

    chosen?.let { (group, capture) -> CaptureDialog(group, capture, viewModel, onDismiss = { chosen = null }) }
    renaming?.let { capture ->
        TextDialog("Rename", capture.name, onDismiss = { renaming = null }) { viewModel.rename(capture, it) }
    }
    renamingGroup?.let { group ->
        TextDialog("Rename", group.title, onDismiss = { renamingGroup = null }) { viewModel.rename(group, it) }
    }
}

/** What a slot is called. */
fun placeName(slot: Int, stomp: Boolean): String = if (stomp) listOf("Stomp", "Stereo right")[slot] else listOf("A", "B")[slot]

/** "A", "B", "A B" or nothing. */
private fun NamStatus.placesOf(capture: Capture): String {
    val name = NamCapture.cleanName(capture.name)
    return slots.withIndex().filter { (_, slot) -> name == if (capture.kind == Kind.NAM) slot.name else slot.cabinet }.joinToString(" ") { placeName(it.index, stomp) }
}

@Composable
private fun CaptureDialog(group: CaptureGroup, capture: Capture, viewModel: MainViewModel, onDismiss: () -> Unit) {
    val open = rememberPageOpener()
    val stomp by viewModel.stomp.collectAsStateWithLifecycle()
    val pedal by viewModel.nam.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf(false) }
    if (deleting) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Delete ${capture.name}?") },
            confirmButton = {
                TextButton(onClick = {
                    onDismiss()
                    viewModel.delete(listOf(capture))
                }) { Text("Delete") }
            },
            dismissButton = {
                if (group.captures.size > 1) {
                    TextButton(onClick = {
                        onDismiss()
                        viewModel.delete(group.captures)
                    }) { Text("All ${group.captures.size}") }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(capture.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pedal.ready) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (slot in 0..1) {
                        Button(
                            onClick = {
                                onDismiss()
                                viewModel.load(capture, slot)
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(if (stomp) placeName(slot, true) else "Load in ${placeName(slot, false)}") }
                    }
                }
                group.tone?.let { tone ->
                    tone.license?.let { InfoRow("License", it) }
                    TextButton(onClick = { open(tone.page) }) { Text("View on TONE3000") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = { TextButton(onClick = { deleting = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
    )
}

/** Opens a web page in the browser. Only safe addresses: some come from a website. */
@Composable
fun rememberPageOpener(): (String) -> Unit {
    val handler = LocalUriHandler.current
    return remember(handler) {
        { address ->
            if (address.startsWith("https://")) {
                try {
                    handler.openUri(address)
                } catch (_: ActivityNotFoundException) {
                    // No browser on the phone.
                } catch (_: IllegalArgumentException) {
                    // The same, as Compose tells it.
                }
            }
        }
    }
}
