package dev.oddgadgets.handheldstudio

/**
 * What the camera wrote down with a photo: whose camera took it, their comment, and whether it came from another camera.
 * Birthday, gender and blood type are in there too and are left out on purpose. Photo! (the gb-photo ROM) and PXLR keep
 * how long the shot took instead, in the four white rows under the thumbnail.
 *
 * Places follow Raphaël Boichot's notes on the save, the letters and Photo!'s bytes gb-printer-web (MIT).
 */
class PhotoInfo(val owner: String = "", val comment: String = "", val copy: Boolean = false, val shot: String = "", /** How many hotspots it has ([Hotspot]). */ val spots: Int = 0) {
    /** The same with another comment. */
    fun with(comment: String) = PhotoInfo(owner, comment.trim(), copy, shot, spots).orNull()
    /** One short line, or null when there's nothing to tell. */
    val line: String? get() = listOfNotNull(owner.ifEmpty { null }?.let { "By $it" }, comment.ifEmpty { null }?.let { "\"$it\"" },
        if (copy) "Traded" else null, shot.ifEmpty { null }, if (spots == 1) "1 hotspot" else if (spots > 1) "$spots hotspots" else null).joinToString(" · ").ifEmpty { null }
    /** Nothing in it: not worth keeping. */
    fun orNull() = takeIf { line != null }

    companion object {
        private const val OWNER = 0x04; private const val OWNER_LEN = 9
        private const val ABOUT = 0x0D
        private const val COMMENT = 0x15; private const val COMMENT_LEN = 27
        private const val COPY = 0x33
        /** The five hotspots: on or off, x, y, sound, effect and where to, five bytes each. */
        private const val SPOTS = 0x36; private const val SPOTS_LEN = 5
        /** "Magic", then the checksum; the block's echo starts right after it. */
        private const val MAGIC = 0x55; private const val SUM = 0x5A; private const val BLOCK = 0x5C
        /** How long a comment can be. */
        const val COMMENT_MAX = COMMENT_LEN

        /** From 0x56 in every edition but the Japanese one. */
        private const val WORLD = "ABCDEFGHIJKLMNOPQRSTUVWXYZ_',.ÁÂÀÄÉÊÈËÍÏÓÖÚÜÑ-&!? abcdefghijklmnopqrstuvwxyz•~☎ áâàäéêèëíïóöúüñçß☺☹☻0123456789/:~\"@"
        /** From 0x01 in the Japanese one. */
        private const val JAPAN = "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよ、。らりるれろわをん〜♥" +
            "がぎぐげござじずぜぞだぢづでどばびぶべぼぱぴぷぺぽっゃゅょ・ぁぃぅぇぉ" +
            "アイウエオカキクケコサシスセソタチツテトナニヌネノハヒフヘホマミムメモヤユヨ!?ラリルレロワヲンヴ " +
            "ガギグゲゴザジズゼゾダヂヅデドバビブベボパピプペポッャュョーァィゥェォ" +
            "ABCDEFGHIJKLMNOPQRSTUVWXYZ_',.abcdefghijklmnopqrstuvwxyz☎☻☺_0123456789/:~\"@"

        fun letter(b: Int, japanese: Boolean): Char =
            (if (japanese) JAPAN.getOrNull(b - 1) else WORLD.getOrNull(b - 0x56)) ?: ' '
        /** The number of [c] in that camera's alphabet, null if it hasn't got it. */
        private fun number(c: Char, japanese: Boolean): Int? =
            (if (japanese) JAPAN else WORLD).indexOf(c).takeIf { it >= 0 }?.plus(if (japanese) 1 else 0x56)

        /** [typed] as the camera can write it: only letters of its alphabet ([japanese] null = either one's), at most [COMMENT_MAX]. */
        fun fit(typed: String, japanese: Boolean?): String = typed
            .map { when (it) { '\u2019', '\u2018' -> '\''; '\u201C', '\u201D' -> '"'; '\n', '\u3000' -> ' '; '\uFF01' -> '!'; '\uFF1F' -> '?'; else -> it } }
            .filter { c -> (japanese != true && number(c, false) != null) || (japanese != false && number(c, true) != null) }
            .joinToString("").take(COMMENT_MAX)

        /** The camera's checksum over a block: 0x2F + every byte, 0x15 xor every byte. */
        private fun sums(d: ByteArray): Pair<Byte, Byte> {
            var sum = 0x2F; var xor = 0x15
            for (i in 0 until MAGIC) { val v = d[i].toInt() and 0xFF; sum += v; xor = xor xor v }
            return sum.toByte() to xor.toByte()
        }
        /** Whether the camera wrote [info] and its checksum adds up: only then is it changed. */
        fun sound(info: ByteArray): Boolean = GbPicture.infoLooksValid(info) && sums(info) == (info[SUM] to info[SUM + 1])

        /**
         * [info] with [comment] in it instead, its checksum made again, in both copies; the rest stays as it was. Null when
         * [info] isn't [sound]. [other]: it goes with another photo, so the hotspots of the one it came from are turned off.
         */
        fun withComment(info: ByteArray, comment: String, japanese: Boolean, other: Boolean = false): ByteArray? {
            if (!sound(info)) return null
            val b = info.copyOf(BLOCK); val t = fit(comment, japanese).trim()
            for (i in 0 until COMMENT_LEN) b[COMMENT + i] = (t.getOrNull(i)?.let { number(it, japanese) } ?: 0).toByte()
            if (other) for (i in 0 until SPOTS_LEN) b[SPOTS + i] = 0
            return signed(b)
        }
        /** Both copies of a block, with its checksum. */
        private fun signed(b: ByteArray): ByteArray { sums(b).let { (s, x) -> b[SUM] = s; b[SUM + 1] = x }; return b + b }

        /** The hotspots in [info]; none when it isn't [sound]. */
        fun hotspots(info: ByteArray): List<Hotspot> = if (!sound(info)) emptyList() else (0 until SPOTS_LEN).filter { info[SPOTS + it].toInt() == 1 }.map { k ->
            fun at(row: Int) = info[SPOTS + row * SPOTS_LEN + k].toInt() and 0xFF
            Hotspot(at(1).coerceAtMost(Hotspot.MAX_X), at(2).coerceAtMost(Hotspot.MAX_Y), at(3).takeIf { it < Hotspot.SOUNDS }, at(4).takeIf { it < Hotspot.Effect.entries.size }, at(5).takeIf { it < 30 }) }
        /** [info] with these hotspots (at most five) instead, as the camera writes them; the rest stays. Null when [info] isn't [sound]. */
        fun withHotspots(info: ByteArray, spots: List<Hotspot>): ByteArray? {
            if (!sound(info)) return null
            val b = info.copyOf(BLOCK); b.fill(0, SPOTS, SPOTS + 6 * SPOTS_LEN)
            spots.take(SPOTS_LEN).forEachIndexed { k, s -> listOf(1, s.x, s.y, s.sound ?: 0xFF, s.effect ?: 0xFF, s.to ?: 0xFF).forEachIndexed { row, v -> b[SPOTS + row * SPOTS_LEN + k] = v.toByte() } }
            return signed(b)
        }
        /** Whether [info] is of a photo that came from another camera. */
        fun traded(info: ByteArray) = info[COPY].toInt() == 1

        private fun text(d: ByteArray, at: Int, n: Int, japanese: Boolean) =
            String(CharArray(n) { letter(d[at + it].toInt() and 0xFF, japanese) }).trim(' ', '_').replace(Regex(" {2,}"), " ")

        /**
         * Whether these info blocks are a Japanese camera's: nothing says so, but only it has letters below 0x56 and
         * above 0xC8, and a blood type.
         */
        fun japanese(blocks: List<ByteArray>): Boolean = blocks.any { d ->
            (d[ABOUT].toInt() and 0x1C) != 0 || ((OWNER until OWNER + OWNER_LEN) + (COMMENT until COMMENT + COMMENT_LEN)).any { i ->
                val b = d[i].toInt() and 0xFF; b in 1 until 0x56 || b > 0xC8 }
        }

        /** Out of a photo's info block (from [GbPicture.INFO_AT]) and its thumbnail. */
        fun of(info: ByteArray, thumb: ByteArray, japanese: Boolean): PhotoInfo? {
            val shot = shotOf(thumb)
            if (!GbPicture.infoLooksValid(info)) return PhotoInfo(shot = shot).orNull()
            return PhotoInfo(text(info, OWNER, OWNER_LEN, japanese), text(info, COMMENT, COMMENT_LEN, japanese), info[COPY].toInt() == 1, shot, hotspots(info).size).orNull()
        }

        /** The four rows under the thumbnail, its last two bytes of eight in each tile of the bottom row. */
        private val FREE = (0xC8..0xCF) + (0xD8..0xDF) + (0xE8..0xEF) + (0xF8..0xFF)

        /** How long the shot took, when Photo! or PXLR wrote it down; "" for the camera itself (those rows are white). */
        fun shotOf(thumb: ByteArray): String {
            fun at(i: Int) = thumb[i].toInt() and 0xFF
            val free = FREE.map(::at).distinct()
            val e = when {
                free == listOf(0xFF) -> (at(0x30) shl 8) or at(0x20)
                free.size == 1 -> 0
                else -> (at(0xCA) shl 8) or at(0xCB)
            }
            return if (e == 0) "" else LiveCapture.exposureText(e)
        }
    }
}
