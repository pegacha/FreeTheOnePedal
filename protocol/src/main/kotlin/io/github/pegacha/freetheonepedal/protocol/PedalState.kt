package io.github.pegacha.freetheonepedal.protocol

import kotlin.math.abs

/** The pedal's three places for a preset. A and B are its dual mode; Stomp is one preset, on or bypassed. */
enum class Slot(val label: String) { A("A"), B("B"), STOMP("Stomp") }

data class LedColor(val red: Int, val green: Int, val blue: Int)

const val PRESET_COUNT = 20

/**
 * Everything the pedal keeps outside its presets. It is only ever written whole, so each change
 * is made to a copy of the bytes the pedal sent, leaving the rest as it was.
 */
class PedalState private constructor(val body: ByteArray, private val fields: List<Value>) {

    val inputTrim: Float = fields[INPUT_TRIM].real("input trim")
    val stompMode: Boolean = flag(STOMP_MODE)
    val cabBypass: Boolean = flag(CAB_BYPASS)

    /** The guitar is still heard while tuning. */
    val tunerThru: Boolean = flag(TUNER_THRU)
    val colors: List<LedColor> = fields[COLORS].items(PRESET_COUNT, "colours").map { color ->
        val (r, g, b) = color.items(3, "colour").map { it.number("colour") }
        LedColor(r, g, b)
    }
    val bypass: Boolean = flag(BYPASS)
    val activeSlot: Slot = Slot.entries.getOrNull(fields[ACTIVE_SLOT].number("active slot"))
        ?: throw LayoutException("unknown slot")
    val tuningReference: Int = fields[TUNING_REFERENCE].number("tuning reference")

    /** Whether the pedal's sound still reaches its output while a USB host is connected. */
    val directMonitor: Boolean = flag(DIRECT_MONITOR)
    val tempoFromPreset: Boolean = flag(TEMPO_FROM_PRESET)
    val tempo: Float = fields[TEMPO].real("tempo")

    private val slots: Value.Bytes = fields[SLOTS].bytes("slots").also {
        if (it.end - it.contentStart != 6) throw LayoutException("slots of ${it.end - it.contentStart} bytes")
    }

    fun presetIn(slot: Slot): Int {
        val at = slots.contentStart + slot.ordinal * 2
        return (body[at].toInt() and 0xFF) or ((body[at + 1].toInt() and 0xFF) shl 8)
    }

    val activePreset: Int get() = presetIn(activeSlot)

    /** Makes [slot] the active one, in the mode it belongs to. A and B have no bypass. */
    fun withActiveSlot(slot: Slot): PedalState = with(ACTIVE_SLOT, encodeNumber(slot.ordinal))
        .withFlag(STOMP_MODE, slot == Slot.STOMP)
        .let { if (slot == Slot.STOMP) it else it.withFlag(BYPASS, false) }

    fun withPreset(slot: Slot, preset: Int): PedalState {
        require(preset in 0 until PRESET_COUNT) { "no preset $preset" }
        val changed = body.copyOf()
        val at = slots.contentStart + slot.ordinal * 2
        changed[at] = preset.toByte()
        changed[at + 1] = 0
        return parse(changed)
    }

    fun withColor(preset: Int, color: LedColor): PedalState = withColors(colors.toMutableList().also { it[preset] = color })

    fun withColors(colors: List<LedColor>): PedalState {
        require(colors.size == PRESET_COUNT) { "${colors.size} colours" }
        return with(COLORS, array(colors.map { struct(encodeNumber(it.red), encodeNumber(it.green), encodeNumber(it.blue)) }))
    }

    fun withBypass(on: Boolean) = withFlag(BYPASS, on)
    fun withCabBypass(on: Boolean) = withFlag(CAB_BYPASS, on)
    fun withTunerThru(on: Boolean) = withFlag(TUNER_THRU, on)
    fun withDirectMonitor(on: Boolean) = withFlag(DIRECT_MONITOR, on)
    fun withTempoFromPreset(on: Boolean) = withFlag(TEMPO_FROM_PRESET, on)
    fun withInputTrim(decibels: Float) = with(INPUT_TRIM, encodeReal(decibels.coerceIn(InputTrimRange)))
    fun withTempo(bpm: Float) = with(TEMPO, encodeReal(bpm.coerceIn(TempoRange)))
    fun withTuningReference(hertz: Int) = with(TUNING_REFERENCE, encodeNumber(hertz.coerceIn(TuningRange)))

    /** The same settings, whatever the pedal made of the parts this app doesn't know. */
    fun matches(other: PedalState): Boolean =
        abs(inputTrim - other.inputTrim) < 0.05f && stompMode == other.stompMode && cabBypass == other.cabBypass &&
            tunerThru == other.tunerThru && colors == other.colors && bypass == other.bypass && activeSlot == other.activeSlot &&
            tuningReference == other.tuningReference && directMonitor == other.directMonitor &&
            tempoFromPreset == other.tempoFromPreset && abs(tempo - other.tempo) < 0.05f &&
            Slot.entries.all { presetIn(it) == other.presetIn(it) }

    override fun equals(other: Any?) = other is PedalState && body.contentEquals(other.body)
    override fun hashCode() = body.contentHashCode()

    private fun flag(field: Int) = fields[field].number("switch $field") != 0
    private fun withFlag(field: Int, on: Boolean) = with(field, encodeNumber(if (on) 1 else 0))
    private fun with(field: Int, encoded: ByteArray) = parse(body.replacing(fields[field], encoded))

    companion object {
        val InputTrimRange = -15f..15f
        val TempoRange = 40f..240f
        val TuningRange = 415..465

        private const val INPUT_TRIM = 2
        private const val STOMP_MODE = 3
        private const val CAB_BYPASS = 4
        private const val TUNER_THRU = 5
        private const val COLORS = 6
        private const val SLOTS = 7
        private const val BYPASS = 8
        private const val ACTIVE_SLOT = 9
        private const val TUNING_REFERENCE = 10
        private const val DIRECT_MONITOR = 11
        private const val TEMPO_FROM_PRESET = 12
        private const val TEMPO = 13

        /** Throws [LayoutException] unless every byte is where this app expects it. */
        fun parse(body: ByteArray): PedalState =
            PedalState(body, readWhole(body).items(1, "state")[0].items(14, "state"))
    }
}
