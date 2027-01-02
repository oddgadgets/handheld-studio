package dev.oddgadgets.handheldstudio

import kotlin.math.pow

/** Notes to hertz, in one place for every sound and tune the app makes (equal temperament, A4 = MIDI key 69 = 440 Hz). */
internal object Pitch {
    private val NAMES = "C C# D D# E F F# G G# A A# B".split(' ')

    /** A MIDI key's frequency; fractions bend between keys. */
    fun hz(key: Double) = 440.0 * 2.0.pow((key - 69) / 12.0)

    /** A note by its name and octave, sharps only: "C4" is middle C, "A#5". */
    fun hz(name: String) = hz((NAMES.indexOf(name.dropLast(1)) + 12 * (name.last().digitToInt() + 1)).toDouble())
}
