package tv.pcv2.launcher.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** The launcher's sounds as 16-bit mono samples. */
object Tones {
    const val RATE = 48_000
    private const val FADE_IN = 0.003 // seconds; without it a tone starts with a crack

    private class Note(val hz: Double, val start: Double, val volume: Double, val decay: Double)

    /** A soft wooden tick. */
    fun click() = mix(0.07, Note(660.0, 0.0, 0.11, 0.012), Note(1320.0, 0.0, 0.03, 0.006))

    /** Two rising notes, G5 and D6. */
    fun open() = mix(
        0.45, Note(783.99, 0.0, 0.10, 0.07), Note(1567.98, 0.0, 0.02, 0.03),
        Note(1174.66, 0.075, 0.10, 0.09), Note(2349.32, 0.075, 0.02, 0.03),
    )

    private fun mix(seconds: Double, vararg notes: Note): ShortArray {
        val n = (seconds * RATE).toInt()
        return ShortArray(n) { i ->
            val end = min(1.0, (n - 1 - i) / (0.01 * RATE)) // ends in silence
            val v = notes.sumOf {
                val t = i.toDouble() / RATE - it.start
                if (t < 0) 0.0 else it.volume * sin(2 * PI * it.hz * t) * exp(-t / it.decay) * min(1.0, t / FADE_IN)
            }
            (v * end * Short.MAX_VALUE).toInt().toShort()
        }
    }
}
