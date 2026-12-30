package io.github.pegacha.freetheonepedal.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.freetheonepedal.BuildConfig
import io.github.pegacha.freetheonepedal.R
import io.github.pegacha.freetheonepedal.nam.NamStatus
import io.github.pegacha.freetheonepedal.protocol.Phase

/** The tabs on the floating bar. */
private enum class Tab(val label: String, @DrawableRes val icon: Int) {
    PLAY("Play", R.drawable.ic_tab_play),
    EDIT("Edit", R.drawable.ic_tab_edit),
    PRESETS("Presets", R.drawable.ic_tab_presets),
    PEDAL("Pedal", R.drawable.ic_tab_pedal),
}

/** Pages that cover the tabs. */
private enum class Page { LIBRARY, APPEARANCE, TUNER, BROWSE }

/** The app's single screen: the captures and a way to connect and, once there is a pedal, four tabs. */
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val demo by viewModel.demo.collectAsStateWithLifecycle()
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.PLAY) }
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val nam by viewModel.nam.collectAsStateWithLifecycle()
    val offline by viewModel.offline.collectAsStateWithLifecycle()
    val ready = status.ready
    // Without the pedal nothing is heard.
    val heard = if (offline) NamStatus() else nam


    // The pedal's own footswitch opens and closes the tuner too.
    var wasTuning by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(nam.tuning) {
        if (nam.tuning) page = Page.TUNER else if (wasTuning && page == Page.TUNER) page = null
        wasTuning = nam.tuning
    }
    // What is tried out stays while looking around on TONE3000.
    val trial by viewModel.trial.collectAsStateWithLifecycle()
    // TONE3000 is of no use to IK's firmware.
    LaunchedEffect(ready) { if (ready && page == Page.BROWSE) page = null }
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    KeepScreenOn(((ready || heard.ready) && !demo) || page == Page.TUNER || busy?.pedal == true)
    LaunchedEffect(page, trial, busy == null) {
        if (trial != null && busy == null && page != Page.BROWSE && page != Page.TUNER) viewModel.stopTrying()
    }
    val actions: @Composable () -> Unit = {
        val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()
        HeaderActions(
            firmware = if (heard.ready) "NAM" else status.firmware,
            leave = if (demo) "Leave the demo" else if (offline) "Close" else "Disconnect",
            onTuner = { if (heard.ready) viewModel.setTuner(true) else page = Page.TUNER },
            onAppearance = { page = Page.APPEARANCE },
            onSignOut = if (!ready && signedIn) viewModel::signOut else null,
            onDemo = if (!ready && !nam.ready && status.phase != Phase.CONNECTING) viewModel::connectDemo else null,
            onLeave = if (ready || nam.ready) viewModel::disconnect else null,
        )
    }

    AppBackground(appearance.background, appearance.parallax) {
        when (page) {
            Page.APPEARANCE -> AppearanceScreen(appearance, onChange = viewModel::setAppearance, onBack = { page = null })
            Page.LIBRARY -> LibraryScreen(viewModel, status, snackbar, onBack = { page = null })
            Page.BROWSE -> BrowseScreen(viewModel, snackbar, onBack = { page = null })
            Page.TUNER -> TunerScreen(
                viewModel, status, heard,
                onBack = {
                    page = null
                    if (heard.ready) viewModel.setTuner(false)
                },
            )
            null -> if (nam.ready) {
                NamScreen(viewModel, nam, demo, offline, snackbar, onBrowse = { page = Page.BROWSE }, actions)
            } else Scaffold(
                containerColor = Color.Transparent,
                snackbarHost = { SnackbarHost(snackbar) },
                topBar = {
                    ScreenHeader(if (ready) tab.label else "FreeTheOnePedal") {
                        if (ready) StatusPill(if (demo) "Demo" else "Connected", dotColor = MaterialTheme.colorScheme.tertiary)
                        actions()
                    }
                },
                bottomBar = {
                    if (ready) {
                        FloatingBar {
                            Tab.entries.forEach { item ->
                                FloatingBarItem(selected = item == tab, label = item.label, icon = item.icon, onClick = { tab = item })
                            }
                        }
                    }
                },
            ) { padding ->
                val modifier = Modifier.padding(padding)
                if (!ready) {
                    CapturesTab(viewModel, nam, onBrowse = { page = Page.BROWSE }, modifier) {
                        ConnectPanel(viewModel, status.phase == Phase.CONNECTING, onOpenLibrary = { page = Page.LIBRARY })
                    }
                } else {
                    Crossfade(targetState = tab, modifier = modifier, label = "tab") { shown ->
                        when (shown) {
                            Tab.PLAY -> PlayTab(viewModel, status)
                            Tab.EDIT -> EditTab(viewModel, status)
                            Tab.PRESETS -> PresetsTab(viewModel, status, onOpenLibrary = { page = Page.LIBRARY })
                            Tab.PEDAL -> PedalTab(viewModel, status, onOpenLibrary = { page = Page.LIBRARY })
                        }
                    }
                }
            }
        }
    }

    Messages(viewModel, snackbar)
    BusyDialog(viewModel, plugged = !demo && (ready || heard.ready || status.phase == Phase.CONNECTING))
    RestoreDialog(viewModel, ready)
}

/** The tuner, and the menu with what belongs to the app rather than to the pedal. */
@Composable
private fun HeaderActions(firmware: String?, leave: String, onTuner: () -> Unit, onAppearance: () -> Unit, onSignOut: (() -> Unit)?, onDemo: (() -> Unit)?, onLeave: (() -> Unit)?) {
    var open by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    var credits by remember { mutableStateOf(false) }
    IconButton(onClick = onTuner) { Icon(painterResource(R.drawable.ic_tuner), "Tuner", Modifier.size(24.dp)) }
    Box {
        IconButton(onClick = { open = true }) { Icon(painterResource(R.drawable.ic_menu), "Menu", Modifier.size(24.dp)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun Item(label: String, onClick: () -> Unit) = DropdownMenuItem(
                text = { Text(label) },
                onClick = {
                    open = false
                    onClick()
                },
            )
            Item("Appearance", onAppearance)
            onSignOut?.let { Item("Sign out of TONE3000", it) }
            onDemo?.let { Item("Try the demo", it) }
            Item("About") { about = true }
            onLeave?.let { Item(leave, it) }
        }
    }
    if (about) {
        AlertDialog(
            onDismissRequest = { about = false },
            title = { Text("FreeTheOnePedal") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoRow("App", BuildConfig.VERSION_NAME)
                    firmware?.let { InfoRow("Pedal", it) }
                }
            },
            confirmButton = { TextButton(onClick = { about = false }) { Text("Close") } },
            dismissButton = {
                TextButton(onClick = {
                    about = false
                    credits = true
                }) { Text("Credits") }
            },
        )
    }
    if (credits) CreditsDialog { credits = false }
}

/** What there is to do without the pedal, above the captures. */
@Composable
private fun ConnectPanel(viewModel: MainViewModel, connecting: Boolean, onOpenLibrary: () -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = viewModel::connect, modifier = Modifier.weight(1f), enabled = !connecting) { Text(if (connecting) "Connecting" else "Connect the pedal") }
            if (connecting) CircularProgressIndicator(Modifier.size(28.dp))
        }
        NavigationRow("NAM", R.drawable.ic_tab_edit, viewModel::openOffline)
        NavigationRow("ToneX presets", R.drawable.ic_library, onOpenLibrary)
    }
}

@Composable
private fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun Messages(viewModel: MainViewModel, snackbar: SnackbarHostState) {
    val message by viewModel.message.collectAsStateWithLifecycle()
    LaunchedEffect(message) {
        val text = message ?: return@LaunchedEffect
        snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Long)
        viewModel.messageShown()
    }
}

/** Covers the screen while presets are read or written, which mustn't be mixed with anything else. */
@Composable
private fun BusyDialog(viewModel: MainViewModel, plugged: Boolean) {
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val work = busy ?: return
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(work.label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val done = work.done
                val progress = work.progress
                if (progress != null) {
                    LinearProgressIndicator(progress = { progress })
                } else if (done == null) {
                    LinearProgressIndicator()
                } else {
                    LinearProgressIndicator(progress = { done.toFloat() / work.total })
                    Text("Preset ${done + 1} of ${work.total}")
                }
                if (plugged || work.pedal) Text("Keep the pedal plugged in.")
            }
        },
        confirmButton = {},
    )
}

@Composable
private fun RestoreDialog(viewModel: MainViewModel, ready: Boolean) {
    val restoring by viewModel.restoring.collectAsStateWithLifecycle()
    val backup = restoring ?: return
    if (!ready) return
    val settings = if (backup.state != null) " and settings" else ""
    AlertDialog(
        onDismissRequest = viewModel::cancelRestore,
        title = { Text("Restore this backup?") },
        text = {
            Text("Replaces ${backup.presets.size} presets$settings on the pedal.")
        },
        confirmButton = { TextButton(onClick = viewModel::restore) { Text("Restore") } },
        dismissButton = { TextButton(onClick = viewModel::cancelRestore) { Text("Cancel") } },
    )
}
