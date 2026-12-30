package io.github.pegacha.freetheonepedal.nam

/**
 * Finds the output level at which the hardest playing so far stays just below clipping with the
 * volume knob all the way up, so the knob still turns it down. All in dB; levels are 0 to 18.
 */
internal class Loudest {
    /** The loudest peak heard, as it would be without output level and volume knob. */
    private var peak = Float.NEGATIVE_INFINITY
    private var heard = 0
    private var quietUntil = 0L
    private var raised = 0L
    private var from = 0f

    /** How far it is with finding the level, up to 1. It stays there: later corrections aren't a new search. */
    var progress = 0f
        private set

    /** The sound is about to be another. What was heard says nothing about it. */
    fun restart(now: Long) {
        peak = Float.NEGATIVE_INFINITY
        heard = 0
        progress = 0f
        settle(now)
    }

    /** Something moved: the next peaks may be from before it, or from after what is known of it. */
    fun settle(now: Long) {
        quietUntil = now + SETTLING
    }

    /** What the level should become after an output peak, or null to leave it. */
    fun hear(output: Float, volume: Float, level: Float, now: Long): Float? {
        if (now < quietUntil) return null
        // Past the top there is no telling how far.
        val bare = (if (output > -0.1f) output + 3 else output) - level - volume
        if (bare < PLAYING) return null
        peak = maxOf(peak, bare)
        if (heard++ == 0) from = level
        val best = (-MARGIN - KNOB - peak).coerceIn(0f, MOST)
        progress = when {
            progress == 1f || heard >= ENOUGH && best < level + 0.15f -> 1f
            heard < ENOUGH -> LISTENING * heard / ENOUGH
            else -> maxOf(progress, LISTENING + (1 - LISTENING) * ((level - from) / (best - from)).coerceIn(0f, 0.99f))
        }
        if (best < level - 0.05f) return best
        // Only once there was some playing, and slowly: ears are at the other end.
        if (heard < ENOUGH || best < level + 0.05f || now - raised < 250) return null
        raised = now
        return minOf(best, level + 1)
    }

    companion object {
        const val MOST = 18f
        /** What the volume knob adds at most. */
        private const val KNOB = 6f
        private const val MARGIN = 2f
        private const val PLAYING = -50f
        private const val ENOUGH = 40
        /** The part of the search before anything is raised. */
        private const val LISTENING = 0.3f
        private const val SETTLING = 300L
    }
}
