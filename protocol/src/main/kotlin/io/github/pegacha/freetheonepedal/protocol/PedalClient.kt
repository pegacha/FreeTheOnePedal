package io.github.pegacha.freetheonepedal.protocol

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** The raw connection to a pedal: bytes out, bytes in. */
interface PedalLink {
    /** [onBytes] and [onLost] may be called from any thread. Opening again starts afresh. */
    suspend fun open(onBytes: (ByteArray) -> Unit, onLost: () -> Unit)
    suspend fun write(bytes: ByteArray)
    suspend fun close()
}

/** Something the pedal didn't do. The message is for the user. */
class PedalException(message: String) : IOException(message)

enum class Phase { OFFLINE, CONNECTING, READY }

/** What is known of the pedal right now. */
data class PedalStatus(
    val phase: Phase = Phase.OFFLINE,
    val firmware: String? = null,
    val state: PedalState? = null,
    /** By place, null until read. */
    val presets: List<PresetDetails?> = List(PRESET_COUNT) { null },
    val masterVolume: Float? = null,
) {
    val ready get() = phase == Phase.READY

    /** The preset being played, null while it is being read. */
    val active: PresetDetails? get() = state?.let { presets.getOrNull(it.activePreset) }
}

/**
 * Talks to a pedal and mirrors what it holds. The pedal answers within milliseconds but doesn't
 * number its answers, so requests go one at a time, each waiting for a message of the right type.
 */
class PedalClient(
    private val link: PedalLink,
    private val scope: CoroutineScope,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val _status = MutableStateFlow(PedalStatus())
    val status: StateFlow<PedalStatus> = _status.asStateFlow()

    /** Held for as long as a request and its answer take. */
    private val requests = Mutex()
    private val deframer = Deframer()

    private class Waiter(val accepts: (Message) -> Boolean, val answer: CompletableDeferred<Message> = CompletableDeferred())

    @Volatile private var waiter: Waiter? = null

    private data class Edit(val preset: Int, val value: Float)

    /** Values changed in the app and not sent yet: only the last of each matters. */
    private val unsent = LinkedHashMap<ValueKey, Edit>()

    /** When each value was last changed here, so that the pedal's late echoes don't move it back. */
    private val editedAt = HashMap<ValueKey, Long>()
    private val sendSignal = Channel<Unit>(Channel.CONFLATED)
    private var workers: List<Job> = emptyList()

    /** The slot to go back to when bypass, which only Stomp has, is turned off again. */
    private var slotBeforeBypass: Slot? = null

    // Connection

    suspend fun connect() {
        if (_status.value.phase != Phase.OFFLINE) return
        _status.value = PedalStatus(phase = Phase.CONNECTING)
        try {
            requests.withLock {
                openLink()
                shakeHands()
                readDetails(currentState().activePreset)
            }
            workers = listOf(scope.launch { sendEdits() }, scope.launch { readTheRest() })
            // The link can be lost while the last answers arrive.
            _status.update { if (it.phase == Phase.CONNECTING) it.copy(phase = Phase.READY) else it }
            if (!_status.value.ready) throw PedalException("The pedal was disconnected")
        } catch (e: Exception) {
            stop()
            link.close()
            throw e
        }
    }

    suspend fun disconnect() {
        if (_status.value.ready) runCatching { requests.withLock { flushEdits() } }
        stop()
        link.close()
    }

    private suspend fun openLink() {
        deframer.clear()
        link.open(onBytes = ::receive, onLost = ::stop)
    }

    /** The first messages after opening the port are often ignored, so it takes a few tries. */
    private suspend fun shakeHands() {
        repeat(HANDSHAKE_TRIES) { attempt ->
            if (attempt > 0 && attempt % TRIES_BEFORE_REOPENING == 0) {
                link.close()
                openLink()
            }
            // A pedal that is awake already may not answer this one.
            askOnce(Requests.hello(), 400) { it.type == Message.HELLO }
            if (askOnce(Requests.state(), 800) { it.type == Message.STATE } != null) {
                if (_status.value.state == null) {
                    throw PedalException("This pedal's firmware isn't one the app understands")
                }
                return
            }
        }
        throw PedalException("The pedal doesn't answer. Check that it is powered, and unplug it and plug it in again.")
    }

    private fun stop() {
        workers.forEach { it.cancel() }
        workers = emptyList()
        synchronized(unsent) {
            unsent.clear()
            editedAt.clear()
        }
        slotBeforeBypass = null
        _status.value = PedalStatus()
        waiter?.answer?.completeExceptionally(PedalException("The pedal was disconnected"))
    }

    private suspend fun readTheRest() {
        attempt { requests.withLock { ask(Requests.masterVolume(), 500, "its volume") { it.isValue(ValueKey.MasterVolume) } } }
        for (index in 0 until PRESET_COUNT) {
            if (_status.value.presets[index] == null) attempt { requests.withLock { readDetails(index) } }
        }
    }

    // What the pedal says

    private fun receive(chunk: ByteArray) {
        for (payload in deframer.add(chunk)) {
            val message = Message.parse(payload) ?: continue
            try {
                handle(message)
            } catch (_: LayoutException) {
                // Not one we understand; whoever asked for it checks what they got.
            }
            waiter?.takeIf { it.accepts(message) }?.answer?.complete(message)
        }
    }

    private fun handle(message: Message) {
        if (_status.value.phase == Phase.OFFLINE) return
        when (message.type) {
            Message.HELLO -> parseFirmware(message.body)?.let { firmware -> _status.update { it.copy(firmware = firmware) } }
            Message.STATE -> {
                val state = PedalState.parse(message.body)
                val before = _status.value.state
                _status.update { it.copy(state = state) }
                if (!state.bypass) slotBeforeBypass = null
                if (before != null && before.activePreset != state.activePreset) onPresetChanged(state.activePreset)
            }
            Message.PRESET_DETAILS -> store(PresetDetails.parse(message.body))
            Message.SINGLE_VALUE -> SingleValue.parse(message.body).let { if (!editedRecently(it.key)) apply(it.key, it.value) }
        }
    }

    /** Changed on the pedal or by us. Edits meant for the previous preset must not land on this one. */
    private fun onPresetChanged(preset: Int) {
        synchronized(unsent) {
            unsent.entries.removeAll { it.value.preset != preset && it.key != ValueKey.MasterVolume }
            editedAt.clear()
        }
        scope.launch { attempt { requests.withLock { readDetails(preset) } } }
    }

    private fun store(details: PresetDetails) {
        if (details.index !in 0 until PRESET_COUNT) return
        _status.update { status ->
            val shown = status.presets[details.index]
            val merged = if (shown != null && details.index == status.state?.activePreset) {
                // The pedal may have sent this before it got the latest edits.
                details.copy(
                    tempo = if (editedRecently(ValueKey.PresetTempo)) shown.tempo else details.tempo,
                    parameters = details.parameters.mapIndexed { index, value ->
                        if (editedRecently(ValueKey.parameter(index))) shown.parameters[index] else value
                    },
                )
            } else {
                details
            }
            status.copy(presets = status.presets.toMutableList().also { it[details.index] = merged })
        }
    }

    private fun editedRecently(key: ValueKey): Boolean = synchronized(unsent) {
        key in unsent || editedAt[key]?.let { now() - it < ECHO_MILLIS } == true
    }

    private fun apply(key: ValueKey, value: Float) = _status.update { status ->
        val active = status.active
        when {
            key == ValueKey.MasterVolume -> status.copy(masterVolume = value)
            active == null -> status
            else -> {
                val changed = when {
                    key == ValueKey.PresetTempo -> active.copy(tempo = value)
                    key.group == ValueKey.parameter(0).group && key.index in active.parameters.indices ->
                        active.copy(parameters = active.parameters.toMutableList().also { it[key.index] = value })
                    else -> active
                }
                status.copy(presets = status.presets.toMutableList().also { it[active.index] = changed })
            }
        }
    }

    // Single values: shown at once, sent as fast as the pedal takes them

    /** Changes a parameter of the active preset, its tempo, or the master volume. */
    fun setValue(key: ValueKey, value: Float) {
        val status = _status.value
        if (!status.ready || (key != ValueKey.MasterVolume && status.active == null)) return
        synchronized(unsent) {
            unsent[key] = Edit(status.state!!.activePreset, value)
            editedAt[key] = now()
        }
        apply(key, value)
        sendSignal.trySend(Unit)
    }

    private suspend fun sendEdits() {
        for (signal in sendSignal) {
            attempt { requests.withLock { flushEdits() } }
            delay(EDIT_INTERVAL_MILLIS)
        }
    }

    /** Sends what is waiting now. What arrives meanwhile is for the next round, or a drag would never let go. */
    private suspend fun flushEdits() {
        val edits = synchronized(unsent) { unsent.toList().also { unsent.clear() } }
        for ((key, edit) in edits) {
            if (key != ValueKey.MasterVolume && edit.preset != _status.value.state?.activePreset) continue
            link.write(frame(Requests.setValue(key, edit.value)))
        }
    }

    // The pedal's state

    /**
     * Applies [change] to the pedal's settings and checks that it took. The state is read again
     * first: it is written whole, and an old copy would undo what was changed on the pedal.
     */
    suspend fun changeState(change: (PedalState) -> PedalState) = requests.withLock { changeStateLocked(false, change) }

    private suspend fun changeStateLocked(evenIfSame: Boolean, change: (PedalState) -> PedalState) {
        flushEdits()
        ask(Requests.state(), 800, "its settings") { it.type == Message.STATE }
        val current = currentState()
        val wanted = change(current)
        if (wanted == current && !evenIfSame) return
        val reported = askOnce(Requests.setState(wanted.body), 1500) {
            it.type == Message.STATE && runCatching { PedalState.parse(it.body).matches(wanted) }.getOrDefault(false)
        }
        if (reported == null) {
            ask(Requests.state(), 800, "its settings") { it.type == Message.STATE }
            if (!currentState().matches(wanted)) throw PedalException("The pedal didn't accept the change")
        }
        readDetails(currentState().activePreset)
    }

    suspend fun selectSlot(slot: Slot) = changeState { it.withActiveSlot(slot) }

    /** Puts [preset] in [slot] and plays it. */
    suspend fun play(preset: Int, slot: Slot) = changeState { it.withPreset(slot, preset).withActiveSlot(slot).withBypass(false) }

    /** From A or B, bypass borrows Stomp mode and then goes back. The preset in Stomp stays. */
    suspend fun setBypass(on: Boolean) = requests.withLock {
        val back = slotBeforeBypass
        val from = currentState().activeSlot
        changeStateLocked(false) {
            if (on) it.withActiveSlot(Slot.STOMP).withBypass(true) else it.withBypass(false).withActiveSlot(back ?: it.activeSlot)
        }
        slotBeforeBypass = if (on && from != Slot.STOMP) from else if (on) back else null
    }

    private fun currentState() = _status.value.state ?: throw PedalException("The pedal is not connected")

    // Presets

    /** Reads a stored preset with its tone model. */
    suspend fun readPreset(index: Int): Preset = requests.withLock {
        flushEdits()
        readPresetLocked(index)
    }

    /**
     * Stores [preset] at [index] and reads it back to check. What was there is handed to
     * [keep] first; if that fails, nothing is written.
     */
    suspend fun writePreset(preset: Preset, index: Int, keep: suspend (Preset) -> Unit) = requests.withLock {
        flushEdits()
        writePresetLocked(preset, index, keep)
        if (currentState().activePreset == index) {
            // Setting the state again makes the pedal load what is stored there now.
            changeStateLocked(evenIfSame = true) { it }
        }
    }

    suspend fun renamePreset(index: Int, name: String, keep: suspend (Preset) -> Unit) =
        writePreset(readPreset(index).renamed(name), index, keep)

    private suspend fun readPresetLocked(index: Int): Preset {
        val answer = ask(Requests.preset(index), 4000, "preset ${index + 1}") {
            it.type == Message.PRESET && it.body.getOrNull(3)?.toInt() == index
        }
        return try {
            Preset.parse(answer.body)
        } catch (e: LayoutException) {
            throw PedalException("Preset ${index + 1} isn't in a form the app understands (${e.message})")
        }
    }

    private suspend fun writePresetLocked(preset: Preset, index: Int, keep: suspend (Preset) -> Unit) {
        val before = readPresetLocked(index)
        if (before.sameContent(preset)) return
        keep(before)
        link.write(frame(Requests.setPreset(preset.at(index).body)))
        // Storing takes the pedal a moment, during which it may answer with the old one or not at all.
        repeat(VERIFY_TRIES) {
            delay(VERIFY_INTERVAL_MILLIS)
            val stored = askOnce(Requests.preset(index), 4000) {
                it.type == Message.PRESET && it.body.getOrNull(3)?.toInt() == index
            }?.let { runCatching { Preset.parse(it.body) }.getOrNull() }
            if (stored?.sameContent(preset) == true) {
                synchronized(unsent) { editedAt.clear() }
                readDetails(index)
                return
            }
        }
        throw PedalException("Preset ${index + 1} didn't store correctly. The previous one is saved in the app's library.")
    }

    private suspend fun readDetails(index: Int) {
        ask(Requests.presetDetails(index), 1000, "preset ${index + 1}") {
            it.type == Message.PRESET_DETAILS && it.body.getOrNull(3)?.toInt() == index
        }
        if (_status.value.presets[index] == null) throw PedalException("Preset ${index + 1} isn't in a form the app understands")
    }

    // Asking

    private suspend fun ask(request: ByteArray, timeoutMillis: Long, what: String, accepts: (Message) -> Boolean): Message {
        repeat(ASK_TRIES) { askOnce(request, timeoutMillis, accepts)?.let { return it } }
        throw PedalException("The pedal didn't send $what")
    }

    /** Null if no acceptable answer comes in time. Only with [requests] held. */
    private suspend fun askOnce(request: ByteArray, timeoutMillis: Long, accepts: (Message) -> Boolean): Message? {
        if (_status.value.phase == Phase.OFFLINE) throw PedalException("The pedal is not connected")
        val waiting = Waiter(accepts)
        waiter = waiting
        try {
            link.write(frame(request))
            return withTimeoutOrNull(timeoutMillis) { waiting.answer.await() }
        } finally {
            waiter = null
        }
    }

    /** For work nobody waits for: a failure shows as something missing, or as the link being lost. */
    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
        }
    }

    private fun Message.isValue(key: ValueKey) =
        type == Message.SINGLE_VALUE && runCatching { SingleValue.parse(body).key == key }.getOrDefault(false)

    private companion object {
        const val HANDSHAKE_TRIES = 12
        const val TRIES_BEFORE_REOPENING = 3
        const val ASK_TRIES = 3
        const val EDIT_INTERVAL_MILLIS = 30L
        const val ECHO_MILLIS = 1500L
        const val VERIFY_TRIES = 6
        const val VERIFY_INTERVAL_MILLIS = 400L
    }
}
