package dev.oddgadgets.handheldstudio

import kotlin.math.PI
import kotlin.math.exp

/**
 * The first Game Boy's buzz, made the way the hardware makes it: by its power. The screen, the processor and the sound
 * amplifier all pull current from one weak regulator, the voltage dips with every pull, and the dips end up in the
 * sound. What owners and modders report (chipmusic.org threads on DMG noise):
 * - it comes mostly from the screen: a blanked screen silences it, busy patterns (stripes) make it louder;
 * - it follows what the processor is doing (LSDj's power save, which halts it, changes it);
 * - on the line out (before the amplifier) it's quiet while nothing plays and comes in with the notes: the sound
 *   rides on the dipping supply ([DAC]);
 * - on the headphones it's there all the time, whatever the volume wheel says ([PLAIN]), plus the amplifier's hiss.
 *
 * So [GbApu] asks this for every sample. The load is built from the screen's real timing (a row-select pulse as each of
 * the 144 lines starts, the line's pixels clocked out while it's drawn, nothing for the 10 lines of the vertical blank,
 * which is where the 59.7 Hz buzz and the 9.2 kHz whine come from), how much each row of the picture changes
 * ([row], from what [MiniGb] drew), whether the processor ran or slept, and how loud the sound is now. The sizes of
 * those parts and the filters are our own estimates (no one has measured them that we found), tuned to sound like a
 * DMG on headphones, not a recording.
 */
class GbHum(rate: Int) {
    // Where in the screen's timing the ticks being heard start, kept up by [advance].
    private var line = 0; private var dot = 0.0; private var lcd = false
    /** How much of the ticks being heard the processor ran (0 = halted throughout). */
    var busy = 1.0
    /** How busy each row of the picture was (0..1), from the last frame drawn. */
    private val rows = FloatArray(144)
    private var acc = 0.0; private var accN = 0.0
    // The regulator's output capacitor smooths the pulls (low-pass); its feedback evens out slow changes (high-pass).
    private val lpK = 1 - exp(-2 * PI * LP_HZ / rate); private val hpK = 1 - exp(-2 * PI * HP_HZ / rate)
    private var lp = 0.0; private var hp = 0.0
    private val rnd = java.util.Random(3)

    /** The ticks about to be heard start at screen line [line], dot [dot] (0..455), the screen on or off. */
    fun from(line: Int, dot: Int, on: Boolean) { this.line = line; this.dot = dot.toDouble(); lcd = on }

    /** Row [y] was just drawn: [screen] holds it at y × 160 as shades 0 (light) to 3. Makes no objects (it runs per line). */
    fun row(y: Int, screen: ByteArray) {
        if (y !in 0 until 144) return
        val at = y * 160; var dark = 0; var change = 0; var last = screen[at].toInt()
        for (x in 0 until 160) { val s = screen[at + x].toInt(); dark += s; change += kotlin.math.abs(s - last); last = s }
        busyRow(y, dark / 3f, change / 3f)
    }

    /** The same for a Game Boy Color's 15-bit [colors]. */
    fun rowColors(y: Int, colors: IntArray) {
        if (y !in 0 until 144) return
        val at = y * 160; var dark = 0f; var change = 0f; var last = -1f
        for (x in 0 until 160) {
            val c = colors[at + x]; val s = 1f - ((c and 31) + ((c shr 5) and 31) + ((c shr 10) and 31)) / 93f
            dark += s; if (last >= 0) change += kotlin.math.abs(s - last); last = s
        }
        busyRow(y, dark, change)
    }

    // Changing pixels flip the column drivers (stripes are the worst); dark ones hold them a little harder.
    private fun busyRow(y: Int, dark: Float, change: Float) { rows[y] = (change / 40f).coerceAtMost(1f) * 0.75f + dark / 160f * 0.25f }

    /** [n] clock ticks (4194304 a second) pass. */
    fun advance(n: Double) {
        acc += CPU * busy * n; accN += n
        if (!lcd) return
        var left = n
        while (left > 0) {
            val end = when { line >= 144 -> 456.0; dot < ROW_DOTS -> ROW_DOTS; dot < 80 -> 80.0; dot < 252 -> 252.0; else -> 456.0 }
            val step = minOf(left, end - dot)
            val load = when {
                line >= 144 -> VBLANK
                dot < ROW_DOTS -> if (line == 0) FRAME else ROW
                dot >= 80 && dot < 252 -> DATA + PIXELS * rows[line]
                else -> IDLE
            }
            acc += load * step; dot += step; left -= step
            if (dot >= 456) { dot -= 456; line = if (line >= 153) 0 else line + 1 }
        }
    }

    /**
     * A sample ends; [sound] is how loud the output is (0..1: the amplifier pulls with it). The supply's dip now, roughly
     * -1..1.
     */
    fun sample(sound: Double): Double {
        val load = (if (accN > 0) acc / accN else 0.0) + AMP * sound
        acc = 0.0; accN = 0.0
        lp += (load - lp) * lpK; val v = lp - hp; hp += (lp - hp) * hpK
        return v
    }

    /** The amplifier's own hiss, -1..1. */
    fun hiss() = rnd.nextDouble() * 2 - 1

    companion object {
        // Load (arbitrary units) while: a line's row is selected, the frame starts (the screen's polarity flips), the
        // line's pixels go out (plus [PIXELS] × how busy the row is), the rest of a line, the vertical blank.
        const val ROW_DOTS = 8.0
        const val ROW = 1.6; const val FRAME = 6.0; const val DATA = 0.35; const val PIXELS = 0.9; const val IDLE = 0.12; const val VBLANK = 0.0
        /** The processor running rather than halted. */
        const val CPU = 0.25
        /** The amplifier at full sound. */
        const val AMP = 0.15
        const val LP_HZ = 2600.0; const val HP_HZ = 18.0
        /** How much of the dip rides on the sound (×). */
        const val DAC = 0.8
        /** How much of it gets in after the volume (full scale ×). */
        const val PLAIN = 0.08
        const val HISS = 0.0015
    }
}
