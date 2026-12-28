package dev.oddgadgets.handheldstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CreditsTest {
    private val root = File(".").absoluteFile.let { d -> generateSequence(d) { it.parentFile }.first { File(it, "LICENSE").exists() } }
    @Test fun everyoneIsNamedWithTheirLicence() {
        val readme = File(root, "README.md").readText(); val texts = File(root, "app/src/main/assets/licenses")
        for (c in CREDITS) { assertTrue(c.name, c.name.split(", ").all { readme.contains(it, ignoreCase = true) }); assertTrue(c.name, c.license == null || c.license in LICENSES) }
        for (l in LICENSES) assertTrue(l, File(texts, "$l.txt").length() > 1000)
        assertEquals(File(root, "LICENSE").readText(), File(texts, "GPL-3.0.txt").readText())
        // MIT asks for each one's own notice.
        val mit = File(texts, "MIT.txt").readText(); for (c in CREDITS.filter { it.license == "MIT" }) assertTrue(c.name, mit.contains(c.name + ": Copyright"))
    }
    /** Another company's name can say what something works with, never what one of our own things is called. */
    @Test fun nothingOfOursHasABrandsName() {
        val brands = listOf("tetris", "nintendo", "gamecube", "pokemon", "missingno", "lego", "mario", "zelda", "kirby")
        val ours = LoadEffect.entries.map { it.label } + DeleteLook.entries.map { it.label } + EraseLook.entries.map { it.label } + CombineLook.entries.map { it.label } + SaveStyle.entries.map { it.label } + SendLook.entries.map { it.label } +
            PageLook.entries.map { it.label } + ReviveLook.entries.map { it.label } + Merge.Mode.entries.map { it.label }
        for (l in ours) assertTrue(l, brands.none { l.contains(it, ignoreCase = true) })
    }
}
