package dev.oddgadgets.handheldstudio

import java.io.IOException
import java.security.MessageDigest

/**
 * The microSD card in an EZ-Flash Junior, read through the reader the way the cartridge's own loader reads and writes it (its steps are
 * written down in lukesau/ezgb, stage1/src/fpga.c; checked on a real one with firmware 6). [put] lets through what that needs
 * and nothing else. The registers next to it change the cartridge's firmware ($7FD2 to $7FD4), so nothing is sent before its
 * loader has read back exactly right: a dirty contact could turn one command into another.
 */
internal class JuniorCard(private val cart: GbxCart, private val known: Set<String> = LOADERS, private val settleMs: Long = SETTLE_MS) {
    /** Turns it on and makes sure it's one this knows, with every contact good. */
    fun open(): FatCard {
        cart.setModeDmg()
        // It starts as an older version of itself, and switches to its updated one within a second or so.
        var h = cart.readRom(0, 0x150); var tries = 0
        while (!isLoader(h) || h[0x146].toInt() != 3) {
            if (tries++ == 30) throw IOException(if (isLoader(h)) OTHER else "Can't read this cartridge. Reseat it.")
            Thread.sleep(settleMs / 10); h = cart.readRom(0, 0x150)
        }
        // Its own start-up with the card.
        Thread.sleep(settleMs)
        val a = cart.readRom(0, LOADER)
        if (!a.contentEquals(cart.readRom(0, LOADER))) throw IOException("Can't read this cartridge. Reseat it.")
        if (sha1(a) !in known) throw IOException(OTHER)
        watch = CartWatch(cart, a)
        return FatCard(::store, ::sectors)
    }

    private fun isLoader(h: ByteArray) = SgbBorder.Header(h).let { it.valid && it.title == TITLE }

    /** The only things ever sent. */
    private fun put(at: Int, value: Int) {
        check(when (at) { 0x7F00 -> value == 0xE1; 0x7F10 -> value == 0xE2; 0x7F20 -> value == 0xE3; 0x7FF0 -> value == 0xE4
            WINDOW -> value == 0 || value == 1 || value == 3; in SECTOR..SECTOR + 3 -> value in 0..0xFF; COUNT -> value in 1..MOST || value == WRITE_ONE && storing; else -> false })
        cart.cartWrite(at, value)
    }
    private fun set(vararg what: Pair<Int, Int>) { put(0x7F00, 0xE1); put(0x7F10, 0xE2); put(0x7F20, 0xE3); what.forEach { (at, v) -> put(at, v) }; put(0x7FF0, 0xE4) }

    private fun await() { val end = System.nanoTime() + WAIT_NS
        while (cart.readRam(0, 64)[0] == BUSY) if (System.nanoTime() > end) { runCatching { set(WINDOW to 0) }; throw IOException(FatCard.NONE) } }

    private var storing = false; private var watch: CartWatch? = null
    /** One sector onto the card. It stands ready in the cartridge first, and is looked at there: only then the card gets it. */
    private fun store(at: Long, data: ByteArray) {
        require(at in 1..0xFFFFFFFFL && data.size == 512); watch!!.check()
        var tries = 0
        while (true) {
            set(WINDOW to 1); set(WINDOW to 3); cart.writeRam(0, data); set(WINDOW to 1)
            if (cart.readRam(0, 512).contentEquals(data)) break
            if (++tries == 3) { set(WINDOW to 0); throw IOException(UNWRITTEN) }
        }
        set(WINDOW to 3); storing = true
        // It can't be asked which place it understood, so the contacts are looked at in between: a loose one could make it another.
        try { set(*Array(4) { SECTOR + it to (at shr 8 * it and 0xFF).toInt() }); watch!!.check(always = true); set(COUNT to WRITE_ONE) } finally { storing = false }
        await(); Thread.sleep(REST_MS); set(WINDOW to 0)
    }

    /** [n] sectors (512 bytes) of the card from [from]. */
    private fun sectors(from: Long, n: Int): ByteArray {
        require(from in 0..0xFFFFFFFFL - n && n > 0)
        val out = ByteArray(n * 512); var i = 0
        set(WINDOW to 1)
        while (i < n) {
            val k = minOf(MOST, n - i); val at = from + i
            set(*Array(4) { SECTOR + it to (at shr 8 * it and 0xFF).toInt() }, COUNT to k)
            set(WINDOW to 3)
            await()
            set(WINDOW to 1)
            cart.readRam(0, k * 512).copyInto(out, i * 512)
            i += k
        }
        set(WINDOW to 0)
        return out
    }

    companion object {
        const val NAME = "EZ-Flash Junior"
        const val TITLE = "BOOTLOADER"
        private const val OTHER = "Only an EZ-Flash Junior with firmware 6 can be read so far."
        private const val LOADER = 0x4800
        /** Firmware 6's loader (SHA-1), read off a real one. */
        val LOADERS = setOf("eb266d3689747c1bddd1c857ffd2be80b3744df8")
        private const val SETTLE_MS = 1200L
        private const val WAIT_NS = 4_000_000_000L
        private const val WINDOW = 0x7F30; private const val SECTOR = 0x7FB0; private const val COUNT = 0x7FB4; private const val MOST = 4; private const val WRITE_ONE = 0x81
        /** Its own software waits this long after a write. */
        private const val REST_MS = 12L
        private const val BUSY = 0xE1.toByte()
        fun sha1(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }
    }
}

/** While writing: still the cartridge that was looked at ([start], what it begins with). Asked often enough that nobody can put another one in between. */
internal class CartWatch(private val cart: GbxCart, start: ByteArray) {
    private val head = start.copyOfRange(AT, AT + SIZE); private var seen = 0L
    fun check(always: Boolean = false) { if (!always && System.nanoTime() - seen < 500_000_000L) return
        if (!cart.readRom(AT, SIZE).contentEquals(head)) throw IOException("The cartridge came loose or was swapped. Stopped."); seen = System.nanoTime() }
    private companion object { const val AT = 0x100; const val SIZE = 0x80 }
}
