package io.github.pegacha.freetheonepedal.nam

import io.github.pegacha.freetheonepedal.protocol.PedalException
import io.github.pegacha.freetheonepedal.protocol.PedalLink
import io.github.pegacha.freetheonepedal.protocol.Phase
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * One of the two places for a capture and its cabinet. Null is empty. [loudness] is what the capture
 * made of NAM's test recording, in dB, if its file told.
 */
data class NamSlot(val name: String? = null, val cabinet: String? = null, val loudness: Float? = null)

/** Which captures sound. Numbers as the firmware has them. */
enum class NamMode(val label: String, val wire: Int, val slots: List<Int>) {
    A("A", 1, listOf(0)),
    B("B", 2, listOf(1)),
    BOTH("A left, B right", 3, listOf(0, 1)),
}

/** What is known of a pedal running the NAM firmware. */
data class NamStatus(
    val phase: Phase = Phase.OFFLINE,
    val slots: List<NamSlot> = listOf(NamSlot(), NamSlot()),
    val settings: Map<Int, Int> = emptyMap(),
    val sound: Boolean = false,
    /** How much of its time the pedal needs for the sound, on average and at most, in percent. */
    val load: Pair<Int, Int>? = null,
    /** Loudest input and output lately, in dB below the most the pedal can handle. */
    val input: Float = SILENCE,
    val output: Float = SILENCE,
    /** Where the pedal's volume knob stands, in dB; null when all the way down. */
    val volume: Float? = null,
    /** What the tuner hears, in Hz. */
    val pitch: Float? = null,
    /** How far the search for the highest output is, up to 1; null while that is off. */
    val raising: Float? = null,
    /** What the pedal adds to the guitar before anything else, in dB. The pedal forgets it without power. */
    val inputGain: Int? = null,
    /** Whether the firmware was started by the pedal itself, not by an app. */
    val installed: Boolean = false,
    /** Its knobs do what they do in IK's firmware; before, the left one was the gain. */
    val knobsAsIk: Boolean = true,
    /** Checksums of the parts of the pedal's flash that tell what is installed; empty if the firmware can't say. */
    val flash: Map<Int, Int> = emptyMap(),
) {
    val ready: Boolean get() = phase == Phase.READY
    val mode: NamMode? get() = NamMode.entries.firstOrNull { it.wire == settings[NamSettings.MODE] }
    val tuning: Boolean get() = (settings[NamSettings.TUNER] ?: 0) != 0
    /** Whether a tap turns the sound on and off, rather than changing between A and B. */
    val stomp: Boolean get() = settings[NamSettings.STOMP] == 1
    val bypassed: Boolean get() = settings[NamSettings.BYPASS] == 1

    companion object {
        const val SILENCE = -120f
    }
}

/**
 * Talks to the NAM firmware (tonex-one-cfw), whose USB port takes short text commands and keeps
 * reporting in lines of text. A pedal that has the firmware installed keeps by itself what it is given;
 * nothing here makes it write.
 */
class NamClient(private val link: PedalLink, private val scope: CoroutineScope) {
    private val _status = MutableStateFlow(NamStatus())
    val status: StateFlow<NamStatus> = _status.asStateFlow()

    private val lines = MutableSharedFlow<String>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val partial = StringBuilder()

    /** A capture on its way mustn't be interrupted by anything else. */
    private val writing = Mutex()

    private val moved = LinkedHashMap<Int, Int>()
    private var sender: Job? = null

    /** Changes the pedal has counted, such as a turned knob, to know when to ask again. */
    private var changes: String? = null

    private val loudest = Loudest()

    /** Keeps the output as high as the playing allows. Turning it off goes back to the firmware's own level. */
    @Volatile
    var isLoudest = false
        set(on) {
            if (field == on) return
            field = on
            loudest.restart(now())
            _status.update { it.copy(raising = if (on) 0f else null) }
            if (!on) setValue(NamSettings.output.id, 0)
        }

    private fun now() = System.nanoTime() / 1_000_000

    suspend fun connect() {
        _status.value = NamStatus(phase = Phase.CONNECTING)
        try {
            link.open(::received, ::lost)
            val controls = firstAnswer()
            // Already playing if the app was only away for a moment.
            if (field(controls, "on") != "1") prepare()
            ask("!sBTS") { it.startsWith("SEL ") }
            ask("!sULS", ::isLastSlot)
            ask("!Q") { it.startsWith("CODEC ") }
            // Older firmware doesn't answer the first three.
            ask("!JM000!JMfc0!JMfd0!sPRM!sCTS!sMT1") { it.startsWith("PRM ") }
            _status.update { it.copy(phase = Phase.READY) }
        } catch (e: Throwable) {
            disconnect()
            throw e
        }
    }

    /** Right after its port opens, the pedal can miss a question. */
    private suspend fun firstAnswer(): String {
        repeat(3) {
            try {
                return writing.withLock { exchange("!sCTS", 1500) { it.startsWith("CTL ") } }
            } catch (e: PedalException) {
                if (_status.value.phase == Phase.OFFLINE) throw e
            }
        }
        return ask("!sCTS") { it.startsWith("CTL ") }
    }

    /** What the firmware does by itself when it starts from the pedal's storage: 48 kHz, its controls on. */
    private suspend fun prepare() {
        ask("!O0!~48") { it.startsWith("DSP rate=48000 ") }
        ask("!Q") { it.startsWith("AUDIO ") && " ready=1 " in it && " i2cerr=0 " in it }
        // -18 dB is the level captures are made for; it would restart after 20 minutes without z999.
        ask("!l-18!z999!s+00!r0!m1") { it.startsWith("DSP ") && "mode=deferred" in it && "proc=bypass" in it }
        ask("!sCT1!sCTS") { it.startsWith("CTL on=1") }
    }

    suspend fun disconnect() {
        sender?.cancel()
        synchronized(moved) { moved.clear() }
        link.close()
        synchronized(partial) { partial.clear() }
        changes = null
        _status.value = NamStatus()
    }

    /** Goes back to IK's firmware. The pedal leaves the USB port and comes back. */
    suspend fun leave() {
        // Without "BTT" a pedal that has this firmware installed would start that.
        writing.withLock { link.write("!O0!sBTT".toByteArray()) }
        delay(100)
        disconnect()
    }

    /** From a firmware an app started to the one that is stored on the pedal. It leaves the USB port and comes back. */
    suspend fun startInstalled() {
        writing.withLock { link.write("!O0!sBTN".toByteArray()) }
        delay(100)
        disconnect()
    }

    suspend fun load(slot: Int, capture: NamCapture, name: String) {
        writing.withLock {
            frame(slot, 'U', capture.payload)
            frame(slot, 'u', capture.description(name))
            exchange("!sU${slot}A", 8000) { it.startsWith("SLOT slot=$slot action=A ") }
                .let { if (!it.endsWith(" ok")) throw PedalException("The pedal didn't take the capture") }
        }
        ask("!sULS", ::isLastSlot)
        loudest.restart(now())
        if (_status.value.mode == null) setMode(if (slot == 0) NamMode.A else NamMode.B)
    }

    /** If it was playing, the guitar goes through as it is. */
    suspend fun remove(slot: Int) {
        val answer = ask("!sU${slot}X") { it.startsWith("SLOT slot=$slot action=X ") }
        if (!answer.endsWith(" ok")) throw PedalException("The pedal is busy. Try again.")
        ask("!sULS", ::isLastSlot)
        ask("!sPRM") { it.startsWith("PRM ") }
    }

    suspend fun loadCabinet(slot: Int, cabinet: Cabinet, name: String) {
        val payload = cabinet.payload(name)
        val place = "ab"[slot]
        val mine = "IRUPLOAD slot=$place "
        writing.withLock {
            val header = ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN)
                .put('!'.code.toByte()).put('U'.code.toByte()).put(place.code.toByte())
                .putInt(payload.size).putInt(NamCapture.checksum(payload)).array()
            if (" ready " !in exchange(header, 6000) { it.startsWith(mine) }) throw PedalException("The pedal didn't take the cabinet")
            if (" ok " !in exchange(payload, 6000) { it.startsWith(mine) }) throw PedalException("The cabinet was damaged on its way. Try again.")
        }
        cabinetAction(slot, 'A')
    }

    suspend fun removeCabinet(slot: Int) = cabinetAction(slot, 'X')

    private suspend fun cabinetAction(slot: Int, action: Char) {
        val answer = ask("!sU${"ab"[slot]}$action") { it.startsWith("IRSLOT slot=${"ab"[slot]} action=$action ") }
        if (!answer.endsWith(" ok")) throw PedalException("The pedal is busy. Try again.")
        ask("!sULS", ::isLastSlot)
        loudest.restart(now())
    }

    private fun isLastSlot(line: String) = line.startsWith("IRSLOT {") && "\"slot\":\"b\"" in line

    private suspend fun frame(slot: Int, kind: Char, payload: ByteArray) {
        val header = ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN)
            .put('!'.code.toByte()).put(kind.code.toByte()).put('0'.code.plus(slot).toByte())
            .putInt(payload.size).putInt(NamCapture.checksum(payload)).array()
        val mine = "UPLOAD slot=$slot kind=$kind "
        fun isAnswer(line: String) = line.startsWith(mine) || line.startsWith("UPLOAD slot=255 ")
        if (" ready " !in exchange(header, 8000, ::isAnswer)) throw PedalException("The pedal didn't take the capture")
        val done = exchange(payload, 8000, ::isAnswer)
        val crc = field(done, "crc")?.toLongOrNull(16)?.toInt()
        if (" ok " !in done || crc != NamCapture.checksum(payload)) throw PedalException("The capture was damaged on its way. Try again.")
    }

    suspend fun setMode(mode: NamMode) {
        mode.slots.firstOrNull { _status.value.slots[it].name == null }?.let { throw PedalException("There is no capture in ${"AB"[it]} yet") }
        change(NamSettings.MODE, mode.wire)
    }

    /** How much each capture must be turned down for both to be as loud. Null if that can't be known. */
    fun matchingLevels(): List<Float>? {
        val loudness = _status.value.slots.map { it.loudness ?: return null }
        return loudness.map { loudness.min() - it }
    }

    suspend fun measureLoad() {
        ask("!sVST") { it.startsWith("KS ") }
    }

    /** Everything a scene remembers of the settings: all but the tuner's, and the input gain, which it has apart. */
    fun sceneSettings(): Map<Int, Int> = _status.value.settings - setOf(NamSettings.TUNER, NamSettings.tunerReference.id, NamSettings.INPUT_GAIN)

    /** What isn't known to this firmware is left out; the mode is for [setMode], once the captures are in. */
    suspend fun applySettings(settings: Map<Int, Int>) {
        for ((id, value) in NamSettings.forBoth(settings)) {
            val now = sceneSettings()[id] ?: continue
            if (id != NamSettings.MODE && now != value) change(id, value)
        }
    }

    suspend fun setLevels(levels: List<Float>) = levels.forEachIndexed { slot, level ->
        val setting = NamSettings.level(slot)
        val value = setting.toWire(level)
        if (_status.value.settings[setting.id] != value) change(setting.id, value)
    }

    /**
     * Listens to about five seconds of playing and sets the input gain by its loudest peak. [onProgress]
     * goes up to 1. Returns the gain.
     */
    suspend fun findInputGain(onProgress: (Float) -> Unit): Int {
        while (true) {
            var peak = NamStatus.SILENCE
            var heard = 0
            onProgress(0f)
            lines.first { line ->
                val now = if (line.startsWith("MTR ")) level(field(line, "in")) else NamStatus.SILENCE
                if (now > INPUT_PLAYING) {
                    peak = maxOf(peak, now)
                    onProgress(++heard / INPUT_ENOUGH.toFloat())
                }
                // Past the top there is no telling how far.
                heard >= INPUT_ENOUGH || now > INPUT_CLIPPING
            }
            val current = _status.value.inputGain ?: throw PedalException("The pedal didn't tell its input gain")
            val clipped = peak > INPUT_CLIPPING
            val best = if (clipped) current - 6 else current + floor((INPUT_TARGET - peak) / GAIN_STEP).toInt() * GAIN_STEP
            val gain = best.coerceIn(INPUT_GAINS)
            if (gain != current) withContext(NonCancellable) { setInputGain(gain) }
            if (!clipped || gain == INPUT_GAINS.first) return gain
            delay(300)
        }
    }

    /**
     * Listens to about five seconds of nobody playing and sets the gate of [slot] to shut that out, and on. Starts
     * again after a note. [onProgress] goes up to 1. Returns the threshold.
     */
    suspend fun findGate(slot: Int, onProgress: (Float) -> Unit): Int {
        val threshold = NamSettings.effects(slot, _status.value.settings.keys).first { NamSettings.base(it.switch) == NamSettings.GATE }
            .let { gate -> gate.switch to gate.settings.first { NamSettings.base(it.id) == NamSettings.gateThreshold.id } }
        while (true) {
            val heard = mutableListOf<Float>()
            var count = 0
            onProgress(0f)
            lines.first { line ->
                if (line.startsWith("MTR ")) {
                    // The hand has just left the strings.
                    if (++count > NOISE_SKIPPED) heard += level(field(line, "in"))
                    onProgress(count / (NOISE_SKIPPED + NOISE_ENOUGH + 1f))
                }
                heard.size >= NOISE_ENOUGH
            }
            heard.sort()
            // Without the odd click.
            val noise = heard[heard.size * 95 / 100]
            if (noise - heard[heard.size / 2] > NOISE_STEADY) continue
            val (switch, setting) = threshold
            val value = setting.range.round((ceil(noise) + GATE_CLOSES_BELOW + GATE_MARGIN).coerceIn(setting.range.min, setting.range.max))
            withContext(NonCancellable) {
                setValue(setting.id, setting.toWire(value))
                setValue(switch, 1)
            }
            onProgress(1f)
            return value.toInt()
        }
    }

    /** Silent while it changes. Only this one register of the converter is touched, and it is read back. */
    suspend fun setInputGain(gain: Int) {
        require(gain in INPUT_GAINS && gain % GAIN_STEP == 0)
        val before = registers(ask("!Q") { it.startsWith("CODEC ") })
        val known = before?.size == 21 && before.subList(0, 4) == listOf(0x37, 0xFD, 0x1C, 0) && before[11] == 0 && before[GAIN_REGISTER] shr 4 <= 11
        if (!known) throw PedalException("The pedal's input isn't set up as expected")
        val old = before!![GAIN_REGISTER]
        val new = ((gain - INPUT_GAINS.first) / GAIN_STEP shl 4) or (old and 15)
        val sound = _status.value.sound
        // The captures get that much more to play with, so the output mustn't stay as high.
        val output = _status.value.settings[NamSettings.output.id] ?: 0
        val more = gain - ((old shr 4) * GAIN_STEP + INPUT_GAINS.first)
        if (more > 0 && output > 0) setValue(NamSettings.output.id, maxOf(0, output - more * 10))
        setSound(false)
        writing.withLock { link.write("!W%02x%02x".format(GAIN_REGISTER, new).toByteArray()) }
        delay(250)
        val after = registers(ask("!Q") { it.startsWith("CODEC ") })
        if (after != before.toMutableList().also { it[GAIN_REGISTER] = new }) {
            writing.withLock { link.write("!O0!W%02x%02x".format(GAIN_REGISTER, old).toByteArray()) }
            throw PedalException("The input gain didn't change as it should. The sound is off to be safe.")
        }
        loudest.restart(now())
        if (sound) setSound(true)
    }

    private fun registers(line: String): List<Int>? = line.split(' ').drop(1).map { it.toIntOrNull(16) ?: return null }

    suspend fun setStomp(on: Boolean) = change(NamSettings.STOMP, if (on) 1 else 0)

    suspend fun setBypass(on: Boolean) = change(NamSettings.BYPASS, if (on) 1 else 0)

    suspend fun setCabinetOn(on: Boolean) = change(NamSettings.CABINET, if (on) 1 else 0)

    suspend fun setTuner(on: Boolean, muted: Boolean = true) = change(NamSettings.TUNER, if (!on) 0 else if (muted) 1 else 2)

    suspend fun setSound(on: Boolean) {
        ask(if (on) "!O1" else "!O0") { it.startsWith("[a ") && (if (on) "out=ON" else "out=muted") in it }
    }

    private suspend fun change(id: Int, value: Int) {
        ask(token(id, value)) { it.startsWith("PRM ") && settings(it)[id] == value }
    }

    /** For a slider: shown at once, and sent as fast as the pedal follows. */
    fun setValue(id: Int, value: Int) {
        _status.update { it.copy(settings = it.settings + (id to value)) }
        if (id !in SAME_SOUND) loudest.restart(now())
        synchronized(moved) {
            moved[id] = value
            if (sender?.isActive == true) return
            sender = scope.launch { sendMoved() }
        }
    }

    private suspend fun sendMoved() {
        while (true) {
            val next = synchronized(moved) {
                if (moved.isEmpty()) {
                    sender = null
                    return
                }
                moved.entries.joinToString("") { (id, value) -> token(id, value) }.also { moved.clear() }
            }
            try {
                writing.withLock { link.write(next.toByteArray()) }
            } catch (_: PedalException) {
                // Unplugged: the link tells.
            }
            delay(40)
        }
    }

    private fun token(id: Int, value: Int) = "!#%02x%04x".format(id, value and 0xFFFF)

    // Asking

    private suspend fun ask(command: String, isAnswer: (String) -> Boolean): String = writing.withLock { exchange(command, 6000, isAnswer) }

    private suspend fun exchange(command: String, timeout: Long, isAnswer: (String) -> Boolean) = exchange(command.toByteArray(), timeout, isAnswer)

    private suspend fun exchange(bytes: ByteArray, timeout: Long, isAnswer: (String) -> Boolean): String = coroutineScope {
        // Listening before asking, as the answer can be quicker than this returns.
        val answer = async(start = CoroutineStart.UNDISPATCHED) { lines.first(isAnswer) }
        try {
            for (start in bytes.indices step PIECE) link.write(bytes.copyOfRange(start, minOf(start + PIECE, bytes.size)))
            withTimeoutOrNull(timeout) { answer.await() } ?: throw PedalException("The pedal didn't answer")
        } finally {
            answer.cancel()
        }
    }

    // Hearing

    private fun received(bytes: ByteArray) {
        val complete = mutableListOf<String>()
        synchronized(partial) {
            for (byte in bytes) {
                if (byte == '\n'.code.toByte()) {
                    complete += partial.toString().trim()
                    partial.clear()
                } else if (partial.length < 4096) {
                    partial.append((byte.toInt() and 0xFF).toChar())
                }
            }
        }
        for (line in complete) {
            apply(line)
            lines.tryEmit(line)
        }
    }

    private fun apply(line: String) {
        when (line.substringBefore(' ')) {
            "KS" -> {
                // Of the 400000 cycles there are for 32 samples. Interruptions by the audio itself are counted in.
                fun percent(kind: String) = field(line, "proc_$kind")?.toIntOrNull()?.div(4000) ?: 0
                _status.update { it.copy(load = percent("avg") to percent("max")) }
            }
            "MTR" -> {
                _status.update {
                    it.copy(input = level(field(line, "in")), output = maxOf(level(field(line, "l")), level(field(line, "r"))))
                }
                val counted = field(line, "chg")
                if (changes != null && counted != changes) {
                    loudest.settle(now())
                    scope.launch { refresh() }
                }
                changes = counted
                beLoudest()
            }
            // A slider being moved is ahead of what the pedal says.
            "PRM" -> {
                val before = _status.value.settings
                _status.update { it.copy(settings = settings(line) + synchronized(moved) { moved.toMap() }) }
                val changed = _status.value.settings.filter { (id, value) -> before[id] != value }.keys
                if ((changed - SAME_SOUND).isNotEmpty()) loudest.restart(now())
            }
            "TUN" -> _status.update { it.copy(pitch = field(line, "hz")?.toIntOrNull()?.takeIf { hz -> hz > 0 }?.div(100f)) }
            "[a" -> _status.update { it.copy(sound = "out=ON" in line) }
            "CODEC" -> registers(line)?.getOrNull(GAIN_REGISTER)?.let { value ->
                _status.update { it.copy(inputGain = (value shr 4) * GAIN_STEP + INPUT_GAINS.first) }
            }
            "SEL" -> _status.update { it.copy(installed = field(line, "pedal") == "1") }
            "CTL" -> {
                val tenths = field(line, "vol")?.substringBefore("dB")?.toIntOrNull() ?: return
                _status.update { it.copy(volume = if (tenths <= -600) null else tenths / 10f, knobsAsIk = field(line, "drive") == null) }
            }
            "A2SLOT", "IRSLOT" -> applySlot(line)
            "FLM" -> {
                val words = line.trim().split(' ')
                val first = words.getOrNull(1)?.toIntOrNull(16) ?: return
                val sums = words.drop(2).mapNotNull { it.toLongOrNull(16)?.toInt() }
                _status.update { it.copy(flash = it.flash + sums.mapIndexed { index, sum -> first + index to sum }) }
            }
        }
    }

    private fun beLoudest() {
        val now = _status.value
        val volume = now.volume ?: return
        if (!isLoudest || !now.sound || now.tuning) return
        val level = NamSettings.output.fromWire(now.settings[NamSettings.output.id] ?: return)
        loudest.hear(now.output, volume, level, now())?.let {
            // Down to the tenth below.
            setValue(NamSettings.output.id, (it * 10 + 0.01f).toInt())
            loudest.settle(now())
        }
        _status.update { it.copy(raising = if (isLoudest) loudest.progress else null) }
    }

    private fun applySlot(line: String) {
        val slot = try {
            Json.parseToJsonElement(line.substringAfter(' ')) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return
        fun text(key: String) = (slot[key] as? JsonPrimitive)?.content.orEmpty()
        val cabinet = line.startsWith("IR")
        val index = if (cabinet) "ab".indexOf(text("slot")) else text("slot").toIntOrNull() ?: return
        val name = if ((slot["valid"] as? JsonPrimitive)?.booleanOrNull == true) text("name").ifEmpty { "No name" } else null
        val told = name != null && (text("flags").toIntOrNull() ?: 0) and NamCapture.HAS_LOUDNESS != 0
        val loudness = if (told) text("loudness_milli").toIntOrNull()?.div(1000f) else null
        _status.update { status ->
            status.copy(slots = status.slots.mapIndexed { i, old -> if (i != index) old else if (cabinet) old.copy(cabinet = name) else old.copy(name = name, loudness = loudness) })
        }
    }

    /** After something was changed on the pedal itself. */
    private suspend fun refresh() {
        try {
            writing.withLock { link.write("!sPRM!sCTS".toByteArray()) }
        } catch (_: PedalException) {
            // Unplugged: the link tells.
        }
    }

    private fun lost() {
        _status.value = NamStatus()
    }

    private companion object {
        private const val GAIN_REGISTER = 4
        private const val GAIN_STEP = 3
        private val INPUT_GAINS = -6..27
        /** Where the loudest peak goes at most; it ends up to 3 dB lower. Harder playing still fits above. */
        private const val INPUT_TARGET = -9f
        private const val INPUT_PLAYING = -45f
        private const val INPUT_CLIPPING = -0.5f
        private const val INPUT_ENOUGH = 100

        /** In meter readings, of 50 ms. */
        private const val NOISE_SKIPPED = 20
        private const val NOISE_ENOUGH = 80
        /** Noise stays about as loud, in dB; notes don't. */
        private const val NOISE_STEADY = 12f
        /** The gate opens at its threshold but only closes this much lower. */
        private const val GATE_CLOSES_BELOW = 6f
        private const val GATE_MARGIN = 2f

        /** What can change without making what the loudest peaks were worthless: both captures count as one. */
        private val SAME_SOUND = setOf(NamSettings.output.id, NamSettings.MODE, NamSettings.BYPASS, NamSettings.TUNER, NamSettings.tunerReference.id)

        const val PIECE = 256
        const val FULL_SCALE = 0x7FFFFF

        fun field(line: String, key: String): String? = Regex("(?:^|\\s)$key=(\\S+)").find(line)?.groupValues?.get(1)

        fun settings(line: String): Map<Int, Int> = line.split(' ').drop(1).mapNotNull {
            val (id, value) = it.split('=').takeIf { pair -> pair.size == 2 } ?: return@mapNotNull null
            (id.toIntOrNull(16) ?: return@mapNotNull null) to (value.toIntOrNull() ?: return@mapNotNull null)
        }.toMap()

        fun level(hex: String?): Float {
            val peak = hex?.toIntOrNull(16) ?: 0
            return if (peak == 0) NamStatus.SILENCE else 20 * log10(peak.toFloat() / FULL_SCALE)
        }
    }
}
