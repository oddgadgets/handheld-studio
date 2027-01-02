package dev.oddgadgets.handheldstudio

/**
 * Drawing on a photo: pen, spray, shapes, fills, an eraser, stamps, letters and mirror tricks. It all goes on a canvas over the
 * photo, an IntArray with 0 where nothing is drawn: a shade + 1 on a grey photo, a colour on a coloured one. [DrawScreen] is the window.
 */
object Draw {
    /** In the order they stand in. [sizes]: how thick or big it can be. */
    enum class Tool(val label: String, val sizes: List<Int> = emptyList()) {
        PEN("Pen", listOf(1, 2, 3, 5, 8)), SPRAY("Spray", listOf(6, 12, 20)), LINE("Line", listOf(1, 2, 3, 5, 8)), BOX("Rectangle", listOf(1, 2, 3, 5, 8)), CIRCLE("Circle", listOf(1, 2, 3, 5, 8)), FILL("Fill"),
        ERASER("Eraser", listOf(2, 4, 8, 16)), STAMP("Stamp", listOf(1, 2, 3)), TEXT("Text", listOf(1, 2, 3)), SELECT("Select"), MOVE("Move"), PAPER("Paper");
        /** Pulled from one corner to the other. */
        val pulled get() = this == LINE || this == BOX || this == CIRCLE || this == SELECT
        /** Puts down something that can be moved after. */
        val puts get() = this == STAMP || this == TEXT || this == MOVE
    }

    /**
     * [text] in Handheld Studio's own 5 × 7 letters as a stamp in [shade] (letters it hasn't got are left as a gap), with a
     * one-pixel edge in the opposite shade when [outline], so it reads on any part of a photo.
     */
    fun textStamp(text: String, shade: Int, outline: Boolean, font: Map<Int, PxGlyph>? = null, emojiMax: Int = Int.MAX_VALUE): Stamp? {
        // Our 5×7 unless another font (the camera's own lettering, [CartFont.glyphs]) is given.
        val glyphs = font ?: PixelFont.glyphs.mapValues { (_, b) -> PxGlyph(PixelFont.W, PixelFont.H, b, PixelFont.ADVANCE) }
        val lineH = glyphs.values.maxOf { it.h }
        // Emoji with no drawing of ours are drawn from the phone's emoji font ([EmojiPixels]), a little taller than
        // the letters (twice the 5×7), letters sitting on the same bottom line.
        val emojiH = minOf(emojiMax, if (lineH < 12) 2 * lineH else lineH)
        class Piece(val g: PxGlyph?, val shades: IntArray?, val w: Int, val adv: Int)
        val pieces = EmojiPixels.graphemes(text).map { gr ->
            val c = gr.codePointAt(0); val one = gr.codePointCount(0, gr.length) == 1
            val key = if (glyphs.containsKey(c)) c else Character.toUpperCase(c)
            when {
                one && glyphs.containsKey(key) -> glyphs.getValue(key).let { Piece(it, null, it.w, it.adv) }
                EmojiPixels.isEmoji(gr) -> EmojiPixels.render(gr, emojiH)?.let { Piece(null, it, emojiH, emojiH + 1) }
                else -> null
            } ?: Piece(null, null, 0, glyphs[' '.code]?.adv ?: PixelFont.ADVANCE)
        }
        if (pieces.isEmpty()) return null
        val m = if (outline) 1 else 0
        val tall = if (pieces.any { it.shades != null }) maxOf(lineH, emojiH) else lineH
        val w = maxOf(1, pieces.sumOf { it.adv } - (pieces.last().adv - pieces.last().w)) + 2 * m; val h = tall + 2 * m
        val out = IntArray(w * h) { -1 }; var at = m
        pieces.forEach { p ->
            // Letters on one line, its middle on the emoji's.
            p.g?.let { g -> val top = m + (tall - lineH) / 2 + lineH - g.h; for (y in 0 until g.h) for (x in 0 until g.w) if (g[x, y] && at + x < w) out[(top + y) * w + at + x] = shade }
            p.shades?.let { e -> val top = m + tall - emojiH; for (i in e.indices) if (e[i] >= 0 && at + i % emojiH < w) out[(top + i / emojiH) * w + at + i % emojiH] = e[i] }
            at += p.adv
        }
        val edge = if (shade >= 2) 0 else 3
        return Stamp(w, h, IntArray(w * h) { i -> val x = i % w; val y = i / w
            when {
                out[i] >= 0 -> out[i]
                outline && (-1..1).any { dy -> (-1..1).any { dx -> val a = x + dx; val b = y + dy; a in 0 until w && b in 0 until h && out[b * w + a] >= 0 } } -> edge
                else -> -1
            } })
    }

    /**
     * What's being drawn: a photo's pixels, or a border's with the screen's place ([hole]) kept clear, where a photo
     * shows. [keep] takes the result.
     */
    class Job(val w: Int, val h: Int, val px: ByteArray, val title: String, val keepLabel: String, val hole: android.graphics.Rect? = null,
              /** A new border comes in more than one [size]: this one's name, and the [others] to switch to. */
              val size: String = "", val others: List<Job> = emptyList(),
              /** A colour photo: drawn over in full colour, each stamp, text and stroke in a palette of its own. */
              val color: ColorCombine.Layers? = null,
              /** The shades, and for a colour photo, or a grey one gone into colour, what's drawn over it. */
              val keep: (ByteArray, IntArray?) -> Unit) { internal val sheet by lazy { Sheet(this) } }

    /** [hole] back to the lightest shade (nothing is drawn where the screen goes). */
    fun clear(px: ByteArray, w: Int, hole: android.graphics.Rect?): ByteArray = if (hole == null) px else clear(px, w, hole.left, hole.top, hole.right, hole.bottom)
    fun clear(px: ByteArray, w: Int, left: Int, top: Int, right: Int, bottom: Int): ByteArray {
        for (y in top until bottom) for (x in left until right) px[y * w + x] = 0
        return px
    }

    /** A stamp's shades, -1 where the photo shows through; [argb]: its own colours, when it has them (0 there). */
    class Stamp(val w: Int, val h: Int, val px: IntArray, val argb: IntArray? = null) {
        private fun made(w: Int, h: Int, from: (Int, Int) -> Int) = Stamp(w, h, IntArray(w * h) { px[from(it % w, it / w)] }, argb?.let { a -> IntArray(w * h) { a[from(it % w, it / w)] } })
        fun flipped(across: Boolean) = made(w, h) { x, y -> if (across) y * w + w - 1 - x else (h - 1 - y) * w + x }
        /** A quarter to the right. */
        fun turned() = made(h, w) { x, y -> (h - 1 - x) * w + y }
        /** A text in one colour of your own; its edge black or white, whichever shows. */
        fun inked(argb: Int, shade: Int): Stamp { val edge = if (light(argb)) BLACK else WHITE; val gray = colors(this, null)
            return Stamp(w, h, px, IntArray(px.size) { val s = px[it]; if (s < 0) 0 else if (s == shade) argb else if (s == 0 || s == 3) edge else gray[it] }) }
    }
    const val BLACK = 0xFF000000.toInt(); const val WHITE = -1
    fun light(c: Int) = GbExact.luma(c and 0xFFFFFF) >= 128
    /** The shade nearest to a colour. */
    fun shade(c: Int) = 3 - (GbExact.luma(c and 0xFFFFFF) + 42) / 85

    /** A square of [size] around (x, y), a round one from 4 on. */
    private inline fun dot(w: Int, h: Int, x: Int, y: Int, size: Int, put: (Int) -> Unit) {
        val o = (size - 1) / 2
        for (dy in 0 until size) for (dx in 0 until size) {
            val a = x - o + dx; val b = y - o + dy
            if (size > 3) { val p = 2 * dx - size + 1; val q = 2 * dy - size + 1; if (p * p + q * q > size * size) continue }
            if (a in 0 until w && b in 0 until h) put(b * w + a)
        }
    }

    /** A pen stroke from (x0, y0) to (x1, y1), no gaps however fast the finger moved. */
    fun line(px: IntArray, w: Int, h: Int, x0: Int, y0: Int, x1: Int, y1: Int, size: Int, ink: Int): IntArray { line(w, h, x0, y0, x1, y1, size) { px[it] = ink }; return px }
    /** A puff from a spray can: loose dots within [size] across, more in the middle. */
    fun spray(px: IntArray, w: Int, h: Int, x: Int, y: Int, size: Int, ink: Int, rnd: kotlin.random.Random = kotlin.random.Random): IntArray {
        repeat(size * size / 24 + 2) { val r = size / 2.0 * rnd.nextDouble(); val t = rnd.nextDouble() * 2 * Math.PI; val a = Math.round(x + r * Math.cos(t)).toInt(); val b = Math.round(y + r * Math.sin(t)).toInt()
            if (a in 0 until w && b in 0 until h) px[b * w + a] = ink }
        return px }
    /** A line, rectangle or circle ([tool]) from one corner to the other, [size] thick, or [full]. */
    fun shape(px: IntArray, w: Int, h: Int, tool: Tool, x0: Int, y0: Int, x1: Int, y1: Int, size: Int, full: Boolean, ink: Int): IntArray {
        if (tool == Tool.LINE) return line(px, w, h, x0, y0, x1, y1, size, ink)
        val l = minOf(x0, x1); val r = maxOf(x0, x1); val t = minOf(y0, y1); val b = maxOf(y0, y1)
        val cx = (l + r) / 2.0; val cy = (t + b) / 2.0; val rx = (r - l + 1) / 2.0; val ry = (b - t + 1) / 2.0
        fun inside(x: Int, y: Int) = if (tool == Tool.BOX) x in l..r && y in t..b else { val p = (x - cx) / rx; val q = (y - cy) / ry; p * p + q * q <= 1.0 }
        for (y in maxOf(t, 0)..minOf(b, h - 1)) for (x in maxOf(l, 0)..minOf(r, w - 1))
            if (inside(x, y) && (full || !(inside(x - size, y) && inside(x + size, y) && inside(x, y - size) && inside(x, y + size)))) px[y * w + x] = ink
        return px }
    private inline fun line(w: Int, h: Int, x0: Int, y0: Int, x1: Int, y1: Int, size: Int, put: (Int) -> Unit) {
        var x = x0; var y = y0
        val dx = kotlin.math.abs(x1 - x0); val dy = -kotlin.math.abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1; val sy = if (y0 < y1) 1 else -1
        var err = dx + dy
        while (true) {
            dot(w, h, x, y, size, put)
            if (x == x1 && y == y1) break
            val e2 = 2 * err
            if (e2 >= dy) { err += dy; x += sx }
            if (e2 <= dx) { err += dx; y += sy }
        }
    }

    /** Everything joined to (x, y) side by side that's [same] as it, by index. */
    private inline fun flood(w: Int, h: Int, x: Int, y: Int, same: (Int, Int) -> Boolean, put: (Int) -> Unit) {
        if (x !in 0 until w || y !in 0 until h) return
        val seen = BooleanArray(w * h); val stack = IntArray(w * h); var n = 0; val from = y * w + x
        stack[n++] = from; seen[from] = true
        while (n > 0) {
            val i = stack[--n]; val a = i % w; val b = i / w
            for (side in 0..3) { val j = when (side) { 0 -> if (a > 0) i - 1 else -1; 1 -> if (a < w - 1) i + 1 else -1; 2 -> if (b > 0) i - w else -1; else -> if (b < h - 1) i + w else -1 }
                if (j >= 0 && !seen[j] && same(from, j)) { seen[j] = true; stack[n++] = j } }
        }
        for (i in seen.indices) if (seen[i]) put(i)
    }
    /**
     * Everything that looks the same ([seen]) joined to (x, y) becomes [ink] in [px]; with a [pattern] only its dots do ([other] when
     * they couldn't be seen); with a [tile], in its [colors], it's covered in that, one next to the other.
     */
    fun fill(px: IntArray, seen: IntArray, w: Int, h: Int, x: Int, y: Int, ink: Int, pattern: FramePattern = FramePattern.NONE, other: Int = ink, tile: Stamp? = null, colors: IntArray? = null): IntArray {
        val dot = if (pattern != FramePattern.NONE && seen.getOrNull(y * w + x) == ink) other else ink
        flood(w, h, x, y, { a, b -> seen[a] == seen[b] }) { i -> val v = if (tile != null) colors!![tile.at(i, w)] else if (pattern == FramePattern.NONE || pattern.on(i % w, i / w)) dot else 0; if (v != 0) px[i] = v }
        return px
    }
    /** The shade a pattern takes on its own shade. */
    fun next(shade: Int) = if (shade < 3) shade + 1 else 2
    private fun Stamp.at(i: Int, across: Int) = i / across % h * w + i % across % w

    /** A line of one pixel round the photo's place [hole]. */
    fun around(px: IntArray, w: Int, h: Int, hole: android.graphics.Rect, ink: Int): IntArray {
        val l = hole.left - 1; val t = hole.top - 1
        for ((x, y) in listOf(l to t, hole.right to hole.bottom)) { line(px, w, h, l, y, hole.right, y, 1, ink); line(px, w, h, x, t, x, hole.bottom, 1, ink) }
        return px
    }

    /** [s] in its [colors] (0 = see-through), centred on (x, y), each of its pixels [scale] × [scale]. */
    fun stamp(px: IntArray, w: Int, h: Int, s: Stamp, x: Int, y: Int, scale: Int, colors: IntArray): IntArray {
        val l = x - s.w * scale / 2; val t = y - s.h * scale / 2
        for (j in 0 until s.h * scale) for (i in 0 until s.w * scale) {
            val c = colors[j / scale * s.w + i / scale]; val a = l + i; val b = t + j
            if (c != 0 && a in 0 until w && b in 0 until h) px[b * w + a] = c
        }
        return px
    }
    /** [s] in the colours of [pal], or its own without one (0 = see-through). */
    fun colors(s: Stamp, pal: Palette?): IntArray = s.argb.takeIf { pal == null } ?: IntArray(s.px.size) { k -> s.px[k].let { if (it < 0) 0 else (pal ?: Palettes.builtIn[Palettes.DEFAULT_INDEX]).argb(it) } }
    /** The left half of what's [seen] mirrored onto the right ([across]), or the top half onto the bottom. */
    fun mirror(px: IntArray, seen: IntArray, w: Int, h: Int, across: Boolean): IntArray {
        if (across) for (y in 0 until h) for (x in 0 until w / 2) px[y * w + w - 1 - x] = seen[y * w + x]
        else for (y in 0 until h / 2) for (x in 0 until w) px[(h - 1 - y) * w + x] = seen[y * w + x]
        return px
    }

    /** Ways to wipe it all away: when each dot goes, 0 to 1. */
    enum class Wipe(val label: String) { DOTS("Dots"), BLINDS("Blinds"), CIRCLE("Circle"), SWEEP("Sweep");
        fun at(i: Int, w: Int, h: Int): Float { val x = i % w; val y = i / w
            return when (this) { DOTS -> ((x * 73856093 xor y * 19349663) * -1640531535 ushr 24) / 256f; BLINDS -> y * 8 % h / h.toFloat(); SWEEP -> x / w.toFloat()
                CIRCLE -> { val p = (2f * x - w) / w; val q = (2f * y - h) / h; 1f - kotlin.math.sqrt((p * p + q * q) / 2) } } } }

    /** The lightest shade reachable from the edge shows the photo through; enclosed light parts (eye whites) stay. */
    fun seeThrough(w: Int, h: Int, shades: IntArray): IntArray {
        val out = shades.copyOf(); val stack = IntArray(w * h); var n = 0
        fun go(i: Int) { if (out[i] == 0) { out[i] = -1; stack[n++] = i } }
        for (x in 0 until w) { go(x); go((h - 1) * w + x) }
        for (y in 0 until h) { go(y * w); go(y * w + w - 1) }
        while (n > 0) {
            val i = stack[--n]; val a = i % w; val b = i / w
            if (a > 0) go(i - 1); if (a < w - 1) go(i + 1); if (b > 0) go(i - w); if (b < h - 1) go(i + w)
        }
        return out
    }

    /** Rows of '.' (see-through) and '0'…'3'. */
    private fun parse(vararg rows: String) = Stamp(rows[0].length, rows.size, IntArray(rows.size * rows[0].length) { i ->
        rows[i / rows[0].length][i % rows[0].length].let { if (it == '.') -1 else it - '0' } })

    /** Handheld Studio's own stamps, always there; the camera's own come first once read off a cartridge ([CartStamps]). */
    val OWN: List<Stamp> = listOf(
        parse(".33...33.", "3223.3223", "322232223", "322222223", ".3222223.", "..32223..", "...323...", "....3....", "........."),
        parse("....3....", "...313...", "..31113..", "333111333", ".3111113.", "..31113..", ".311.113.", ".31...13.", ".3.....3."),
        parse("..33333..", ".3000003.", "303000303", "303000303", "300000003", "303000303", "300333003", ".3000003.", "..33333.."),
        parse("3...3...3", ".3..3..3.", "...333...", "..31113..", "333111333", "..31113..", "...333...", ".3..3..3.", "3...3...3"),
        parse("....3333.", "....3..3.", "....3..3.", "....3..3.", "....3..3.", "..333333.", ".3333.333", "..33...33", "........."),
        parse("..33.33..", ".3113113.", "..32223..", ".3122213.", ".3112113.", "..33.33..", "....3....", "...33....", "....3...."),
        parse(".....33..", "....33...", "...33....", "..333333.", ".....33..", "....33...", "...33....", "..3......", "........."),
        parse("3.......3", "33.....33", "313333313", "300000003", "303000303", "300030003", "300303003", ".3000003.", "..33333.."),
    )
}

/** A camera's pictures are kept as blocks: [tw] × [th] tiles, row by row, from byte [at] of a ROM bank. */
internal object CartBlock {
    fun ink(bank: ByteArray, at: Int, tw: Int, th: Int): Int = (0 until tw * th * 8).sumOf { Integer.bitCount((bank[at + it * 2].toInt() or bank[at + it * 2 + 1].toInt()) and 255) }
    /** [all], [w] wide, cut to what isn't 0: how wide and high that is, and its pixels. */
    fun cut(all: IntArray, w: Int): Triple<Int, Int, IntArray> {
        val on = all.indices.filter { all[it] != 0 }; val l = on.minOf { it % w }; val t = on.first() / w
        val sw = on.maxOf { it % w } - l + 1; val sh = on.last() / w - t + 1
        return Triple(sw, sh, IntArray(sw * sh) { all[(t + it / sw) * w + l + it % sw] })
    }
    /** The block as a stamp, cut to what's drawn; null when there's less than [least] on it. */
    fun stamp(bank: ByteArray, at: Int, tw: Int, th: Int, least: Int): Draw.Stamp? {
        if (at + tw * th * 16 > bank.size || ink(bank, at, tw, th) < least) return null
        val w = tw * 8; val all = IntArray(w * th * 8) { i -> val x = i % w; val y = i / w
            val b = at + (y / 8 * tw + x / 8) * 16 + y % 8 * 2
            ((bank[b].toInt() shr (7 - x % 8)) and 1) or (((bank[b + 1].toInt() shr (7 - x % 8)) and 1) shl 1) }
        val (sw, sh, px) = cut(all, w)
        return Draw.Stamp(sw, sh, Draw.seeThrough(sw, sh, px))
    }
    /** [most] blocks after each other, up to the first empty one; none if one is nearly all ink (then it isn't pictures). */
    fun run(bank: ByteArray, at: Int, tw: Int, th: Int, most: Int): List<Draw.Stamp> {
        val out = ArrayList<Draw.Stamp>(); val size = tw * th * 16
        for (k in 0 until most) { val s = stamp(bank, at + k * size, tw, th, 12) ?: break
            if (ink(bank, at + k * size, tw, th) >= tw * th * 56) return emptyList(); out += s }
        return out
    }
}

/**
 * The Game Boy Camera's own stamps, out of the user's own cartridge or ROM file (never shipped). Bank 0x2C starts with
 * its face parts (eyes, mouths, noses…), 64 blocks of 32 × 16. Kept in the app's files only.
 */
object CartStamps {
    const val BANK = 0x2C
    private const val FILE = "faces.bin"

    fun find(bank: ByteArray): List<Draw.Stamp> {
        if (bank.size < 0x4000) return emptyList()
        val out = (0 until 64).mapNotNull { CartBlock.stamp(bank, it * 128, 4, 2, 8) }
        // Not the sheet we know (another ROM's layout): nothing rather than garbage.
        return if (out.size >= 40 && (0 until 64).sumOf { CartBlock.ink(bank, it * 128, 4, 2) } < 64 * 512 * 6 / 10) out else emptyList()
    }

    fun encode(l: List<Draw.Stamp>): ByteArray {
        val o = java.io.ByteArrayOutputStream(); o.write(l.size shr 8); o.write(l.size and 255)
        l.forEach { s -> o.write(s.w); o.write(s.h); s.px.forEach { o.write(it + 1) } }
        return o.toByteArray()
    }
    fun decode(b: ByteArray): List<Draw.Stamp> = runCatching {
        val n = (b[0].toInt() and 255 shl 8) or (b[1].toInt() and 255); var p = 2
        List(n) { val w = b[p].toInt() and 255; val h = b[p + 1].toInt() and 255; p += 2
            Draw.Stamp(w, h, IntArray(w * h) { (b[p + it].toInt() and 255) - 1 }).also { p += w * h } }
    }.getOrDefault(emptyList())

    fun load(ctx: android.content.Context): List<Draw.Stamp> {
        java.io.File(ctx.filesDir, "stamps.bin").delete() // before 0.4.50: cut in the wrong places
        return load(ctx, FILE)
    }
    /** Stamps kept in the app's file [name]: the camera's faces, pictures and symbols all go this way. */
    fun load(ctx: android.content.Context, name: String) = java.io.File(ctx.filesDir, name).takeIf { it.exists() }?.readBytes()?.let(::decode).orEmpty()
    fun store(ctx: android.content.Context, name: String, l: List<Draw.Stamp>) = java.io.File(ctx.filesDir, name).writeSafely(encode(l))
    fun store(ctx: android.content.Context, l: List<Draw.Stamp>) = store(ctx, FILE, l)
}

/**
 * The Game Boy Camera's symbols, out of the user's own cartridge or ROM (never shipped): bank 0x2F holds 16 × 16 glyphs
 * laid out like its font (four tiles each); from glyph [FIRST] come shapes, card suits, hearts, money signs, a phone,
 * line pieces, faces, arrows and fills. Kept in the app's files only, offered as stamps after the camera's own.
 */
object CartSymbols {
    const val BANK = 0x2F
    const val FIRST = 96
    private const val COUNT = 76
    private const val FILE = "symbols.bin"

    fun find(bank: ByteArray): List<Draw.Stamp> {
        if (bank.size < (FIRST + COUNT) * 64) return emptyList()
        // The first is a filled square: nearly all of it inked. Not that: another ROM's layout, nothing rather than garbage.
        if (CartBlock.ink(bank, FIRST * 64, 2, 2) < 140) return emptyList()
        val out = (0 until COUNT).mapNotNull { CartBlock.stamp(bank, (FIRST + it) * 64, 2, 2, 3) }
        return if (out.size >= 40) out else emptyList()
    }

    fun load(ctx: android.content.Context) = CartStamps.load(ctx, FILE)
    fun store(ctx: android.content.Context, l: List<Draw.Stamp>) = CartStamps.store(ctx, FILE, l)
}

/**
 * The Game Boy Camera's picture stamps, out of the user's own cartridge or ROM (never shipped): a dog, a cake, wings, a
 * car… in bank 0x2D (32 × 32 each), and an edition's own big ones (Gold and the Japanese camera) from the middle of
 * bank 0x2C (40 × 40). Kept in the app's files only.
 */
object CartPics {
    private const val MAX = 48
    private const val FILE = "pics.bin"

    /** From banks 0x2C and 0x2D, [two]. */
    fun find(two: ByteArray): List<Draw.Stamp> {
        if (two.size < 0x8000) return emptyList()
        val out = CartBlock.run(two, 0x4000, 4, 4, MAX)
        return if (out.size >= 12) CartBlock.run(two.copyOf(0x4000), 0x2000, 5, 5, 20) + out else emptyList()
    }

    fun load(ctx: android.content.Context) = CartStamps.load(ctx, FILE)
    fun store(ctx: android.content.Context, l: List<Draw.Stamp>) = CartStamps.store(ctx, FILE, l)
}

/**
 * The camera's own pictures (its hidden album: sample photos, lined paper, a calendar…), from the user's own cartridge
 * or ROM (never shipped): banks 0x36–0x3D, four 0x1000-byte slots each, a 128 × 112 picture at each slot's start (like
 * a save's photo slots). The first two are the album's placeholders ("?" / "Blank"); plain fills and repeats are skipped.
 */
object CartAlbum {
    const val FIRST_BANK = 0x36
    const val BANKS = 8
    const val W = 128; const val H = 112

    /** The pictures, as shades (0..3) row by row; empty if it doesn't look like a camera's album. */
    fun find(bank: (Int) -> ByteArray): List<ByteArray> {
        val out = (2 until BANKS * 4).mapNotNull { s ->
            val b = bank(FIRST_BANK + s / 4); if (b.size < 0x4000) return emptyList()
            val px = GbPicture.decodeTiles(b, (s % 4) * 0x1000, W, H)
            // One shade (white, black, grey fills) is a placeholder, not a picture.
            val counts = IntArray(4).also { c -> px.forEach { c[it.toInt()]++ } }
            if (counts.count { it > W * H / 50 } < 2) null else px
        }.distinctBy { it.contentHashCode() }
        return if (out.size >= 8) out else emptyList()
    }

    /** The empty pages among them, to draw or write on (lined paper, a calendar): mostly white, at least six thin lines across or down, and most of the ink is in lines. */
    fun pages(l: List<ByteArray>): List<ByteArray> = l.filter { px ->
        if (px.size != W * H) return@filter false
        if (px.count { it.toInt() == 0 } < W * H * 7 / 10) return@filter false
        fun ink(x: Int, y: Int) = px[y * W + x] > 1
        val across = (0 until H).filter { y -> (0 until W).count { ink(it, y) } > W * 2 / 5 }.toSet()
        val down = (0 until W).filter { x -> (0 until H).count { ink(x, it) } > H * 2 / 5 }.toSet()
        // One or two pixels thick: a drawing's dark parts are thicker.
        fun lines(at: Set<Int>) = at.count { it - 1 !in at && it + 2 !in at }
        var all = 0; var inLines = 0
        for (y in 0 until H) for (x in 0 until W) if (ink(x, y)) { all++; if (y in across || x in down) inLines++ }
        maxOf(lines(across), lines(down)) >= 6 && inLines > all * 3 / 5
    }

    fun file(edition: String) = "album_" + edition.lowercase().replace(Regex("[^a-z0-9]"), "") + ".bin"
    fun load(f: java.io.File, edition: String): List<ByteArray> = f.readBytes().let { d -> val n = size(edition).let { (w, h) -> w * h }; (0 until d.size / n).map { d.copyOfRange(it * n, (it + 1) * n) } }
    /** How big [edition]'s pictures are: the camera's photos, or a page of Mario Paint's. */
    fun size(edition: String) = if (edition == MarioPaint.NAME) MarioPaint.W to MarioPaint.H else W to H
    fun store(ctx: android.content.Context, edition: String, l: List<ByteArray>) =
        java.io.File(ctx.filesDir, file(edition)).writeBytes(l.fold(ByteArray(0)) { a, b -> a + b })
}

/**
 * Emoji as pixel art: drawn with the phone's own emoji font at four times the size, each 4 × 4 block averaged into one
 * pixel, see-through where it's mostly clear, the rest in the four shades (its own darkest to lightest spread over
 * them, so a pale emoji still has dark and light). Nothing is stored or shipped: it's drawn when typed.
 */
object EmojiPixels {
    /** [text] split into what reads as one letter each (an emoji with its skin tone or joiners stays whole). */
    fun graphemes(text: String): List<String> {
        val it = java.text.BreakIterator.getCharacterInstance(); it.setText(text)
        val out = ArrayList<String>(); var a = it.first(); var b = it.next()
        while (b != java.text.BreakIterator.DONE) { out += text.substring(a, b); a = b; b = it.next() }
        return out
    }

    fun isEmoji(g: String): Boolean = g.codePoints().anyMatch { c ->
        c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF || c in 0x2B00..0x2BFF || c == 0x2764 || c == 0x00A9 || c == 0x00AE ||
            Character.getType(c) == Character.OTHER_SYMBOL.toInt()
    }

    private val cache = java.util.concurrent.ConcurrentHashMap<String, IntArray>()

    /** [size] × [size] shades (0 lightest … 3 darkest), -1 see-through; null when the phone has no drawing for it. */
    fun render(g: String, size: Int): IntArray? = cache["$size:$g"] ?: run {
        val k = 4; val big = size * k
        val bm = android.graphics.Bitmap.createBitmap(big, big, android.graphics.Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = big * 0.84f; textAlign = android.graphics.Paint.Align.CENTER }
        val fm = paint.fontMetrics
        android.graphics.Canvas(bm).drawText(g, big / 2f, big / 2f - (fm.ascent + fm.descent) / 2, paint)
        val px = IntArray(big * big).also { bm.getPixels(it, 0, big, 0, 0, big, big) }
        val alpha = FloatArray(size * size); val luma = FloatArray(size * size)
        for (y in 0 until size) for (x in 0 until size) {
            var a = 0f; var l = 0f
            for (dy in 0 until k) for (dx in 0 until k) {
                val c = px[(y * k + dy) * big + x * k + dx]; val ca = (c ushr 24) / 255f
                a += ca; l += ca * (0.299f * (c shr 16 and 255) + 0.587f * (c shr 8 and 255) + 0.114f * (c and 255)) / 255f
            }
            alpha[y * size + x] = a / (k * k); luma[y * size + x] = if (a > 0f) l / a else 1f
        }
        val solid = (0 until size * size).filter { alpha[it] >= 0.5f }
        if (solid.size < 3) return@run null
        val lo = solid.minOf { luma[it] }; val hi = solid.maxOf { luma[it] }
        fun clear(x: Int, y: Int) = x !in 0 until size || y !in 0 until size || alpha[y * size + x] < 0.5f
        IntArray(size * size) { i -> val x = i % size; val y = i / size
            when {
                alpha[i] < 0.5f -> -1
                // A dark line round the shape, so it reads at this size.
                clear(x - 1, y) || clear(x + 1, y) || clear(x, y - 1) || clear(x, y + 1) -> 3
                hi - lo < 0.08f -> 1
                // Inside: three shades, lightest to dark, kept apart from the outline.
                else -> Math.round((hi - luma[i]) / (hi - lo) * 2).coerceIn(0, 2)
            }
        }.also { cache["$size:$g"] = it }
    }
}
