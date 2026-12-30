package io.github.pegacha.freetheonepedal.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.freetheonepedal.R
import io.github.pegacha.freetheonepedal.nam.InstalledState
import io.github.pegacha.freetheonepedal.nam.NamEffect
import io.github.pegacha.freetheonepedal.nam.NamMode
import io.github.pegacha.freetheonepedal.nam.NamSetting
import io.github.pegacha.freetheonepedal.nam.NamSettings
import io.github.pegacha.freetheonepedal.nam.NamStatus
import java.time.LocalDate
import kotlinx.coroutines.delay

private const val MAX_VOLUME =
    "Listens as you play and raises the pedal's output, by up to 18 dB, until your loudest notes are just below clipping. " +
        "If you play harder, it comes down again.\n\n" +
        "The volume knob still works. It takes a few seconds and can get a lot louder, so start with your speakers turned down."

private const val DOUBLER_ABOUT =
    "Plays along with you, as if you had recorded the part twice.\n\n" +
        "Tightness: how closely it follows you. Down is sloppier.\n\n" +
        "Level: how loud the second take is.\n\n" +
        "Width: how far apart the two takes are, in stereo.\n\n" +
        "Mono plays both through one amp. Stereo needs headphones or a stereo cable."

private const val DROP_ABOUT =
    "Lowers your guitar by this many semitones before the amp, so you can play in a lower tuning without retuning. " +
        "The tuner still hears the real strings.\n\nIt only works with one capture at a time, and not while bypassed."

private const val INPUT_GAIN =
    "Auto listens to about five seconds of playing and sets the input so that your guitar is strong but doesn't clip.\n\n" +
        "More gain also drives the amp harder, so captures get more distorted. Reset goes back to 0 dB."

private enum class NamTab(val label: String, @DrawableRes val icon: Int) {
    PLAY("Play", R.drawable.ic_tab_play),
    EFFECTS("Effects", R.drawable.ic_tab_edit),
    CAPTURES("Captures", R.drawable.ic_tab_presets),
    PEDAL("Pedal", R.drawable.ic_tab_pedal),
}

/** What takes the place of the usual tabs while the pedal runs the NAM firmware. */
@Composable
fun NamScreen(viewModel: MainViewModel, status: NamStatus, demo: Boolean, offline: Boolean, snackbar: SnackbarHostState, onBrowse: () -> Unit, actions: @Composable () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(NamTab.PLAY) }
    BackHandler(offline, viewModel::disconnect)
    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            ScreenHeader(tab.label) {
                if (offline) StatusPill("Unplugged", dotColor = MaterialTheme.colorScheme.outline)
                else StatusPill(if (demo) "NAM demo" else "NAM", dotColor = MaterialTheme.colorScheme.tertiary)
                if (tab == NamTab.PLAY || tab == NamTab.EFFECTS) SaveSceneButton(viewModel)
                actions()
            }
        },
        bottomBar = {
            FloatingBar {
                NamTab.entries.forEach { item ->
                    FloatingBarItem(selected = item == tab, label = item.label, icon = item.icon, onClick = { tab = item })
                }
            }
        },
    ) { padding ->
        Crossfade(targetState = tab, modifier = Modifier.padding(padding), label = "tab") { shown ->
            when (shown) {
                NamTab.PLAY -> NamPlayTab(viewModel, status, offline, onOpenCaptures = { tab = NamTab.CAPTURES })
                NamTab.EFFECTS -> NamEffectsTab(viewModel, status)
                NamTab.CAPTURES -> CapturesTab(viewModel, status, onBrowse)
                NamTab.PEDAL -> if (offline) UnpluggedPedalTab(viewModel) else NamPedalTab(viewModel)
            }
        }
    }
}

@Composable
private fun NamPlayTab(viewModel: MainViewModel, status: NamStatus, offline: Boolean, onOpenCaptures: () -> Unit) {
    val mode = status.mode
    val stomp by viewModel.stomp.collectAsStateWithLifecycle()
    val playing = mode?.slots.orEmpty().filter { status.slots[it].name != null }
    TabContent {
        HighlightCard {
            val groups by viewModel.captures.collectAsStateWithLifecycle()
            val pictures = playing.mapNotNull { slot -> viewModel.pictureIn(slot, groups)?.let { it to status.slots[slot].name } }.distinctBy { it.first }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (pictures.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((file, name) in pictures) {
                            PictureView(file.asPicture(), Modifier.size(if (pictures.size == 1) 96.dp else 64.dp).clip(RoundedCornerShape(12.dp)), "Picture of $name")
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!offline) Text("Live", style = MaterialTheme.typography.labelLarge)
                    Text(
                        if (playing.isEmpty()) "No capture" else playing.joinToString(" + ") { status.slots[it].name.orEmpty() },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (!offline || status.bypassed) Text(
                        when {
                            offline -> "Bypassed"
                            !status.sound -> "Sound off"
                            status.bypassed -> "Bypassed"
                            status.volume == null -> "Volume: off"
                            else -> "Volume: ${"%.0f".format(status.volume)}dB"
                        },
                    )
                }
            }
        }
        var choosing by rememberSaveable { mutableStateOf(false) }
        val scene by viewModel.scene.collectAsStateWithLifecycle()
        OutlinedButton(onClick = { choosing = true }, modifier = Modifier.fillMaxWidth()) { Text(scene?.let { "Scene: $it" } ?: "Scenes") }
        if (choosing) ScenesDialog(viewModel, onDismiss = { choosing = false })
        if (!offline || playing.isNotEmpty()) Section(title = "Sound", icon = R.drawable.ic_level) {
            if (!offline) SwitchRow("Sound on", status.sound, onChange = viewModel::setNamSound)
            if (playing.isNotEmpty()) {
                if (stomp) SwitchRow("Stomp on", !status.bypassed) { viewModel.setNamBypass(!it) } else SwitchRow("Bypass", status.bypassed, onChange = viewModel::setNamBypass)
            }
            if (!offline) HeardRows(viewModel, status)
        }
        Section(title = "Captures", icon = R.drawable.ic_tab_presets) {
            ChoiceChips(listOf(false, true), stomp, { if (it) "Stomp" else "Regular" }, viewModel::setStomp)
            status.slots.forEachIndexed { index, slot ->
                val name = slot.name
                if (stomp && index == 1 && name != null) {
                    RemovableRow(placeName(index, true), name) { viewModel.removeCapture(index) }
                } else {
                    InfoRow(placeName(index, stomp), name ?: "Empty")
                }
                slot.cabinet?.let { RemovableRow("Cabinet", it) { viewModel.removeCabinet(index) } }
            }
            val possible = NamMode.entries.filter { choice -> (choice != NamMode.BOTH || stomp) && choice.slots.all { status.slots[it].name != null } }
            if (!stomp && possible.size > 1) ChoiceChips(possible, mode, { it.label }, viewModel::setNamMode)
            if (status.slots.all { it.name != null }) {
                val matched by viewModel.levelsMatched.collectAsStateWithLifecycle()
                SwitchRow("Match levels", matched, onChange = viewModel::setLevelsMatched)
            }
            OutlinedButton(onClick = onOpenCaptures) { Text(if (possible.isEmpty()) "Choose" else "Change") }
        }
    }
}

/** What needs the guitar to be heard. */
@Composable
private fun HeardRows(viewModel: MainViewModel, status: NamStatus) {
    val loudest by viewModel.loudest.collectAsStateWithLifecycle()
    var finding by rememberSaveable { mutableStateOf(false) }
    SwitchRow("Max volume", loudest, MAX_VOLUME) {
        viewModel.setLoudest(it)
        finding = it
    }
    if (finding && loudest) {
        FindingDialog(
            when {
                !status.sound -> "Turn the sound on first."
                status.volume == null -> "Turn up the pedal's volume knob first."
                else -> "Keep playing, as hard as you ever will, until the bar is full. It gets louder on the way."
            },
            status.raising, onDone = { finding = false },
        ) {
            finding = false
            viewModel.setLoudest(false)
        }
    }
    val gainProgress by viewModel.findingGain.collectAsStateWithLifecycle()
    status.inputGain?.let { GainRow(it, viewModel::findInputGain, viewModel::resetInputGain) }
    gainProgress?.let {
        val gain = "Input gain: ${"%+d".format(status.inputGain ?: 0)} dB"
        FindingDialog(if (it == 1f) gain else "Keep playing, as hard as you ever will, until the bar is full.", it, onCancel = viewModel::stopFindingGain)
    }
    Meter("In", status.input)
    Meter("Out", status.output)
}

@Composable
private fun GainRow(gain: Int, onFind: () -> Unit, onReset: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label("Input gain", INPUT_GAIN, Modifier.weight(1f))
        Text("${"%+d".format(gain)} dB", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (gain != 0) TextButton(onClick = onReset) { Text("Reset") }
        TextButton(onClick = onFind) { Text("Auto") }
    }
}

/** The level can only be found while there is something to hear. */
@Composable
private fun FindingDialog(message: String, found: Float?, title: String = "Play a riff", onDone: (() -> Unit)? = null, onCancel: () -> Unit) {
    val progress by animateFloatAsState(found ?: 0f, label = "progress")
    LaunchedEffect(found == 1f) {
        if (found == 1f) {
            delay(1200)
            onDone?.invoke()
        }
    }
    AlertDialog(
        // A touch beside it, with a guitar in hand, shouldn't close it.
        onDismissRequest = {},
        title = { Text(if (found == 1f) "Done" else title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Text(message)
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { if (onDone != null) TextButton(onClick = onDone) { Text("Hide") } },
        dismissButton = { if (found != 1f) TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun RemovableRow(label: String, name: String, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(name, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = onRemove) { Text("Remove") }
    }
}

@Composable
private fun Meter(label: String, level: Float) {
    // A peak is over too soon to be seen.
    val clipping = level > -1f
    var red by remember { mutableStateOf(false) }
    LaunchedEffect(clipping) {
        if (!clipping) delay(1500)
        red = clipping
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, modifier = Modifier.weight(0.15f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LinearProgressIndicator(
            progress = { ((level + 60f) / 60f).coerceIn(0f, 1f) },
            modifier = Modifier.weight(0.85f),
            color = if (red || clipping) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun NamEffectsTab(viewModel: MainViewModel, status: NamStatus) {
    val stomp by viewModel.stomp.collectAsStateWithLifecycle()
    // Of two that play at once, the one whose knobs are shown. Otherwise that is the one that plays.
    var right by rememberSaveable { mutableStateOf(false) }
    val both = status.mode == NamMode.BOTH
    val slot = status.mode?.slots?.let { if (both && right) it.last() else it.first() }?.takeIf { status.slots[it].name != null }
    var opened by rememberSaveable { mutableStateOf<Int?>(null) }
    // The pedal plays both through the effects of A.
    val owner = if (both) 0 else slot ?: 0
    val effects = NamSettings.effects(owner, status.settings.keys)
    effects.firstOrNull { NamSettings.base(it.switch) == opened }?.let {
        EffectSheet(it, status, slot, viewModel::setNamValue, onAuto = { viewModel.findGate(owner) }) { opened = null }
    }
    val gateProgress by viewModel.findingGate.collectAsStateWithLifecycle()
    gateProgress?.let {
        val threshold = effects.first { effect -> NamSettings.base(effect.switch) == NamSettings.GATE }.settings.first()
        val found = "Threshold: ${threshold.fromWire(status.settings[threshold.id] ?: 0).toInt()} dB"
        FindingDialog(if (it == 1f) found else "Leave the guitar at the volume you play at, but don't play until the bar is full.", it, "Don't play", onCancel = viewModel::stopFindingGate)
    }
    TabContent {
        if (slot != null) {
            val other = (1 - slot).takeIf { status.slots[it].name != null }
            // Both sides of a stomp share one.
            val light = NamSettings.light(if (stomp) 0 else slot)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                EditedCapture(placeName(slot, stomp), status.slots[slot].name.orEmpty(), other?.let { placeName(it, stomp) }, Modifier.weight(1f)) {
                    if (both) right = !right else viewModel.setNamMode(if (slot == 0) NamMode.B else NamMode.A)
                }
                if (light in status.settings) LightButton(status.settings[light]) { viewModel.setNamValue(light, it) }
            }
            Panel {
                val (volume, gain, bass, mid, treble) = NamSettings.amp(slot)
                Knobs(listOf(bass, mid, treble), status, 76.dp, if (mid.id in status.settings) 3 else 2, viewModel::setNamValue)
                Knobs(listOf(gain, volume), status, 100.dp, 2, viewModel::setNamValue)
            }
        }
        Panel {
            Column {
                effects.filter { it.switch in status.settings }.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        for (effect in pair) EffectCell(effect.name, status.settings[effect.switch] == 1, Modifier.weight(1f), onOpen = { opened = NamSettings.base(effect.switch) }) {
                            viewModel.setNamValue(effect.switch, if (it) 1 else 0)
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (both) Text("Shared by both captures", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        status.settings[NamSettings.DROP]?.let { DropSection(it, both) { drop -> viewModel.setNamValue(NamSettings.DROP, drop) } }
    }
}

/** Whose knobs these are. Tapping it goes to the [other], if there is one. */
@Composable
private fun EditedCapture(place: String, name: String, other: String?, modifier: Modifier, onSwitch: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .clip(shape)
            .then(if (other == null) Modifier else Modifier.border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), shape).clickable(onClickLabel = "Switch to $other", onClick = onSwitch))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(place, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (other != null) {
            Icon(painterResource(R.drawable.ic_swap), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
            Text(other, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Opens the colours. They are tried at once, so that they can be seen on the pedal. */
@Composable
private fun LightButton(chosen: Int?, onPick: (Int) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { picking = true }) {
        LightDot(chosen?.let(PedalLights::getOrNull)?.led, 28.dp, Modifier.semantics { contentDescription = "Light" })
    }
    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Light") },
            text = { LightPicker(chosen, onPick) },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
        )
    }
}

/** The name opens the knobs, the switch only switches. */
@Composable
private fun EffectCell(name: String, on: Boolean, modifier: Modifier, onOpen: () -> Unit, onChange: (Boolean) -> Unit) {
    Row(modifier.height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Knobs", onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(name, style = MaterialTheme.typography.bodyLarge, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, maxLines = 1)
            Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, onChange, Modifier.scale(0.75f).semantics { contentDescription = "$name on" })
    }
}

@Composable
private fun DropSection(drop: Int, both: Boolean, onChange: (Int) -> Unit) {
    Section(title = "Tuning", icon = R.drawable.ic_tuner) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("Drop", DROP_ABOUT, Modifier.weight(1f))
            StepButton("−", "Lower", !both && drop < 12) { onChange(drop + 1) }
            Text(
                if (drop == 0) "Off" else "−$drop",
                Modifier.width(72.dp),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            StepButton("+", "Higher", !both && drop > 0) { onChange(drop - 1) }
        }
        if (both) Text("Only with one capture at a time", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StepButton(sign: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(onClick, Modifier.size(56.dp).semantics { contentDescription = description }, enabled) {
        Text(sign, style = MaterialTheme.typography.headlineMedium)
    }
}

/** What an effect has to set. It closes with a touch beside it: a finger that slips off a knob shouldn't do that. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EffectSheet(effect: NamEffect, status: NamStatus, slot: Int?, onChange: (Int, Int) -> Unit, onAuto: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), sheetGesturesEnabled = false, dragHandle = null) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 20.dp, bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val kind = NamSettings.base(effect.switch)
            /** Where this capture has it. */
            fun own(id: Int) = if (kind == effect.switch) id else NamSettings.twin(id)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(effect.name, DOUBLER_ABOUT.takeIf { kind == NamSettings.DOUBLER }, Modifier.weight(1f), MaterialTheme.typography.titleLarge)
                if (kind == NamSettings.GATE) TextButton(onClick = onAuto) { Text("Auto") }
                Switch(status.settings[effect.switch] == 1, { onChange(effect.switch, if (it) 1 else 0) })
            }
            if (effect.name == "EQ") {
                ChoiceChips(listOf(0, 1), status.settings[own(NamSettings.EQ_POSITION)], { if (it == 0) "Before the amp" else "After the amp" }) {
                    onChange(own(NamSettings.EQ_POSITION), it)
                }
                Faders(effect.settings.known(status)) { setting, value -> onChange(setting.id, setting.toWire(value)) }
            } else {
                // Of what each capture has its own, only that of the one above.
                val mono = status.settings[own(NamSettings.DOUBLER_WIDTH)] == 0
                val settings = effect.settings.filter { it.id !in NamSettings.cabinetLevels || it.id == NamSettings.cabinetLevels[slot ?: 0] }
                    .filter { NamSettings.base(it.id) != NamSettings.DOUBLER_WIDTH || !mono }
                if (kind == NamSettings.DOUBLER) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Output", Modifier.weight(1f))
                        ChoiceChips(listOf(true, false), mono, { if (it) "Mono" else "Stereo" }) { if (it != mono) onChange(own(NamSettings.DOUBLER_WIDTH), if (it) 0 else 100) }
                    }
                }
                settings.chunked(3).forEach { Knobs(it, status, 68.dp, minOf(3, settings.size), onChange) }
                if (kind in NamSettings.single && status.mode == NamMode.BOTH) Text("Only with one capture at a time", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Knobs(settings: List<NamSetting>, status: NamStatus, size: Dp, places: Int, onChange: (Int, Int) -> Unit) =
    KnobRow(settings.known(status), size, places) { setting, value -> onChange(setting.id, setting.toWire(value)) }

/** With their values; a firmware without a setting doesn't list it. */
private fun List<NamSetting>.known(status: NamStatus) = mapNotNull { setting -> status.settings[setting.id]?.let { setting to setting.fromWire(it) } }

@Composable
private fun NamPedalTab(viewModel: MainViewModel) {
    val status by viewModel.nam.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        while (true) {
            viewModel.measureLoad()
            delay(2000)
        }
    }
    TabContent {
        Section(title = "Firmware", icon = R.drawable.ic_connection) {
            InfoRow("Running", if (status.installed) "NAM, installed" else "NAM, until power-off")
            status.load?.let { (usual, most) -> InfoRow("Processor", "$usual %, at most $most %") }
            Installing(viewModel, status)
            val backUpTo = rememberSaver(viewModel::backUpAll)
            OutlinedButton(onClick = { backUpTo("TONEX ONE full ${LocalDate.now()}.bin") }) { Text("Full backup") }
            OutlinedButton(onClick = viewModel::startOriginal) { Text("Back to IK's firmware") }
        }
        Footswitch(viewModel)
    }
}

private enum class FlashChange(val label: String) { INSTALL("Install"), UPDATE("Update"), REMOVE("Remove") }

@Composable
private fun Installing(viewModel: MainViewModel, status: NamStatus) {
    val installed by viewModel.installed.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf<FlashChange?>(null) }
    val backUpTo = rememberSaver(viewModel::install)
    val changes = when (installed) {
        InstalledState.NONE -> listOf(FlashChange.INSTALL)
        InstalledState.OLDER -> listOf(FlashChange.UPDATE, FlashChange.REMOVE)
        InstalledState.CURRENT -> listOf(FlashChange.REMOVE)
        InstalledState.UNKNOWN -> listOf(FlashChange.INSTALL, FlashChange.REMOVE)
    }
    if (status.installed && installed == InstalledState.OLDER) OutlinedButton(onClick = viewModel::tryFirmware) { Text("Try the new firmware") }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (change in changes) {
            if (change == FlashChange.REMOVE) OutlinedButton(onClick = { asking = change }) { Text(change.label) }
            else Button(onClick = { asking = change }) { Text(change.label) }
        }
    }
    val change = asking ?: return
    AlertDialog(
        onDismissRequest = { asking = null },
        title = { Text("${change.label} the NAM firmware?") },
        text = {
            Text(
                when (change) {
                    FlashChange.INSTALL -> "The pedal will start with it. First, choose where to save a full backup of the pedal (16 MB)."
                    FlashChange.UPDATE -> "Captures and settings stay."
                    FlashChange.REMOVE -> "The pedal will start with IK's again."
                } + "\n\nTurn your amp down.",
            )
        },
        confirmButton = {
            TextButton(onClick = {
                asking = null
                when (change) {
                    FlashChange.INSTALL -> backUpTo("TONEX ONE full ${LocalDate.now()}.bin")
                    FlashChange.UPDATE -> viewModel.install(null)
                    FlashChange.REMOVE -> viewModel.uninstall()
                }
            }) { Text(change.label) }
        },
        dismissButton = { TextButton(onClick = { asking = null }) { Text("Cancel") } },
    )
}

@Composable
private fun UnpluggedPedalTab(viewModel: MainViewModel) {
    TabContent {
        Panel { Button(onClick = viewModel::connect, modifier = Modifier.fillMaxWidth()) { Text("Connect the pedal") } }
        Footswitch(viewModel)
    }
}

@Composable
private fun Footswitch(viewModel: MainViewModel) {
    Section(title = "Footswitch", icon = R.drawable.ic_tab_pedal) {
        val stomp by viewModel.stomp.collectAsStateWithLifecycle()
        InfoRow("Tap", if (stomp) "Stomp on or off" else "A or B")
        InfoRow("ALT + tap", "Bypass")
        InfoRow("Hold 3 s", "Tuner")
        InfoRow("Hold 8 s", "IK's firmware")
    }
    val status by viewModel.nam.collectAsStateWithLifecycle()
    if (!status.knobsAsIk) return
    Section(title = "ALT", icon = R.drawable.ic_tab_edit) {
        InfoRow("Tap", "Gain, gate, comp, reverb")
        InfoRow("Hold 3 s", "Lock the knobs")
        InfoRow("Hold 6 s", "Setup")
    }
}
