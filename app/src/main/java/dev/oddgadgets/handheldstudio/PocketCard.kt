package dev.oddgadgets.handheldstudio

/**
 * An Analogue Pocket's SD card, as far as it's known (read from what others wrote down, 2026-12-30; not tried with a real one yet):
 * screenshots are PNGs in Memories/Screenshots, a cartridge's save lies beside each save state in Memories/Save States, and
 * the consoles it imitates keep theirs in Saves. Everything else on the card is opened as on any card.
 */
internal object PocketCard {
    /** A screenshot, by its [path] on the card (or in the Memories folder, when that was picked). */
    fun shot(path: String): Boolean {
        val p = path.lowercase().split('/').reversed()
        return p[0].endsWith(".png") && p.getOrNull(1) == "screenshots" && (p.size == 2 || p[2] == "memories")
    }
    /** Newer Pockets put one byte before a cartridge's save. A save's own size is always whole 8 KB. */
    fun ahead(size: Long) = size > 1 && size % 0x2000 == 1L
    /** A save as every other card has it. */
    fun plain(b: ByteArray) = if (ahead(b.size.toLong())) b.copyOfRange(1, b.size) else b
    /** Which folders are looked through first, and last: a Pocket's card can hold more pictures of games than files are looked at. */
    fun turn(folder: String) = when (folder.lowercase()) { "memories", "saves", "dcim" -> 0; "system", "platforms", "cores", "presets", "settings" -> 2; else -> 1 }
}
