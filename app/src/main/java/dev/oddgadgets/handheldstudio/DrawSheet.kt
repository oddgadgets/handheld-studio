package dev.oddgadgets.handheldstudio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * A stamp or a text ([word]: the shade of its letters) put down with its middle at [x], [y]; in colour in those of [pal], or its own (null). Strokes drawn
 * after it lie on it as [ink], so the stamp under them can still be moved and recoloured.
 */
internal class Laid(val s: Draw.Stamp, val x: Int, val y: Int, val scale: Int, val pal: Palette?, val word: Int? = null, val ink: IntArray? = null) {
    fun to(x: Int = this.x, y: Int = this.y, pal: Palette? = this.pal, s: Draw.Stamp = this.s) = Laid(s, x, y, scale, pal, word)
    fun hit(a: Int, b: Int, slack: Int) = ink == null && kotlin.math.abs(a - x) <= s.w * scale / 2 + slack && kotlin.math.abs(b - y) <= s.h * scale / 2 + slack
}

/** The drawing at one moment: the grey photo or paper under it ([clean]), what's drawn for good ([base]), what lies on that and can still be moved, and all of it together ([over]). [tint]: a grey photo gone into colour, in these. */
internal class Drawn(val clean: ByteArray, val base: IntArray, val laid: List<Laid>, val over: IntArray, val tint: Palette?)

/** One [Draw.Job] being worked on, with its undo and redo. */
internal class Sheet(val job: Draw.Job) {
    private val w = job.w; private val h = job.h
    var now by mutableStateOf((job.color?.over ?: IntArray(w * h)).let { Drawn(job.px.copyOf(), it, emptyList(), it, null) })
    private val before = ArrayList<Drawn>(); private val after = ArrayList<Drawn>()
    /** Changes with the lists, so what reads it follows them. */
    private var steps by mutableIntStateOf(0)
    /** A big border's steps take more room, so there are fewer. */
    private val most = (32_000_000 / (w * h * 8)).coerceIn(12, 50)
    val canUndo get() = steps >= 0 && before.isNotEmpty(); val canRedo get() = steps >= 0 && after.isNotEmpty()
    val color get() = job.color != null || now.tint != null
    fun push() { before += now; if (before.size > most) before.removeAt(0); after.clear(); steps++ }
    fun undo() { after += now; now = before.removeAt(before.lastIndex); steps++ }
    fun redo() { before += now; now = after.removeAt(after.lastIndex); steps++ }
    /** Everything as it was now, to go back to. */
    fun mark(): () -> Unit { val n = now; val b = before.toList(); val a = after.toList(); return { now = n; before.clear(); before += b; after.clear(); after += a; steps++ } }

    /** [pal]'s shade [k] on this canvas. */
    fun ink(pal: Palette, k: Int) = if (color) pal.argb(k) else k + 1
    fun colors(s: Draw.Stamp, pal: Palette?) = if (color) Draw.colors(s, pal) else IntArray(s.px.size) { s.px[it] + 1 }
    /** [d] with another [base], and [laid] on it; nothing where a border's photo goes. */
    fun lay(d: Drawn, base: IntArray = d.base, laid: List<Laid> = d.laid): Drawn {
        val b = open(base); return Drawn(d.clean, b, laid, if (laid.isEmpty()) b else open(laid.fold(b.copyOf()) { o, t -> t.ink?.let { for (i in it.indices) if (it[i] != 0) o[i] = it[i]; o } ?: Draw.stamp(o, w, h, t.s, t.x, t.y, t.scale, colors(t.s, t.pal)) }), d.tint) }
    private fun open(o: IntArray): IntArray { job.hole?.let { r -> for (y in r.top until r.bottom) o.fill(0, y * w + r.left, y * w + r.right) }; return o }
    /** What strokes after [d]'s last stamp go on, and [d] with that in it. */
    fun top(d: Drawn): IntArray = if (d.laid.isEmpty()) d.base.copyOf() else d.laid.last().ink?.copyOf() ?: IntArray(w * h)
    fun inked(d: Drawn, top: IntArray) = if (d.laid.isEmpty()) lay(d, top) else lay(d, laid = (if (d.laid.last().ink != null) d.laid.dropLast(1) else d.laid) + Laid(NONE, 0, 0, 1, null, ink = top))
    /** How [d] looks, in this canvas's own numbers. */
    fun seen(d: Drawn): IntArray = job.color?.drawn(d.over)?.argb() ?: IntArray(w * h) { i -> d.over[i].let { if (it != 0) it else if (d.tint != null) d.tint.argb(d.clean[i].toInt()) else d.clean[i] + 1 } }
    fun argb(d: Drawn, pal: Palette): IntArray = seen(d).also { if (!color) for (i in it.indices) it[i] = pal.argb(it[i] - 1) }

    /** A grey photo from here on in colour, as it looks in [pal]. */
    fun intoColor(pal: Palette) { if (color || job.hole != null) return
        fun c(o: IntArray) = IntArray(o.size) { if (o[it] == 0) 0 else pal.argb(o[it] - 1) }
        val d = now; push(); now = Drawn(d.clean, c(d.base), d.laid.map { if (it.ink != null) Laid(it.s, 0, 0, 1, null, ink = c(it.ink)) else it.to(pal = pal) }, c(d.over), pal) }
    /** Another page under it all; what's drawn for good goes, the stamps that can still be moved stay. */
    fun paper(page: ByteArray) { push(); now = lay(Drawn(page, now.base, emptyList(), now.over, null), IntArray(w * h), now.laid.filter { it.ink == null }) }

    /**
     * The part between two corners as a stamp, where it lay; [cut]: taken out of the picture. [drawn]: only what's drawn, not the photo.
     * Null when there's nothing in it.
     */
    fun piece(x0: Int, y0: Int, x1: Int, y1: Int, cut: Boolean, drawn: Boolean): Laid? {
        val l = minOf(x0, x1); val t = minOf(y0, y1); val pw = kotlin.math.abs(x1 - x0) + 1; val ph = kotlin.math.abs(y1 - y0) + 1; val d = now; val seen = seen(d)
        val v = IntArray(pw * ph) { k -> val i = (t + k / pw) * w + l + k % pw; if (drawn && d.over[i] == 0) 0 else seen[i] }
        if (v.all { it == 0 }) return null
        val s = if (color) Draw.Stamp(pw, ph, IntArray(v.size) { if (v[it] == 0) -1 else Draw.shade(v[it]) }, v) else Draw.Stamp(pw, ph, IntArray(v.size) { v[it] - 1 })
        val put = Laid(s, l + pw / 2, t + ph / 2, 1, null); push()
        now = if (!cut) lay(d, laid = d.laid + put) else { val paper = if (drawn) 0 else if (!color) 1 else d.tint?.argb(0) ?: Draw.WHITE; val b = d.over.copyOf()
            for (y in t until t + ph) b.fill(paper, y * w + l, y * w + l + pw); lay(d, b, listOf(put)) }
        return put }

    /** What [Draw.Job.keep] takes: the shades, with a grey drawing in them; what's drawn in colour. */
    fun keep() { val d = now; if (color) job.keep(d.clean, if (d.tint != null) seen(d) else d.over) else job.keep(ByteArray(w * h) { i -> d.over[i].let { if (it != 0) (it - 1).toByte() else d.clean[i] } }, null) }
    private companion object { val NONE = Draw.Stamp(0, 0, IntArray(0)) }
}

/** Stamps cut out of your own drawings ([Sheet.piece]), kept on the phone. */
internal object MyStamps {
    const val FILE = "my-stamps.bin"; const val MOST = 60
    fun encode(l: List<Draw.Stamp>): ByteArray = java.io.ByteArrayOutputStream().also { b -> java.io.DataOutputStream(b).use { o -> o.writeInt(l.size)
        for (s in l) { o.writeShort(s.w); o.writeShort(s.h); o.writeBoolean(s.argb != null); s.px.forEach { o.writeByte(it) }; s.argb?.forEach { o.writeInt(it) } } } }.toByteArray()
    fun decode(b: ByteArray): List<Draw.Stamp> = runCatching { java.io.DataInputStream(b.inputStream()).use { i -> List(i.readInt().also { require(it in 0..MOST) }) {
        val w = i.readUnsignedShort(); val h = i.readUnsignedShort(); require(w * h in 1..1_000_000); val c = i.readBoolean(); Draw.Stamp(w, h, IntArray(w * h) { i.readByte().toInt().coerceIn(-1, 3) }, if (c) IntArray(w * h) { i.readInt() } else null) } } }.getOrDefault(emptyList())
}
