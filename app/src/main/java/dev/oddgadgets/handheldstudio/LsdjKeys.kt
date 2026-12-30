package dev.oddgadgets.handheldstudio

/**
 * LSDj's own help, read from the owner's game file: every version brings its own list, so it's never out of date. In the
 * file it's plain text ("<SEL+A>...PASTE PHRASE") behind "HELP / V9.4.2": a menu, then a page per screen. Checked with
 * 9.2.L and 9.4.2; empty when a version has none.
 */
internal object LsdjHelp {
    /** The buttons and what they do; no [keys]: a line of text. [raw]: the buttons as the file has them. */
    class Line(val keys: String, val what: String, val raw: String = "")
    class Page(val title: String, val lines: List<Line>)
    /** Where LSDj comes from. */
    const val SITE = "https://www.littlesounddj.com"
    /** Every version's manual. */
    const val MANUALS = "https://www.littlesounddj.com/lsd/latest/documentation/"

    fun read(rom: ByteArray): List<Page> {
        val mark = "HELP / V".toByteArray()
        var at = (0..rom.size - mark.size).firstOrNull { i -> mark.indices.all { rom[i + it] == mark[it] } } ?: return emptyList()
        val end = minOf(rom.size, at + 0x2000); val pages = ArrayList<Page>(); val s = StringBuilder()
        while (at < end) { val c = rom[at++].toInt() and 255
            if (c == 0) { if ('\n' in s) pages += page(s.toString()); s.clear() } else if (c == 10 || c in 32..126) s.append(c.toChar()) else break }
        return pages
    }

    private fun page(s: String): Page {
        var rows = s.lines().map { it.trim() }; val named = !rows[0].startsWith("<")
        val title = if (named) say(rows[0].removeSuffix(" SCREEN")) else "Commands"
        if (named) rows = rows.drop(1)
        val out = ArrayList<Line>(); var i = 0; var gap = true
        while (i < rows.size) { val r = rows[i++]
            if (r.isEmpty()) { gap = true; continue }
            val shut = r.indexOf('>')
            if (r[0] == '<' && shut > 0) { val raw = r.substring(1, shut)
                // What it does stands on the next line when it doesn't fit beside the buttons.
                val what = r.substring(shut + 1).trimStart('.', ' ').ifEmpty { rows.getOrElse(i++) { "" } }
                out += Line(if (named) keys(raw) else raw, say(what), raw)
            } else if (!gap && out.lastOrNull()?.keys == "") out += Line("", out.removeAt(out.size - 1).what + " " + say(r).replaceFirstChar { it.lowercase() })
            else out += Line("", say(r))
            gap = false }
        return Page(title, out)
    }
    /** Capitals only at the start and for a button in the text. */
    private fun say(s: String) = s.lowercase().trimEnd('.', ':').replace(Regex("<(.+?)>")) { it.groupValues[1].uppercase() }.replace('[', '(').replace(']', ')').replaceFirstChar { it.uppercase() }
    private val names = mapOf("SEL" to "Select", "START" to "Start", "DPAD" to "D-pad", "L" to "Left", "R" to "Right", "U" to "Up", "D" to "Down", "ON" to "on", "CMD" to "command")
    private fun keys(s: String) = Regex("[A-Z]+").replace(s) { names[it.value] ?: it.value }.replace('[', '(').replace(']', ')')
}

/**
 * LSDj's button combos as buttons of their own, each tried on the real LSDj (9.4.2) at the speed [PadQueue] presses them.
 * [raw] is how LSDj's help writes it: one its version doesn't know isn't shown.
 */
internal enum class LsdjShortcut(val label: String, private val raw: String) {
    SELECT("Select", "SEL+B"), LINE("Select line", "SEL+[B,B]"), ALL("Select all", "SEL+[B,B,B]"), COPY("Copy", "SEL+B"), CUT("Cut", "B+A"), PASTE("Paste", "SEL+A"),
    CLONE("Clone", "SEL+[B,A]"), NEW("New", "A,A"), MUTE("Mute", "B+SEL"), SOLO("Solo", "B+START"), UNMUTE("Unmute all", "B+START"),
    PLAY("Play/stop", "SEL+START"), ROW("Queue row", "L+START"), LIVE("Live mode", "SEL+L");

    /** The buttons held, one after the other. [block]: a block is marked ([PadQueue.block]), where Copy, Cut and Paste are other buttons. */
    fun steps(block: Boolean): List<Int> {
        val a = Pad.A; val b = Pad.B; val s = Pad.SELECT; val t = Pad.START
        return when (this) {
            SELECT -> if (block) listOf(s) else listOf(s, s or b, s)
            COPY -> if (block) listOf(b) else listOf(s, s or b, s, 0, b)
            CUT -> if (block) listOf(s, s or a, s) else listOf(b, b or a, b)
            // Everything else lets go of the block first: Select + A would cut it, and Select + B would make it bigger.
            else -> (if (block) listOf(s, 0) else emptyList()) + when (this) {
                LINE -> listOf(s, s or b, s, s or b, s)
                ALL -> listOf(s, s or b, s, s or b, s, s or b, s)
                PASTE -> listOf(s, s or a, s)
                CLONE -> listOf(s, s or b, s, s or a, s)
                NEW -> listOf(a, 0, a)
                // B let go first: it stays. Start first: every channel is back.
                MUTE -> listOf(b, b or s, s)
                SOLO -> listOf(b, b or t, t)
                UNMUTE -> listOf(b, b or t, b)
                PLAY -> listOf(s, s or t, s)
                // Together, or Left moves the cursor as well.
                ROW -> listOf(Pad.LEFT or t)
                else -> listOf(s, s or Pad.LEFT, s)
            }
        }
    }
    companion object {
        /** The ones this LSDj knows by its own [help]; all of them when it has none. */
        fun of(help: List<LsdjHelp.Page>): List<LsdjShortcut> { val known = help.flatMap { p -> p.lines.map { it.raw } }.toSet()
            return if (known.isEmpty()) entries else entries.filter { it.raw in known } }
    }
}
