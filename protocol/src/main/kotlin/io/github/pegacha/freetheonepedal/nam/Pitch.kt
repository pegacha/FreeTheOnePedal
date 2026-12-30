package io.github.pegacha.freetheonepedal.nam

import kotlin.math.log2
import kotlin.math.roundToInt

/** A note and how far from it the string is, in hundredths of a semitone. */
data class Note(val name: String, val octave: Int, val cents: Float) {
    companion object {
        private val NAMES = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")

        fun of(hz: Float, reference: Float): Note {
            val exact = 69 + 12 * log2(hz / reference)
            val number = exact.roundToInt()
            return Note(NAMES[number.mod(12)], number.floorDiv(12) - 1, (exact - number) * 100)
        }
    }
}

/** Finds the pitch of a string in sound at 48 kHz: the same way as tuner.h in the NAM firmware, where it is explained. */
class PitchFinder {
    private val state = Array(2) { FloatArray(2) }
    private val recent = FloatArray(SPAN)
    private var heard = 0
    private var phase = 0

    fun hear(sound: FloatArray, count: Int = sound.size) {
        for (i in 0 until count) {
            var v = sound[i]
            for ((s, c) in FILTER.withIndex()) {
                val y = c[0] * v + state[s][0]
                state[s][0] = 2 * c[0] * v - c[1] * y + state[s][1]
                state[s][1] = c[0] * v - c[2] * y
                v = y
            }
            if (++phase == STEP) {
                phase = 0
                recent[heard++ % SPAN] = v
                if (heard == 2 * SPAN) heard = SPAN
            }
        }
    }

    /** In Hz, or null when there is no clear one. */
    fun find(): Float? {
        if (heard < SPAN) return null
        val x = FloatArray(SPAN) { recent[(heard + it) % SPAN] }
        val mean = x.average().toFloat()
        for (i in x.indices) x[i] -= mean
        if (x.sumOf { (it * it).toDouble() } < 3e-8 * SPAN) return null

        val n = FloatArray(LAG + 2)
        var first = 0f
        for (i in 0 until WINDOW) first += x[i] * x[i]
        var second = first
        for (lag in n.indices) {
            var r = 0f
            for (i in 0 until WINDOW) r += x[i] * x[i + lag]
            n[lag] = if (first + second > 0) 2 * r / (first + second) else 0f
            if (lag < LAG + 1) second += x[lag + WINDOW] * x[lag + WINDOW] - x[lag] * x[lag]
        }
        fun isPeak(lag: Int) = n[lag] >= n[lag - 1] && n[lag] >= n[lag + 1]
        fun peak(lag: Int): Pair<Float, Float> {
            val bend = n[lag - 1] - 2 * n[lag] + n[lag + 1]
            val offset = if (bend < 0) 0.5f * (n[lag - 1] - n[lag + 1]) / bend else 0f
            return lag + offset to n[lag] - 0.25f * (n[lag - 1] - n[lag + 1]) * offset
        }
        val from = (1..LAG).firstOrNull { n[it] <= 0 } ?: return null
        val peaks = (from..LAG).filter(::isPeak).map(::peak)
        val top = peaks.maxOfOrNull { it.second } ?: return null
        if (top < 0.8f) return null
        var period = peaks.first { it.second >= 0.9f * top }.first
        if (period < 3) return null
        var times = 2
        while (times * period < LAG - 1) {
            var lag = (times * period).roundToInt()
            if (n[lag + 1] > n[lag]) lag++ else if (n[lag - 1] > n[lag]) lag--
            if (lag !in 1..LAG || !isPeak(lag)) break
            val (at, height) = peak(lag)
            if (height < 0.8f * top) break
            period = at / times++
        }
        return RATE.toFloat() / STEP / period
    }

    companion object {
        const val RATE = 48000
        private const val STEP = 8
        private const val WINDOW = 512
        private const val LAG = 230
        private const val SPAN = WINDOW + LAG + 2
        private val FILTER = arrayOf(floatArrayOf(4.5686422e-3f, -1.7476209f, 0.7658954f), floatArrayOf(4.9049640e-3f, -1.8762724f, 0.8958923f))
    }
}
