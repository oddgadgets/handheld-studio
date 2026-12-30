package dev.oddgadgets.handheldstudio

import java.io.IOException

/**
 * The microSD card in an EverDrive GB (the first one, and copies of it), through the reader the way its own menu does it; worked
 * out from the menu on a real copy. $BF00 picks a register, $BF80 sets it; register 2 is the card's (1 fast, 2 let go of the
 * card, 4 each read asks for the next byte), and at $BE00 bytes go to and from it. [put] lets through that and nothing else: the
 * other registers are the cartridge's memory and its start of a game, and $AAAA its flash. The card gets its ordinary commands
 * ([ASKS]), checks what it's sent itself (CMD59) and says so, and each block read has a checksum too.
 */
internal class EverDriveCard(private val cart: GbxCart, private val known: Set<String> = MENUS) {
    private val port = cart.Port(DATA); private var control = AWAY; private var big = false
    private var watch: CartWatch? = null
    /** The card's own number (its maker and serial): the same one after every start. */
    private var number: ByteArray? = null

    fun open(): FatCard {
        cart.setModeDmg()
        val a = cart.readRom(0, MENU)
        if (!SgbBorder.Header(a).let { it.valid && it.title == TITLE } || !a.contentEquals(cart.readRom(0, MENU))) throw IOException("Can't read this cartridge. Reseat it.")
        // The part of its menu that talks to the card: the same one in every version seen.
        if (JuniorCard.sha1(a.copyOfRange(ROUTINES, ROUTINES + 0x110)) !in known) throw IOException("This EverDrive can't be read yet.")
        watch = CartWatch(cart, a); start()
        return FatCard(::store, ::sectors)
    }

    private fun put(at: Int, value: Int) { put(at to value) }
    private fun put(vararg what: Pair<Int, Int>) { what.forEach { (at, v) -> check(at == DATA || at == PICK && v == 2 || at == SET && v in 0..7) }; port.put(*what) }
    private fun control(v: Int, vararg then: Pair<Int, Int>) { control = v; put(PICK to 2, SET to v, *then) }
    private fun next() = port.swap(0xFF)
    private fun letGo() = control(control and STREAM.inv() or AWAY, DATA to 0xFF)

    /** Command [n] and the card's answer, with [more] bytes after it; the card stays ours with [hold]. */
    private fun ask(n: Int, arg: Long = 0, more: Int = 0, hold: Boolean = false): Pair<Int, ByteArray> {
        check(n in ASKS)
        if (n != STOP) { control(control or AWAY, DATA to 0xFF); control(control and AWAY.inv(), DATA to 0xFF) }
        val m = byteArrayOf((0x40 or n).toByte(), (arg shr 24).toByte(), (arg shr 16).toByte(), (arg shr 8).toByte(), arg.toByte())
        put(*Array(6) { DATA to if (it < 5) m[it].toInt() and 0xFF else crc7(m) })
        if (n == STOP) next()
        var r = 0xFF; for (i in 0 until 20) { r = next(); if (r != 0xFF) break }
        val e = ByteArray(more) { next().toByte() }
        if (!hold) letGo()
        return r to e
    }

    private fun start() {
        control(AWAY); put(*Array(20) { DATA to 0xFF })
        if ((0 until 5).none { ask(0).first == 1 }) throw IOException(FatCard.NONE)
        val new = ask(8, 0x1AA, 4).first == 1; val end = System.nanoTime() + WAIT_NS
        do { ask(55); val r = ask(41, if (new) 0x40000000 else 0).first; if (System.nanoTime() > end) throw IOException(FatCard.NONE) } while (r != 0)
        big = ask(58, 0, 4).second[0].toInt() and 0x40 != 0
        if (!big) ask(16, 512)
        // From here it refuses anything that arrived damaged.
        if (ask(59, 1).first != 0) throw IOException(FatCard.NONE)
        control(control or FAST)
        // A card put in meanwhile starts just as well: nothing of the old one goes on it.
        val n = ask(10, hold = true).let { (r, _) -> if (r != 0) throw IOException(LOST); var m = 0xFF; for (i in 0 until 40) { m = next(); if (m == MARK.toInt() and 0xFF) break }
            ByteArray(18) { next().toByte() } }; letGo()
        if (crc16(n, 0, 16) != ((n[16].toInt() and 0xFF) shl 8 or (n[17].toInt() and 0xFF))) throw IOException(LOST)
        if (number?.contentEquals(n) == false) throw IOException("That's another SD card. Stopped."); number = n
    }

    /** [n] sectors (512 bytes) of the card from [from]; once more, from its start-up on, when one comes in wrong. */
    private fun sectors(from: Long, n: Int): ByteArray {
        repeat(3) { i -> try { return run(from, n) } catch (e: IOException) { watch!!.check(); if (i == 2) throw e; runCatching { port.again(); letGo() }; start() } }
        error("")
    }
    private fun run(from: Long, n: Int): ByteArray {
        if (ask(18, if (big) from else from * 512, hold = true).first != 0) throw IOException(LOST)
        control(control or STREAM)
        val out = ByteArray(n * 512); var done = 0; var b = ByteArray(0); val end = System.nanoTime() + WAIT_NS + n * 100_000_000L
        while (done < n) {
            // $BE00 to $BE7F are all the same place: 64 at a time.
            b += port.next()
            while (done < n) {
                // Its answer can still be there, then it waits a little, then the block's mark.
                val at = b.indices.firstOrNull { b[it] == MARK } ?: b.size
                if (at + 515 > b.size) { if (at == b.size) b = ByteArray(0); break }
                if (crc16(b, at + 1, 512) != ((b[at + 513].toInt() and 0xFF) shl 8 or (b[at + 514].toInt() and 0xFF))) throw IOException(LOST)
                b.copyInto(out, done++ * 512, at + 1, at + 513); b = b.copyOfRange(at + 515, b.size)
            }
            if (System.nanoTime() > end) throw IOException(FatCard.NONE)
        }
        control(control and STREAM.inv()); ask(STOP, hold = true); ready(); letGo()
        return out
    }
    private fun ready() { val end = System.nanoTime() + WAIT_NS; while (next() != 0xFF) if (System.nanoTime() > end) throw IOException(FatCard.NONE) }

    private fun store(at: Long, data: ByteArray) {
        require(at > 0 && data.size == 512); watch!!.check()
        repeat(3) { i ->
            if (ask(24, if (big) at else at * 512, hold = true).first == 0) {
                put(DATA to 0xFF, DATA to (MARK.toInt() and 0xFF)); port.send(data)
                val c = crc16(data, 0, 512); put(DATA to (c shr 8), DATA to (c and 0xFF))
                var r = 0xFF; for (k in 0 until 8) { r = next(); if (r and 0x11 == 1) break }
                ready(); letGo()
                if (r and 0x1F == 5) return
            } else letGo()
            if (i == 2) throw IOException("The card didn't take it."); start()
        }
    }

    companion object {
        const val NAME = "EverDrive GB"
        const val TITLE = "GBOS"
        private const val LOST = "Couldn't read the cartridge. Clean the contacts."
        private const val MENU = 0x8000; private const val ROUTINES = 0x3A0
        val MENUS = setOf("618b5bed3bbdc82191a0525187bbd3892d3dd730")
        private const val DATA = 0xBE00; private const val PICK = 0xBF00; private const val SET = 0xBF80
        private const val FAST = 1; private const val AWAY = 2; private const val STREAM = 4
        private const val MARK = 0xFE.toByte(); private const val STOP = 12; private const val WAIT_NS = 3_000_000_000L
        /** Start-up, its number, read, stop, write one block. Never one that erases (32, 33, 38). */
        private val ASKS = setOf(0, 8, 10, STOP, 16, 18, 24, 41, 55, 58, 59)
        fun crc7(m: ByteArray): Int { var c = 0; m.forEach { b -> for (i in 0 until 8) c = (c shl 1 and 0xFF) xor if (c xor (b.toInt() and 0xFF shl i) and 0x80 != 0) 0x12 else 0 }; return c or 1 }
        fun crc16(m: ByteArray, from: Int, n: Int): Int { var c = 0; for (k in from until from + n) { c = c xor (m[k].toInt() and 0xFF shl 8); repeat(8) { c = (if (c and 0x8000 != 0) c shl 1 xor 0x1021 else c shl 1) and 0xFFFF } }; return c }
    }
}
