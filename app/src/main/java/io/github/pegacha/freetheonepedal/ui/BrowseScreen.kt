package io.github.pegacha.freetheonepedal.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.freetheonepedal.R
import io.github.pegacha.freetheonepedal.captures.Gear
import io.github.pegacha.freetheonepedal.captures.Kind
import io.github.pegacha.freetheonepedal.captures.Tone3000
import io.github.pegacha.freetheonepedal.captures.ToneFile
import io.github.pegacha.freetheonepedal.captures.ToneInfo
import io.github.pegacha.freetheonepedal.captures.ToneOrder

/** Looking around on TONE3000. */
@Composable
fun BrowseScreen(viewModel: MainViewModel, snackbar: SnackbarHostState, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()
    val hasKey by viewModel.hasToneKey.collectAsStateWithLifecycle()
    val open = rememberPageOpener()
    val trial by viewModel.trial.collectAsStateWithLifecycle()
    val nam by viewModel.nam.collectAsStateWithLifecycle()
    val offline by viewModel.offline.collectAsStateWithLifecycle()
    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { ScreenHeader("TONE3000") { TextButton(onClick = onBack) { Text("Back") } } },
        bottomBar = {
            trial?.let {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Trying ${it.file.name}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = viewModel::stopTrying) { Text("Stop") }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
            fun signIn() = viewModel.signInPage()?.let { open(it.toString()) }
            if (signedIn) Tones(viewModel)
            else if (hasKey) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Button(onClick = { signIn() }) { Text("Sign in") }
                TextButton(onClick = viewModel::forgetToneKey) { Text("Change key") }
            }
            else KeyForm(onGet = { open(Tone3000.SETTINGS) }) {
                viewModel.setToneKey(it)
                signIn()
            }
        }
    }
    val tone by viewModel.tone.collectAsStateWithLifecycle()
    tone?.let { shown ->
        ToneDialog(
            shown, trial?.file, silent = !nam.sound,
            onDismiss = viewModel::closeTone,
            onSound = { viewModel.setNamSound(true) },
            onTry = if (nam.ready && !offline) ({ viewModel.tryOut(shown.info, it) }) else null,
            onDownload = { viewModel.download(shown.info, it) },
        )
    }
}

/** TONE3000 gives each user a key of their own; the app comes without one. */
@Composable
private fun KeyForm(onGet: () -> Unit, onKey: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val key = text.trim()
    Column(Modifier.padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("1. Log in to TONE3000 and create an API key in its settings.")
        OutlinedButton(onClick = onGet) { Text("Open TONE3000") }
        Text("2. Paste the publishable key here.")
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(Tone3000.KEY_START + "…") },
            isError = key.startsWith(Tone3000.SECRET_START),
            supportingText = if (key.startsWith(Tone3000.SECRET_START)) ({ Text("That's the secret key. Keep it to yourself.") }) else null,
            singleLine = true,
        )
        Button(onClick = { onKey(key) }, enabled = Tone3000.isKey(key)) { Text("Sign in") }
    }
}

@Composable
private fun Tones(viewModel: MainViewModel) {
    val found by viewModel.browsing.collectAsStateWithLifecycle()
    val query = found.query
    LaunchedEffect(Unit) { if (found.page == 0 && !found.loading) viewModel.search(query) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column {
                var text by remember { mutableStateOf(query.text) }
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        viewModel.search(query.copy(text = it))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                    singleLine = true,
                )
                ChoiceChips(Kind.entries, query.kind, { it.label }) { viewModel.search(query.copy(kind = it, gear = null)) }
                if (query.kind == Kind.NAM) {
                    val gears = listOf(null, Gear.AMP, Gear.AMP_CAB, Gear.PEDAL, Gear.OUTBOARD)
                    MenuRow("Gear", gears.map { it?.label ?: "All" }, gears.indexOf(query.gear)) { viewModel.search(query.copy(gear = gears[it])) }
                }
                MenuRow("Show", ToneOrder.entries.map { it.label }, query.order.ordinal) { viewModel.search(query.copy(order = ToneOrder.entries[it])) }
            }
        }
        items(found.tones, key = { it.id }) { tone -> ToneCard(tone, viewModel) }
        item(key = found.page) {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                when {
                    found.problem != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(found.problem.orEmpty())
                        OutlinedButton(onClick = { viewModel.search(query) }) { Text("Try again") }
                    }
                    found.loading -> CircularProgressIndicator()
                    found.more -> LaunchedEffect(found.page) { viewModel.searchMore() }
                    found.tones.isEmpty() -> Text("Nothing found")
                }
            }
        }
    }
}

@Composable
private fun ToneCard(tone: ToneInfo, viewModel: MainViewModel) {
    fun picture(address: String?) = address?.let { Picture(it) { viewModel.pictureOrNull(it) } }
    CaptureCard(tone.title, tone.kind, tone, tone.files, picture(tone.image), picture(tone.avatar), onClick = { viewModel.openTone(tone) })
}

@Composable
private fun ToneDialog(
    tone: OpenTone,
    trying: ToneFile?,
    silent: Boolean,
    onDismiss: () -> Unit,
    onSound: () -> Unit,
    onTry: ((ToneFile) -> Unit)?,
    onDownload: (List<ToneFile>) -> Unit,
) {
    val files = tone.files
    var chosen by remember(files) { mutableStateOf(files.orEmpty().take(1).toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tone.info.title) },
        text = {
            when {
                files == null -> LinearProgressIndicator()
                files.isEmpty() -> Text("Nothing the pedal can play")
                else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    if (files.size > 1) item { FileRow("All ${files.size}", chosen.size == files.size) { chosen = if (chosen.size == files.size) emptySet() else files.toSet() } }
                    items(files) { file ->
                        FileRow(file.name, file in chosen, onTry = onTry?.let { { it(file) } }, trying = file == trying) { chosen = if (file in chosen) chosen - file else chosen + file }
                    }
                    if (trying in files && silent) item { SwitchRow("Sound on", false) { onSound() } }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDownload(files.orEmpty().filter { it in chosen }) }, enabled = chosen.isNotEmpty()) { Text("Download") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun FileRow(name: String, checked: Boolean, onTry: (() -> Unit)? = null, trying: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (onTry != null) TextButton(onClick = onTry, enabled = !trying) { Text(if (trying) "Trying" else "Try") }
    }
}
