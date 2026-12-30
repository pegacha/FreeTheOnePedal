package io.github.pegacha.freetheonepedal.nam

import io.github.pegacha.freetheonepedal.protocol.Parameter
import kotlin.math.roundToInt

/**
 * A setting of the NAM firmware: how it is shown, and the whole number it travels as. With [backwards], a
 * lower number is more of it.
 */
class NamSetting(
    id: Int,
    label: String,
    min: Float,
    max: Float,
    unit: String = "",
    private val tenths: Boolean = false,
    val default: Float = 0f,
    private val backwards: Boolean = false,
) {
    val range = Parameter.Range(id, label, min, max, decimals = if (tenths) 1 else 0, unit = unit)
    val id: Int get() = range.index

    fun toWire(value: Float): Int = (range.round(value) * if (tenths) 10 else 1).roundToInt()
    fun fromWire(value: Int): Float = if (tenths) value / 10f else value.toFloat()

    /** The same for the other capture. */
    internal fun withId(id: Int) = NamSetting(id, range.label, range.min, range.max, range.unit, tenths, default, backwards)

    /** How far a knob for it is turned up, from 0 to 1. */
    fun position(value: Float): Float = ((value - range.min) / (range.max - range.min)).coerceIn(0f, 1f).let { if (backwards) 1 - it else it }
    fun at(position: Float): Float = range.round(range.min + (range.max - range.min) * (if (backwards) 1 - position else position))
}

/** An effect, or a group of settings; [switch] is the setting that turns it on. */
class NamEffect(val name: String, val switch: Int, val settings: List<NamSetting>)

object NamSettings {
    const val MODE = 0x01
    const val BYPASS = 0x02
    /** Raises everything the pedal puts out, which is otherwise 18 dB below what it can. */
    val output = NamSetting(0x03, "Output", 0f, Loudest.MOST, "dB", tenths = true)
    const val EQ_POSITION = 0x41
    const val GATE = 0x20
    const val CABINET = 0x58
    val cabinetLevels = listOf(0x5A, 0x5B)
    /** Semitones down. The pedal only does it with one capture playing. */
    const val DROP = 0x62
    /** What a tap does: 0 changes between A and B, 1 turns the sound on and off. */
    const val STOMP = 0x63
    const val INPUT_GAIN = 0x64
    /** A second take on the other side. Like the drop, only with one capture playing. */
    const val DOUBLER = 0x68
    /** 0 is mono: both takes on both sides. */
    const val DOUBLER_WIDTH = 0x6A
    const val DOUBLER_LEVEL = 0x6B
    const val BOOST = 0x70
    const val PHASER = 0x78
    const val CHORUS = 0x80
    const val DELAY = 0x88
    /** The pedal only does these with one capture playing. */
    val single = setOf(DOUBLER, BOOST, PHASER, CHORUS, DELAY)
    /** The colour of the knobs while a capture plays: a place in IK's palette, of which the last is off. */
    fun light(slot: Int): Int = 0x65 + slot
    const val GREEN = 3
    const val RED = 0
    const val BLUE = 6
    const val TUNER = 0x60
    val gateThreshold = NamSetting(0x21, "Threshold", -90f, -20f, "dB", default = -60f)
    val tunerReference = NamSetting(0x61, "Reference", 415f, 465f, "Hz")

    /** Not every firmware has it. */
    fun mid(slot: Int): Int = if (slot == 0) 0x14 else 0x1C

    /** What was added later, and is off or in the middle in a scene that doesn't mention it. */
    val added: Set<Int> get() = single + DROP + mid(0) + mid(1)

    /** Each capture has its own of these. With both playing, the pedal uses those of A. */
    fun isEffect(id: Int): Boolean = base(id).let { it in 0x20..0x51 || it in DOUBLER..0x8C }

    /** Where B has its own of what A has at [id]. */
    fun twin(id: Int): Int = id + if (id < CABINET) 0x70 else 0x60

    /** What A has at the same place, for a setting of B's effects. */
    fun base(id: Int): Int = when (id) {
        in 0x90..0xC1 -> id - 0x70
        in 0xC8..0xEC -> id - 0x60
        else -> id
    }

    /** From when both captures shared their effects: B gets what there was. */
    fun forBoth(settings: Map<Int, Int>): Map<Int, Int> =
        settings.filterKeys { isEffect(it) && base(it) == it }.mapKeys { twin(it.key) } + settings

    /** Those of a capture. An older firmware, that only [knows] one set, uses it for both. */
    fun effects(slot: Int, knows: Set<Int>): List<NamEffect> = effects.map { effect ->
        if (slot == 0 || !isEffect(effect.switch) || twin(effect.switch) !in knows) effect
        else NamEffect(effect.name, twin(effect.switch), effect.settings.map { it.withId(twin(it.id)) })
    }

    /** The first of a capture's own settings. */
    fun level(slot: Int): NamSetting = amp(slot).first()

    fun amp(slot: Int): List<NamSetting> {
        val base = if (slot == 0) 0x10 else 0x18
        return listOf(
            NamSetting(base, "Volume", -24f, 24f, "dB", tenths = true),
            NamSetting(base + 1, "Gain", -24f, 24f, "dB", tenths = true),
            NamSetting(base + 2, "Bass", -12f, 12f, "dB", tenths = true),
            NamSetting(mid(slot), "Mid", -12f, 12f, "dB", tenths = true),
            NamSetting(base + 3, "Treble", -12f, 12f, "dB", tenths = true),
        )
    }

    val effects = listOf(
        NamEffect(
            "Gate", GATE,
            listOf(gateThreshold, NamSetting(0x22, "Depth", -80f, -6f, "dB", default = -40f, backwards = true)),
        ),
        NamEffect(
            "Comp", 0x28,
            listOf(
                NamSetting(0x29, "Sustain", -60f, 0f, "dB", default = -24f, backwards = true),
                NamSetting(0x2A, "Ratio", 1f, 20f, ": 1", default = 4f),
                NamSetting(0x2B, "Level", 0f, 24f, "dB"),
            ),
        ),
        NamEffect("Boost", BOOST, listOf(NamSetting(0x71, "Boost", 0f, 24f, "dB", tenths = true, default = 6f), NamSetting(0x72, "Mid", 0f, 12f, "dB", tenths = true, default = 6f))),
        NamEffect(
            "Phaser", PHASER,
            listOf(
                NamSetting(0x79, "Speed", 0.1f, 8f, "Hz", tenths = true, default = 0.5f),
                NamSetting(0x7A, "Depth", 0f, 100f, "%", default = 80f),
                NamSetting(0x7B, "Feedback", 0f, 100f, "%", default = 40f),
            ),
        ),
        NamEffect(
            "EQ", 0x40,
            listOf("31 Hz", "62 Hz", "125 Hz", "250 Hz", "500 Hz", "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz")
                .mapIndexed { index, band -> NamSetting(0x48 + index, band, -12f, 12f, "dB", tenths = true) },
        ),
        NamEffect(
            "Cabinet", CABINET,
            listOf(
                NamSetting(0x59, "Mix", 0f, 100f, "%", default = 100f),
                NamSetting(0x5A, "Level", -24f, 12f, "dB", tenths = true),
                NamSetting(0x5B, "Level", -24f, 12f, "dB", tenths = true),
            ),
        ),
        NamEffect("Low cut", 0x42, listOf(NamSetting(0x43, "Frequency", 20f, 300f, "Hz", default = 80f))),
        NamEffect("High cut", 0x44, listOf(NamSetting(0x45, "Frequency", 2f, 20f, "kHz", tenths = true, default = 8f))),
        NamEffect(
            "Doubler", DOUBLER,
            listOf(NamSetting(0x69, "Tightness", 0f, 100f, "%", default = 50f), NamSetting(DOUBLER_WIDTH, "Width", 10f, 100f, "%", default = 100f),
                NamSetting(DOUBLER_LEVEL, "Level", 0f, 100f, "%", default = 100f)),
        ),
        NamEffect(
            "Chorus", CHORUS,
            listOf(
                NamSetting(0x81, "Speed", 0.1f, 5f, "Hz", tenths = true, default = 0.8f),
                NamSetting(0x82, "Depth", 0f, 100f, "%", default = 60f),
                NamSetting(0x83, "Mix", 0f, 100f, "%", default = 60f),
            ),
        ),
        NamEffect(
            "Delay", DELAY,
            listOf(
                NamSetting(0x89, "Time", 20f, 1000f, "ms", default = 350f),
                NamSetting(0x8A, "Repeats", 0f, 95f, "%", default = 35f),
                NamSetting(0x8B, "Mix", 0f, 100f, "%", default = 35f),
                NamSetting(0x8C, "Tone", 0f, 100f, "%", default = 50f),
            ),
        ),
        NamEffect(
            "Reverb", 0x30,
            listOf(
                NamSetting(0x31, "Mix", -40f, 0f, "dB", default = -12f),
                NamSetting(0x32, "Decay", 0.2f, 10f, "s", tenths = true, default = 1.8f),
                NamSetting(0x33, "Tone", 1f, 20f, "kHz", default = 6f),
                NamSetting(0x34, "Pre-delay", 0f, 39f, "ms", default = 10f),
                NamSetting(0x36, "Mod", 0f, 100f, "%", default = 30f),
                NamSetting(0x37, "Speed", 0.1f, 3f, "Hz", tenths = true, default = 1f),
                NamSetting(0x38, "Lows", 0.5f, 2f, "×", tenths = true, default = 1f),
            ),
        ),
    )
}
