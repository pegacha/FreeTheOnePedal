package io.github.pegacha.freetheonepedal.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.freetheonepedal.R
import io.github.pegacha.freetheonepedal.captures.Scene

/** Saves how the pages are set, as a new scene or over one with the same name. */
@Composable
fun SaveSceneButton(viewModel: MainViewModel) {
    var naming by remember { mutableStateOf(false) }
    val scenes by viewModel.scenes.collectAsStateWithLifecycle()
    val current by viewModel.scene.collectAsStateWithLifecycle()
    var replacing by remember { mutableStateOf<String?>(null) }
    IconButton(onClick = { naming = true }) { Icon(painterResource(R.drawable.ic_save), "Save scene", Modifier.size(24.dp)) }
    if (naming) {
        TextDialog("Save scene", current ?: "Scene ${scenes.size + 1}", onDismiss = { naming = false }) { text ->
            val name = text.trim()
            // Saving again what was loaded is what the button is for; any other scene is asked about.
            if (name != current && scenes.any { it.name == name }) replacing = name else if (name.isNotEmpty()) viewModel.saveScene(name)
        }
    }
    replacing?.let { name ->
        AlertDialog(
            onDismissRequest = { replacing = null },
            title = { Text("Replace $name?") },
            confirmButton = {
                TextButton(onClick = {
                    replacing = null
                    viewModel.saveScene(name)
                }) { Text("Replace") }
            },
            dismissButton = { TextButton(onClick = { replacing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
fun ScenesDialog(viewModel: MainViewModel, onDismiss: () -> Unit) {
    val scenes by viewModel.scenes.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<Scene?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scenes") },
        text = {
            if (scenes.isEmpty()) Text("Save one with the disk at the top.")
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                items(scenes, key = { it.name }) { scene ->
                    SceneRow(
                        scene,
                        onLoad = {
                            onDismiss()
                            viewModel.loadScene(scene)
                        },
                        onRename = { renaming = scene },
                        onDelete = { viewModel.deleteScene(scene) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
    renaming?.let { scene ->
        TextDialog("Rename", scene.name, onDismiss = { renaming = null }) { if (it.isNotBlank()) viewModel.renameScene(scene, it.trim()) }
    }
}

@Composable
private fun SceneRow(scene: Scene, onLoad: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(onClick = onLoad).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(scene.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(scene.captures.filterNotNull().joinToString(" · ") { it.name }, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box {
            IconButton(onClick = { open = true }) { Icon(painterResource(R.drawable.ic_menu), "Options for ${scene.name}", Modifier.size(20.dp)) }
            DropdownMenu(
                expanded = open,
                onDismissRequest = {
                    open = false
                    sure = false
                },
            ) {
                DropdownMenuItem(
                    text = { Text("Rename") },
                    onClick = {
                        open = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text(if (sure) "Tap again to delete" else "Delete", color = MaterialTheme.colorScheme.error) },
                    onClick = {
                        if (sure) {
                            open = false
                            onDelete()
                        }
                        sure = true
                    },
                )
            }
        }
    }
}
