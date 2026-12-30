package io.github.pegacha.freetheonepedal.protocol

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** One of a preset's [PARAMETER_COUNT] parameters. */
sealed interface Parameter {
    val index: Int
    val label: String

    data class Switch(override val index: Int, override val label: String) : Parameter

    data class Choice(override val index: Int, override val label: String, val options: List<String>) : Parameter

    data class Range(
        override val index: Int,
        override val label: String,
        val min: Float,
        val max: Float,
        val decimals: Int = 0,
        val unit: String = "",
    ) : Parameter {
        fun format(value: Float): String = "%.${decimals}f".format(value).let { if (unit.isEmpty()) it else "$it $unit" }

        /** The nearest value with this parameter's number of decimals, within its range. */
        fun round(value: Float): Float {
            val scale = 10f.pow(decimals)
            return ((value * scale).roundToInt() / scale).coerceIn(min, max)
        }

        /** Whether [value] differs from [other] by something that shows. */
        fun differs(value: Float, other: Float): Boolean = abs(value - other) >= 0.5f / 10f.pow(decimals)
    }
}

/**
 * One algorithm of an effect. Where it can follow the tempo, [sync] turns that on, and [division]
 * then takes the place of [free], its rate or time.
 */
data class EffectModel(
    val name: String,
    val parameters: List<Parameter>,
    val sync: Parameter.Switch? = null,
    val division: Parameter.Choice? = null,
    val free: Parameter? = null,
)

data class Effect(
    val id: Id,
    val name: String,
    /** Null for what is always on. */
    val enable: Parameter.Switch? = null,
    /** On when the effect comes after the amp. */
    val post: Parameter.Switch? = null,
    val parameters: List<Parameter> = emptyList(),
    val model: Parameter.Choice? = null,
    val models: List<EffectModel> = emptyList(),
) {
    enum class Id { GATE, COMPRESSOR, AMP, EQ, CABINET, MODULATION, DELAY, REVERB }

    fun isOn(values: List<Float>): Boolean = when {
        id == Id.CABINET -> values[model!!.index].roundToInt() != CABINET_OFF
        else -> enable == null || values[enable.index] >= 0.5f
    }

    fun currentModel(values: List<Float>): EffectModel? = model?.let { models.getOrNull(values[it.index].roundToInt()) }

    companion object {
        const val CABINET_OFF = 2
    }
}

/** Every effect of a preset with its parameters, numbered as the pedal does. */
object Effects {
    private val divisions = listOf("1/32", "1/16", "1/8", "1/4", "1/2", "1/1").flatMap { listOf(it, "$it dotted", "$it triplet") }
    private val mics = listOf("Condenser", "Dynamic", "Ribbon")

    private fun knob(index: Int, label: String) = Parameter.Range(index, label, 0f, 10f, decimals = 1)
    private fun percent(index: Int, label: String) = Parameter.Range(index, label, 0f, 100f, unit = "%")
    private fun rate(index: Int) = Parameter.Range(index, "Rate", 0.1f, 10f, decimals = 1, unit = "Hz")

    val gain = knob(20, "Gain")
    val volume = knob(21, "Volume")
    val bass = knob(11, "Bass")
    val mid = knob(13, "Mid")
    val treble = knob(16, "Treble")

    private fun synced(name: String, first: Int, vararg parameters: Parameter) = EffectModel(
        name = name,
        parameters = parameters.toList(),
        sync = Parameter.Switch(first, "Follow the tempo"),
        division = Parameter.Choice(first + 1, "Division", divisions),
        free = parameters.first(),
    )

    private fun delay(name: String, first: Int) = synced(
        name, first,
        Parameter.Range(first + 2, "Time", 0f, 1000f, unit = "ms"),
        percent(first + 3, "Feedback"),
        percent(first + 5, "Mix"),
        Parameter.Switch(first + 4, "Ping-pong"),
    )

    private fun reverb(name: String, first: Int) = EffectModel(
        name,
        listOf(
            percent(first + 3, "Mix"),
            knob(first, "Time"),
            Parameter.Range(first + 1, "Pre-delay", 0f, 500f, unit = "ms"),
            Parameter.Range(first + 2, "Colour", -10f, 10f, decimals = 1),
        ),
    )

    val amp = Effect(
        Effect.Id.AMP, "Amp",
        enable = Parameter.Switch(18, "On"),
        parameters = listOf(gain, volume, percent(22, "Mix"), knob(34, "Presence"), knob(35, "Depth")),
    )

    val all: List<Effect> = listOf(
        Effect(
            Effect.Id.GATE, "Gate",
            enable = Parameter.Switch(1, "On"),
            post = Parameter.Switch(0, "After the amp"),
            parameters = listOf(
                Parameter.Range(2, "Threshold", -100f, 0f, unit = "dB"),
                Parameter.Range(3, "Release", 5f, 500f, unit = "ms"),
                Parameter.Range(4, "Depth", -100f, -20f, unit = "dB"),
            ),
        ),
        Effect(
            Effect.Id.COMPRESSOR, "Comp",
            enable = Parameter.Switch(6, "On"),
            post = Parameter.Switch(5, "After the amp"),
            parameters = listOf(
                Parameter.Range(7, "Threshold", -40f, 0f, unit = "dB"),
                Parameter.Range(8, "Gain", -30f, 10f, unit = "dB"),
                Parameter.Range(9, "Attack", 1f, 51f, unit = "ms"),
            ),
        ),
        Effect(
            Effect.Id.EQ, "EQ",
            post = Parameter.Switch(10, "After the amp"),
            parameters = listOf(
                bass,
                Parameter.Range(12, "Bass frequency", 75f, 600f, unit = "Hz"),
                mid,
                Parameter.Range(14, "Mid width (Q)", 0.2f, 3f, decimals = 1),
                Parameter.Range(15, "Mid frequency", 150f, 5000f, unit = "Hz"),
                treble,
                Parameter.Range(17, "Treble frequency", 1000f, 4000f, unit = "Hz"),
            ),
        ),
        amp,
        Effect(
            Effect.Id.CABINET, "Cab",
            model = Parameter.Choice(24, "Cabinet", listOf("Tone model", "VIR", "Off")),
            models = listOf(
                EffectModel("Tone model", emptyList()),
                // The cabinet itself (25) isn't offered: nobody has published what its numbers stand for.
                EffectModel(
                    "VIR",
                    listOf(
                        knob(26, "Resonance"),
                        Parameter.Choice(27, "Mic 1", mics),
                        knob(28, "Mic 1 position"),
                        knob(29, "Mic 1 distance"),
                        Parameter.Choice(30, "Mic 2", mics),
                        knob(31, "Mic 2 position"),
                        knob(32, "Mic 2 distance"),
                        Parameter.Range(33, "Mic blend", -100f, 100f),
                    ),
                ),
                EffectModel("Off", emptyList()),
            ),
        ),
        Effect(
            Effect.Id.MODULATION, "Mod",
            enable = Parameter.Switch(64, "On"),
            post = Parameter.Switch(63, "After the amp"),
            model = Parameter.Choice(65, "Type", listOf("Chorus", "Tremolo", "Phaser", "Flanger", "Rotary")),
            models = listOf(
                synced("Chorus", 66, rate(68), percent(69, "Depth"), knob(70, "Level")),
                synced("Tremolo", 71, rate(73), knob(74, "Shape"), percent(75, "Spread"), knob(76, "Level")),
                synced("Phaser", 77, rate(79), percent(80, "Depth"), knob(81, "Level")),
                synced("Flanger", 82, rate(84), percent(85, "Depth"), percent(86, "Feedback"), knob(87, "Level")),
                synced(
                    "Rotary", 88,
                    Parameter.Range(90, "Speed", 0f, 400f, unit = "rpm"),
                    Parameter.Range(91, "Radius", 0f, 300f, unit = "mm"),
                    percent(92, "Spread"),
                    knob(93, "Level"),
                ),
            ),
        ),
        Effect(
            Effect.Id.DELAY, "Delay",
            enable = Parameter.Switch(95, "On"),
            post = Parameter.Switch(94, "After the amp"),
            model = Parameter.Choice(96, "Type", listOf("Digital", "Tape")),
            models = listOf(delay("Digital", 97), delay("Tape", 103)),
        ),
        Effect(
            Effect.Id.REVERB, "Reverb",
            enable = Parameter.Switch(37, "On"),
            post = Parameter.Switch(36, "After the amp"),
            model = Parameter.Choice(38, "Type", listOf("Spring 1", "Spring 2", "Spring 3", "Spring 4", "Room", "Plate")),
            models = listOf(
                reverb("Spring 1", 39), reverb("Spring 2", 43), reverb("Spring 3", 47),
                reverb("Spring 4", 51), reverb("Room", 55), reverb("Plate", 59),
            ),
        ),
    )

    /** The effects with those set before the amp first, then the amp and cabinet, then the rest. */
    fun inChainOrder(values: List<Float>): List<Effect> {
        val (after, before) = all.filter { it.post != null }.partition { values[it.post!!.index] >= 0.5f }
        return before + all.filter { it.post == null } + after
    }
}
