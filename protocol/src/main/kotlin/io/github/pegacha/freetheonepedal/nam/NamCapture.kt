package io.github.pegacha.freetheonepedal.nam

import io.github.pegacha.freetheonepedal.protocol.LayoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * A `.nam` file turned into what the pedal's NAM firmware runs. It has the power for one kind only,
 * "A2-Lite": the small half of the files that NAM's trainer has written since its architecture 2.
 */
class NamCapture private constructor(private val weights: FloatArray, private val sha256: ByteArray, private val loudness: Float?) {

    /** The model's numbers, in the order the firmware reads them. */
    val payload: ByteArray
        get() = ByteBuffer.allocate(PAYLOAD_SIZE).order(ByteOrder.LITTLE_ENDIAN).apply { weights.forEach(::putFloat) }.array()

    /** What the firmware keeps next to the model. */
    fun description(name: String): ByteArray = ByteBuffer.allocate(DESCRIPTION_SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
        val clean = cleanName(name)
        put(1)
        put((HAS_SHA or (if (clean.isEmpty()) 0 else HAS_NAME) or (if (loudness == null) 0 else HAS_LOUDNESS)).toByte())
        put(0)
        put(0)
        put(clean.toByteArray(Charsets.US_ASCII).copyOf(NAME_LENGTH))
        put(sha256)
        putFloat(loudness ?: 0f)
    }.array()

    companion object {
        const val NAME_LENGTH = 32
        private const val DESCRIPTION_SIZE = 72
        private const val HAS_NAME = 1
        private const val HAS_SHA = 2
        internal const val HAS_LOUDNESS = 4

        private const val CHANNELS = 3
        private const val FULL_CHANNELS = 8
        private const val HEAD_KERNEL = 16
        private val KERNELS = List(14) { 6 } + listOf(15, 15) + List(7) { 6 }
        private val STEPS = listOf(1, 3, 7, 17, 41, 101, 239)
        private val DILATIONS = STEPS + STEPS + listOf(1, 13) + STEPS
        private val FILMS = listOf(
            "conv_pre_film", "conv_post_film", "input_mixin_pre_film", "input_mixin_post_film",
            "activation_pre_film", "activation_post_film", "layer1x1_post_film", "head1x1_post_film",
        )
        private val WEIGHTS = CHANNELS + KERNELS.sumOf { it * CHANNELS * CHANNELS + 3 * CHANNELS + CHANNELS * CHANNELS } + HEAD_KERNEL * CHANNELS + 2
        val PAYLOAD_SIZE = WEIGHTS * 4

        fun cleanName(name: String): String = name.map { if (it in ' '..'~') it else '?' }.joinToString("").trim().take(NAME_LENGTH)

        fun checksum(data: ByteArray): Int = CRC32().apply { update(data) }.value.toInt()

        /** Throws a [LayoutException] saying what is wrong if the pedal can't run it. */
        fun read(file: ByteArray): NamCapture {
            val top = try {
                Json.parseToJsonElement(file.decodeToString()) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: throw LayoutException("not a NAM file")
            if (top.text("architecture") == null) throw LayoutException("not a NAM file")
            val model = lite(top)
            check(model)
            val rate = (model["sample_rate"] ?: top["sample_rate"]).number()
            if (rate != 48000.0) throw LayoutException("made for a sample rate other than 48 kHz, which the pedal can't play")
            val numbers = (model["weights"] as? JsonArray).orEmpty().map { (it.number() ?: Double.NaN).toFloat() }
            if (numbers.size != WEIGHTS || numbers.any { !it.isFinite() }) throw LayoutException("damaged: its numbers aren't those of an A2-Lite model")
            val loudness = ((model["metadata"] as? JsonObject)?.get("loudness") ?: (top["metadata"] as? JsonObject)?.get("loudness"))
                .number()?.toFloat()?.takeIf { it in -200f..100f }
            return NamCapture(reorder(numbers), MessageDigest.getInstance("SHA-256").digest(file), loudness)
        }

        /** New files hold a full and a lite model. */
        private fun lite(top: JsonObject): JsonObject {
            if (top.text("architecture") != "SlimmableContainer") return top
            val models = ((top["config"] as? JsonObject)?.get("submodels") as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.get("model") as? JsonObject }
            return models.firstOrNull { channels(it) == CHANNELS } ?: throw LayoutException("without an A2-Lite model, the only kind the pedal can play")
        }

        private fun layer(model: JsonObject): JsonObject? = ((model["config"] as? JsonObject)?.get("layers") as? JsonArray)?.singleOrNull() as? JsonObject

        private fun channels(model: JsonObject): Int? = layer(model)?.get("channels").number()?.toInt()

        private fun check(model: JsonObject) {
            fun demand(ok: Boolean) {
                if (!ok) throw LayoutException("not an A2-Lite model, the only kind the pedal can play")
            }
            demand(model.text("architecture") == "WaveNet")
            val config = model["config"] as? JsonObject
            val layer = layer(model)
            demand(config != null && layer != null)
            if (channels(model) == FULL_CHANNELS) throw LayoutException("a full A2 model, too heavy for the pedal. Get its Lite version.")
            demand(config!!["head"].isNull() && config["condition_dsp"].isNull() && (config["in_channels"]?.number() ?: 1.0) == 1.0 && config["head_scale"].number() != null)
            layer!!
            fun one(key: String) = (layer[key] ?: JsonPrimitive(1)).number() == 1.0
            demand(channels(model) == CHANNELS && layer["bottleneck"].number() == CHANNELS.toDouble())
            demand(layer["input_size"].number() == 1.0 && layer["condition_size"].number() == 1.0)
            demand(layer.ints("kernel_sizes") == KERNELS && layer.ints("dilations") == DILATIONS)
            val activations = layer["activation"] as? JsonArray
            demand(
                activations?.size == KERNELS.size && activations.all {
                    val slope = (it as? JsonObject)?.get("negative_slope").number() ?: 0.0
                    (it as? JsonObject)?.text("type") == "LeakyReLU" && kotlin.math.abs(slope - 0.01) <= 1e-7
                },
            )
            val gating = layer["gating_mode"]
            demand(gating.isNull() || (gating as? JsonArray)?.let { modes -> modes.size == KERNELS.size && modes.all { (it as? JsonPrimitive)?.content == "none" } } == true)
            demand(!layer["gated"].isTrue())
            val second = layer["secondary_activation"]
            demand(second.isNull() || (second as? JsonArray)?.let { list -> list.size == KERNELS.size && list.all { it.isNull() } } == true)
            demand(!(layer["head1x1"] as? JsonObject)?.get("active").isTrue())
            val mix = layer["layer1x1"] as? JsonObject
            demand(mix != null && mix["active"].isTrue() && (mix["groups"]?.number() ?: 1.0) == 1.0)
            val head = layer["head"] as? JsonObject
            demand(
                head != null && head["out_channels"].number() == 1.0 && head["kernel_size"].number() == HEAD_KERNEL.toDouble() &&
                    (head["head_dilation"]?.number() ?: 1.0) == 1.0 && head["bias"].isTrue(),
            )
            demand(FILMS.none { key -> layer[key].let { !it.isNull() && (it.isTrue() || (it as? JsonObject)?.get("active").isTrue()) } })
            demand(one("groups_input") && one("groups_input_mixin") && layer["slimmable"].isNull())
        }

        private fun reorder(source: List<Float>): FloatArray {
            val c = CHANNELS
            val out = FloatArray(source.size)
            var read = 0
            var write = 0
            fun copy(count: Int) = repeat(count) { out[write++] = source[read++] }
            copy(c)
            for (kernel in KERNELS) {
                // From [out][in][tap] to [tap][out][in].
                for (i in 0 until c) for (j in 0 until c) for (k in 0 until kernel) out[write + (k * c + i) * c + j] = source[read++]
                write += kernel * c * c
                // The layer's bias, input mix, output mix and its bias.
                copy(c + c + c * c + c)
            }
            for (j in 0 until c) for (k in 0 until HEAD_KERNEL) out[write + k * c + j] = source[read++]
            write += HEAD_KERNEL * c
            copy(2)
            return out
        }

        private fun JsonElement?.number(): Double? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        private fun JsonElement?.isNull(): Boolean = this == null || this is JsonNull
        private fun JsonElement?.isTrue(): Boolean = (this as? JsonPrimitive)?.booleanOrNull == true
        private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonObject.ints(key: String): List<Int>? = (this[key] as? JsonArray)?.map { it.number()?.toInt() ?: -1 }
    }
}
