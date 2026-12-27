package dev.vibribbonee.camdump

/**
 * What the camera wrote down with a photo: whose camera took it, their comment, and whether it came from another camera.
 * Birthday, gender and blood type are in there too and are left out on purpose. Photo! (the gb-photo ROM) and PXLR keep
 * how long the shot took instead, in the four white rows under the thumbnail.
 *
 * Places follow Raphaël Boichot's notes on the save, the letters and Photo!'s bytes gb-printer-web (MIT).
 */
class PhotoInfo(val owner: String = "", val comment: String = "", val copy: Boolean = false, val shot: String = "") {
    /** One short line, or null when there's nothing to tell. */
    val line: String? get() = listOfNotNull(owner.ifEmpty { null }?.let { "By $it" }, comment.ifEmpty { null }?.let { "\"$it\"" },
        if (copy) "Traded" else null, shot.ifEmpty { null }).joinToString(" · ").ifEmpty { null }
    /** Nothing in it: not worth keeping. */
    fun orNull() = takeIf { line != null }

    companion object {
        private const val OWNER = 0x04; private const val OWNER_LEN = 9
        private const val ABOUT = 0x0D
        private const val COMMENT = 0x15; private const val COMMENT_LEN = 27
        private const val COPY = 0x33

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
            return PhotoInfo(text(info, OWNER, OWNER_LEN, japanese), text(info, COMMENT, COMMENT_LEN, japanese), info[COPY].toInt() == 1, shot).orNull()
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
