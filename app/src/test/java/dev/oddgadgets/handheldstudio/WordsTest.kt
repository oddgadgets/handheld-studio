package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WordsTest {
    private val root = generateSequence(File(".").absoluteFile) { it.parentFile }.first { File(it, "LICENSE").exists() }
    private val lines = File(root, "app/src/main/assets/words.txt").readLines()
    private val es = Words.Table("es", lines); private val ja = Words.Table("ja", lines); private val nl = Words.Table("nl", lines)
    private val de = Words.Table("de", lines); private val fr = Words.Table("fr", lines)
    private val pt = Words.Table("pt", lines); private val it = Words.Table("it", lines)

    @Test fun linesAreWhole() {
        val rows = lines.filter { !it.startsWith("#") && it.isNotBlank() }.map { it.split('|') }
        assertTrue(rows.filter { it.size != Language.COLUMNS || it.any(String::isBlank) }.toString(), rows.all { it.size == Language.COLUMNS && it.none(String::isBlank) })
        assertEquals(emptySet<String>(), rows.groupBy { it[0] }.filter { it.value.size > 1 }.keys)
        assertEquals("{#} is for the English only", emptyList<String>(), rows.filter { r -> r.drop(1).any { "{#}" in it } }.map { it[0] })
        // As many values in each language, so none goes missing.
        val hole = Regex("\\{[#\\d]?\\}")
        val off = rows.filter { r -> r.map { hole.findAll(it).count() }.distinct().size > 1 }
        assertTrue(off.toString(), off.isEmpty())
    }

    /** The pixel fonts can write every language but Japanese (the phone's own font does that). */
    @Test fun thePixelFontsHaveEveryLetter() {
        val drawn = ConsoleFonts.glyphs(IntroStyle.DMG, false).keys
        for (l in Language.entries.filter { it.flag != "📱" && it != Language.JA }) { val rows = lines.filter { !it.startsWith("#") && it.isNotBlank() }.map { it.split('|')[l.column] }
            val none = rows.flatMap { r -> r.filter { it.isLetter() && it.code !in drawn && it.lowercaseChar().code !in drawn }.toList() }.toSet(); assertEquals("$l", emptySet<Char>(), none) }
    }

    @Test fun valuesSentencesAndParts() {
        assertEquals("Biblioteca", es.of("Library")); assertEquals("9 fotos leídas del cartucho.", es.of("Read 9 photos from the cartridge."))
        assertEquals("9 fotos leídas del cartucho. También se conservaron sus 3 marcos.", es.of("Read 9 photos from the cartridge. Kept its 3 frames too."))
        assertEquals("カートリッジから写真 05を削除しました。", ja.of("Photo 05 deleted from the cartridge."))
        assertEquals("カートリッジから写真3枚を削除しました。", ja.of("3 photos deleted from the cartridge."))
        assertEquals("12 de 30 fotos · leyendo el resto…", es.of("12 of 30 photos · reading the rest…"))
        assertEquals("MY SONG", es.of("MY SONG")); assertEquals("01", ja.of("01")); assertEquals(" ", es.of(" "))
        assertEquals("\$5 (1) \\: guardado en Pictures/Handheld Studio.", es.of("Saved \$5 (1) \\ to Pictures/Handheld Studio."))
    }

    /** Every text in the code that looks like it's meant to be read has a line, or stands in not-words.txt. */
    @Test fun everyTextHasALine() {
        val not = File(root, "app/src/test/resources/not-words.txt").readLines().toSet()
        val missing = LinkedHashMap<String, String>()
        File(root, "app/src/main/java/dev/oddgadgets/handheldstudio").listFiles()!!.filter { it.extension == "kt" && it.name !in NAMES }.sorted().forEach { f ->
            for ((line, t) in texts(f.readText())) {
                val s = t.trim()
                if (!Regex("[A-Z\u0000(\"].*[a-z]{2}.*|[a-z:,.].* .*[a-z]{2}.*", RegexOption.DOT_MATCHES_ALL).matches(s) || s in not) continue
                val said = s.replace("\u0000", "7")
                val bare = ArrayList<String>().also { es.unknown = it }; es.of(said); es.unknown = null
                if (bare.isNotEmpty()) missing[s.replace("\u0000", "{}")] = f.name + ":" + line
            }
        }
        val left = missing.filterKeys { it !in not }
        assertTrue("${left.size} without a line in words.txt:\n" + left.entries.joinToString("\n") { it.value + "|" + it.key }, left.isEmpty())
    }

    /** Whole lines for each kind of song: a folder's name stays as it is, whatever the game is called in that language. */
    @Test fun songsOfEachKind() {
        for (k in listOf("LSDj", "Mario Paint")) for (t in listOf(es, ja, nl, de, fr, pt, it)) {
            for (s in listOf("Saved A.wav to Download/Handheld Studio/$k.", "Saved A.mid to Download/Handheld Studio/$k.", "Saved 3 channels of A to Download/Handheld Studio/$k.")) assertTrue(t.code + s, t.of(s) != s && "Download/Handheld Studio/$k" in t.of(s))
            "$k unlocked Songs.".let { s -> assertTrue(t.code + s, t.of(s) != s) }
        }
    }

    /** Pieces are looked up once they're put together. */
    @Test fun putTogether() {
        assertEquals("Ahora LSDj 9.4, con tus 3 kits, letras y paletas.", es.of("Now LSDj 9.4, with your 3 kits, fonts and palettes."))
        assertEquals("Ahora LSDj 9.4, con tus 3 kits. Las letras y paletas son las nuevas.", es.of("Now LSDj 9.4, with your 3 kits. Fonts and palettes stay the new one's."))
        assertEquals("12 fotos, 1 marco o borde y 3 canciones: de vuelta.", es.of("Put back 12 photos, 1 frame or border and 3 songs."))
        assertEquals("Fuera de la tarjeta, en la papelera durante 7 días.", es.of("Off the card, in the bin for 7 days."))
        assertEquals("写真9枚 ×2をBrother QL-710Wに送りました。", ja.of("Sent 9 photos ×2 to the Brother QL-710W."))
        assertEquals("Elegidas: 2 · 5 de 30 fotos leídas…", es.of("2 selected · 5 of 30 photos in…"))
        assertEquals("512 × 448 px · sin marco", es.of("512 × 448 px · no frame")); assertEquals("Paleta: Color (Japón)", es.of("Palette: Color (JPN)")); assertEquals("Game Boy Color", es.of("Game Boy Color"))
        assertEquals("Foto 02", es.of("Photo 02")); assertEquals("Photo! Gold", es.of("Photo! Gold"))
        assertEquals("9 foto's van de cassette gelezen. De 3 kaders zijn ook bewaard.", nl.of("Read 9 photos from the cartridge. Kept its 3 frames too."))
        assertEquals("Teruggezet: 12 foto's, 1 kader of rand en 3 nummers.", nl.of("Put back 12 photos, 1 frame or border and 3 songs."))
        assertEquals("Van de kaart af, nog 7 dagen in de prullenbak.", nl.of("Off the card, in the bin for 7 days."))
        assertEquals("Zoom ×1,5", nl.of("Zoom ×1,5")); assertEquals("8,0 per seconde", nl.of("8,0 per second"))
        assertEquals("9 Fotos vom Modul gelesen. Auch die 3 Rahmen davon behalten.", de.of("Read 9 photos from the cartridge. Kept its 3 frames too."))
        assertEquals("3 Fotos vom Modul gelöscht.", de.of("3 photos deleted from the cartridge.")); assertEquals("Foto 05 ist wieder auf dem Modul.", de.of("Photo 05 is back on the cartridge."))
        assertEquals("9 Fotos ×2 gesendet an: Brother QL-710W.", de.of("Sent 9 photos ×2 to the Brother QL-710W."))
        assertEquals("3 photos supprimées de la cartouche.", fr.of("3 photos deleted from the cartridge.")); assertEquals("Photo 05 : de retour sur la cartouche.", fr.of("Photo 05 is back on the cartridge."))
        assertEquals("Remis en place : 12 photos, 1 cadre ou bordure et 3 morceaux.", fr.of("Put back 12 photos, 1 frame or border and 3 songs."))
        assertEquals("Retirée de la carte, dans la corbeille pour 7 jours.", fr.of("Off the card, in the bin for 7 days."))
        assertEquals("3 fotos apagadas do cartucho.", pt.of("3 photos deleted from the cartridge.")); assertEquals("Foto 05 de volta no backup.", pt.of("Photo 05 is back on the backup."))
        assertEquals("De volta: 12 fotos, 1 moldura ou borda e 3 músicas.", pt.of("Put back 12 photos, 1 frame or border and 3 songs."))
        assertEquals("3 foto eliminate dalla cartuccia.", it.of("3 photos deleted from the cartridge.")); assertEquals("Di nuovo sul backup.", it.of("Back on the backup."))
        assertEquals("Rimessi: 12 foto, 1 cornice o bordo e 3 brani.", it.of("Put back 12 photos, 1 frame or border and 3 songs."))
        assertEquals("3 fotos eliminadas del cartucho.", es.of("3 photos deleted from the cartridge."))
        // Somebody's own words with an "and" in them aren't half translated.
        assertEquals("Desk and Chair", es.of("Desk and Chair"))
    }

    /** The string literals of a Kotlin file, with their line; \u0000 where a value goes, and `if (a) "x" else "y"` spelled out both ways. */
    private fun texts(src: String): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>(); var i = 0; var line = 1
        fun string(): List<List<String>> {
            val parts = arrayListOf(listOf("")); val raw = src.startsWith("\"\"\"", i); i += if (raw) 3 else 1; val from = line
            fun add(c: String) { parts[parts.size - 1] = parts.last().map { it + c } }
            while (true) {
                val c = src[i]
                if (raw && src.startsWith("\"\"\"", i)) { i += 3; break }
                if (!raw && c == '"') { i++; break }
                if (c == '\n') line++
                if (c == '\\' && !raw) { if (src[i + 1] == 'u') { add(src.substring(i + 2, i + 6).toInt(16).toChar().toString()); i += 6 } else { add(if (src[i + 1] == 'n') "\n" else src[i + 1].toString()); i += 2 }; continue }
                if (c == '$' && src[i + 1] == '{') {
                    var d = 1; i += 2; val at = i; val inner = ArrayList<List<List<String>>>()
                    while (d > 0) { when (src[i]) { '"' -> { inner += string(); continue }; '{' -> d++; '}' -> d-- }; i++ }
                    val pick = src.substring(at, i).trimStart().startsWith("if") && inner.size == 2 && inner.all { it.size == 1 && it[0].size == 1 }
                    parts += if (pick) inner.map { it[0][0] } else listOf("\u0000"); parts += listOf(""); continue
                }
                if (c == '$' && (src[i + 1].isLetter() || src[i + 1] == '_')) { i++; while (src[i].isLetterOrDigit() || src[i] == '_') i++; parts += listOf("\u0000"); parts += listOf(""); continue }
                add(c.toString()); i++
            }
            parts.fold(listOf("")) { all, p -> all.flatMap { a -> p.map { a + it } } }.forEach { out += from to it }
            return parts
        }
        while (i < src.length) when {
            src.startsWith("//", i) -> i = src.indexOf('\n', i).let { if (it < 0) src.length else it }
            src.startsWith("/*", i) -> { val e = src.indexOf("*/", i) + 2; line += src.substring(i, e).count { it == '\n' }; i = e }
            src[i] == '\'' -> i += Regex("'(\\\\u....|\\\\.|[^\\\\])'").matchAt(src, i)?.value?.length ?: 1
            src[i] == '"' -> string()
            else -> { if (src[i] == '\n') line++; i++ }
        }
        return out
    }
    private companion object { /** Icon names, people and what goes over the network. */ val NAMES = setOf("PixelIcons.kt", "Credits.kt", "StreamServer.kt", "LauncherIcon.kt", "GbPrinterWeb.kt") }
}
