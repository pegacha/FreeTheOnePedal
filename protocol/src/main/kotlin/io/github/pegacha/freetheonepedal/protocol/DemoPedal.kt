package io.github.pegacha.freetheonepedal.protocol

import kotlinx.coroutines.delay

/**
 * A pretend pedal that speaks the real protocol, for trying the app without one and for tests.
 * The presets are made up and hold no tone model.
 */
class DemoPedal(private val latencyMillis: Long = 4) : PedalLink {
    var state: PedalState = PedalState.parse(demoState())
        private set
    val presets: MutableList<Preset> = demoNames.mapIndexed { index, name -> demoPreset(index, name) }.toMutableList()
    var masterVolume = 6.5f
        private set

    /** How many frames to ignore, as a real pedal does when its port has just been opened. */
    var deafFor = 0

    /** Every payload received, for tests. */
    val received = mutableListOf<ByteArray>()

    private val deframer = Deframer()
    private var onBytes: ((ByteArray) -> Unit)? = null
    private var onLost: (() -> Unit)? = null

    override suspend fun open(onBytes: (ByteArray) -> Unit, onLost: () -> Unit) {
        deframer.clear()
        this.onBytes = onBytes
        this.onLost = onLost
    }

    override suspend fun close() {
        onBytes = null
        onLost = null
    }

    override suspend fun write(bytes: ByteArray) {
        if (onBytes == null) throw PedalException("The pedal is not connected")
        delay(latencyMillis)
        deframer.add(bytes).forEach(::answer)
    }

    fun unplug() {
        val lost = onLost
        onBytes = null
        onLost = null
        lost?.invoke()
    }

    /** As if someone pressed the footswitch. */
    fun pressFootswitch(slot: Slot) {
        state = state.withActiveSlot(slot)
        sendState()
    }

    /** As if someone turned a knob. */
    fun turnKnob(parameter: Int, value: Float) {
        editActive(ValueKey.parameter(parameter), value)
        send(Message.SINGLE_VALUE, singleValue(ValueKey.parameter(parameter), value))
    }

    private fun answer(payload: ByteArray) {
        if (deafFor > 0) {
            deafFor--
            return
        }
        received += payload
        // Commands have a longer size field than answers: 82, two bytes of size, 80 0B, one more.
        val reader = ValueReader(payload, 2)
        val type = reader.number()
        val body = payload.copyOfRange(reader.position + 6, payload.size)
        when {
            type == 0 && body[2].toInt() == Message.HELLO -> send(Message.HELLO, demoHello)
            type == 0 -> sendState()
            type == Message.STATE -> {
                state = PedalState.parse(body)
                sendState()
            }
            type == 0x0300 -> {
                val index = body[4].toInt()
                if (body[5].toInt() == 1) send(Message.PRESET, presets[index].body) else sendDetails(index)
            }
            type == Message.PRESET -> Preset.parse(asStored(body)).let { presets[it.details.index] = it }
            type == Message.SINGLE_VALUE -> SingleValue.parse(body).let { (key, value) ->
                if (key == ValueKey.MasterVolume) masterVolume = value else editActive(key, value)
                send(Message.SINGLE_VALUE, singleValue(key, value))
            }
            type == 0x030D -> send(Message.SINGLE_VALUE, singleValue(ValueKey.MasterVolume, masterVolume))
        }
    }

    /** As the real one: it settles [CABINET_ACTIVE] itself, and leaves noise where there is no second tone model. */
    private fun asStored(body: ByteArray): ByteArray {
        val stored = body.copyOf()
        val preset = readWhole(body).items(3, "preset")[2].items(4, "preset")
        val active = preset[0].items(4, "header")[2].items(3, "parameters")[0].items(PARAMETER_COUNT, "parameters")[CABINET_ACTIVE]
        encodeReal(0f).copyInto(stored, active.start)
        val second = preset[3].items(5, "second tone model")
        if (second[2].number("second tone model") == 0) {
            val data = second[3].bytes("data")
            for (at in data.contentStart until data.end) stored[at] = (at * 7).toByte()
        }
        return stored
    }

    private fun editActive(key: ValueKey, value: Float) {
        val body = presets[state.activePreset].body
        val header = readWhole(body).items(3, "preset")[2].items(4, "preset")[0].items(4, "header")
        val field = if (key == ValueKey.PresetTempo) {
            header[1].items(2, "tempo")[1]
        } else {
            header[2].items(3, "parameters")[0].items(PARAMETER_COUNT, "parameters")[key.index]
        }
        presets[state.activePreset] = Preset.parse(body.replacing(field, encodeReal(value)))
    }

    private fun sendState() = send(Message.STATE, state.body)

    private fun sendDetails(index: Int) {
        val body = presets[index].body
        val header = readWhole(body).items(3, "preset")[2].items(4, "preset")[0]
        send(Message.PRESET_DETAILS, bytes(0xB9, 0x03, 0x01, index) + body.copyOfRange(header.start, header.end))
    }

    private fun send(type: Int, body: ByteArray) {
        onBytes?.invoke(frame(bytes(0xB9, 0x03) + encodeNumber(type) + encodeNumber(body.size) + bytes(0x0B) + body))
    }

    private fun singleValue(key: ValueKey, value: Float) = bytes(0xB9, 0x04, key.group, 0x00, key.index) + encodeReal(value)
}

private val demoNames = listOf(
    "Glass Clean", "Edge of Breakup", "Tweed Growl", "Chime 30", "Plexi Crunch",
    "Brown Sound", "Modern Tight", "Doom Fuzz", "Jazz Box", "Surf Spring",
    "Blues Lead", "Ambient Wash", "Funk Comp", "Slapback", "Rotary Soul",
    "Metal Rhythm", "Solo Boost", "Bass DI", "Acoustic Sim", "Bedroom Level",
)

private val demoColors = listOf(
    LedColor(0, 255, 255), LedColor(255, 63, 0), LedColor(255, 63, 0), LedColor(0, 255, 0), LedColor(255, 0, 0),
    LedColor(255, 0, 255), LedColor(191, 191, 191), LedColor(47, 0, 255), LedColor(0, 0, 255), LedColor(15, 255, 47),
)

private val demoHello = bytes(0xB9, 0x07, 0x00, 0x80, 0xC7, 0xB9, 0x03, 0x02, 0x01, 0x00, 0xB9, 0x03, 0x01, 0x03, 0x0F, 0xBC, 0x01, 0x00, 0, 0)

private fun demoState(): ByteArray = struct(
    struct(
        bytes(0x82, 0x4C, 0x42, 0x4C, 0x47), struct(bytes(0), bytes(4), bytes(0)),
        encodeReal(0f), bytes(0), bytes(0), bytes(1),
        array(List(PRESET_COUNT) { demoColors[it % demoColors.size] }.map { struct(encodeNumber(it.red), encodeNumber(it.green), encodeNumber(it.blue)) }),
        encodeBytes(bytes(0, 0, 4, 0, 10, 0)), bytes(0), bytes(0), encodeNumber(440), bytes(1), bytes(0), encodeReal(120f),
    ),
)

private fun label(text: String, size: Int = 33) = struct(encodeBytes(text.toByteArray().copyOf(size)), encodeNumber(text.length))

private fun demoPreset(index: Int, name: String): Preset {
    val values = FloatArray(PARAMETER_COUNT)
    for (effect in Effects.all) {
        (effect.parameters + effect.models.flatMap { it.parameters }).filterIsInstance<Parameter.Range>().forEach {
            values[it.index] = it.round((it.min + it.max) / 2)
        }
        effect.post?.let { values[it.index] = if (effect.id == Effect.Id.GATE || effect.id == Effect.Id.COMPRESSOR) 0f else 1f }
    }
    values[Effects.amp.enable!!.index] = 1f
    values[Effects.gain.index] = 2f + index % 8
    listOf(1 to 3, 6 to 4, 37 to 2, 64 to 5, 95 to 3).forEach { (enable, every) -> if (index % every == 0) values[enable] = 1f }
    values[38] = (index % 6).toFloat()
    values[65] = (index % 5).toFloat()
    val set = array(values.map(::encodeReal))
    val header = struct(label(name), array(listOf(encodeReal(0f), encodeReal(120f))), array(listOf(set, set, set)), struct(*Array(13) { label("None") }))
    val model = struct(
        encodeBytes(ByteArray(16)), label("Demo model ${index + 1}"), bytes(1), encodeBytes(ByteArray(13768) { (it * 31 + index).toByte() }),
        struct(*Array(9) { label("None") }),
    )
    val noModel = struct(encodeBytes(ByteArray(16)), label(""), bytes(0), encodeBytes(ByteArray(13768)), struct(*Array(9) { label("") }))
    return Preset.parse(struct(bytes(1), bytes(index), struct(header, model, bytes(0), noModel)))
}
