package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Runs GbxCart and CameraCart against a fake GBxCart RW that answers like the real one
 * (firmware info as captured from a v1.4a reader running L16).
 */
class GbxCartTest {

    /** A pretend reader with a Game Boy Camera in it. */
    private class FakeReader(
        val sendsBootByte: Boolean = false,
        /** Number of chunk reads that lose bytes on the way back. */
        var lossyReads: Int = 0,
        /** The speed it answers at (a GBFlash or Joey Jr runs at 2 Mbaud); anything sent at another speed is lost. */
        val speed: Int = 1_000_000,
        /** A Joey Jr: says hello to 55 AA and only takes the firmware commands after "LK". */
        val joey: Boolean = false,
        /** A nanoloop in it instead. */
        val nano: NanoCart? = null,
        /** An Advance cartridge instead. */
        val advance: ByteArray? = null,
        /** A camera that shows its header at 3.3 V too, like most cartridges. */
        val valid: Boolean = false,
        /** An EZ-Flash Junior instead. */
        val junior: FakeJunior? = null,
        val drive: FakeDrive? = null,
    ) : GbxCart.Link {
        /** Every voltage asked for, and whether it's in Advance mode. */
        val volts = ArrayList<Double>(); private var agb = false; var advanceReads = 0; var resets = 0
        /** 1 MB, like a Photo! flash cart. */
        val rom = ByteArray(0x100000).also {
            "GAMEBOYCAMERA".toByteArray().copyInto(it, 0x134)
            it[0x147] = 0xFC.toByte()
            if (valid) { var x = 0; for (a in 0x134..0x14C) x = x - it[a] - 1; it[0x14D] = x.toByte() }
        }
        val ram = ByteArray(CameraSave.SAVE_SIZE) { (it * 7 + it / 0x2000).toByte() }

        private val out = ArrayDeque<Byte>()
        private val inbox = ByteArrayOutputStream()
        private var address = 0L
        private var transferSize = 64
        private var accessMode = 0; private var csWrite = false
        private var ramBank = 0
        private var cartPower = 0
        /** The camera's registers (bank 0x10), and what it took pictures at: exposure to clock ticks. */
        private val registers = ByteArray(0x80)
        val pictures = ArrayList<Pair<Int, Long>>()
        var chunkReads = 0
        val nanoWrites = ArrayList<Pair<Int, Int>>()

        private var baud = 0
        private var lkMode = !joey
        var gotKl = false
        private var romBank = 1
        override fun open(baud: Int) { this.baud = baud }
        override fun baud(baud: Int) { this.baud = baud }
        override fun close() {}

        /**
         * Like a USB bulk read from a CH340 (32-byte packets): it ends at [length] bytes or on a short packet.
         * If everything waiting is whole packets and [length] asks for more, the read times out and Android
         * drops what came in, as a real phone does.
         */
        override fun read(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            if (out.isEmpty()) { Thread.sleep(minOf(timeoutMs, 2).toLong()); return 0 }
            val want = minOf(length, buffer.size)
            if (out.size < want && out.size % 32 == 0) {
                repeat(out.size) { out.removeFirst() }
                Thread.sleep(minOf(timeoutMs, 2).toLong()); return 0
            }
            var n = 0
            while (n < want && out.isNotEmpty()) buffer[n++] = out.removeFirst()
            return n
        }

        override fun write(data: ByteArray, timeoutMs: Int) {
            if (baud != speed) return
            if (joey) {
                val t = String(data, Charsets.ISO_8859_1)
                when {
                    data.size == 2 && u(data, 0) == 0x55 && u(data, 1) == 0xAA -> { "Joey Jr V2++".forEach { reply(it.code) }; return }
                    t == "LK" -> { lkMode = true; return }
                    t == "KL" -> { lkMode = false; gotKl = true; return }
                }
                if (!lkMode) return
            }
            inbox.write(data)
            var buf = inbox.toByteArray()
            while (buf.isNotEmpty()) {
                val used = handle(buf)
                if (used == 0) break
                buf = buf.copyOfRange(used, buf.size)
            }
            inbox.reset(); inbox.write(buf)
        }

        private fun reply(vararg b: Int) = b.forEach { out.addLast(it.toByte()) }
        private fun u(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
        private fun int32(b: ByteArray, i: Int) =
            (u(b, i).toLong() shl 24) or (u(b, i + 1).toLong() shl 16) or (u(b, i + 2).toLong() shl 8) or u(b, i + 3).toLong()

        /** Handles one command at the start of [b]; returns the bytes it used, or 0 if it needs more. */
        private fun handle(b: ByteArray): Int = when (u(b, 0)) {
            0xFF, 0x18 -> 1 // Synchronize
            0x68 -> { reply(6); 1 }
            0x56 -> { reply(42); 1 }
            0xA1 -> {
                reply(8, 'L'.code, 0, 16, 6, 0x66, 0x00, 0x00, 0x00)
                val name = "GBxCart RW\u0000".toByteArray()
                reply(name.size); name.forEach { reply(it.toInt() and 0xFF) }
                reply(0x01) // cart power control
                if (sendsBootByte) reply(0x00)
                1
            }
            0xF3 -> { cartPower = 0; nano?.reset(); junior?.off(); drive?.off(); reply(1); 1 }
            0xA2, 0xA3 -> { agb = u(b, 0) == 0xA2; reply(1); 1 }
            0xA4, 0xA5 -> { volts += if (u(b, 0) == 0xA5) 5.0 else 3.3; check(advance == null || volts.last() < 5) { "5 V on an Advance cartridge" }; reply(1); 1 }
            0xA8 -> { reply(1); 1 }
            0xB4 -> { check(advance == null) { "a write to an Advance cartridge" }; resets++; reply(1); 1 }
            0xC1 -> { check(agb && cartPower == 1 && volts.last() == 3.3); advanceReads++
                repeat(transferSize) { i -> val a = (address * 2).toInt() + i; reply(if (advance == null) 0xFF else if (advance.size == 1 shl 22 && a >= advance.size) (a / 2 shr (a % 2 * 8)) and 0xFF else u(advance, a % advance.size)) }
                address += transferSize / 2; 1 }
            0xF2 -> { cartPower = 1; reply(1); 1 }
            0xF4 -> { reply(cartPower); 1 }
            0xA6 -> if (b.size < 10) 0 else {
                val size = u(b, 1); val key = int32(b, 2); val value = int32(b, 6)
                when {
                    size == 4 && key == 0L -> address = value
                    size == 2 && key == 0L -> transferSize = value.toInt()
                    size == 1 && key == 1L -> accessMode = value.toInt()
                    size == 1 && key == 9L -> csWrite = value != 0L
                }
                reply(1); 10
            }
            0xB2 -> if (b.size < 6) 0 else {
                check(advance == null) { "a write to an Advance cartridge" }; val at = int32(b, 1); nano?.write(at.toInt(), u(b, 5)); if (nano != null) nanoWrites += at.toInt() to u(b, 5)
                junior?.write(at.toInt(), u(b, 5)); if (drive != null) { check(at < 0xA000 || csWrite); if (at >= 0xA000) drive.write(at.toInt(), u(b, 5)) }
                if (at == 0x4000L) ramBank = u(b, 5)
                if (at in 0x2000L..0x2FFFL) romBank = u(b, 5)
                reply(1); 6
            }
            0xB1 -> {
                chunkReads++
                val chunk = ByteArray(transferSize) { i ->
                    val a = (address + i).toInt()
                    if (junior != null) junior.at(a) else if (drive != null) drive.at(a) else if (advance != null) (-1).toByte() else if (nano != null && a < 0x8000) nano.at(nano.bank * NanoCart.SHOWN + a) else if (accessMode == 3 && ramBank == 0x10) registers[(a - 0xA000) and 0x7F] else if (accessMode == 3) ram[ramBank * 0x2000 + (a - 0xA000)] else if (a < 0x4000) rom[a] else rom[romBank * 0x4000 + (a - 0x4000)]
                }
                address += transferSize
                val sent = if (lossyReads > 0 && accessMode == 3) { lossyReads--; chunk.copyOf(transferSize - 5) } else chunk
                sent.forEach { reply(it.toInt() and 0xFF) }
                1
            }
            0xB3 -> if (b.size < 1 + transferSize) 0 else {
                for (i in 0 until transferSize) { val a = (address + i).toInt() - 0xA000; check(csWrite); if (junior != null) junior.put(a, b[1 + i]) else if (drive != null) drive.write(a + 0xA000, u(b, 1 + i)) else if (ramBank == 0x10) registers[a and 0x7F] = b[1 + i] else ram[ramBank * 0x2000 + a] = b[1 + i] }
                address += transferSize; reply(1); 1 + transferSize
            }
            0xAD -> if (b.size < 6) 0 else { reply(0, 0, 0, 0); 6 }
            // The clock runs: a picture as dark as the exposure is short, where the camera keeps its last one.
            0xA9 -> if (b.size < 6) 0 else {
                if (registers[0].toInt() == 3) {
                    val e = (u(registers, 2) shl 8) or u(registers, 3); pictures += e to int32(b, 1)
                    java.util.Arrays.fill(ram, 0x100, 0x100 + GbPicture.PICTURE_BYTES, if (e < 0x1000) 0xFF.toByte() else 0); registers[0] = 0
                }
                reply(1); 6
            }
            else -> error("Fake reader got unknown command 0x%02X".format(u(b, 0)))
        }
    }

    @Test fun l16ReaderWithoutBootByteConnectsAndReadsTheSave() {
        val reader = FakeReader(sendsBootByte = false)
        GbxCart(reader).use { cart ->
            cart.open()
            assertEquals('L', cart.firmware!!.cfwId)
            assertEquals(16, cart.firmware!!.fwVersion)
            assertTrue(cart.firmware!!.cartPowerControl)
            val camera = CameraCart(cart)
            assertEquals("GAMEBOYCAMERA", camera.checkCamera())
            assertArrayEquals(reader.ram, camera.readSave({ _, _ -> }))
        }
    }

    @Test fun newerFirmwareWithBootByteStillWorks() {
        val reader = FakeReader(sendsBootByte = true)
        GbxCart(reader).use { cart ->
            cart.open()
            assertEquals("GAMEBOYCAMERA", CameraCart(cart).checkCamera())
        }
    }

    @Test fun shortChunkIsReadAgain() {
        val reader = FakeReader(lossyReads = 3)
        GbxCart(reader).use { cart ->
            cart.open()
            val camera = CameraCart(cart)
            camera.checkCamera()
            assertArrayEquals(reader.ram, camera.readSave({ _, _ -> }))
        }
        assertEquals(0, reader.lossyReads)
    }

    @Test fun aReaderThatStopsAnsweringSaysSoInPlainWords() {
        GbxCart(FakeReader(lossyReads = 10_000)).use { cart ->
            cart.open(); val camera = CameraCart(cart)
            val said = runCatching<Any> { camera.checkCamera(); camera.readSave({ _, _ -> }) }.exceptionOrNull()?.let { why(it) }.orEmpty()
            assertTrue(said, said.startsWith("Couldn't read the cartridge") || said.startsWith("The reader stopped"))
            assertFalse(said, "0x" in said || "bytes" in said)
        }
    }

    @Test fun errorsNeverShowAPathOrACode() {
        assertEquals("Couldn't open that file.", why(java.io.FileNotFoundException("/data/user/0/x.sav (No such file)")))
        assertEquals("No space left on the phone.", why(java.io.IOException("write failed: ENOSPC (No space left on device)")))
        assertEquals("That didn't work.", why(NullPointerException()))
        assertEquals("Reseat it.", why(java.io.IOException("Reseat it.")))
    }

    /** A made-up nanoloop two: an Advance header, the program's name, music, and flash that was never written. */
    private fun nanoTwo(size: Int, name: String = "nanoloop270") = ByteArray(size) { if (it < 0x50000 || it in 0x90000 until 0xA0000) (it * 31 + it / 256).toByte() else -1 }.also { b ->
        name.toByteArray().copyInto(b, 0x28711); for (i in 0xA0..0xBD) b[i] = 0; b[0xB2] = 0x96.toByte(); var x = 0x19; for (i in 0xA0..0xBC) x += b[i]; b[0xBD] = (-x).toByte() }

    @Test fun anAdvanceCartridgeNeverGetsFiveVolts() {
        // One that starts over past its end, one where nothing answers there.
        for (size in listOf(1 shl 21, 1 shl 22)) { val rom = nanoTwo(size); val reader = FakeReader(advance = rom)
            GbxCart(reader).use { cart -> cart.open(); val camera = CameraCart(cart)
                assertThrows(AdvanceCart::class.java) { camera.checkCamera() }; assertThrows(AdvanceCart::class.java) { camera.checkCamera() }
                var last = 0 to 1; assertArrayEquals(rom, camera.readNanoTwo { d, t -> last = d to t }); assertEquals(last.second, last.first)
                // Whatever the app does next: still not.
                assertThrows(AdvanceCart::class.java) { camera.checkCamera() } }
            assertTrue(reader.volts.isNotEmpty() && reader.volts.all { it == 3.3 }) }
        GbxCart(FakeReader(advance = nanoTwo(1 shl 21, "something else"))).use { cart -> cart.open(); assertEquals("That isn't nanoloop two.", assertThrows(java.io.IOException::class.java) { CameraCart(cart).readNanoTwo { _, _ -> } }.message) }
        // Nothing in it, or a Game Boy cartridge: not an Advance one.
        GbxCart(FakeReader()).use { cart -> cart.open(); assertEquals("No cartridge found. Reseat it.", assertThrows(java.io.IOException::class.java) { CameraCart(cart).readNanoTwo { _, _ -> } }.message) }
        System.getenv("NANO_TWO")?.let { f -> assertTrue(java.io.File(f).readBytes().let { AdvanceCart.header(it) && NanoCart.isTwo(it.copyOf(NanoCart.TWO_PROGRAM)) }) }
    }

    @Test fun aGameBoyCartridgeGetsItsFiveVoltsAfterTheLook() {
        // Its header shows at 3.3 V: never in Advance mode. If it doesn't, 5 V all the same.
        for (valid in listOf(true, false)) { val reader = FakeReader(valid = valid)
            GbxCart(reader).use { cart -> cart.open(); val camera = CameraCart(cart); assertEquals("GAMEBOYCAMERA", camera.checkCamera()); assertEquals(5.0, reader.volts.last(), 0.0)
                assertEquals(valid, reader.advanceReads == 0); assertEquals(1, reader.resets)
                // On already: no look, no switching off.
                val n = reader.volts.size; camera.checkCamera(); assertEquals(listOf(5.0), reader.volts.drop(n)); assertArrayEquals(reader.ram, camera.readSave({ _, _ -> })) } }
    }

    /** A made-up nanoloop: a header, the kind of flash command its program sends, and music in [half]. */
    private fun nanoloop(mono: Boolean, half: Int, title: String = "NANOLOOP", sgb: Boolean = false): NanoCart {
        val program = ByteArray(0x10000) { (it * 31 + it / 0x8000).toByte() }
        title.padEnd(0x19, '\u0000').toByteArray().copyInto(program, 0x134); if (sgb) { program[0x146] = 3; program[0x14B] = 0x33 }
        fun sum(at: Int) { var x = 0; for (i in 0x134..0x14C) x = x - program[at + i].toInt() - 1; program[at + 0x14D] = x.toByte() }
        for (at in listOf(0x200, 0x206)) { val a = if (mono) listOf(0x55, 0x55, 0xAA, 0x2A) else listOf(0x55, 0x05, 0xAA, 0x02); val k = if (at == 0x200) 0 else 2
            program[at] = 0xEA.toByte(); program[at + 1] = a[k].toByte(); program[at + 2] = a[k + 1].toByte() }
        sum(0); program.copyInto(program, 0x8000, 0, 0x4000)
        val c = NanoCart(program, mono); val at = half * NanoCart.SHOWN
        fun page(n: Int, kind: Int, slot: Int, bank: Int, long: Int = 1) { for (i in 0 until 0x80 * long) c.put(at + n * 0x80 + i, 0x11); listOf(kind, slot, bank).forEachIndexed { i, v -> c.put(at + n * 0x80 + i, v.toByte()) } }
        page(1, 0xAE, 0x01, 0); page(2, 0xAE, 0x2F, 0); page(3, 0xAB, 0x30, 0, long = 4); page(7, 0xAE, 0x12, 5); page(8, 0xAE, 0x01, 6); page(9, 0xA0, 0x01, 6); page(10, 0x82, 0x03, 7)
        return c
    }

    @Test fun aNanoloopIsReadWholeWithoutTouchingIt() {
        for (mono in listOf(true, false)) for (half in listOf(8, 12)) {
            val nano = nanoloop(mono, half); val before = nano.whole(); val reader = FakeReader(nano = nano)
            GbxCart(reader).use { cart -> cart.open(); val camera = CameraCart(cart)
                val offered = runCatching { camera.checkCamera() }.exceptionOrNull() as NotACamera
                assertEquals("NANOLOOP", offered.title); assertEquals(NanoCart.FLASH, offered.saveSize)
                reader.nanoWrites.clear(); var last = 0 to 1
                val (kind, whole) = camera.readNano { d, t -> last = d to t }
                assertEquals(mono, kind); assertArrayEquals(before, whole); assertEquals(last.first, last.second)
                // Only ones and zeros, to one address: nothing the flash listens to.
                assertTrue(reader.nanoWrites.all { it.first == 0 && it.second in 0..1 }); assertArrayEquals(before, nano.whole())
                val banks = NanoCart.banks(whole)
                assertEquals(listOf(listOf(1), emptyList(), listOf(15), emptyList()), banks[0].patterns); assertTrue(banks[0].song)
                assertEquals(listOf(emptyList(), listOf(2), emptyList(), emptyList()), banks[5].patterns); assertFalse(banks[5].song)
                assertEquals(listOf(0, 5), banks.indices.filter { !banks[it].empty })
            }
        }
    }

    /** Reads and writes its card the way [JuniorCard] says; anything next to that (its firmware) fails the test. [deaf]: it takes nothing. */
    private class FakeJunior(var card: ByteArray?, /** Reads of its header before the updated version runs. */ val late: Int = 3, val loose: Boolean = false, val deaf: Boolean = false) {
        val loader = ByteArray(0x8000) { if (it < 0x4100) (it * 13 + it / 256).toByte() else -1 }.also { b -> JuniorCard.TITLE.padEnd(0x19, '\u0000').toByteArray().copyInto(b, 0x134); b[0x147] = 1 }
        private fun header(sgb: Boolean) { loader[0x146] = if (sgb) 3 else 0; loader[0x14B] = if (sgb) 0x33 else 0; var x = 0; for (a in 0x134..0x14C) x = x - loader[a] - 1; loader[0x14D] = x.toByte() }
        private var reads = 0; private var looks = 0; private var key = 0; private var open = false; private var window = 0; private val lba = IntArray(4); private var buffer = ByteArray(2048); private var busy = 0; var asked = 0; val sent = ArrayList<Pair<Int, Int>>()
        val wrote = ArrayList<Int>(); fun put(a: Int, v: Byte) { assertEquals(3, window); buffer[a] = v }
        init { header(false) }
        fun known(): String { header(true); return JuniorCard.sha1(loader.copyOf(0x4800)).also { header(false) } }
        fun off() { reads = 0; header(false); window = 0; key = 0; open = false }
        fun at(a: Int): Byte { if (a == 0x100) { reads++; header(reads > late) }
            if (a < 0x8000) return if (loose && a == 0x2000 && looks++ % 2 == 0) 0 else loader[a]
            if (a == 0xA000 && window == 3) return if (card == null || busy-- > 0) 0xE1.toByte() else 1
            return if (window == 1) buffer[(a - 0xA000) % 2048] else if (card == null) 0xE1.toByte() else 1 }
        fun write(a: Int, v: Int) { if (a < 0x7F00) return
            sent += a to v; when (a) {
                0x7F00 -> { assertEquals(0xE1, v); key = 1 }; 0x7F10 -> { assertEquals(0xE2, v); assertEquals(1, key); key = 2 }; 0x7F20 -> { assertEquals(0xE3, v); assertEquals(2, key); open = true }
                0x7FF0 -> { assertEquals(0xE4, v); open = false; key = 0 }
                0x7F30 -> { assertTrue(open); window = v }
                in 0x7FB0..0x7FB3 -> { assertTrue(open); lba[a - 0x7FB0] = v }
                0x7FB4 -> { assertTrue(open); asked++; busy = 2; val at = (lba[0] or (lba[1] shl 8) or (lba[2] shl 16) or (lba[3] shl 24)) * 512
                    if (v == 0x81) { assertEquals(3, window); wrote += at / 512; if (!deaf) buffer.copyInto(card!!, at, 0, 512) } else { assertTrue(v in 1..4)
                    card?.let { c -> buffer = ByteArray(2048) { i -> c.getOrElse(at + i) { 0 } } } } }
                else -> error("sent %04X".format(a)) } }
    }

    /** An EverDrive GB: its menu, the card's register and an SD card that listens ([damage]: every so many bytes it sends one wrong). */
    private class FakeDrive(var card: ByteArray?, val big: Boolean = true, val damage: Int = 0) {
        val menu = ByteArray(0x8000) { (it * 7 + it / 256).toByte() }.also { b -> EverDriveCard.TITLE.padEnd(0x19, '\u0000').toByteArray().copyInto(b, 0x134); var x = 0; for (a in 0x134..0x14C) x = x - b[a] - 1; b[0x14D] = x.toByte() }
        fun known() = JuniorCard.sha1(menu.copyOfRange(0x3A0, 0x4B0))
        private var pick = 0; private var control = 0; private var came = 0xFF; private val line = ArrayDeque<Int>(); private val cmd = ArrayList<Int>(); private var awake = false; private var stream = -1L; private var sent = 0
        private var into = -1L; private val block = ArrayList<Int>(); private var checks = false; val wrote = ArrayList<Int>(); val asked = sortedSetOf<Int>()
        var number = 7; /** Another card in the slot. */ fun swap(c: ByteArray) { card = c; number++; awake = false; checks = false; line.clear(); cmd.clear(); stream = -1; into = -1; block.clear() }
        fun off() { awake = false; checks = false; control = 0; stream = -1; into = -1; line.clear(); cmd.clear() }
        fun at(a: Int): Byte { if (a < 0x8000) return menu[a]; if (a in 0xBE00..0xBE7F) { val v = came; if (control and 4 != 0) swap(0xFF); return v.toByte() }; error("read %04X".format(a)) }
        fun write(a: Int, v: Int) { when (a) { in 0xBE00..0xBE7F -> { assertEquals(0, control and 4); swap(v) }; 0xBF00 -> { assertEquals(2, v); pick = v }; 0xBF80 -> { assertEquals(2, pick); assertTrue(v < 8); control = v; if (v and 2 != 0) { cmd.clear(); line.clear(); assertEquals(-1L, into) } }; else -> error("sent %04X".format(a)) } }
        private fun crc(b: List<Int>): Int { var c = 0; b.forEach { x -> c = c xor (x shl 8); repeat(8) { c = (if (c and 0x8000 != 0) c shl 1 xor 0x1021 else c shl 1) and 0xFFFF } }; return c }
        private fun next(): Int { if (line.isEmpty() && stream >= 0) { val o = stream.toInt() * 512; val d = List(512) { (card!!.getOrElse(o + it) { 0 }).toInt() and 0xFF }; line += 0xFF; line += 0xFE; line += d; crc(d).let { line += it shr 8; line += it and 0xFF }; stream++ }
            val v = line.removeFirstOrNull() ?: return 0xFF; return if (damage > 0 && ++sent % damage == 0) v xor 4 else v }
        private fun swap(v: Int) { if (card == null || control and 2 != 0) { came = 0xFF; return }
            if (into >= 0) { came = 0xFF; if (block.isEmpty() && v != 0xFE) { assertEquals(0xFF, v); came = next(); return }; block += v
                if (block.size == 515) { val d = block.subList(1, 513).toList(); val ok = crc(d) == (block[513] shl 8 or block[514]); line += if (ok) 0xE5 else 0xEB; repeat(3) { line += 0 }
                    if (ok) { d.forEachIndexed { i, x -> card!![into.toInt() * 512 + i] = x.toByte() }; wrote += into.toInt() }; into = -1; block.clear() }; return }
            came = next()
            if (cmd.isEmpty() && v and 0xC0 != 0x40) return
            cmd += v; if (cmd.size < 6) return
            val n = cmd[0] and 63; val arg = cmd.subList(1, 5).fold(0L) { a, b -> a shl 8 or b.toLong() }; assertEquals("checksum of $n", EverDriveCard.crc7(ByteArray(5) { cmd[it].toByte() }), cmd[5]); cmd.clear(); asked += n; line.clear()
            line += 0xFF; val at = if (big) arg else arg / 512; if (n in listOf(18, 24) && !big) assertEquals(0L, arg % 512)
            when (n) { 0 -> { awake = false; line += 1 }; 8 -> if (big) line += listOf(1, 0, 0, 1, 0xAA) else line += 5; 55 -> line += if (awake) 0 else 1; 41 -> { line += if (awake) 0 else 1; awake = true }; 58 -> line += listOf(0, if (big) 0xC0 else 0x80, 0xFF, 0x80, 0)
                16 -> { assertEquals(512L, arg); line += 0 }; 59 -> { checks = arg == 1L; line += 0 }; 10 -> { line += 0; line += 0xFF; line += 0xFE; val d = List(16) { number * 9 + it }; line += d; crc(d).let { line += it shr 8; line += it and 0xFF } }; 18 -> { if (awake) { assertTrue(checks); line += 0; stream = at } else line += 5 }; 12 -> { stream = -1; line += 0; line += 0 }
                24 -> { if (awake) { assertTrue(checks); line += 0; into = at } else line += 5 }; else -> error("command $n") } }
    }

    /** A made-up card: [wide] FAT32 (in a part of its own) or FAT16 (without one), with files in pieces all over it. */
    private fun fatCard(wide: Boolean, per: Int, files: Map<String, ByteArray>, folder: String = "SAVER"): ByteArray {
        val at = if (wide) 8192 else 0; val fatSize = 40; val fat = at + (if (wide) 32 else 1); val top = fat + 2 * fatSize; val data = top + if (wide) 0 else 32; val b = ByteArray((data + 1200 * per) * 512)
        fun s(o: Int, v: Int) { b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte() }; fun l(o: Int, v: Int) { s(o, v); s(o + 2, v ushr 16) }
        if (wide) { l(0x1C6, at); s(510, 0xAA55) }
        val o = at * 512; s(o + 11, 512); b[o + 13] = per.toByte(); s(o + 14, fat - at); b[o + 16] = 2; s(o + 510, 0xAA55)
        if (wide) { l(o + 36, fatSize); l(o + 44, 2); "FAT32".toByteArray().copyInto(b, o + 0x52) } else { s(o + 17, 512); s(o + 22, fatSize); "FAT16".toByteArray().copyInto(b, o + 0x36) }
        l(o + 32, b.size / 512 - at); if (wide) { s(o + 48, 1); l(o + 512, 0x41615252); l(o + 512 + 484, 0x61417272); l(o + 512 + 488, -1); l(o + 512 + 492, 5); s(o + 512 + 510, 0xAA55) }
        fun link0(c: Int, n: Int) { val f = (fat + fatSize) * 512; if (wide) l(f + c * 4, n) else s(f + c * 2, n) }
        fun link(c: Int, n: Int) { link0(c, n); if (wide) l(fat * 512 + c * 4, n) else s(fat * 512 + c * 2, n) }
        val free = (3 until 1200).shuffled(java.util.Random(4)).toMutableList(); fun place(c: Int) = (data + (c - 2) * per) * 512
        fun store(d: ByteArray, first: Int? = null): Int { val n = maxOf(1, (d.size + per * 512 - 1) / (per * 512)); val c = List(n) { if (it == 0 && first != null) first else free.removeAt(0) }
            c.forEachIndexed { i, k -> d.copyInto(b, place(k), i * per * 512, minOf(d.size, (i + 1) * per * 512)); link(k, c.getOrElse(i + 1) { 0x0FFFFFFF and if (wide) -1 else 0xFFFF }) }; return c[0] }
        fun entry(name: String, kind: Int, start: Int, size: Int): ByteArray { val e = java.io.ByteArrayOutputStream(); val pieces = (name + "\u0000").chunked(13)
            for (i in pieces.indices.reversed()) { val p = ByteArray(32); p[0] = (i + 1 or if (i == pieces.lastIndex) 0x40 else 0).toByte(); p[11] = 0x0F
                for (k in 0 until 13) { val c = pieces[i].getOrNull(k)?.code ?: 0xFFFF; val q = if (k < 5) 1 + k * 2 else if (k < 11) 14 + (k - 5) * 2 else 28 + (k - 11) * 2; p[q] = c.toByte(); p[q + 1] = (c shr 8).toByte() }; e.write(p) }
            val p = ByteArray(32); "SHORT~1 SAV".toByteArray().copyInto(p); p[11] = kind.toByte(); p[26] = start.toByte(); p[27] = (start shr 8).toByte(); for (k in 0..3) p[28 + k] = (size shr 8 * k).toByte(); e.write(p); return e.toByteArray() }
        val gone = ByteArray(32).also { it[0] = 0xE5.toByte() }
        val inside = files.map { (n, d) -> gone + entry(n, 0x20, store(d), d.size) }.fold(ByteArray(0)) { x, y -> x + y }
        val head = entry("GAMES", 0x10, store(ByteArray(64)), 0) + entry("ezgb.dat", 0x20, store(ByteArray(900)), 900) + entry(folder, 0x10, store(inside + ByteArray(32)), 0)
        if (wide) store(head + ByteArray(32), first = 2) else head.copyInto(b, top * 512)
        return b
    }
    private fun lsdjSave(seed: Int) = java.util.Random(seed.toLong()).let { r -> ByteArray(LsdjSave.SIZE).also { b -> r.nextBytes(b); b[LsdjSave.INIT] = 'j'.code.toByte(); b[LsdjSave.INIT + 1] = 'k'.code.toByte() } }

    @Test fun aJuniorsCardIsReadThroughTheReader() {
        val songs = lsdjSave(1); val photos = ByteArray(CameraSave.SAVE_SIZE) { (it * 7).toByte() }.also { "Magic".toByteArray().copyInto(it, 0x1FFB1) }
        val files = linkedMapOf("Tetris.sav" to ByteArray(0x2000), "LSDj 9.4.2 with a very long name.sav" to songs, "photo.sav" to photos, "Another big game.sav" to ByteArray(0x20000)) + (1..60).associate { "Game number $it.sav" to ByteArray(32) }
        for (wide in listOf(true, false)) for (per in listOf(1, 32)) { val junior = FakeJunior(fatCard(wide, per, if (per == 32) files.entries.take(4).associate { it.toPair() } else files)); val reader = FakeReader(junior = junior)
            GbxCart(reader).use { cart -> cart.open()
                assertEquals(JuniorCard.NAME, assertThrows(SdFlashCart::class.java) { CameraCart(cart).checkCamera() }.name); assertEquals(JuniorCard.NAME, assertThrows(SdFlashCart::class.java) { CameraCart(cart).checkLsdj() }.name)
                val card = JuniorCard(cart, setOf(junior.known()), 0).open(); val found = CardGames.find(CartCard(card), false)
                assertEquals("$wide $per", listOf("LSDj 9.4.2 with a very long name" to false, "photo" to true), found.map { it.name to (it.kind == CardGames.Kind.CAMERA) })
                var last = 0 to 1; assertArrayEquals(songs, card.read(found[0].save!!.at as FatCard.Entry) { d, t -> last = d to t }); assertEquals(last.second, last.first); assertArrayEquals(photos, card.read(found[1].save!!.at as FatCard.Entry)) } }
        // Without that folder: nothing.
        val none = FakeJunior(fatCard(true, 8, files, folder = "SAVES")); GbxCart(FakeReader(junior = none)).use { cart -> cart.open(); assertEquals(0, CardGames.find(CartCard(JuniorCard(cart, setOf(none.known()), 0).open()), false).size) }
    }

    /** The whole of it on a cartridge's card: found, copied, renamed, its save swapped, taken off again. */
    @Test fun lsdjCopiesOnACartridgesCard() {
        val rom = ByteArray(0x40000) { (it * 11 + it / 700).toByte() }.also { "LSDj-v9.2.L".toByteArray().copyInto(it, 0x134) }; val song = ByteArray(LsdjSave.SONG) { (it * 3).toByte() }.also { "rb".toByteArray().copyInto(it, 0x1E78) }
        for (ever in listOf(false, true)) { val raw = fatCard(true, 8, linkedMapOf("lsdj(SAV0).gb" to rom, "lsdj(SAV0).sav" to song, "lsdj.sav" to lsdjSave(1), "Tetris.gb" to ByteArray(0x40000)))
            val junior = if (ever) null else FakeJunior(raw); val drive = if (ever) FakeDrive(raw) else null
            GbxCart(FakeReader(junior = junior, drive = drive)).use { cart -> cart.open(); fun card() = CartCard(if (ever) EverDriveCard(cart, setOf(drive!!.known())).open() else JuniorCard(cart, setOf(junior!!.known()), 0).open())
                fun l() = CardGames.find(card(), true)
                fun k() = l().map { "${it.name} ${it.kind} ${it.game != null}" }
                assertEquals(listOf("lsdj SONGS false", "lsdj(SAV0) SONG true"), k())
                CardGames.duplicate(card(), l()[1], CardGames.next("lsdj(SAV0)", l().map { it.name })) { _, _ -> }
                assertEquals(listOf("lsdj SONGS false", "lsdj(SAV0) SONG true", "lsdj(SAV1) SONG true"), k())
                CardGames.rename(card(), l()[2], "Live set"); val e = l().first { it.name == "Live set" }; val c = card(); assertArrayEquals(rom, c.read(c.again(e.game!!)!!)); assertArrayEquals(song, c.read(c.again(e.save!!)!!))
                val new = LsdjSave.SongFile("NEW", 0, song.copyOf().also { it[9] = 77 }); var kept: ByteArray? = null; CardGames.putSong(card(), e, new, { kept = it }) { _, _ -> }
                assertArrayEquals(song, kept); val d = card(); assertArrayEquals(new.song, d.read(d.again(e.save!!)!!)); CardGames.delete(card(), e, { kept = it }) { _, _ -> }; assertArrayEquals(new.song, kept)
                assertEquals(listOf("lsdj SONGS false", "lsdj(SAV0) SONG true"), k()) } }
    }

    /** Files put on a card, changed, renamed and taken off again, in both carts and both kinds of FAT; what was there stays as it was. */
    @Test fun aFlashCartsCardCanBeChanged() {
        val songs = lsdjSave(3); val game = ByteArray(70_000) { (it * 5 + it / 999).toByte() }; val other = ByteArray(0x20000) { (it * 3).toByte() }
        for ((ever, wide, per) in listOf(Triple(false, true, 1), Triple(false, false, 8), Triple(false, false, 1), Triple(true, true, 8), Triple(true, false, 8))) { val raw = fatCard(wide, per, linkedMapOf("LSDj.sav" to songs, "Another big game.sav" to other)); val what = "$ever $wide $per"
            val junior = if (ever) null else FakeJunior(raw); val drive = if (ever) FakeDrive(raw, big = wide, damage = 40_007) else null
            GbxCart(FakeReader(junior = junior, drive = drive)).use { cart -> cart.open()
                assertThrows(SdFlashCart::class.java) { CameraCart(cart).checkCamera() }
                fun open() = if (ever) EverDriveCard(cart, setOf(drive!!.known())).open() else JuniorCard(cart, setOf(junior!!.known()), 0).open()
                val card = open(); val saver = card.find(null, "saver")!!; val f = card.find(saver, "LSDj.sav")!!; assertArrayEquals(what, songs, card.read(f))
                val wrote = if (ever) drive!!.wrote else junior!!.wrote; wrote.clear()
                val new = songs.copyOf().also { it[5] = 99; it[0x4000] = (it[0x4000] + 1).toByte() }; var last = 0 to 1; card.overwrite(f, new) { d, t -> last = d to t }
                assertEquals(last.second, last.first); assertEquals("only what changed", 2, wrote.size); assertArrayEquals(new, open().let { it.read(it.find(saver, "LSDj.sav")!!) })
                assertThrows(java.io.IOException::class.java) { card.overwrite(f, ByteArray(5)) }
                // More than its folder has room for: that grows too.
                if (wide || per == 8) { for (i in 0..11) card.create(saver, "lsdj9_2_L(SAV$i).gb", if (i == 0) game else ByteArray(i)); val now = open(); val l = now.list(now.find(null, "SAVER"))
                    assertEquals(what, listOf("LSDj.sav", "Another big game.sav") + (0..11).map { "lsdj9_2_L(SAV$it).gb" }.toSet(), l.map { it.name }.sortedBy { n -> if (n.startsWith("lsdj9")) 2 + n.filter { it.isDigit() }.toInt() else if (n == "LSDj.sav") 0 else 1 })
                    l.filter { it.name.startsWith("lsdj9") }.let { n -> assertEquals(12, n.map { String(it.raw, 0, 11) }.toSet().size) }; assertArrayEquals(game, now.read(l.first { it.name.endsWith("(SAV0).gb") })) }
                else card.create(saver, "lsdj9_2_L(SAV0).gb", game)
                val a = open(); val s = a.find(null, "SAVER")!!; val one = a.find(s, "lsdj9_2_L(SAV0).gb")!!
                assertThrows(java.io.IOException::class.java) { a.create(s, "LSDJ9_2_l(sav0).gb", game) }; assertThrows(java.io.IOException::class.java) { a.rename(s, one, "LSDj.sav") }
                a.rename(s, one, "A song with a name that takes many lines.gb"); assertEquals(null, a.find(s, "lsdj9_2_L(SAV0).gb")); assertArrayEquals(game, a.read(a.find(s, "A song with a name that takes many lines.gb")!!))
                a.delete(a.find(s, "A song with a name that takes many lines.gb")!!); assertEquals(null, open().find(s, "A song with a name that takes many lines.gb"))
                assertArrayEquals(other, a.read(a.find(s, "Another big game.sav")!!)); assertArrayEquals(new, a.read(a.find(s, "LSDj.sav")!!))
                if (ever) assertTrue(drive!!.asked.toString(), drive.asked.all { it in listOf(0, 8, 10, 12, 16, 18, 24, 41, 55, 58, 59) }) } }
        // One that takes nothing says so; the bytes on the phone are all there is.
        val deaf = FakeJunior(fatCard(true, 8, mapOf("LSDj.sav" to songs)), deaf = true); GbxCart(FakeReader(junior = deaf)).use { cart -> cart.open(); val c = JuniorCard(cart, setOf(deaf.known()), 0).open()
            assertEquals("The card didn't take it.", assertThrows(java.io.IOException::class.java) { c.overwrite(c.find(c.find(null, "SAVER"), "LSDj.sav")!!, songs.copyOf().also { it[0]++ }) }.message) }
        // No card, or a menu that isn't known: nothing is written to it.
        val empty = FakeDrive(null); GbxCart(FakeReader(drive = empty)).use { cart -> cart.open(); assertEquals(FatCard.NONE, assertThrows(java.io.IOException::class.java) { EverDriveCard(cart, setOf(empty.known())).open() }.message)
            assertEquals("This EverDrive can't be read yet.", assertThrows(java.io.IOException::class.java) { EverDriveCard(cart).open() }.message) }
    }

    /** On a real card's image (FAT_IMAGES, a list), for a disk checker to look at afterwards. */
    @Test fun aRealCardStaysWhole() {
        for (path in (System.getenv("FAT_IMAGES") ?: return).split(':')) java.io.RandomAccessFile(path, "rw").use { f ->
            fun open() = FatCard({ at, b -> f.seek(at * 512); f.write(b) }, { at, n -> ByteArray(n * 512).also { f.seek(at * 512); f.readFully(it) } })
            val c = open(); val r = java.util.Random(1); val dir = c.list().firstOrNull { it.folder && it.name == "Songs and saves" }; val kept = HashMap<String, ByteArray>()
            for (i in 0 until 120) {
                val l = c.list(dir).filter { it.name in kept }; val k = r.nextInt(4)
                if (k < 2 || l.isEmpty()) { val n = "LSDj copy ${"x".repeat(r.nextInt(30))} $i.gb"; val b = ByteArray(r.nextInt(90_000)).also(r::nextBytes); c.create(dir, n, b); kept[n] = b; continue }
                val e = l[r.nextInt(l.size)]
                if (k == 2) { c.delete(e); kept.remove(e.name) } else { val n = "Renamed $i é.gb"; c.rename(dir, e, n); kept[n] = kept.remove(e.name)!! }
            }
            val o = open(); val l = o.list(o.list().firstOrNull { it.name == dir?.name }).filter { it.name in kept }
            assertEquals(kept.keys, l.map { it.name }.toSet()); l.forEach { assertArrayEquals(it.name, kept[it.name], o.read(it)) }
        }
    }

    /** Another card or cartridge in the reader halfway: it stops, and nothing goes on the new one. */
    @Test fun aSwapHalfwayStops() {
        val songs = lsdjSave(3); fun raw(seed: Int) = fatCard(true, 8, mapOf("LSDj.sav" to songs)).also { it[8192 * 512 + 0x43] = seed.toByte() }
        for (ever in listOf(false, true)) for (what in listOf("card", "cartridge")) { val junior = if (ever) null else FakeJunior(raw(1)); val drive = if (ever) FakeDrive(raw(1)) else null; val other = raw(2); val before = other.copyOf()
            val wrote = drive?.wrote ?: junior!!.wrote
            GbxCart(FakeReader(junior = junior, drive = drive)).use { cart -> cart.open(); val c = if (ever) EverDriveCard(cart, setOf(drive!!.known())).open() else JuniorCard(cart, setOf(junior!!.known()), 0).open()
                val f = c.find(c.find(null, "SAVER"), "LSDj.sav")!!; var n = 0; var swapped = false
                val new = ByteArray(songs.size) { (songs[it] + 1).toByte() }
                val said = assertThrows(java.io.IOException::class.java) { c.overwrite(f, new) { _, _ -> if (wrote.isNotEmpty() && ++n == 5) { swapped = true; Thread.sleep(800)
                    if (what == "card") { if (ever) drive!!.swap(other) else junior!!.card = other } else { val m = if (ever) drive!!.menu else junior!!.loader; m[0x120] = (m[0x120] + 1).toByte() } } } }.message
                assertTrue(swapped); assertEquals("$ever", if (what == "card") "That's another SD card. Stopped." else "The cartridge came loose or was swapped. Stopped.", said); assertArrayEquals("$ever $what", before, other) } }
    }

    /** A full card says so before anything is written to a file; what was taken is given back. */
    @Test fun aFullCardSaysSo() {
        val b = fatCard(false, 8, mapOf("LSDj.sav" to lsdjSave(1))); val before = b.copyOf(); val c = FatCard({ at, d -> d.copyInto(b, at.toInt() * 512) }, { at, n -> b.copyOfRange(at.toInt() * 512, (at.toInt() + n) * 512) })
        assertEquals("The card is full.", assertThrows(java.io.IOException::class.java) { c.create(c.find(null, "SAVER"), "big.gb", ByteArray(0x500000)) }.message); assertArrayEquals(before, b)
        // One that stops taking things halfway gives the room back.
        var left = 30; val d = FatCard({ at, x -> if (left-- > 0 || at < 200) x.copyInto(b, at.toInt() * 512) }, { at, n -> b.copyOfRange(at.toInt() * 512, (at.toInt() + n) * 512) })
        assertEquals("The card didn't take it.", assertThrows(java.io.IOException::class.java) { d.create(d.find(null, "SAVER"), "big.gb", ByteArray(100_000) { 5 }) }.message)
        assertArrayEquals(before.copyOf(81 * 512), b.copyOf(81 * 512)); assertEquals(1, c.list(c.find(null, "SAVER")).size)
    }

    @Test fun nothingIsSentToAJuniorThatIsNotKnownOrLoose() {
        val card = fatCard(true, 8, mapOf("a.sav" to lsdjSave(2)))
        fun says(j: FakeJunior, known: Set<String> = setOf(j.known())) = GbxCart(FakeReader(junior = j)).use { cart -> cart.open(); assertThrows(java.io.IOException::class.java) { JuniorCard(cart, known, 0).open() }.message!! }
        for (j in listOf(FakeJunior(card), FakeJunior(card, late = 1000))) { assertTrue(says(j, JuniorCard.LOADERS).startsWith("Only an EZ-Flash Junior with firmware 6")); assertEquals(0, j.sent.size) }
        val loose = FakeJunior(card, loose = true); assertEquals("Can't read this cartridge. Reseat it.", says(loose)); assertEquals(0, loose.sent.size)
        assertEquals(FatCard.NONE, says(FakeJunior(null))); assertEquals(FatCard.NONE, says(FakeJunior(ByteArray(4096))))
        // A card that goes round in circles ends.
        val b = fatCard(false, 8, mapOf("a.sav" to lsdjSave(2))); val round = FatCard { from, n -> b.copyOfRange(from.toInt() * 512, (from.toInt() + n) * 512) }
        val f = CardGames.find(CartCard(round), false).single().save!!.at as FatCard.Entry; val o = 512 + f.start.toInt() * 2; b[o] = f.start.toByte(); b[o + 1] = (f.start shr 8).toByte()
        val again = FatCard { from, n -> b.copyOfRange(from.toInt() * 512, (from.toInt() + n) * 512) }; assertEquals(LsdjSave.SIZE, again.read(f).size)
        b[o] = 0; b[o + 1] = 0; assertThrows(java.io.IOException::class.java) { FatCard { from, n -> b.copyOfRange(from.toInt() * 512, (from.toInt() + n) * 512) }.read(f) }
    }

    @Test fun aFlashCartWithACardSaysSo() {
        // The Junior's loader gets its Super Game Boy marks a second after power on: never a border to read.
        for (title in listOf(JuniorCard.TITLE, EverDriveCard.TITLE)) for (sgb in listOf(false, true)) GbxCart(FakeReader(nano = nanoloop(true, 8, title, sgb))).use { cart -> cart.open()
            assertThrows(SdFlashCart::class.java) { CameraCart(cart).checkCamera() } }
    }

    @Test fun aNanoloopThatDoesNotSwitchSaysSo() {
        val nano = nanoloop(true, 8)
        val stuck = object : GbxCart.Link { val real = FakeReader(nano = nano); override fun open(baud: Int) = real.open(baud); override fun baud(baud: Int) = real.baud(baud); override fun close() {}
            override fun read(buffer: ByteArray, length: Int, timeoutMs: Int) = real.read(buffer, length, timeoutMs)
            override fun write(data: ByteArray, timeoutMs: Int) { real.write(data, timeoutMs); nano.reset() } }
        GbxCart(stuck).use { cart -> cart.open()
            assertEquals("Couldn't find its music. Nothing was changed.", runCatching { CameraCart(cart).readNano { _, _ -> } }.exceptionOrNull()?.message) }
    }

    @Test fun everyNanoloopBankCanBePickedAfterAnyOther() {
        for (mono in listOf(true, false)) { val c = NanoCart(ByteArray(0), mono)
            for (a in 0..15) for (b in 0..15) { NanoCart.pick(a, mono).forEach { c.write(0, it) }; assertEquals(a, c.bank); NanoCart.pick(b, mono).forEach { c.write(0, it) }; assertEquals(b, c.bank) } }
    }

    /** The real programs, when they're there (NANO_FILES, a list of files): each starts and looks through all its music. */
    @Test fun nanoloopItselfRunsOnTheImitatedCartridge() {
        for (path in (System.getenv("NANO_FILES") ?: return).split(':')) {
            val rom = java.io.File(path).readBytes(); val mono = NanoCart.mono(rom)!!; val cart = NanoCart(rom, mono); val before = cart.whole()
            val gb = MiniGb(NanoCart.FLASH / NanoCart.PIECE, MiniGb.NANO, superGb = false) { cart.pieces[it] }; gb.nano = cart; val seen = sortedSetOf<Int>()
            fun run(frames: Int, held: Int) { gb.held = held; val end = gb.clock + 70224L * frames; while (gb.clock < end) { gb.step(); seen += cart.bank } }
            run(300, 0); run(4, Pad.START); run(200, 0)
            assertFalse(path, gb.stuck); assertEquals(path, setOf(2, 3) + (8..15), seen.toSet()); assertArrayEquals(before, cart.whole())
        }
    }

    @Test fun albumPhotosAreReadFirstAndTheSaveIsStillWhole() {
        val reader = FakeReader()
        GbxCart(reader).use { cart ->
            cart.open()
            val camera = CameraCart(cart)
            camera.checkCamera()
            val seen = mutableListOf<Int>()
            var slot20AtFirstHalf = false
            var calls = 0
            val data = camera.readSave({ _, _ -> }, firstSlots = { listOf(20, 3) }) { _, isRead ->
                calls++
                if (isRead(CameraSave.slotOffset(20)) && seen.isEmpty()) { seen += 20; slot20AtFirstHalf = calls <= 2 * 16 + 16 }
                if (isRead(CameraSave.slotOffset(3)) && 3 !in seen) seen += 3
            }
            assertArrayEquals(reader.ram, data)
            assertEquals(listOf(20, 3), seen)
            assertTrue("slot 20 came right after bank 0", slot20AtFirstHalf)
        }
    }

    @Test fun gbxCartAnswersAtOneMegabaud() {
        val reader = FakeReader()
        GbxCart(reader).use { cart -> cart.open(); assertEquals("GAMEBOYCAMERA", CameraCart(cart).checkCamera()) }
    }

    @Test fun gbFlashIsTriedAgainAtTwoMegabaud() {
        val reader = FakeReader(speed = 2_000_000)
        GbxCart(reader).use { cart ->
            cart.open()
            assertEquals('L', cart.firmware!!.cfwId)
            assertArrayEquals(reader.ram, CameraCart(cart).readSave({ _, _ -> }))
        }
    }

    @Test fun joeyJrSaysHelloAndSwitchesBackOnClose() {
        val reader = FakeReader(speed = 2_000_000, joey = true)
        GbxCart(reader).use { cart ->
            cart.open(GbxCart.Kind.JOEY_JR)
            assertEquals("GAMEBOYCAMERA", CameraCart(cart).checkCamera())
        }
        assertTrue(reader.gotKl)
    }

    @Test fun anHdrSeriesTakesEachExposureAndLeavesAutoWhereItWas() {
        val reader = FakeReader()
        GbxCart(reader).use { cart ->
            cart.open(); CameraCart(cart).checkCamera()
            LiveCapture(cart).use { cam ->
                cam.start(); cam.capture(); val was = cam.exposure; val seen = ArrayList<ByteArray>(); reader.pictures.clear()
                val at = LiveCapture.around(0x1000, 3)
                val shots = cam.series(at, GbPicture.DEFAULT_CONTRAST, true) { seen += it }
                assertEquals(at, reader.pictures.map { it.first })
                assertEquals(at.map { LiveCapture.clocksFor(it, true) }, reader.pictures.map { it.second })
                // Short is dark, long is light, in that order; each is shown as it comes.
                assertEquals(listOf(3, 0, 0), shots.map { it[0].toInt() }); assertEquals(shots, seen.toList())
                assertEquals(was, cam.exposure)
                cam.capture(); assertEquals(was, reader.pictures.last().first)
            }
        }
    }

    @Test fun photoRollsAreReadFromFlashRom() {
        val reader = FakeReader()
        // Roll 2 (index 1) holds a save with two photos; the others are erased flash.
        java.util.Arrays.fill(reader.rom, 0x20000, reader.rom.size, 0xFF.toByte())
        val save = CameraSave.erasedImage()
        val order = ByteArray(30) { if (it < 2) it.toByte() else 0xFF.toByte() }
        CameraSave.albumBlock(order).let { it.copyInto(save, 0x11B2); it.copyInto(save, 0x11D7) }
        for (k in 0 until 0x1000) save[CameraSave.slotOffset(0) + k] = (k * 3).toByte()
        save.copyInto(reader.rom, 0x40000)
        GbxCart(reader).use { cart ->
            cart.open()
            val rolls = CameraCart(cart).readRolls()
            assertEquals(listOf(2), rolls.map { it.first })
            assertArrayEquals(save, rolls[0].second)
            assertEquals(2, CameraSave(rolls[0].second).activeCount)
        }
    }
}
