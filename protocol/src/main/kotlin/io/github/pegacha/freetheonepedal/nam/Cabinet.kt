package io.github.pegacha.freetheonepedal.nam

import io.github.pegacha.freetheonepedal.protocol.LayoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A cabinet's impulse response, from a WAV file to what the NAM firmware takes: at 48 kHz, without the
 * silence before it, 1024 samples at most, and always equally loud. As in tonex-one-cfw's own tools.
 */
class Cabinet private constructor(private val channels: List<DoubleArray>) {

    fun payload(name: String): ByteArray {
        val length = channels[0].size
        return ByteBuffer.allocate(HEADER + 4 * channels.size * length).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(MAGIC).put(channels.size.toByte()).put(0).putShort(length.toShort())
            put(NamCapture.cleanName(name).toByteArray(Charsets.US_ASCII).copyOf(NamCapture.NAME_LENGTH))
            channels.forEach { channel -> channel.forEach { putFloat(it.toFloat()) } }
        }.array()
    }

    companion object {
        private const val HEADER = 40
        private const val MAGIC = 0x3152494E
        private const val RATE = 48000
        private const val MAX_LENGTH = 1024
        private const val FADE = 64
        private const val LIMIT = 8.0
        private val RATES = setOf(44100, 48000, 88200, 96000)

        fun read(wav: ByteArray): Cabinet {
            val (rate, channels) = samples(wav)
            return Cabinet(prepare(rate, channels))
        }

        private fun samples(wav: ByteArray): Pair<Int, List<DoubleArray>> {
            val data = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
            fun tag(at: Int) = String(wav, at, 4, Charsets.US_ASCII)
            if (wav.size < 12 || tag(0) != "RIFF" || tag(8) != "WAVE") throw LayoutException("not a WAV file")
            var format = -1
            var body = 0..-1
            var at = 12L
            while (at + 8 <= wav.size) {
                val start = at.toInt() + 8
                val size = data.getInt(at.toInt() + 4).toLong() and 0xFFFFFFFFL
                val end = minOf(start + size, wav.size.toLong()).toInt()
                when (tag(at.toInt())) {
                    "fmt " -> if (end - start >= 16) format = start
                    "data" -> body = start until end
                }
                at = start + size + (size and 1)
            }
            if (format < 0 || body.isEmpty()) throw LayoutException("an empty or damaged WAV file")
            var kind = data.getShort(format).toInt() and 0xFFFF
            val count = data.getShort(format + 2).toInt()
            val rate = data.getInt(format + 4)
            val bits = data.getShort(format + 14).toInt()
            if (kind == 0xFFFE && format + 26 <= wav.size) kind = data.getShort(format + 24).toInt()
            if (count !in 1..2) throw LayoutException("$count channels; only mono and stereo work")
            if (rate !in RATES) throw LayoutException("$rate Hz; only 44.1, 48, 88.2 and 96 kHz work")
            if (!(kind == 1 && bits in setOf(16, 24, 32) || kind == 3 && bits == 32)) throw LayoutException("an unusual kind of WAV file")
            val width = bits / 8
            val length = (body.last - body.first + 1) / (width * count)
            if (length == 0) throw LayoutException("an empty or damaged WAV file")
            val channels = List(count) { channel ->
                DoubleArray(length) { index ->
                    val from = body.first + (index * count + channel) * width
                    when {
                        kind == 3 -> data.getFloat(from).toDouble()
                        width == 2 -> data.getShort(from) / 32768.0
                        width == 3 -> ((data.getShort(from).toInt() and 0xFFFF) or (wav[from + 2].toInt() shl 16)) / 8388608.0
                        else -> data.getInt(from) / 2147483648.0
                    }
                }
            }
            if (channels.any { channel -> channel.any { !it.isFinite() } }) throw LayoutException("an empty or damaged WAV file")
            return rate to channels
        }

        private fun prepare(rate: Int, channels: List<DoubleArray>): List<DoubleArray> {
            val ratio = RATE.toDouble() / rate
            val first = start(channels)
            val from = maxOf(0, first - 70)
            val to = minOf(channels[0].size, first + ceil((MAX_LENGTH + 16) / ratio).toInt() + 70)
            var made = channels.map { resample(it.copyOfRange(from, to), rate) }
            val begin = maxOf(0, start(made) - 2)
            made = made.map { it.copyOfRange(begin, minOf(it.size, begin + MAX_LENGTH)) }
            if (to - from > 0 && made[0].size == MAX_LENGTH) {
                for (channel in made) for (i in 0 until FADE) channel[MAX_LENGTH - FADE + i] *= 0.5 * (1 + cos(PI * (i + 1) / FADE))
            }
            val gain = 1 / sqrt(made.sumOf { channel -> channel.sumOf { it * it } } / made.size)
            for (channel in made) for (i in channel.indices) channel[i] *= gain
            if (made.any { channel -> channel.any { abs(it) > LIMIT } }) throw LayoutException("an empty or damaged WAV file")
            return made
        }

        /** Where it rises to 60 dB below its loudest. */
        private fun start(channels: List<DoubleArray>): Int {
            val peak = channels.maxOf { channel -> channel.maxOf(::abs) }
            if (peak <= 0) throw LayoutException("a silent file")
            val floor = peak * 10.0.pow(-60 / 20.0)
            return channels.minOf { channel -> channel.indexOfFirst { abs(it) >= floor }.let { if (it < 0) channel.size else it } }
        }

        private fun resample(x: DoubleArray, rate: Int): DoubleArray {
            if (rate == RATE) return x
            val half = 64
            val ratio = RATE.toDouble() / rate
            val cutoff = minOf(1.0, ratio)
            val whole = bessel(BETA)
            return DoubleArray(ceil(x.size * ratio).toInt()) { m ->
                val t = m / ratio
                val c = floor(t).toInt()
                var sum = 0.0
                for (k in maxOf(0, c - half + 1) until minOf(x.size, c + half + 1)) {
                    val d = t - k
                    val r = d / half
                    val window = bessel(BETA * sqrt(maxOf(0.0, 1 - r * r))) / whole
                    sum += x[k] * window * if (d == 0.0) cutoff else sin(PI * cutoff * d) / (PI * d)
                }
                sum
            }
        }

        private const val BETA = 8.6

        private fun bessel(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            var k = 1
            while (term > 1e-12 * sum) {
                val y = x / (2 * k++)
                term *= y * y
                sum += term
            }
            return sum
        }
    }
}
