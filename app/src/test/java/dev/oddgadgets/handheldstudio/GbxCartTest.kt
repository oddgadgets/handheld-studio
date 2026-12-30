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
        private var accessMode = 0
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
            0xF3 -> { cartPower = 0; nano?.reset(); reply(1); 1 }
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
                }
                reply(1); 10
            }
            0xB2 -> if (b.size < 6) 0 else {
                check(advance == null) { "a write to an Advance cartridge" }; val at = int32(b, 1); nano?.write(at.toInt(), u(b, 5)); if (nano != null) nanoWrites += at.toInt() to u(b, 5)
                if (at == 0x4000L) ramBank = u(b, 5)
                if (at in 0x2000L..0x2FFFL) romBank = u(b, 5)
                reply(1); 6
            }
            0xB1 -> {
                chunkReads++
                val chunk = ByteArray(transferSize) { i ->
                    val a = (address + i).toInt()
                    if (advance != null) -1 else if (nano != null && a < 0x8000) nano.at(nano.bank * NanoCart.SHOWN + a) else if (accessMode == 3 && ramBank == 0x10) registers[(a - 0xA000) and 0x7F] else if (accessMode == 3) ram[ramBank * 0x2000 + (a - 0xA000)] else if (a < 0x4000) rom[a] else rom[romBank * 0x4000 + (a - 0x4000)]
                }
                address += transferSize
                val sent = if (lossyReads > 0 && accessMode == 3) { lossyReads--; chunk.copyOf(transferSize - 5) } else chunk
                sent.forEach { reply(it.toInt() and 0xFF) }
                1
            }
            0xB3 -> if (b.size < 1 + transferSize) 0 else {
                for (i in 0 until transferSize) { val a = (address + i).toInt() - 0xA000; if (ramBank == 0x10) registers[a and 0x7F] = b[1 + i] else ram[ramBank * 0x2000 + a] = b[1 + i] }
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

    @Test fun aFlashCartWithACardSaysSo() {
        // The Junior's loader gets its Super Game Boy marks a second after power on: never a border to read.
        for (title in SdFlashCart.TITLES) for (sgb in listOf(false, true)) GbxCart(FakeReader(nano = nanoloop(true, 8, title, sgb))).use { cart -> cart.open()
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
