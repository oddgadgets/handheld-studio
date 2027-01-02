package dev.oddgadgets.handheldstudio
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import android.graphics.*
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import kotlin.math.*
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.getAllSemanticsNodes as nodesOf
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
/** A speaker that takes sound and gets through it, [FAST] times as quick as a real one: Robolectric's own takes none, so songs stood still at 0:00. */
@Implements(android.media.AudioTrack::class)
class Speaker : org.robolectric.shadows.ShadowAudioTrack() {
  @RealObject private lateinit var track: android.media.AudioTrack
  private var given = 0L; private var heard = 0.0; private var last = 0L
  private fun on() = track.playState == android.media.AudioTrack.PLAYSTATE_PLAYING
  @Synchronized private fun go() { val now = System.nanoTime(); if (on() && last > 0) heard = minOf(given.toDouble(), heard + (now - last) / 1e9 * track.sampleRate * FAST); last = now }
  @Implementation protected fun native_write_short(pcm: ShortArray, from: Int, count: Int, format: Int, wait: Boolean): Int { val ch = track.channelCount
    if (track.playState == android.media.AudioTrack.PLAYSTATE_STOPPED) { given += count / ch; return count }
    var left = count / ch
    // Waiting, it only comes back once it has taken everything, like a real one.
    while (true) { go(); val n = minOf(track.sampleRate / 2 - (given - heard).toInt(), left); if (n > 0) { given += n; left -= n }; if (left == 0 || !wait || !on()) return count - left * ch; Thread.sleep(2) } }
  @Implementation override fun getPlaybackHeadPosition(): Int { go(); return heard.toInt() }
  companion object { const val FAST = 6 }
}
/**
 * Draws the app without a phone: each function here is a scene that ends in a picture (frames next to each other).
 * Run with tools/frames.sh; not part of the app or its tests. The photos are made up in code.
 */
@Config(shadows = [Speaker::class])
abstract class AnimBase {
  @get:Rule val r = createEmptyComposeRule()
  var tag = ""
  lateinit var scen: ActivityScenario<MainActivity>
  lateinit var vm: CamViewModel; lateinit var act: MainActivity
  val out = File(System.getProperty("frames.out")!!)
  /** A made-up scene: sky, hills, a balloon; colour per pixel. */
  private fun scene(k: Int, x: Int, y: Int): Int {
    val bx = 30 + (k * 23) % 70; val by = 34 + (k * 11) % 24; val rr = 17
    if (hypot(x - bx + 0f, y - by + 0f) < rr) return listOf(0xE03A30, 0x30A050, 0x3060E0, 0xF0C030)[k % 4]
    if (y in by + rr..by + rr + 9 && abs(x - bx) < 4) return 0x704020
    val hill = 74 + 9 * sin((x + k * 31) / 17f); if (y > hill) return if (y > hill + 14) 0x3C7A34 else 0x79B050
    val s = y / 80f; return (((90 + 120 * s).toInt()) shl 16) or (((150 + 70 * s).toInt()) shl 8) or 235
  }
  private fun shot(k: Int, ch: Int = -1) = GbPicture.fromLuma(IntArray(128 * 112) { i -> val c = scene(k, i % 128, i / 128); val a = c shr 16 and 255; val b = c shr 8 and 255; val d = c and 255; when (ch) { 0 -> a; 1 -> b; 2 -> d; else -> (a * 3 + b * 6 + d) / 10 } })
  private fun save(n: Int): ByteArray { val b = CameraSave.erasedImage(); val order = ByteArray(30) { if (it < n) it.toByte() else -1 }
    CameraSave.albumBlock(order).let { it.copyInto(b, 0x11B2); it.copyInto(b, 0x11D7) }
    for (s in 0 until n) GbPicture.slotPicture(if (s < 3) shot(0, s) else shot(s)).copyInto(b, 0x2000 + s * 0x1000); return b }
  /** A setter of the view model's that isn't public (its name gets the module's behind it). */
  private fun setter(n: String) = CamViewModel::class.java.declaredMethods.first { it.name.substringBefore('$') == n }.apply { isAccessible = true }
  fun step(ms: Long) { var t = 0L; while (t < ms) { shadows(16); r.mainClock.advanceTimeBy(16); t += 16 } }
  private fun shadows(ms: Long) { Thread.sleep(1); Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)) }
  fun start(vararg p: Pair<String, Any>) {
    r.mainClock.autoAdvance = false
    val app = RuntimeEnvironment.getApplication()
    // The first picture read from a file sets the tool's decoder up, which it can't do from the app's own threads (it aborts).
    File(app.cacheDir, "first.png").let { f -> f.outputStream().use { o -> Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, o) }; android.graphics.BitmapFactory.decodeFile(f.path); f.inputStream().use { android.graphics.BitmapFactory.decodeFileDescriptor(it.fd) } }
    val e = app.getSharedPreferences("settings", 0).edit()
    (listOf<Pair<String, Any>>("gbMode" to true, "gbSounds" to false, "gbGrid" to false, "introOn" to false, "intro" to "OFF", "plainIntro" to false, "backupEffect" to -2) + p).forEach { (k, v) -> when (v) { is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is String -> e.putString(k, v) } }; e.commit()
    // The one before is closed: else its tiles are found and tapped first, and it keeps drawing.
    if (::scen.isInitialized) runCatching { scen.close(); step(100) }
    scen = ActivityScenario.launch(MainActivity::class.java); scen.onActivity { act = it }
    vm = ViewModelProvider(act)[CamViewModel::class.java]; vm.introStartedAt = null;
    if (p.any { it.first == "nosave" }) { step(900); return }
    val f = File(app.cacheDir, "demo.sav"); f.writeBytes(save(9)); step(300); vm.openSaveFile(Uri.fromFile(f)); step(1500)
  }
  fun frame(): Bitmap { val v = act.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(android.graphics.Canvas(b)); return b }
  /** [n] frames [every] ms apart on one sheet. */
  fun sheet(name: String, n: Int, every: Long, cols: Int = 8, k: Int = 5) {
    var o: Bitmap? = null; lateinit var c: android.graphics.Canvas; val p = Paint(Paint.FILTER_BITMAP_FLAG)
    for (i in 0 until n) { val f = frame(); val w = f.width / k; val h = f.height / k
      if (o == null) { o = Bitmap.createBitmap(cols * (w + 6), ((n + cols - 1) / cols) * (h + 6), Bitmap.Config.ARGB_8888); c = android.graphics.Canvas(o); c.drawColor(0xFF808080.toInt()) }
      c.drawBitmap(Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(f, w * 2, h * 2, true), w, h, true), ((i % cols) * (w + 6)).toFloat(), ((i / cols) * (h + 6)).toFloat(), p); step(every) }
    File(out, "$name$tag.png").outputStream().use { o!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
  fun tap(t: String) { r.onAllNodesWithText(t).onFirst().performClick(); step(700) }
  val photos get() = vm.save!!.photos.filter { !it.deleted }
  fun page() { start(); sheet("page", 1, 16, 1, 2) }
  fun keepRight() { start(); vm.addToLibrary(photos.take(1)); step(1500); sheet("keepRight", 24, 100) }
  fun keepLeft() { start("menuRight" to false); vm.addToLibrary(photos.take(1)); step(1500); sheet("keepLeft", 24, 100) }
  fun folder() { start("saveStyle" to 0); vm.previewSave(); step(16); sheet("folder", 24, 48) }
  fun combineStack() = combineLook(1)
  fun combineSpin() = combineLook(2)
  fun combine() = combineLook(0)
  fun combineLook(look: Int) { start("combineLook" to look); val l = ColorCombine.Layers(128, 112, listOf(photos[0].pixels, photos[1].pixels, photos[2].pixels, null))
    vm.keepColor(l, null, photos.take(3), ColorCombine.Channel.entries.take(3)); step(200); sheet("combine$look", 32, 80) }
  /** Combine in the Player theme: glass blocks flying together, the result a glass block. */
  fun combinePlayer() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(1500); vm.message = null
    val l = ColorCombine.Layers(128, 112, listOf(photos[0].pixels, photos[1].pixels, photos[2].pixels, null))
    vm.keepColor(l, null, photos.take(3), ColorCombine.Channel.entries.take(3)); step(200); sheet("combinePlayer", 24, 100) }
  fun drawer() { start(); step(300); r.runOnUiThread { vm.askPeek() }; sheet("drawer", 24, 60) }
  fun arrive() { start(); vm.addToLibrary(photos.take(2)); step(200); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(50); sheet("arrive", 24, 60) }
  fun land() { start("menuRight" to false); vm.addToLibrary(photos.take(1)); step(1500); sheet("land", 16, 100, 4, 4) }
  fun folder3() { start("saveStyle" to 0); vm.viewModelScopeSave(photos); step(16); sheet("folder3", 24, 60) }
  fun lib() { start(); vm.addToLibrary(photos.take(3)); step(200); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(5000)
    val l = vm.libraryPhotos; vm.keepColor(ColorCombine.Layers(128, 112, l.map { it.pixels } + null), null, l, ColorCombine.Channel.entries.take(3)); step(200); sheet("lib", 40, 80) }
  fun CamViewModel.viewModelScopeSave(p: List<CameraSave.Photo>) { kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) { playSave(SaveFx.Kind.PHOTO, p) } }
  fun libPage(n: Int) { start(); vm.addToLibrary(photos.take(n)); step(200); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(5000) }
  fun pano() { libPage(3); val l = vm.libraryPhotos; val m = Merge.panorama(l.map { Triple(it.pixels, it.width, it.height) }, false)
    vm.keepMerged(m.first, m.second, m.third, "Panorama", l, null, CombineMix.BESIDE); step(200); sheet("pano", 32, 90) }
  fun landLeft() { start("menuRight" to false); vm.addToLibrary(photos.take(1)); step(1600); sheet("landLeft", 12, 80, 3, 5) }
  fun landRight() { start(); vm.addToLibrary(photos.take(1)); step(1600); sheet("landRight", 12, 80, 3, 5) }
  fun phone() { start("saveStyle" to 1); vm.previewSave(); step(16); sheet("phone", 24, 48) }
  fun dropStyle() { start("saveStyle" to 2); vm.previewSave(); step(16); sheet("dropStyle", 24, 48) }
  fun bits() { start("sendLook" to 3); vm.addToLibrary(photos.take(1)); step(100); sheet("bits", 32, 90) }
  fun shortSend() { start("sendLook" to 1, "menuRight" to false); vm.addToLibrary(photos.take(2)); step(100); sheet("shortSend", 24, 80) }
  fun plain() { start("gbMode" to false); vm.addToLibrary(photos.take(2)); step(600); sheet("plain", 1, 16, 1, 2) }
  fun flip() { libPage(3); vm.keepAnimation(vm.libraryPhotos, 250); step(200); sheet("flip", 24, 90) }
  fun away() { start(); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(600); vm.addToLibrary(photos.take(3)); step(50); sheet("away", 24, 60) }
  /** Every page and the main dialogs, one picture each. */
  fun go(p: String) { r.onAllNodes(hasText("MENU") and hasClickAction()).onFirst().performClick(); step(900); r.onAllNodes(hasText(tr(p), ignoreCase = true) and hasClickAction()).onLast().performClick(); step(900) }
  fun shots(gb: Boolean) { start("gbMode" to gb, "phoneCamera" to true)
    val all = mutableListOf<Bitmap>(); fun snap() { step(400); all += frame() }
    fun menu(p: String) { (if (gb) r.onAllNodes(hasText("MENU") and hasClickAction()) else r.onAllNodes(hasContentDescription("Menu"))).onFirst().performClick(); step(1200); if (p == "Library") snap()
      r.onAllNodes(hasText(tr(p), ignoreCase = true) and hasClickAction()).onLast().performClick(); step(1200) }
    snap(); menu("Library"); snap(); menu("Camera"); snap(); menu("Settings"); snap()
    for (n in listOf("Look", "Effects", "Cartridge", "Printers", "Library", "About")) runCatching { r.onAllNodes(hasText(n, ignoreCase = true, substring = true) and hasClickAction()).onLast().performClick(); snap(); r.runOnUiThread { act.onBackPressedDispatcher.onBackPressed() }; step(600) }
    val k = 3; val w = all[0].width / k; val h = all[0].height / k; val cols = 6
    val o = Bitmap.createBitmap(cols * (w + 8), ((all.size + cols - 1) / cols) * (h + 8), Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(o); c.drawColor(0xFF808080.toInt())
    all.forEachIndexed { i, f -> c.drawBitmap(Bitmap.createScaledBitmap(f, w, h, true), (i % cols) * (w + 8f), (i / cols) * (h + 8f), null) }
    File(out, "shots$tag$gb.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  fun pagesGb() = shots(true)
  fun pagesPlain() = shots(false)
  fun printers() { start(); vm.addPrinter(SavedPrinter(PrinterModel.EPSON, "Receipt printer", "192.0.2.10", 9100, PrinterModel.EPSON.media.first().id)); step(200)
    r.onAllNodes(hasText("MENU") and hasClickAction()).onFirst().performClick(); step(900); r.onAllNodes(hasText("SETTINGS", ignoreCase = true) and hasClickAction()).onLast().performClick(); step(900)
    r.onAllNodes(hasText("Printers", ignoreCase = true, substring = true) and hasClickAction()).onLast().performClick(); step(900)
    r.onAllNodes(hasText("Calibrate", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(600); pop("printers") }
  /** The pop-up in front, on its own. */
  fun pop(name: String) { val v = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(b).let { it.drawColor(0xFF808080.toInt()); v.draw(it) }
    val o = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true); File(out, "$name$tag.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** A long view photographed three times, a bit over each other. */
  fun cuts(): List<CameraSave.Photo> { val rnd = java.util.Random(4); val hills = FloatArray(400) { 60f + 14f * kotlin.math.sin(it / 23f) + 7f * kotlin.math.sin(it / 9f) }
    val trees = List(14) { Triple(rnd.nextInt(330), 30 + rnd.nextInt(35), 5 + rnd.nextInt(9)) }
    fun at(x: Int, y: Int): Int { if (trees.any { (tx, ty, r) -> val dx = x - tx; val dy = y - ty; dx * dx + dy * dy < r * r || (kotlin.math.abs(dx) < 2 && dy in 0..30) }) return 3
      return if (y > hills[x] + 25) 3 else if (y > hills[x]) 2 else if ((x + y) % 2 == 0 && y > 30) 1 else 0 }
    return listOf(0 to 4, 92 to 8, 190 to 3).mapIndexed { i, (ox, oy) -> CameraSave.Photo(80 + i, -1, 128, 112, ByteArray(128 * 112) { at(ox + it % 128, oy + it / 128).toByte() }, deleted = false, empty = false) } }
  fun merge() { libPage(3); vm.merging = cuts(); step(600)
    r.onAllNodes(hasText("Panorama", ignoreCase = true) and hasClickAction()).onFirst().performClick(); Thread.sleep(1500); step(600)
    r.onAllNodes(hasText("Add…", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(400); pop("merge") }
  /** The Songs page's two windows, Make music and Add songs, in a few looks. */
  fun songWindows() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).putBoolean("songsUnlocked", true).commit()
    fun shot(n: String) { pop("tmp"); got += n to android.graphics.BitmapFactory.decodeFile(File(out, "tmp.png").path) }
    for (n in listOf("plain", "DMG", "GBP", "CTR")) {
      start("gbMode" to (n != "plain"), "theme" to (if (n == "plain") "DMG" else n), "intro" to "OFF"); hit("Later"); r.runOnUiThread { vm.wantPage = Page.SONGS }; step(900)
      hit("Make music"); Thread.sleep(300); step(900); shot("$n make"); hit("Cancel"); step(700)
      hit("Add songs"); Thread.sleep(300); step(900); shot("$n add"); hit("Cancel"); step(700) }
    board("songWindows", 2, 4) }
  /** Dragging the photos of a panorama against each other, side by side and stacked, in a few looks. */
  fun panoDrag() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true); hit("Later"); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(900)
    for (t in listOf(IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) { r.runOnUiThread { vm.merging = null; vm.pickTheme(t) }; step(900); r.runOnUiThread { vm.merging = cuts() }; step(600)
      r.onAllNodes(hasText("Panorama", ignoreCase = true) and hasClickAction()).onFirst().performClick(); Thread.sleep(1200); step(600)
      fun shot(n: String) { pop("tmp"); got += "${t.label} $n" to android.graphics.BitmapFactory.decodeFile(File(out, "tmp.png").path) }
      shot("matched"); val img = r.onAllNodes(androidx.compose.ui.test.hasContentDescription("Panorama")).onFirst()
      img.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.9f, height * 0.5f)); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(-width * 0.02f, height * 0.02f)) }; up() }; step(400); shot("last left")
      img.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.1f, height * 0.5f)); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(-width * 0.02f, 0f)) }; up() }; step(400); shot("first left")
      r.onAllNodes(hasText("1 + 2") and hasClickAction()).onFirst().performClick(); step(300); shot("first join")
      r.onAllNodes(hasText("Stacked", ignoreCase = true) and hasClickAction()).onFirst().performClick(); Thread.sleep(1200); step(600)
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription("Panorama")).onFirst().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.9f)); repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(0f, -height * 0.02f)) }; up() }; step(400); shot("stacked up") }
    File(out, "tmp.png").delete(); board("panoDrag", 2, 5) }
  fun mergePlain() { start("gbMode" to false); vm.merging = cuts(); step(600)
    r.onAllNodes(hasText("Panorama", ignoreCase = true) and hasClickAction()).onFirst().performClick(); Thread.sleep(1500); step(600); pop("mergePlain") }
  /** Merge… → Montage → Face on three library photos, then keeping it (the pieces fly into their parts). */
  fun montage() { libPage(3); vm.mergeStart = Merge.Mode.MONTAGE; vm.merging = vm.libraryPhotos; step(600); pop("montage0")
    r.onAllNodes(hasText("Quarters", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(300); pop("montage")
    r.onAllNodes(hasText("Keep in library", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(16); sheet("montageFly", 32, 70) }
  /** Keeping the matched panorama, then Edit on it. */
  fun joined() { libPage(3); vm.merging = cuts(); step(600)
    r.onAllNodes(hasText("Panorama", ignoreCase = true) and hasClickAction()).onFirst().performClick(); Thread.sleep(1500); step(600)
    r.onAllNodes(hasText("Keep in library", ignoreCase = true) and hasClickAction()).onLast().performClick(); step(300); sheet("joined", 24, 110)
    step(2000); vm.editMerge(vm.libraryPhotos.first { it.parts != null }); Thread.sleep(1200); step(800); pop("edit") }
  fun full(name: String) { val f = frame(); File(out, "rm-$name.png").outputStream().use { f.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** Google Play's icon (512 x 512) and banner (1024 x 500): the app's own icon, and a made-up panorama with the name on it. */
  fun storeArt() { start(); fun keep(n: String, b: Bitmap) = File(out, "store-$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val icon = act.getDrawable(R.drawable.ic_launcher_modern) as android.graphics.drawable.AdaptiveIconDrawable
    fun layers(c: android.graphics.Canvas, x: Int, y: Int, side: Int, back: Boolean) { for (d in listOfNotNull(icon.background.takeIf { back }, icon.foreground)) { val m = side / 4; d.setBounds(x - m, y - m, x + side + m, y + side + m); d.draw(c) } }
    val b = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888); layers(android.graphics.Canvas(b), 0, 0, 512, true); keep("icon", b)
    val v = cuts(); val sizes = v.map { Triple(it.pixels, it.width, it.height) }; val (px, w, h) = Merge.panorama(sizes, false, sizes.zipWithNext { q, z -> Merge.bestJoin(q, z, false) })
    val pal = vm.palette; val k = 5; val o = Bitmap.createBitmap(1024, 500, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(o); val p = Paint()
    for (y in 0 until 100) for (x in 0..1024 / k) { p.color = 0xFF000000.toInt() or pal.colors[px[(y + h - 100).coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)].toInt()]; c.drawRect(x * k * 1f, y * k * 1f, (x + 1) * k * 1f, (y + 1) * k * 1f, p) }
    fun words(t: String, y: Int, size: Int) { val tw = PixelFont.width(t, 1) * size; val x0 = (1024 - tw) / 2
      p.color = 0xFF000000.toInt() or pal.colors[3]; c.drawRect(x0 - 5f * size, y - 4f * size, x0 + tw + 5f * size, y + 11f * size, p); p.color = 0xFF000000.toInt() or pal.colors[0]
      PixelFont.draw(t, 0, 0, 1) { x, fy -> c.drawRect(x0 + x * size * 1f, y + fy * size * 1f, x0 + (x + 1f) * size, y + (fy + 1f) * size, p) } }
    words("HANDHELD STUDIO", 150, 8); words("PHOTOS OFF YOUR CARTRIDGE", 330, 4); keep("banner", o) }
  /** Google Play's screenshots, 1079 x 2152 (at most twice as high as wide), and four of them side by side for the README. The plain look (owner: no retro looks in stores and on GitHub); only made-up photos. */
  fun storeShots() { val all = linkedMapOf<String, Bitmap>(); fun shot(n: String) { val f = front(); File(out, "store-$n.png").outputStream().use { f.compress(Bitmap.CompressFormat.PNG, 100, it) }; got += n to f; all[n] = f }
    fun wait(n: Int = 20) { repeat(n) { Thread.sleep(40); step(300) }; vm.message = null; step(500) }
    org.robolectric.RuntimeEnvironment.setQualifiers("w411dp-h820dp-420dpi"); many(12, "gbMode" to false, "intro" to "OFF"); vm.message = null; step(900); shot("1-cartridge")
    r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(900); vm.addToLibrary(photos.filter { !it.empty }.take(9)); wait()
    val v = cuts(); val sizes = v.map { Triple(it.pixels, it.width, it.height) }; val joins = sizes.zipWithNext { a, b -> Merge.bestJoin(a, b, false) }
    val (ppx, pw, ph) = Merge.panorama(sizes, false, joins); val now = System.currentTimeMillis()
    Library.addMerged(act, ppx, pw, ph, "Panorama", v, now = now + 9000); Library.addColor(act, shots(), now = now + 9500)
    setter("setLibrary").invoke(vm, Library.load(act)); wait(); shot("2-library")
    vm.merging = v; step(600); hit("Panorama"); Thread.sleep(1200); step(900); shot("3-panorama"); vm.merging = null; step(600)
    r.runOnUiThread { vm.wantPage = Page.ALBUM }; step(900); r.onAllNodes(hasContentDescription("01", substring = true) and hasClickAction()).onFirst().performClick(); wait(6); shot("4-photo"); back(); wait(3)
    r.runOnUiThread { vm.wantPage = Page.SETTINGS }; wait(4); shot("5-settings")
    val h = 900; val gap = 36; val row = listOf("1-cartridge", "2-library", "4-photo", "3-panorama").map { val b = all.getValue(it); Bitmap.createScaledBitmap(b, b.width * h / b.height, h, true) }
    val o = Bitmap.createBitmap(row.sumOf { it.width } + gap * (row.size + 1), h + 2 * gap, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(o); c.drawColor(0xFFDDE3E8.toInt()); var x = gap.toFloat()
    for (b in row) { val p = Paint(3).apply { shader = android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply { setLocalMatrix(android.graphics.Matrix().apply { setTranslate(x, gap.toFloat()) }) } }; c.drawRoundRect(x, gap.toFloat(), x + b.width, gap + h.toFloat(), 28f, 28f, p); x += b.width + gap }
    File(out, "store-readme.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) }; board("storeShots", 3, 6) }
  /** The README's second picture: drawing, the song editor and the Songs page, plain look, made-up things only. */
  fun readmeMore() { org.robolectric.RuntimeEnvironment.setQualifiers("w411dp-h820dp-420dpi")
    drawAll("readmeDraw", null); songEditor("readmeSong", null)
    val all = got.toMap(); println("README shots ${all.keys}")
    val h = 900; val gap = 36; val row = listOf("plain stamp", "plain more", "plain kept").mapNotNull { all[it] }.map { b -> Bitmap.createScaledBitmap(b, b.width * h / b.height, h, true) }
    val o = Bitmap.createBitmap(row.sumOf { it.width } + gap * (row.size + 1), h + 2 * gap, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(o); c.drawColor(0xFFDDE3E8.toInt()); var x = gap.toFloat()
    for (b in row) { val p = Paint(3).apply { shader = android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply { setLocalMatrix(android.graphics.Matrix().apply { setTranslate(x, gap.toFloat()) }) } }
      c.drawRoundRect(x, gap.toFloat(), x + b.width, gap.toFloat() + h, 28f, 28f, p); x += b.width + gap }
    File(out, "readme-more.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** A colour picture coming apart into its shots, and an animation into its photos. */
  fun splitColor() { libPage(2); val c = shots(); vm.keepColor(c); step(4000); vm.splitColor(vm.library.first { it.color != null }.id); sheet("splitColor", 24, 70) }
  fun splitAnim() { libPage(2); vm.keepAnimation(photos.drop(3).take(3), 250); step(6000); vm.splitParts(vm.library.first { it.parts != null }.id); sheet("splitAnim", 24, 70) }
  fun shots(): ColorCombine.Layers = ColorCombine.Layers(128, 112, listOf(shot(0, 0), shot(0, 1), shot(0, 2), null))
  /** Erasing everything with the wipe. */
  fun wipe() { start(); vm.pickEraseLook(EraseLook.WIPE); step(100)
    val f = vm.javaClass.getDeclaredField("wiping\$delegate"); f.isAccessible = true
    @Suppress("UNCHECKED_CAST") (f.get(vm) as androidx.compose.runtime.MutableState<Wiping?>).value = Wiping(photos.map { it.index }.toSet()); sheet("wipe", 16, 70) }
  /** Every cable, glass and kind of TV, a corner of a grey and a colour photo. */
  fun crts() { start(); val c = shots(); val tv = LcdSpec(true, crt = true)
    val looks = listOf(tv, tv.copy(cable = Cable.COMPONENT), tv.copy(cable = Cable.S_VIDEO), tv.copy(cable = Cable.COMPOSITE), tv.copy(cable = Cable.COMPOSITE, pal = true), tv.copy(mask = Mask.SLOTS), tv.copy(mask = Mask.DOTS))
    val o = Bitmap.createBitmap(looks.size * 390, 2 * 390, Bitmap.Config.ARGB_8888); val cv = android.graphics.Canvas(o)
    looks.forEachIndexed { i, l -> listOf(photos[0], CameraSave.Photo(0, -1, 128, 112, c.grey(), false, false, color = c)).forEachIndexed { j, p ->
      val b = PhotoRenderer.export(p, Palettes.builtIn.first(), 6, FrameMode.NONE, null, null, lcd = l); cv.drawBitmap(b, android.graphics.Rect(120, 120, 500, 500), android.graphics.Rect(i * 390, j * 390, i * 390 + 380, j * 390 + 380), null) } }
    File(out, "crts.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** Hold a photo, slide down over the others, wait at the edge (it scrolls along), and slide back a bit. */
  fun dragPick() { many(30); fun tile(i: Int) = r.onAllNodes(hasContentDescription(photos[i].title) and hasClickAction()).onFirst().fetchSemanticsNode().boundsInRoot.center
    val from = tile(0); val to = androidx.compose.ui.geometry.Offset(from.x, act.resources.displayMetrics.heightPixels * 0.6f)
    r.onRoot().performTouchInput { down(from) }; step(800); snap("held")
    r.onRoot().performTouchInput { for (k in 1..6) moveTo(from + (to - from) * (k / 6f)) }; step(300); snap("slid")
    val low = androidx.compose.ui.geometry.Offset(tile(1).x, act.resources.displayMetrics.heightPixels * 0.8f); r.onRoot().performTouchInput { moveTo(low) }; step(900); snap("edge")
    r.onRoot().performTouchInput { moveTo(to) }; step(300); snap("back"); r.onRoot().performTouchInput { up() }; step(500); snap("let go"); board("dragPick", 3, 5) }
  private fun goes(look: Int, name: String) { start("deleteLook" to look); hit("Later"); vm.previewDelete(photos[4].index); step(16); sheet(name, 16, if (look == 1) 80 else 50, 8, 5) }
  private fun jumps(n: Int, name: String, look: Int = 2) { many(30, "bundleLook" to look); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(n), move = true) }; step(16); sheet(name, 24, if (n > 9) 90 else 75, 8, 5) }
  fun jumpFew() = jumps(4, "jumpFew")
  fun jumpMany() = jumps(14, "jumpMany")
  fun gulpFront() = jumps(9, "gulpFront", 1)
  /** Effects tapped at random moments, also while the menu is sliding, and the menu itself: it always comes to rest shut. */
  private fun fuzz(part: Int) { start(); hit("Later"); vm.openSettings("EFFECTS"); step(300); val log = StringBuilder(); vm.pickSendLook(SendLook.FULL)
    for (seed in part * 100 until part * 100 + 10) { val r2 = java.util.Random(seed.toLong()); val did = mutableListOf<String>()
      repeat(2 + r2.nextInt(4)) { val k = r2.nextInt(9); did += "$k"
        r.runOnUiThread { when (k) { 0 -> { vm.pickSendLook(SendLook.shown[r2.nextInt(SendLook.shown.size)]); vm.previewSend() }; 1 -> { vm.pickBundleLook(BundleLook.entries[r2.nextInt(3)]); vm.previewBundle() }; 2 -> vm.previewCart()
          3 -> vm.previewMove(); 4 -> { vm.pickHitLook(LibraryHit.entries[r2.nextInt(LibraryHit.entries.size)]); vm.previewLanding() }; 5 -> vm.previewCombine(); 6 -> vm.pickPageLook(PageLook.entries[r2.nextInt(PageLook.entries.size)]); 7 -> vm.togglePeekMenu(); else -> vm.previewSave() } }
        val w = listOf(30L, 120L, 400L, 900L, 1600L, 2600L)[r2.nextInt(6)]; did += "+$w"; step(w) }
      if (!vm.peekMenu) r.runOnUiThread { vm.togglePeekMenu() }
      step(9000); log.append("$seed ${if (vm.menuPeek || kotlin.math.abs(vm.pageShift) >= 1f) "STUCK" else "ok"} shift ${vm.pageShift} $did\n"); r.runOnUiThread { vm.menuPeek = false }; step(1500) }
    File(out, "fuzz$part.txt").writeText(log.toString()) }
  fun fuzz0() = fuzz(0)
  fun fuzz1() = fuzz(1)
  fun fuzz2() = fuzz(2)
  /** Scrolled down first, so there are photos where the envelope, box or truck comes: they get out of its way. */
  private fun under(name: String, look: Int, n: Int, truck: Boolean = false) { many(30, "bundleLook" to look); step(3500); drag(420f); step(900); val p = vm.save!!.photos.filter { !it.deleted }.sortedBy { it.index }.drop(6).take(n)
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(p, move = true, truck = truck) }; sheet(name, 24, 70, 8) }
  fun underGulp() = under("underGulp", 1, 9)
  fun underHop() = under("underHop", 2, 14)
  fun underTruck() = under("underTruck", 0, 18, truck = true)
  private fun underSave(style: Int, name: String) { many(30, "saveStyle" to style); step(3500); drag(420f); step(900); val p = vm.save!!.photos.filter { !it.deleted }.sortedBy { it.index }.drop(9).take(9)
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSave(SaveFx.Kind.PHOTO, p) }; sheet(name, 24, 80, 8) }
  fun underBook() = underSave(4, "underBook")
  fun underFolder() = underSave(0, "underFolder")
  /** Three filter shots of one picture among others: pointed out over the grid; tapping opens Combine. */
  fun colorSet() { start(); hit("Later"); val b = save(6)
    // Three filter shots of one scene, then three quite different ones.
    for (n in 3 until 6) GbPicture.slotPicture(ByteArray(128 * 112) { i -> val x = i % 128; val y = i / 128; (((x * (n - 1) + y * (n % 3 + 1)) / 24 + (hypot(x - 30f * (n - 2), y - 50f) / (6 * n)).toInt()) % 4).toByte() }).copyInto(b, 0x2000 + n * 0x1000)
    val f = File(RuntimeEnvironment.getApplication().cacheDir, "set.sav"); f.writeBytes(b); vm.openSaveFile(Uri.fromFile(f)); step(2500); snap("found"); hit("Color set 01–03", last = false); step(1500); snap("open"); board("colorSet", 1, 2) }
  /** Nothing says Super Game Boy until there's a border. */
  fun superHidden() { start(); hit("Later"); hit(photos[0].title, last = false); step(900); snap("viewer"); back(); toPage("Settings"); hit("Look"); step(600); snap("look"); board("superHidden", 1, 2) }
  fun superShown() { withBorders(); hit(photos[0].title, last = false); step(900); hit("Palette"); step(500); snap("viewer"); back(); toPage("Settings"); hit("Look"); step(600); snap("look"); board("superShown", 1, 2) }
  /** Only the Combining colors styles, one tapped while another is at any point. */
  fun fuzzCombine() { start(); hit("Later"); vm.openSettings("EFFECTS"); step(300); val log = StringBuilder()
    for (look in CombineLook.entries) for (wait in listOf(1200L, 1700L, 2100L, 2400L, 2700L, 3000L, 3300L)) { r.runOnUiThread { vm.pickCombineLook(CombineLook.entries[0]); vm.previewCombine() }; step(wait)
      r.runOnUiThread { vm.pickCombineLook(look); vm.previewCombine() }; step(7000)
      log.append("$look after $wait ${if (vm.menuPeek || kotlin.math.abs(vm.pageShift) >= 1f) "STUCK" else "ok"} shift ${vm.pageShift}\n"); r.runOnUiThread { vm.menuPeek = false }; step(1500) }
    File(out, "fuzzCombine.txt").writeText(log.toString()) }
  /** Two menu items tapped right after each other. */
  fun twoTaps() { start("pageLook" to 0); hit("Later"); hit("MENU", last = false); step(900)
    fun tap(t: String) = r.onAllNodes(hasText(t, ignoreCase = true) and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    tap("Camera"); step(60); tap("Settings"); step(3000); File(out, "twoTaps.txt").writeText("shift ${vm.pageShift}") }
  fun delShred() = goes(1, "delShred")
  fun delFall() = goes(2, "delFall")
  fun develop() { start("reviveLook" to 1); hit("Later"); vm.previewRevive(photos[4].index); step(16); sheet("develop", 12, 80, 6, 5) }
  fun wipeScroll() { many(30, "eraseLook" to 1); val all = (0 until 30).toSet(); vm.previewErase(*all.toIntArray()); step(250); drag(500f); sheet("wipeScroll", 24, 40, 8, 5) }
  /** Scrolled back up halfway: what had been rubbed out stays so, and the bar goes along. */
  fun wipeBack() { many(30, "eraseLook" to 1); step(3000); drag(500f); step(900); vm.previewErase(*(0 until 30).toList().toIntArray()); step(380); drag(-300f); sheet("wipeBack", 24, 40, 8, 5) }
  fun framesTab() { withBorders(); vm.framesCame(fakeRom()); step(5000); hit("MENU"); step(900); snap("menu"); hit("Frames"); step(1200); snap("page"); hit("MADE UP GAME 2"); step(500); snap("picked"); r.onAllNodes(hasContentDescription("Edit", substring = true) and hasClickAction()).onFirst().performClick(); step(400); snap("edit"); hit("None"); step(300); r.onAllNodes(androidx.compose.ui.test.hasScrollToKeyAction()).onLast().performScrollToKey("7"); step(300); hit("My frame"); step(500); snap("mine"); r.onAllNodes(androidx.compose.ui.test.hasScrollToKeyAction()).onLast().performScrollToKey("5"); step(300); hit("MADE UP GAME", long = true); step(300); snap("held"); hit("Delete"); step(700); snap("deleted"); hit("Undo"); step(500); snap("undone"); board("framesTab", 2, 5) }
  fun framesTabPlain() { withBorders("gbMode" to false); vm.framesCame(fakeRom()); step(1500); toPage("Frames"); step(900); snap("page"); hit("Camera 1"); step(500); snap("picked"); board("framesTabPlain", 2, 2) }
  /** Asked for: on to the Frames page, where they land. */
  fun framesAsked() { start(); hit("Later"); vm.framesCame(fakeRom(), asked = true); step(60); sheet("framesAsked", 36, 110, 9) }
  fun themes() { for (i in listOf("GBC", "GBA", "SGB")) { start("theme" to i, "introOn" to false); step(400); snap("$i page"); hit("MENU"); step(900); snap("$i menu"); back(); step(700); hit(photos[0].title, last = false, long = true); step(400); snap("$i picked"); back() }; board("themes", 3, 5) }
  /** Game colours come back with their border; a border without them shows the palette from before. */
  fun gamePals() { withBorders("palette" to 0); val g = vm.palettes.indexOfFirst { it.name == "Game 1" }; vm.selectPalette(g); val l = arrayListOf(vm.palette.name); vm.pickAround(6L); l += vm.palette.name; vm.pickAround(0L); l += vm.palette.name; vm.pickAround(5L); l += vm.palette.name; File(out, "gamePals.txt").writeText(l.joinToString())
    hit(photos[0].title, last = false); step(600); hit("Border"); step(700); snap("strip"); hit("MADE UP GAME 2"); step(600); snap("without"); val c = shots(); board("gamePals", 2, 2) }
  fun tvChips() { start("lcd" to "true,1,false,true,true,true,3,0,false"); hit("Later"); hit(photos[0].title, last = false); step(900); snap("viewer"); hit("Slots"); step(300); snap("glass"); board("tvChips", 2, 2) }
  fun crt() { start(); val c = shots()
    val pics = listOf(PhotoRenderer.export(photos[0], vm.palette, 6, FrameMode.NONE, null, null, lcd = LcdSpec(true, crt = true)),
      PhotoRenderer.export(CameraSave.Photo(0, -1, 128, 112, c.grey(), false, false, color = c), vm.palette, 6, FrameMode.NONE, null, null, lcd = LcdSpec(true, crt = true)))
    val o = Bitmap.createBitmap(pics[0].width * 2 + 12, pics[0].height, Bitmap.Config.ARGB_8888); val cv = android.graphics.Canvas(o); cv.drawBitmap(pics[0], 0f, 0f, null); cv.drawBitmap(pics[1], pics[0].width + 12f, 0f, null)
    File(out, "crt.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  fun effects() { start(); r.onAllNodes(hasText("MENU") and hasClickAction()).onFirst().performClick(); step(900); r.onAllNodes(hasText("SETTINGS", ignoreCase = true) and hasClickAction()).onLast().performClick(); step(900)
    r.onAllNodes(hasText("Effects", ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(700)
    r.onAllNodes(hasText("Wipe", ignoreCase = true) and hasClickAction()).onFirst().performClick(); sheet("effects", 16, 110) }
  /** The photo viewer, scrolled down to its controls, and the border editor. */
  fun viewer() { libPage(1);
    r.onAllNodes(hasClickAction() and hasContentDescription(vm.libraryPhotos[0].title)).onFirst().performClick(); Thread.sleep(400); step(900)
    hit("CRT"); repeat(8) { Thread.sleep(300); step(200) }; val t0 = System.nanoTime(); repeat(3) { CrtRenderer.renderPixels(IntArray(160 * 144) { it * 7919 }, 160, 144, 10) }; File(out, "time.txt").writeText("${(System.nanoTime() - t0) / 3000000} ms"); pop("viewer") }
  // ----- every page and pop-up, one picture each -----
  val got = mutableListOf<Pair<String, Bitmap>>(); val missed = mutableListOf<String>()
  /** What's in front: the newest open pop-up, else the page. */
  fun front(): Bitmap { val d = org.robolectric.shadows.ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }?.window?.decorView; return if (d == null || d.width == 0) frame()
    else Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888).also { b -> android.graphics.Canvas(b).let { it.drawColor(0xFF808080.toInt()); d.draw(it) } } }
  fun snap(name: String) { Thread.sleep(250); step(500); got += name to front() }
  fun hit(t: String, last: Boolean = true, long: Boolean = false) { try { val n = r.onAllNodes((hasText(tr(t), ignoreCase = true) or hasContentDescription(tr(t), ignoreCase = true)) and hasClickAction()).let { if (last) it.onLast() else it.onFirst() }
      n.performSemanticsAction(if (long) androidx.compose.ui.semantics.SemanticsActions.OnLongClick else androidx.compose.ui.semantics.SemanticsActions.OnClick); step(900) } catch (e: Throwable) { missed += t } }
  /** [hit] without the wait after it, to see what it starts. */
  fun now(t: String) { r.onAllNodes((hasText(tr(t), ignoreCase = true) or hasContentDescription(tr(t), ignoreCase = true)) and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) }
  fun back() { val d = org.robolectric.shadows.ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }; r.runOnUiThread { if (d is androidx.activity.ComponentDialog) d.onBackPressedDispatcher.onBackPressed() else act.onBackPressedDispatcher.onBackPressed() }; step(700) }
  fun board(name: String, k: Int, cols: Int) { val w = got.maxOf { it.second.width } / k; val hs = got.chunked(cols).map { row -> row.maxOf { it.second.height } / k + 30 }
    val o = Bitmap.createBitmap(cols * (w + 10), hs.sum(), Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(o); c.drawColor(0xFF606060.toInt()); val t = Paint().apply { color = -1; textSize = 20f }; var y = 0f
    got.chunked(cols).forEachIndexed { ri, row -> row.forEachIndexed { i, (n, b) -> c.drawText(n, i * (w + 10f) + 4, y + 21, t); c.drawBitmap(Bitmap.createScaledBitmap(b, b.width / k, b.height / k, true), i * (w + 10f), y + 28, null) }; y += hs[ri] }
    File(out, "$name$tag.png").outputStream().use { o.compress(Bitmap.CompressFormat.PNG, 100, it) }; if (missed.isNotEmpty()) File(out, "$name$tag-missed.txt").writeText(missed.joinToString()) }
  fun toPage(p: String) { if (vm.docked) { r.runOnUiThread { vm.wantPage = Page.entries.first { it.label.equals(p, true) } }; step(900) } else { hit("MENU", last = false); step(500); pick(p) } }
  /** Advance's fade to another page, light and dark: through the page's own paper. */
  fun advFade() { for (night in listOf("+notnight", "+night")) { org.robolectric.RuntimeEnvironment.setQualifiers(night); start("theme" to "GBA", "introOn" to false); step(400); hit("Later"); hit("MENU", last = false); step(900); got += "menu" to front()
      r.runOnUiThread { vm.wantPage = Page.LIBRARY }; peeks(night, 6, 80); step(700); got += "after" to front(); scen.close() }; board("advFade", 2, 8) }
  /** The main pages in another language, in [looks] ("plain" = no Retro mode). */
  private fun inWords(code: String, vararg looks: String) { for (l in looks) { start("language" to code, "gbMode" to (l != "plain"), "theme" to (if (l == "plain") "DMG" else l)); step(400); hit("Later"); got += "$l read" to front()
      r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(1000); got += "library" to front()
      r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); got += "settings" to front()
      for (p in listOf("LOOK", "EFFECTS", "CARTRIDGE", "ABOUT")) { r.runOnUiThread { vm.openSettings(p) }; step(900); got += p to front() }; scen.close() }; board("words-$code-${looks[0]}", 3, 7) }
  /** Tapping a border and a frame on the Frames page: the picked tile answers in every look. */
  private fun framePick(vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (l in looks) { withBorders("gbMode" to (l != null), "theme" to (l ?: IntroStyle.DMG).name); vm.pickAround(0L); r.runOnUiThread { vm.wantPage = Page.FRAMES }; step(2500); repeat(6) { Thread.sleep(60); step(60) }
      got += "${l?.name ?: "plain"} before" to front(); now("MADE UP GAME 2"); for (k in 1..5) { step(if (k == 5) 900 else 60); got += "$k" to front() }; println("PICK ${l?.name}: around ${vm.around} missed $missed"); scen.close() }
    board("framePick${looks[0]}", 4, 6) }
  fun framePickA() = framePick(IntroStyle.GBP, IntroStyle.DMG)
  fun framePickB() = framePick(null, IntroStyle.CTR)
  /** Stamps, text and pen on a colour photo, each in a palette of its own; kept, read again, changed in Colors, put on a cartridge. */
  private fun drawColor(vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (l in looks) { val n = l?.name ?: "plain"; start("gbMode" to (l != null), "theme" to (l ?: IntroStyle.DMG).name); hit("Later"); Library.load(app).forEach { Library.remove(app, it.id) }; Library.addColor(app, shots()); setter("setLibrary").invoke(vm, Library.load(app))
      r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(1200); r.onAllNodes(hasClickAction() and hasContentDescription(vm.libraryPhotos[0].title)).onFirst().performClick(); Thread.sleep(300); step(900); hit("Draw"); step(300)
      val pals = vm.paletteOrder.map { vm.palettes[it] }; fun ink(k: Int) { r.onAllNodes(hasText(pals[k].short) and hasClickAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); step(200) }
      fun at(x: Float, y: Float) { r.onAllNodes(hasContentDescription(tr("Drawing"))).onFirst().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * x, height * y)); up() }; step(200) }
      ink(1); r.onAllNodes(hasContentDescription(tr("Drawing"))).onFirst().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.1f, height * 0.9f)); moveTo(androidx.compose.ui.geometry.Offset(width * 0.9f, height * 0.8f)); up() }; step(200)
      hit("Stamp"); hit("×3"); ink(2); at(0.25f, 0.3f); ink(3); at(0.7f, 0.3f); got += "$n stamps" to front()
      hit("Text"); hit("×2"); r.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onFirst().performTextInput("HI"); step(200); ink(4); at(0.5f, 0.6f); got += "text" to front()
      hit("Keep in library"); repeat(20) { Thread.sleep(50); step(150) }; val d = Library.load(app).first { it.from == "Drawing" }; val o = d.color!!.over!!
      val used = o.toSet() - 0; println("COLOR $n: pens ${(1..4).map { k -> (0..3).count { pals[k].argb(it) in used } }} photo kept ${d.color!!.layers.zip(shots().layers).all { (a, b) -> a.contentEquals(b) }} on cartridge ${vm.forCartridge(listOf(d.photo(0))).size} missed $missed")
      vm.message = null; got += "library" to front(); r.runOnUiThread { vm.keepColor(ColorCombine.Layers(128, 112, d.color!!.layers, floatArrayOf(1f, 0.5f, 1f, 1f), over = o), d.id) }; repeat(10) { Thread.sleep(50); step(150) }
      println("COLOR $n edited: ${Library.load(app).first { it.id == d.id }.let { it.from + " " + it.color!!.over.contentEquals(o) }}")
      vm.message = null; step(400); r.onAllNodes(hasClickAction() and hasContentDescription(vm.libraryPhotos.first { it.title.startsWith("Drawing") }.title)).onFirst().performClick(); Thread.sleep(300); step(900); got += "viewer" to front(); missed.clear(); scen.close() }
    board("drawColor${looks[0]}", 3, 4) }
  /** Which music plays where, in the looks with music of their own and one without: Draw's Music menu, and quiet while a song is made. Needs the owner's Mario Paint file. */
  fun musicOver() { val app = RuntimeEnvironment.getApplication(); val g = System.getenv("MARIO_PAINT_SFC")?.let { File(it).readBytes() }; if (g == null) { println("MUSIC FAIL no game file"); return }
    for (l in listOf(IntroStyle.GBP, IntroStyle.CTR, IntroStyle.DMG)) for (game in listOf(true, false)) { app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      if (game) { CartFont.store(app, MarioPaint.sheets(g)!!, MarioPaint.FILE); File(app.filesDir, PaintTunes.FILE).writeBytes(PaintTunes.read(g)!!) }
      start("nosave" to true, "gbMode" to true, "gbSounds" to true, "intro" to l.name, "theme" to l.name); hit("Later"); CartService.onScreen = true; android.os.SystemClock.sleep(31_000)
      val m = CamViewModel.Music; val own = when (l) { IntroStyle.GBP -> m.PLAYER; IntroStyle.CTR -> m.CTR; else -> m.NONE }
      fun wait(k: Int = 8) = repeat(k) { Thread.sleep(40); step(60) }
      fun check(what: String, want: Int) { wait(); val got = vm.musicNow(); if (got != want) println("MUSIC FAIL $l game $game $what: $got, not $want") }
      check("home", own); r.runOnUiThread { vm.drawing = Draw.Job(128, 112, ByteArray(128 * 112), "Draw", "Keep") { _, _ -> } }; check("draw", if (game) m.PAINT else own)
      if (l != IntroStyle.DMG || game) { hit(if (game) "Music: 1" else "Music: Theme"); snap("$l $game"); hit("Off"); check("off", m.NONE) }
      if (l != IntroStyle.DMG) { hit("Music: Off"); hit("Theme music"); check("theme", own) }
      if (game) { hit(if (l != IntroStyle.DMG) "Music: Theme" else "Music: Off"); hit("Tune 2"); check("tune 2", m.PAINT + 1) }
      r.runOnUiThread { vm.drawing = null }; check("home again", own)
      r.runOnUiThread { vm.editSong() }; android.os.SystemClock.sleep(31_000); wait(); android.os.SystemClock.sleep(20_000); check("making a song", m.NONE); r.runOnUiThread { vm.closeEdit(false) }; wait(); android.os.SystemClock.sleep(31_000); check("after it", own)
      println("MUSIC $l game $game done, no words for $missed"); missed.clear(); scen.close() }
    board("musicOver", 2, 5) }
  /** An empty sheet from the Library in each size, drawn on and kept where it belongs; and the kept songs there from the start, those of the open save too. */
  private fun drawNew(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    fun check(what: String, ok: Boolean) { if (!ok) println("DRAW FAIL $what") }
    fun until(k: Int = 200, ok: () -> Boolean) { var i = 0; while (!ok() && i++ < k) { Thread.sleep(25); step(40) } }
    fun one(slot: String, seed: Int) = LsdjSave.SongFile(slot, 1, LsdjRescue.blank(9).also { it[seed] = 7 })
    for (l in looks) { val n = l?.name ?: "plain"; app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      val kept = one("KEPT", 5); File(app.filesDir, "songs").mkdirs(); File(app.filesDir, "songs/KEPT.${kept.fileName.substringAfterLast('.')}").writeBytes(kept.bytes())
      start("nosave" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later"); missed.clear()
      until { vm.videoSongs.isNotEmpty() }; check("$n kept song at the start ${vm.videoSongs.map { it.name }}", vm.videoSongs.any { it.name.startsWith("KEPT") })
      r.runOnUiThread { vm.lsdj = LsdjSave.empty(LsdjRescue.blank(9)).with(one("INSAVE", 9))!!.first }; step(200); check("$n song in the save ${vm.videoSongs.map { it.name }}", vm.videoSongs.any { it.name.startsWith("INSAVE") })
      r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(1500); snap("$n library")
      for ((size, w, h) in listOf(Triple("Photo", 128, 112), Triple("Big", 160, 144))) { hit("New drawing"); step(900); check("$n two sizes", vm.drawing?.others?.size == 1); if (size != "Photo") hit(size); step(300)
        r.onNodeWithContentDescription(tr("Drawing")).performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(60f, 40f)); up() }; step(300); snap("$n $size"); val had = vm.library.size; hit("Keep in library"); until { vm.library.size > had && vm.drawing == null }
        check("$n $size kept ${vm.library.map { "${it.width}x${it.height}" }}", vm.library.any { it.width == w && it.height == h && !it.paint && it.pixels.any { p -> p.toInt() != 0 } }); step(1500) }
      r.runOnUiThread { vm.drawNew(true) }; step(500); check("$n no Mario Paint size", vm.drawing!!.w == 128); r.runOnUiThread { vm.drawing = null; vm.paintSheets = MarioPaint.sheets(MarioPaintTest.game(0x50000, 0x72400)); vm.drawNew(true) }; step(900); check("$n Mario Paint's first", vm.drawing!!.w == MarioPaint.W && vm.drawing!!.others.size == 2)
      r.onNodeWithContentDescription(tr("Drawing")).performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(60f, 40f)); up() }; step(300); snap("$n paint"); hit("Keep in library"); until { vm.library.any { it.paint } }; check("$n on its own tab", vm.library.any { it.paint } && vm.paintFound); step(900); snap("$n after")
      println("DRAW $n done, no words for $missed"); scen.close() }
    board(name, 2, 10) }
  fun drawNewA() = drawNew("drawNewA", null, IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)
  fun drawNewB() = drawNew("drawNewB", IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)
  /** An Analogue Pocket's card: its screenshots, camera saves (with and without a byte before them) and LSDj's, past thousands of other files; changed, the byte stays. */
  private fun pocketCard(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication()
    fun check(what: String, ok: Boolean) { if (!ok) println("CARD FAIL $what") }
    for (l in looks) { val n = l?.name ?: "plain"; app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      val card = File(app.cacheDir, "pocket").apply { deleteRecursively(); mkdirs() }; fun put(p: String, b: ByteArray) = File(card, p).apply { parentFile!!.mkdirs(); writeBytes(b) }
      fun png(c: Int) = java.io.ByteArrayOutputStream().also { o -> Bitmap.createBitmap(160, 144, Bitmap.Config.ARGB_8888).apply { eraseColor(c) }.compress(Bitmap.CompressFormat.PNG, 100, o) }.toByteArray()
      put("Memories/Screenshots/20261230_101500.png", png(0xFF3366CC.toInt())); put("Memories/Screenshots/20261230_101700.png", png(0xFFCC6633.toInt())); put("System/Library/Images/gb/1.png", png(-1))
      put("Memories/Save States/20261230_1.sav", byteArrayOf(7) + save(9)); put("Memories/Save States/20261230_1.sta", ByteArray(5000)); put("Memories/Save States/20261230_2.sav", save(4)); put("Saves/gb/common/game.sav", ByteArray(0x8000))
      val songs = LsdjSave.empty(LsdjRescue.blank(9)).with(LsdjSave.SongFile("POCKET", 1, LsdjRescue.blank(9).also { it[9] = 7 }))!!.first; val lsdj = put("Memories/Save States/20261230_3.sav", byteArrayOf(5) + songs.bytes)
      if (l == null) for (i in 0 until 8200) put("System/Library/Images/gba/$i.bin", ByteArray(0))
      start("nosave" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name); hit("Later"); missed.clear(); fun wait(k: Int = 25) = repeat(k) { Thread.sleep(40); step(100) }
      org.robolectric.Robolectric.setupContentProvider(TestCard::class.java, "card"); TestCard.root = card; r.runOnUiThread { vm.unlockSongs("LSDj"); vm.useStereoTree(android.provider.DocumentsContract.buildTreeDocumentUri("card", "card:")) }; wait(50)
      check("$n shots ${vm.cardStereo.map { it.name }}", vm.cardStereo.size == 2 && vm.cardStereo.all { it.flat }); check("$n cams ${vm.cardCams.map { it.first }}", vm.cardCams.map { it.first } == listOf("20261230_2", "20261230_1")); check("$n songs ${vm.cardSaves.map { it.path }}", vm.cardSaves.size == 1)
      vm.message = null; snap("$n card"); hit("Game Boy Camera · 2"); step(400); snap("$n which"); hit("20261230_1"); wait(60); check("$n camera ${vm.save?.photos?.count { !it.deleted }} ${vm.message}", vm.save?.photos?.count { !it.deleted && !it.empty } == 9); vm.message = null; snap("$n photos")
      r.runOnUiThread { vm.openCardSave(vm.cardSaves[0].uri) }; wait(); check("$n opened ${vm.message}", vm.lsdj?.songs?.map { it.name } == listOf("POCKET")); r.runOnUiThread { vm.renameSong(vm.lsdj!!.songs[0].slot, "CHANGED") }; wait()
      val now = lsdj.readBytes(); check("$n written back ${now.size} ${vm.message}", now.size == LsdjSave.SIZE + 1 && now[0].toInt() == 5 && LsdjSave(now.copyOfRange(1, now.size)).songs.map { it.name } == listOf("CHANGED"))
      r.runOnUiThread { vm.keepStereo(vm.cardStereo.toList()) }; wait(); check("$n kept ${vm.message}", vm.ownStereoFiles.count { it.flat } == 2)
      println("CARD $n done, no words for $missed"); scen.close() }
    board(name, 2, 9) }
  fun pocketCardA() = pocketCard("pocketCardA", null, IntroStyle.GBC, IntroStyle.GBP)
  fun pocketCardB() = pocketCard("pocketCardB", IntroStyle.SGB, IntroStyle.CTR)
  /** Draw as a whole: every tool on a grey photo, into colour with the picker, a piece cut out and kept as a stamp, wiped; on its side; music from the game file. */
  private fun drawAll(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    fun check(what: String, ok: Boolean) { if (!ok) println("DRAW FAIL $what") }; val game = System.getenv("MARIO_PAINT_SFC")?.let { File(it).readBytes() }
    for (l in looks) { val n = l?.name ?: "plain"; app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      game?.let { g -> CartFont.store(app, MarioPaint.sheets(g)!!, MarioPaint.FILE); File(app.filesDir, PaintTunes.FILE).writeBytes(PaintTunes.read(g)!!) }
      start("nosave" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later"); missed.clear(); repeat(10) { Thread.sleep(40); step(100) }
      fun pic() = r.onAllNodes(hasContentDescription(tr("Drawing"))).onFirst()
      fun go(vararg p: Pair<Float, Float>) { pic().performTouchInput { p.forEachIndexed { i, (x, y) -> androidx.compose.ui.geometry.Offset(width * x, height * y).let { if (i == 0) down(it) else moveTo(it) } }; up() }; step(250) }
      var px: ByteArray? = null; var on: IntArray? = null; val photo = CameraSave(save(11)).photos.first { !it.empty && !it.deleted }; val job = Draw.Job(128, 112, photo.pixels, "Draw", "Keep in library") { p, o -> px = p; on = o }
      r.runOnUiThread { vm.drawing = job }; step(900); snap("$n pen"); val box = pic().fetchSemanticsNode().boundsInRoot; println("DRAW $n picture ${box.width.toInt()} x ${box.height.toInt()}, ${"%.3f".format(box.width / box.height)}")
      go(0.1f to 0.1f, 0.4f to 0.12f); hit("5 px"); go(0.1f to 0.2f, 0.4f to 0.22f); hit("Spray"); hit("20 px"); go(0.7f to 0.15f, 0.8f to 0.2f); snap("$n spray"); hit("Rectangle"); hit("2 px"); go(0.1f to 0.35f, 0.3f to 0.6f); hit("Circle"); hit("Filled in"); go(0.4f to 0.35f, 0.6f to 0.6f); hit("Line"); go(0.7f to 0.35f, 0.9f to 0.6f); snap("$n shapes")
      val grey = job.sheet.now.over; check("$n drawn ${grey.count { it != 0 }}", grey.count { it == 4 } > 600 && !job.sheet.color); hit("Eraser"); go(0.05f to 0.45f, 0.95f to 0.45f); check("$n rubbed out", job.sheet.now.over.count { it != 0 } < grey.count { it != 0 }); snap("$n eraser")
      hit("Color…"); snap("$n picker"); r.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onLast().performTextReplacement("#E03090"); step(300); snap("$n typed"); hit("Use"); step(400); check("$n into color", job.sheet.color && vm.mixed.firstOrNull() == 0xFFE03090.toInt())
      hit("Pen"); go(0.1f to 0.75f, 0.5f to 0.7f); check("$n pink", job.sheet.now.over.any { it == 0xFFE03090.toInt() }); hit("Text"); r.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onFirst().performTextInput("HI"); step(200); hit("×2"); go(0.7f to 0.8f); snap("$n text")
      hit("Stamp"); hit("×3"); go(0.85f to 0.3f); snap("$n stamp"); hit("Fill"); hit("Dots"); go(0.02f to 0.98f); snap("$n fill")
      hit("Select"); hit("Cut out"); hit("Only what's drawn"); snap("$n select"); go(0.08f to 0.3f, 0.34f to 0.64f); check("$n piece", job.sheet.now.laid.size == 1 && job.sheet.now.laid[0].s.argb != null); go(0.2f to 0.45f, 0.5f to 0.75f); hit("Rotate"); snap("$n move"); hit("Keep as stamp"); check("$n kept stamp", vm.myStamps.size == 1); hit("Stamp"); hit("Yours"); snap("$n yours")
      hit("Pick"); go(0.3f to 0.72f); check("$n picked", vm.mixed.size >= 1); hit("Zoom"); snap("$n close"); r.onAllNodes(hasText(tr("Zoom"), substring = true) and hasClickAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); step(300); hit("Mirror"); snap("$n mirror")
      if (game != null) { hit("Music: 1"); snap("$n music"); hit("Tune 3"); check("$n tune", vm.paintTune == 3 && vm.paintMusic != null) }
      hit("Eraser"); now("Blinds"); step(330); got += "$n wiping" to front(); step(900); check("$n wiped", job.sheet.now.over.none { it != 0 }); hit("Undo", last = false); hit("Close"); snap("$n leaving"); hit("Back"); hit("Keep in library"); step(600); check("$n kept", vm.drawing == null && on?.any { it == 0xFFE03090.toInt() } == true && px!!.contentEquals(photo.pixels))
      // A border: shades only, in two sizes.
      run { r.runOnUiThread { vm.drawBorder() }; step(900); repeat(5) { Thread.sleep(60); step(100) }; hit("Border"); hit("Rectangle"); hit("5 px"); go(0.05f to 0.05f, 0.95f to 0.95f); hit("Line round photo"); snap("$n border"); hit("Close"); hit("Throw away"); check("$n thrown away", vm.drawing == null) }
      println("DRAW $n done, no words for $missed"); scen.close() }
    board(name, looks.size.coerceAtLeast(2), 20) }
  fun drawAllA() = drawAll("drawAllA", null, IntroStyle.DMG)
  fun drawAllB() = drawAll("drawAllB", IntroStyle.GBC, IntroStyle.GBA)
  fun drawAllC() = drawAll("drawAllC", IntroStyle.SGB, IntroStyle.GBP)
  fun drawAllD() = drawAll("drawAllD", IntroStyle.CTR)
  /** On a colour photo: two stamps on one spot and a pen stroke over them; Move: the top one tapped, tapped again for the one under it, that recoloured, dragged out from under, and undone. */
  fun recolor() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (l in listOf(null, IntroStyle.GBP, IntroStyle.DMG)) { val n = l?.name ?: "plain"; start("gbMode" to (l != null), "theme" to (l ?: IntroStyle.DMG).name); hit("Later"); missed.clear(); var kept: IntArray? = null; val zero = shots()
      r.runOnUiThread { vm.drawing = Draw.Job(128, 112, zero.grey(), "Draw", "Keep", color = zero) { _, o -> kept = o } }; step(900); val pals = vm.paletteOrder.map { vm.palettes[it] }
      fun ink(k: Int) { r.onAllNodes(hasText(pals[k].short) and hasClickAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); step(200) }
      fun go(vararg p: Pair<Float, Float>) { r.onAllNodes(hasContentDescription(tr("Drawing"))).onFirst().performTouchInput { p.forEachIndexed { i, (x, y) -> androidx.compose.ui.geometry.Offset(width * x, height * y).let { if (i == 0) down(it) else moveTo(it) } }; up() }; step(200) }
      hit("Stamp"); hit("×3"); ink(2); go(0.25f to 0.3f); ink(3); go(0.32f to 0.36f); hit("Pen"); ink(1); go(0.1f to 0.3f, 0.4f to 0.3f); got += "$n placed" to front()
      hit("Move"); go(0.28f to 0.36f); got += "tapped" to front(); go(0.28f to 0.36f); got += "again" to front(); ink(4); got += "recolored" to front(); go(0.28f to 0.36f, 0.4f to 0.5f, 0.7f to 0.75f); got += "moved" to front()
      hit("Undo"); got += "undo" to front(); hit("Undo"); got += "undo 2" to front(); hit("Redo"); hit("Redo"); hit("Keep"); val used = kept!!.toSet() - 0
      println("RECOLOR $n: of each palette's own colors ${(1..4).map { k -> (0..3).count { c -> pals[k].argb(c).let { it in used && (1..4).none { o -> o != k && it in (0..3).map(pals[o]::argb) } } } }} missed $missed"); missed.clear(); scen.close() }
    board("recolor", 3, 7) }
  /** Draw zoomed in and Move's Remove, on a grey photo, a border and a colour photo: dots land under the finger, a pinch right after a touch leaves nothing, a long stroke survives a stray finger; of three stamps the middle one goes and comes back. */
  private fun drawZoom(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    for (l in looks) { val n = l?.name ?: "plain"; start("nosave" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later"); missed.clear()
      fun pic() = r.onAllNodes(hasContentDescription(tr("Drawing"))).onFirst()
      fun go(vararg p: Pair<Float, Float>) { pic().performTouchInput { p.forEachIndexed { i, (x, y) -> androidx.compose.ui.geometry.Offset(width * x, height * y).let { if (i == 0) down(it) else moveTo(it) } }; up() }; step(200) }
      fun pinch(from: Float, to: Float, after: Long = 40, first: Float? = null) { pic().performTouchInput { fun o(x: Float) = androidx.compose.ui.geometry.Offset(width * x, height * 0.5f)
        down(0, o(0.5f - from)); if (first != null) { moveTo(0, o(first)); advanceEventTime(400); moveTo(0, o(first + 0.02f)) } else advanceEventTime(after); down(1, o(0.5f + from)); for (k in 1..5) { val d = from + (to - from) * k / 5; if (first == null) moveTo(0, o(0.5f - d)); moveTo(1, o(0.5f + d)) }; up(1); up(0) }; step(200) }
      fun zoomed() = r.onAllNodes(hasText(tr("Zoom"), substring = true) and hasClickAction()).fetchSemanticsNodes().first().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("")
      fun zoom() { r.onAllNodes(hasText(tr("Zoom"), substring = true) and hasClickAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); step(300) }
      for ((what, w, h) in listOf(Triple("grey", 128, 112), Triple("border", 256, 224), Triple("color", 128, 112))) { var px: ByteArray? = null; var on: IntArray? = null; val zero = shots(); val color = zero.takeIf { what == "color" }
        val hole = if (what == "border") android.graphics.Rect(48, 40, 208, 184) else null; val blank = color?.grey() ?: ByteArray(w * h)
        r.runOnUiThread { vm.drawing = Draw.Job(w, h, blank, "Draw", "Keep", hole, color = color) { p, o -> px = p; on = o } }; step(900)
        fun drawn(): Set<Pair<Int, Int>> = (if (on != null) on!!.indices.filter { on!![it] != 0 } else px!!.indices.filter { px!![it] != blank[it] }).map { it % w to it / w }.toSet()
        // A stray touch and then a pinch: nothing's drawn, nothing to undo.
        pinch(0.1f, 0.2f); val a = zoomed(); snap("$n $what pinch"); zoom(); val b = zoomed(); zoom(); val c = zoomed()
        val z = if (w > 128) 6f else 3f; val spots = listOf(0.02f to 0.02f, 0.97f to 0.1f, 0.1f to 0.95f, 0.98f to 0.98f, 0.3f to 0.12f); spots.forEach { go(it) }
        // Later than a pinch would start: the stroke stays.
        snap("$n $what dots"); hit("Keep"); step(600)
        val want = spots.map { (x, y) -> ((0.5f + (x - 0.5f) / z) * w).toInt() to ((0.5f + (y - 0.5f) / z) * h).toInt() }.filter { (x, y) -> hole == null || !hole.contains(x, y) }.toSet()
        println("ZOOM $n $what: $a, $b, $c; dots ${if (drawn() == want) "right" else "WRONG ${drawn()} not $want"}")
        // Stamps: three, the middle one goes and is undone, then all of them.
        px = null; on = null; r.runOnUiThread { vm.drawing = Draw.Job(w, h, blank, "Draw", "Keep", null, color = color) { p, o -> px = p; on = o } }; step(900)
        hit("Stamp"); hit("×2"); go(0.2f to 0.3f); go(0.3f to 0.4f); go(0.7f to 0.7f); hit("Move"); snap("$n $what move"); go(0.3f to 0.4f); zoom(); snap("$n $what picked"); hit("Remove"); snap("$n $what removed"); hit("Undo", last = false); snap("$n $what undone"); hit("Redo", last = false); zoom()
        go(0.2f to 0.3f); hit("Remove"); go(0.7f to 0.7f); hit("Remove"); snap("$n $what none left"); hit("Pen"); pinch(0.2f, 0.3f, first = 0.45f); val e = zoomed(); hit("Keep"); step(600); println("ZOOM $n $what: after a long stroke $e, dots ${drawn().size} in rows ${drawn().map { it.second }.distinct()}") }
      println("ZOOM $n no words for $missed"); scen.close() }
    board(name, 3, 21) }
  fun drawZoomA() = drawZoom("drawZoomA", null, IntroStyle.DMG)
  fun drawZoomB() = drawZoom("drawZoomB", IntroStyle.GBC, IntroStyle.GBA)
  fun drawZoomC() = drawZoom("drawZoomC", IntroStyle.SGB)
  fun drawZoomD() = drawZoom("drawZoomD", IntroStyle.CTR)
  fun drawZoomE() = drawZoom("drawZoomE", IntroStyle.GBP)
  fun drawColorA() = drawColor(null, IntroStyle.DMG, IntroStyle.SGB)
  fun drawColorB() = drawColor(IntroStyle.GBP, IntroStyle.CTR, IntroStyle.GBA)
  /** Kits: Play on a sample in every theme, with the menu music on: nothing of the app's own may be heard over it. */
  fun kitsQuiet() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).putBoolean("songsUnlocked", true).commit()
    for (l in listOf("plain") + IntroStyle.entries.filter { it != IntroStyle.OFF }.map { it.name }) { start("gbMode" to (l != "plain"), "theme" to (if (l == "plain") "DMG" else l), "gbSounds" to true, "menuMusic" to true); hit("Later"); missed.clear(); r.runOnUiThread { vm.wantPage = Page.SONGS }; step(900)
      org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(40)); val before = vm.musicWanted; r.runOnUiThread { vm.kits = listOf(LsdjKits.Kit(0, "DRUMS", listOf(LsdjKits.Sample("KCK", ByteArray(4000) { (it / 20 % 2 * 15).toByte() })))); vm.kitOpen = 0 }; step(300); val t0 = System.nanoTime(); while (vm.musicWanted && System.nanoTime() - t0 < 20_000_000_000) Thread.sleep(50); val took = (System.nanoTime() - t0) / 1000000  // the Player's music is made first, seconds here
      val asked = mutableListOf<Sfx>(); vm.heard = { asked += it }; hit("Play KCK"); println("QUIET $l: heard $asked, music $before -> ${vm.musicWanted} after $took ms, missed $missed"); vm.heard = null; missed.clear(); scen.close() } }
  /** Kits: recording a sample (a made-up microphone), said no to first. */
  fun kitsMic() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).putBoolean("songsUnlocked", true).commit()
    File(app.filesDir, "lsdj.gb").writeBytes(File(out, "../lsdj.gb").readBytes()); var at = 0; org.robolectric.shadows.ShadowAudioRecord.setSourceProvider { object : org.robolectric.shadows.ShadowAudioRecord.AudioRecordSource {
      override fun readInShortArray(a: ShortArray, off: Int, n: Int, block: Boolean): Int { Thread.sleep(100); for (i in 0 until n) { a[off + i] = if (at in 22050..44100) (kotlin.math.sin(at * 0.06) * 8000).toInt().toShort() else 0; at++ }; return n } } }
    for ((l, code) in listOf("plain" to "en", "DMG" to "nl", "CTR" to "es")) { Shadows.shadowOf(app).denyPermissions(android.Manifest.permission.RECORD_AUDIO)
      start("language" to code, "gbMode" to (l != "plain"), "theme" to (if (l == "plain") "DMG" else l)); hit("Later"); r.runOnUiThread { vm.wantPage = Page.SONGS }; step(900); hit("Make music"); hit("LSDj drum kits"); repeat(20) { Thread.sleep(50); step(50) }; r.runOnUiThread { vm.newKit() }; repeat(12) { Thread.sleep(50); step(50) }
      hit("Record"); step(500); got += "$l asked" to front(); println("MIC $l asked: ${vm.kitsSay} on ${vm.micOn}"); Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
      at = 0; hit("Record"); repeat(14) { Thread.sleep(90); step(20) }; got += "recording" to front(); println("MIC $l while: ${vm.kitsBusy}"); hit("Stop"); repeat(16) { Thread.sleep(60); step(60) }; got += "made" to front()
      println("MIC $l made: ${vm.kits!![vm.kitOpen!!].samples.map { it.name + " " + it.steps.size }} says ${vm.kitsSay} busy ${vm.kitsBusy}")
      hit("Record"); repeat(4) { Thread.sleep(90); step(20) }; back(); repeat(6) { Thread.sleep(60); step(60) }; println("MIC $l left: on ${vm.micOn} busy ${vm.kitsBusy} open ${vm.kitOpen} samples ${vm.kits!!.last { !it.empty }.samples.size}"); scen.close() }
    board("kitsMic", 3, 3) }
  /** A full time-lapse: opened, edited, in the slide show and saved without filling the memory. */
  fun lapseLong() { fun used(what: String) { System.gc(); val rt = Runtime.getRuntime(); println("LONG $what ${(rt.totalMemory() - rt.freeMemory()) / 1048576} MB at ${System.currentTimeMillis() % 1000000}") }
    val all = (0 until LAPSE_MAX).map { k -> CameraSave.Photo(99, -1, 128, 112, ByteArray(128 * 112) { i -> ((i % 128 * 3 + i / 128 * 2 + k * 5) / 40 + (i * 7 + i / 128) % 3 / 2 and 3).toByte() }, deleted = false, empty = false, label = "x") }
    Library.addAnimation(RuntimeEnvironment.getApplication(), all, LAPSE_MS, name = "Time-lapse"); used("start")
    start("gbMode" to true, "theme" to "DMG"); step(400); hit("Later")
    r.runOnUiThread { vm.wantPage = Page.LIBRARY }; repeat(12) { Thread.sleep(60); step(130) }; used("tile"); println("LONG items ${vm.library.map { it.from + " " + it.parts?.size }} load ${kotlin.system.measureTimeMillis { Library.decode(Library.encode(vm.library.first())) }} ms"); got += "library" to front(); r.onAllNodes(hasContentDescription("Time-lapse", substring = true) and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); step(300); repeat(12) { Thread.sleep(40); step(130) }; used("viewer"); got += "viewer" to front()
    repeat(4) { Thread.sleep(40); step(130) }; got += "later" to front(); hit("Edit"); repeat(6) { Thread.sleep(40); step(130) }; used("edit"); got += "edit" to front(); back(); step(600); r.runOnUiThread { vm.savePhoto(vm.libraryPhotos.first()) }; val t0 = System.currentTimeMillis(); while (vm.message == null && System.currentTimeMillis() - t0 < 20000) { Thread.sleep(30); step(60) }; println("LONG saved in ${System.currentTimeMillis() - t0} ms: ${vm.message}"); used("saved"); got += "saved" to front(); board("lapseLong", 3, 5) }
  /** Time-lapse on the Camera page: picked, running, ended (and in the library as one animation). */
  private fun lapseIn(vararg looks: Pair<String, String>) { for ((l, code) in looks) { start("language" to code, "gbMode" to (l != "plain"), "theme" to (if (l == "plain") "DMG" else l), "lapseEvery" to 0); step(400); hit("Later")
      val had = vm.library.size; r.runOnUiThread { vm.wantPage = Page.CAMERA }; step(1200); fun look(k: Int) = r.runOnUiThread { vm.liveFrame = ByteArray(128 * 112) { i -> ((i % 128 + k * 9) / 32 + i / 128 / 28 and 3).toByte() }; vm.liveRunning = true; vm.liveFps = 8f }
      look(0); step(700); r.runOnUiThread { vm.pickLapse(5) }; step(500); got += "$l picked" to front(); r.runOnUiThread { vm.snapLive() }
      for (k in 1..4) { look(k); android.os.SystemClock.sleep(5000); repeat(12) { Thread.sleep(12); step(16) } }; got += "running" to front(); val n = vm.lapseCount; r.runOnUiThread { vm.snapLive() }; step(900); got += "ended" to front()
      r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(1500); got += "library" to front(); val made = vm.library.first()
      println("LAPSE $l count=$n new=${vm.library.size - had} frames=${made.parts?.size} name=${made.from} differ=${made.parts?.map { it.pixels.toList() }?.distinct()?.size}"); scen.close() }; board("lapse-${looks[0].first}", 3, 4) }
  fun lapseA() = lapseIn("plain" to "en", "DMG" to "nl", "SGB" to "en"); fun lapseB() = lapseIn("GBA" to "es", "GBP" to "en", "CTR" to "nl")
  /** Save all with its way to gb-printer-web, and the plain names for themes and palettes. */
  private fun webIn(vararg looks: Pair<String, String>) { for ((l, code) in looks) { start("language" to code, "gbMode" to (l != "plain"), "theme" to (if (l == "plain") "DMG" else l)); step(400); hit("Later")
      r.runOnUiThread { vm.askSaveAll(vm.save!!.photos.filter { !it.deleted && !it.empty }.take(3)) }; step(900); got += "$l save" to front(); back(); step(600)
      r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200)
      for (p in listOf("LOOK", "SOUND", "PICTURES")) { r.runOnUiThread { vm.openSettings(p) }; step(900); got += p to front() }; scen.close() }; board("web-${looks[0].first}", 3, 4) }
  fun webA() = webIn("plain" to "en", "DMG" to "en", "SGB" to "nl"); fun webB() = webIn("GBA" to "es", "GBP" to "en", "CTR" to "nl")
  /** The windows, in another language: a photo, its merge, print and frame choices, the 3D and Songs pages. */
  private fun windowsIn(code: String, look: String) { start("language" to code, "gbMode" to (look != "plain"), "theme" to (if (look == "plain") "DMG" else look)); step(400); hit("Later")
    now("Photo 02"); step(1300); got += "photo" to front(); hit("Print"); step(500); got += "print" to front(); back(); step(400); back(); step(600)
    hit("Photo 01", long = true); hit("Photo 02"); got += "picked" to front(); hit("Merge…"); step(900); got += "merge" to front(); back(); step(500); back(); step(400)
    for (p in listOf(Page.FRAMES, Page.CAMERA, Page.SONGS, Page.STEREO)) { r.runOnUiThread { vm.wantPage = p }; step(1200); got += p.name to front() }
    r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1000); for (p in listOf("SOUND", "PICTURES", "PHOTOS", "SONGS", "STEREO")) { r.runOnUiThread { vm.openSettings(p) }; step(900); got += p to front() }; scen.close(); board("win-$code", 3, 6) }
  /** And: printing, drawing, editing, messages, the rest of Effects. */
  private fun moreIn(code: String, look: String) { start("language" to code, "gbMode" to true, "theme" to look); step(400); hit("Later")
    for (b in listOf("Print", "Draw")) { now("Photo 02"); step(1300); hit(b); step(600); got += b to front(); back(); step(500); back(); step(600) }
    for (m in listOf("Read 9 photos from the cartridge. Saved its 3 frames too.", "Couldn't reach GitHub. Try again later.")) { r.runOnUiThread { vm.message = m }; step(900); got += "message" to front(); step(5000) }
    scen.close(); board("more-$code", 3, 5) }
  fun moreEs() = moreIn("es", "SGB"); fun moreJa() = moreIn("ja", "GBP")
  /** Every number on a photo, close up: tiles on the cartridge, in the library and its bin, and the viewer's top. */
  private fun numbersIn(vararg looks: String) { fun cut(b: Bitmap, y: Float, h: Float) = Bitmap.createBitmap(b, 0, (b.height * y).toInt(), b.width, (b.height * h).toInt())
    for (l in looks) { start("gbMode" to (l != "plain"), "theme" to (if (l == "plain") "DMG" else l)); step(400); hit("Later"); got += l to cut(front(), 0.38f, 0.34f)
      now("Photo 02"); step(1300); got += "viewer" to cut(front(), 0f, 0.34f); back(); step(600)
      later { vm.keepShots(vm.save!!.photos.filter { !it.deleted }.take(5)) }; step(4500); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(1500)
      later { vm.removeFromLibrary(vm.libraryPhotos.take(2)) }; step(3500); hit("Show deleted photos"); step(900); got += "library" to cut(front(), 0.3f, 0.34f); scen.close() }; board("numbers-${looks[0]}", 1, 3) }
  fun numA() = numbersIn("plain", "DMG", "GBA"); fun numB() = numbersIn("SGB", "GBP", "CTR")
  fun winEs() = windowsIn("es", "DMG"); fun winJa() = windowsIn("ja", "CTR")
  fun deA() = inWords("de", "plain", "DMG", "SGB"); fun deB() = inWords("de", "GBA", "GBP", "CTR"); fun frA() = inWords("fr", "plain", "GBC", "SGB"); fun frB() = inWords("fr", "GBA", "GBP", "CTR")
  fun ptA() = inWords("pt", "plain", "DMG", "SGB"); fun ptB() = inWords("pt", "GBA", "GBP", "CTR"); fun itA() = inWords("it", "plain", "GBC", "SGB"); fun itB() = inWords("it", "GBA", "GBP", "CTR")
  /** The first page in every language, in the look with the widest letters and the plain one. */
  fun firstPage() { for (l in listOf("plain", "DMG", "GBP")) for (c in Language.entries.map { it.code }.filter { it.isNotEmpty() }) { start("language" to c, "gbMode" to (l != "plain"), "theme" to (if (l == "plain") "DMG" else l)); step(400); hit("Later"); got += "$l $c" to front().let { Bitmap.createBitmap(it, 0, 0, it.width, it.height / 2) }; scen.close() }; board("firstPage", 3, 8) }
  fun winPt() = windowsIn("pt", "DMG"); fun morePt() = moreIn("pt", "SGB"); fun winIt() = windowsIn("it", "DMG"); fun moreIt() = moreIn("it", "SGB")
  fun winDe() = windowsIn("de", "DMG"); fun moreDe() = moreIn("de", "SGB"); fun winFr() = windowsIn("fr", "DMG"); fun moreFr() = moreIn("fr", "SGB")
  fun nlA() = inWords("nl", "plain", "DMG", "SGB"); fun nlB() = inWords("nl", "GBA", "GBP", "CTR"); fun winNl() = windowsIn("nl", "DMG"); fun moreNl() = moreIn("nl", "SGB")
  fun esA() = inWords("es", "plain", "DMG", "SGB"); fun esB() = inWords("es", "GBA", "GBP", "CTR")
  fun jaA() = inWords("ja", "plain", "DMG", "SGB"); fun jaB() = inWords("ja", "GBA", "GBP", "CTR")
  /** The menu's own item [p], not a button on the page with the same name: the menu is at the right edge. */
  fun pick(p: String) { try { val all = r.onAllNodes(hasText(tr(p), ignoreCase = true) and hasClickAction()); val n = all.fetchSemanticsNodes(); val k = n.indices.maxByOrNull { n[it].boundsInRoot.left } ?: error("none"); all[k].performClick(); step(700) } catch (e: Throwable) { missed += p } }
  /** The same app sounds in each console's voice (Game Boy, Advance, Player), as one WAV each. */
  fun eraSounds() { for (e in listOf(IntroStyle.DMG, IntroStyle.GBA, IntroStyle.GBP)) { val fx = SoundFx().also { it.era = e }
      val gap = ShortArray(22050 / 4); val pcm = listOf(Sfx.CLICK, Sfx.OPEN, Sfx.CLOSE, Sfx.POP, Sfx.SAVED, Sfx.SHUTTER, Sfx.DELETED, Sfx.PRINT, Sfx.HEAVENLY).flatMap { fx.synth(it).toList() + gap.toList() }
      val b = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
      b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(22050).putInt(44100).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
      pcm.forEach { b.putShort(it) }; File(out, "sounds_${e.label}.wav").writeBytes(b.array()) } }
  /** The Player look: which sound each tap and close asks for (dock balls, dock menu, buttons, windows, switches). */
  fun playerTaps() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("theme" to "GBP"); val got = mutableListOf<Sfx>(); vm.heard = { got += it }
    fun did(what: String, act: () -> Unit) { got.clear(); act(); step(900); println("TAPS $what: ${got.joinToString()}") }
    did("dock Library") { hit("Library", last = false) }
    did("dock Cartridge") { hit("Cartridge", last = false) }
    did("Menu open") { hit("Menu", last = false) }
    did("Menu shut") { hit("Menu", last = false) }
    did("photo open") { hit(photos[0].title, last = false) }
    did("photo back") { back() }
    did("dock Settings") { hit("Settings", last = false) }
    did("Look") { hit("Look", last = false) }
    did("switch") { try { r.onAllNodes(androidx.compose.ui.test.isToggleable())[0].performClick() } catch (e: Throwable) { println("TAPS no switch $e") } }
    did("back") { back() }
  }
  /** Play on the Songs page: the user's own LSDj (lsdj.gb next to the output folder, never in the repo) plays a real song (prj/). */
  fun songPlay() { val rom = File(out, "../lsdj.gb"); val files = File(out, "../prj").listFiles()?.sortedBy { it.name }; if (!rom.exists() || files.isNullOrEmpty()) { println("PLAY none"); return }
    val app = RuntimeEnvironment.getApplication()
    for (gb in listOf(true, false)) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); start("nosave" to true, "gbMode" to gb); hit("Later")
      var sav = LsdjSave.empty(LsdjSave.readFile(files[0].readBytes()).song)
      files.forEach { sav = sav.with(LsdjSave.readFile(it.readBytes()))!!.first }
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500)
      println("PLAY nodes=${r.onAllNodes(androidx.compose.ui.test.hasContentDescription("Play Not saved yet")).fetchSemanticsNodes().size} songs=${vm.lsdj?.songs?.size} rom=${vm.lsdjRomName}"); r.onAllNodes(androidx.compose.ui.test.hasContentDescription("Play Not saved yet")).onFirst().performClick(); step(300); if (vm.playingSong == null) { println("PLAY direct"); r.runOnUiThread { vm.playSong("working", vm.lsdj!!.working()) } }
      for (k in 1..4) { Thread.sleep(500); step(200); println("PLAY ${k * 0.5}s playing=${vm.playingSong} ${vm.playingName} ${vm.playedSecs} message=${vm.message}") }
      snap("playing $gb")
      r.runOnUiThread { vm.skipSong(1) }; Thread.sleep(600); step(300); println("PLAY next: ${vm.playingSong} ${vm.playingName}")
      r.runOnUiThread { vm.stopSong() }; step(400); println("PLAY stopped playing=${vm.playingSong}") }
    board("songPlay", 2, 4) }

  /** A song as audio: the window, then a WAV and an M4A made (needs lsdj.gb and prj/ next to the output folder). */
  fun songAudio() { val rom = File(out, "../lsdj.gb"); val files = File(out, "../prj").listFiles()?.sortedBy { it.name }; if (!rom.exists() || files.isNullOrEmpty()) { println("AUDIO none"); return }
    val app = RuntimeEnvironment.getApplication()
    for (gb in listOf(true, false)) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); start("nosave" to true, "gbMode" to gb); hit("Later")
      val sav = LsdjSave.empty(LsdjSave.readFile(files[0].readBytes()).song)
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500)
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription("Save to Not saved yet")).onLast().performClick(); step(800); hit("Audio file…"); snap("audio $gb")
      if (gb) for (wav in listOf(true, false)) { r.runOnUiThread { vm.songAudio(vm.lsdj!!.working(), wav, 20) }
        for (k in 1..40) { Thread.sleep(500); step(100); if (vm.audioProgress == null) break }
        println("AUDIO wav=$wav progress=${vm.audioProgress} message=${vm.message}") }
      back() }
    board("songAudio", 2, 4) }
  /** The export window on MIDI in six looks, then real songs as .mid files (lsdj.gb and prj/ next to the output folder). */
  fun songMidi() { val rom = File(out, "../lsdj.gb"); val files = File(out, "../prj").listFiles()?.sortedBy { it.name }; if (!rom.exists() || files.isNullOrEmpty()) { println("MIDI none"); return }
    val app = RuntimeEnvironment.getApplication(); val lang = listOf("en", "nl", "es", "ja", "nl", "en")
    for ((i, t) in listOf(null, IntroStyle.DMG, IntroStyle.GBC, IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR).withIndex()) { val n = t?.name ?: "plain"; rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true)
      app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
      start("nosave" to true, "gbMode" to (t != null), "intro" to (t?.name ?: "OFF"), "theme" to (t?.name ?: "DMG"), "language" to lang[i]); hit("Later")
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), LsdjSave.empty(LsdjSave.readFile(files[0].readBytes()).song).bytes) }; step(1500)
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription(tr("Not saved yet"), substring = true) and androidx.compose.ui.test.hasContentDescription(tr("Save to"), substring = true)).onLast().performClick(); step(800); hit("Audio file…"); hit("MIDI"); step(400); snap("midi $n")
      if (t == null) for (f in files) { val song = LsdjSave.readFile(f.readBytes()); val got = ArrayList<android.net.Uri>(); val t0 = System.nanoTime(); vm.message = null; r.runOnUiThread { vm.songAudio(song, false, 0, score = Score.MIDI) { got += it } }; var k = 0; while (got.isEmpty() && vm.message == null && k++ < 1500) { Thread.sleep(20); step(20) }
        println("\nMIDI ${f.name} tempo ${SongMidi.tempo(song.song)} in ${(System.nanoTime() - t0) / 1_000_000} ms ${vm.message} $got"); File(app.cacheDir, "share").listFiles()?.filter { it.extension == "mid" }?.forEach { it.copyTo(File(out, "../${f.nameWithoutExtension}.mid"), true) } }
      if (t == IntroStyle.DMG) { r.runOnUiThread { vm.songAudio(LsdjSave.readFile(files[0].readBytes()), false, 60, score = Score.MIDI) }; repeat(400) { if (vm.message == null) { Thread.sleep(20); step(20) } }; println("\nMIDI saved: ${vm.message}"); snap("saved") }
      back() }
    board("songMidi", 2, 4) }
  /** Record inside LSDj: it goes on until it's stopped (it plays by itself, no song of the page does), then the take's window over it. */
  fun lsdjRecord() { val rom = File(out, "../lsdj.gb"); if (!rom.exists()) { println("REC none"); return }
    val app = RuntimeEnvironment.getApplication()
    for (gb in listOf(true, false)) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); start("nosave" to true, "gbMode" to gb); hit("Later")
      r.runOnUiThread { vm.wantPage = Page.SONGS }; step(1500); r.runOnUiThread { vm.openLsdj() }; for (k in 1..200) { Thread.sleep(50); step(50); if (vm.lsdjMachine != null) break }; step(600)
      r.runOnUiThread { vm.toggleRecord() }; for (k in 1..20) { Thread.sleep(50); step(250) }
      println("PAINT rec $gb after 5 s: open=${vm.lsdjMachine != null} recording=${vm.recording} secs=${vm.recordedSecs}"); snap("rec $gb")
      if (vm.recording) r.runOnUiThread { vm.toggleRecord() }; step(600); println("PAINT rec $gb take=${vm.take?.seconds} open=${vm.lsdjMachine != null}"); snap("take $gb")
      if (gb) { r.runOnUiThread { vm.keepTake(true) }; for (k in 1..60) { Thread.sleep(200); step(100); if (vm.audioProgress == null && vm.take == null) break }; println("PAINT rec saved: ${vm.message} take=${vm.take != null}") } else r.runOnUiThread { vm.dropTake() }
      r.runOnUiThread { vm.closeLsdj(false) }; step(400); println("PAINT rec $gb closed: recording=${vm.recording} take=${vm.take != null}"); scen.close() }
    board("lsdjRecord", 2, 2) }
  /** LSDj's Controls and shortcut row in every look; then a take played back over it: LSDj waits, seeking and the end. */
  fun lsdjKeys() { val rom = File(out, "../lsdj.gb"); if (!rom.exists()) { println("REC none"); return }
    val app = RuntimeEnvironment.getApplication(); val looks = listOf(null, IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)
    fun open(vararg p: Pair<String, Any>) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); start("nosave" to true, *p); hit("Later")
      r.runOnUiThread { vm.wantPage = Page.SONGS }; step(1500); r.runOnUiThread { vm.openLsdj() }; for (k in 1..200) { Thread.sleep(50); step(50); if (vm.lsdjMachine != null) break }; step(600) }
    for (t in looks) { open("gbMode" to (t != null), "lsdjShortcuts" to true); if (t != null) { r.runOnUiThread { vm.pickTheme(t) }; step(1200); vm.message = null }
      if (t == IntroStyle.SGB) { hit("Screen and sound"); step(400); snap("tuning"); hit("Screen and sound"); step(300) }
      snap("as it is $t"); r.runOnUiThread { vm.toggleLsdjWhole() }; repeat(12) { Thread.sleep(60); step(100) }; snap("edge to edge $t"); r.runOnUiThread { vm.showLsdjShortcuts(false) }; repeat(6) { Thread.sleep(60); step(100) }; snap("whole, no row $t"); r.runOnUiThread { vm.showLsdjShortcuts(true); vm.toggleLsdjWhole() }; step(600)
      println("PAINT keys $t orientation ${r.runCatching { var o = 0; runOnUiThread { scen.onActivity { o = it.requestedOrientation } }; o }.getOrNull()}")
      hit("Select"); step(300); println("PAINT keys $t block=${vm.lsdjMachine?.block}"); snap("row $t"); hit("Controls"); step(600); snap("controls $t"); hit("Select/copy/paste"); step(300); if (t in listOf(null, IntroStyle.DMG, IntroStyle.CTR)) snap("copy $t")
      r.runOnUiThread { vm.closeLsdj(false) }; step(300); scen.close() }
    board("lsdjKeys", 2, 7) }
  /** The channels' waves under LSDj while a real song plays (lsdj.gb and prj/ next to the output folder): upright, with the shortcuts, edge to edge, and gone again. */
  private fun lsdjWaves(name: String, wide: Boolean, looks: List<IntroStyle?>) { val rom = File(out, "../lsdj.gb"); val f = File(out, "../prj").listFiles()?.minByOrNull { it.name }; if (!rom.exists() || f == null) { println("REC none"); return }
    val app = RuntimeEnvironment.getApplication(); if (wide) RuntimeEnvironment.setQualifiers("w860dp-h411dp-420dpi")
    for (t in looks) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
      start("nosave" to true, "gbMode" to (t != null), "theme" to (t ?: IntroStyle.DMG).name, "lsdjScope" to false, "lsdjWhole" to false, "lsdjShortcuts" to false); hit("Later")
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), LsdjSave.empty(LsdjSave.readFile(f.readBytes()).song).bytes) }; step(1500)
      r.runOnUiThread { vm.openLsdj() }; for (k in 1..200) { Thread.sleep(50); step(50); if (vm.lsdjMachine != null) break }; Thread.sleep(1200); step(300)
      val m = vm.lsdjMachine!!; r.runOnUiThread { m.press(Pad.START) }; Thread.sleep(100); r.runOnUiThread { m.press(0) }; hit("Screen and sound"); hit("Scope"); if (t == null || t == IntroStyle.DMG) snap("$t chips"); hit("Screen and sound")
      var there = 0; for (k in 1..60) { Thread.sleep(30); step(30); there = (0 until 4).count { m.scope.look(it, m.heard, FloatArray(SongScope.WIDE)) }; if (there == 4 && k > 20) break }; println("PAINT waves $t: $there of 4, heard ${m.heard}" + if (there < 4) " FAIL" else "")
      snap("$t waves"); r.runOnUiThread { vm.showLsdjShortcuts(true); vm.toggleLsdjWhole() }; repeat(10) { Thread.sleep(50); step(100) }; snap("$t all")
      r.runOnUiThread { vm.toggleLsdjScope() }; repeat(6) { Thread.sleep(50); step(100) }; if (m.scope.wants) println("PAINT waves $t FAIL still wanted")
      r.runOnUiThread { vm.closeLsdj(false) }; step(300); scen.close() }
    board(name, 2, 8) }
  /** LSDj by hand: a controller's button, a channel off, only one, going back, and a recording with each channel (lsdj.gb and prj/ next to the output folder). */
  private fun lsdjHands(name: String, wide: Boolean, looks: List<IntroStyle?>) { val rom = File(out, "../lsdj.gb"); val f = File(out, "../prj").listFiles()?.minByOrNull { it.name }; if (!rom.exists() || f == null) { println("REC none"); return }
    val app = RuntimeEnvironment.getApplication(); if (wide) RuntimeEnvironment.setQualifiers("w860dp-h411dp-420dpi")
    for (t in looks) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
      start("nosave" to true, "gbMode" to (t != null), "theme" to (t ?: IntroStyle.DMG).name, "lsdjScope" to true, "lsdjWhole" to false, "lsdjShortcuts" to false, "lsdjApart" to true); hit("Later")
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), LsdjSave.empty(LsdjSave.readFile(f.readBytes()).song).bytes) }; step(1500)
      r.runOnUiThread { vm.openLsdj() }; for (k in 1..200) { Thread.sleep(50); step(50); if (vm.lsdjMachine != null) break }; Thread.sleep(900); step(300)
      val m = vm.lsdjMachine!!; fun key(code: Int, down: Boolean) = r.runOnUiThread { org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.callback.dispatchKeyEvent(android.view.KeyEvent(if (down) android.view.KeyEvent.ACTION_DOWN else android.view.KeyEvent.ACTION_UP, code)) }
      // Down to the end like a finger would; what's asked for has to be in sight then.
      fun reach(s: String, down: Boolean = true) { val P = androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange; val list = r.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(P)).fetchSemanticsNodes().lastOrNull()
        r.runOnUiThread { list?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsActions.ScrollBy)?.action?.invoke(0f, if (down) 9000f else -9000f) }; step(700)
        val b = r.onAllNodes(hasText(s, ignoreCase = true)).fetchSemanticsNodes().lastOrNull()?.boundsInRoot; if (b == null || b.height < 8f) println("PAINT hands $t FAIL can't reach $s $b") }
      key(android.view.KeyEvent.KEYCODE_BUTTON_START, true); step(100); val held = m.shown; key(android.view.KeyEvent.KEYCODE_BUTTON_START, false); step(100); if (held != Pad.START || m.shown != 0) println("PAINT hands $t FAIL key $held ${m.shown}")
      hit("Record"); Thread.sleep(500); step(300); hit("Pulse 1"); step(300); val one = m.mute.muted; r.runOnUiThread { m.mute.solo(2, 4) }; step(100); val only = m.mute.muted; r.runOnUiThread { m.mute.solo(2, 4) }; val all = m.mute.muted; hit("Wave"); hit("Noise"); step(300); println("PAINT hands $t muted $one $only $all ${m.mute.muted}" + if (one != 1 || only != 11 || all != 0 || m.mute.muted != 12) " FAIL" else ""); Thread.sleep(300); step(200); snap("$t muted")
      hit("Controls"); step(500); snap("$t controls"); reach("B+Up/Down"); snap("$t controls end"); reach(tr("Controller buttons"), false); hit("Controller buttons"); step(500); hit("B"); step(300); snap("$t asks"); key(android.view.KeyEvent.KEYCODE_BUTTON_A, true); step(100); key(android.view.KeyEvent.KEYCODE_BUTTON_A, false); step(300)
      val got = vm.padMap.keys; snap("$t buttons"); println("PAINT hands $t map ${got[96]} ${got[97]}" + if (got[96] != Pad.B || got[97] != Pad.A) " FAIL" else ""); hit("Reset"); step(200); if (vm.padMap.text() != "") println("PAINT hands $t FAIL reset"); reach(tr("Right")); snap("$t buttons end"); hit("Close"); step(300); hit("Close"); step(300)
      r.runOnUiThread { vm.lsdjPast.see(vm.lsdjPast.moments[0].song.copyOf(LsdjSave.SIZE).also { it[9] = 77 }, android.os.SystemClock.elapsedRealtime() - 130_000); vm.lsdjPast.see(vm.lsdjPast.moments[0].song.copyOf(LsdjSave.SIZE).also { it[9] = 78 }, android.os.SystemClock.elapsedRealtime() - 31_000) }
      hit("Screen and sound"); step(400); snap("$t tune"); hit("Go back"); step(500); snap("$t back"); reach(tr("When you opened it")); hit("When you opened it"); step(500); val b = vm.lsdjMachine!!
      println("PAINT hands $t back: new ${b !== m} keeps mute ${b.mute.muted} moments ${vm.lsdjPast.moments.size}" + if (b === m || b.mute.muted != 12) " FAIL" else ""); hit("Stop recording"); step(800); snap("$t take"); println("PAINT hands $t parts ${vm.take?.parts?.map { it.first }}" + if (vm.take?.parts.isNullOrEmpty()) " FAIL" else "")
      hit("Delete"); step(300); r.runOnUiThread { vm.closeLsdj(false) }; step(300); scen.close() }
    board(name, 2, 8) }
  fun lsdjHandsA() = lsdjHands("lsdjHandsA", false, listOf(null, IntroStyle.DMG, IntroStyle.GBC))
  fun lsdjHandsB() = lsdjHands("lsdjHandsB", false, listOf(IntroStyle.GBA, IntroStyle.SGB))
  fun lsdjHandsC() = lsdjHands("lsdjHandsC", false, listOf(IntroStyle.GBP, IntroStyle.CTR))
  fun lsdjHandsD() = lsdjHands("lsdjHandsD", true, listOf(null, IntroStyle.CTR))
  fun lsdjWavesA() = lsdjWaves("lsdjWavesA", false, listOf(null, IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA))
  fun lsdjWavesB() = lsdjWaves("lsdjWavesB", false, listOf(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR))
  fun lsdjWavesC() = lsdjWaves("lsdjWavesC", true, listOf(null, IntroStyle.SGB, IntroStyle.CTR))
  fun takeBack() { val rom = File(out, "../lsdj.gb"); if (!rom.exists()) { println("REC none"); return }
    val app = RuntimeEnvironment.getApplication()
    for (gb in listOf(true, false)) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); start("nosave" to true, "gbMode" to gb); hit("Later")
      r.runOnUiThread { vm.wantPage = Page.SONGS }; step(1500); r.runOnUiThread { vm.openLsdj() }; for (k in 1..200) { Thread.sleep(50); step(50); if (vm.lsdjMachine != null) break }; step(600)
      r.runOnUiThread { vm.toggleRecord() }; for (k in 1..12) { Thread.sleep(50); step(100) }; r.runOnUiThread { vm.toggleRecord() }; step(500)
      val m = vm.lsdjMachine!!; fun runs(): Boolean { Thread.sleep(150); step(50); val f = m.frames; Thread.sleep(300); step(50); return m.frames != f }
      println("PAINT take $gb secs=${vm.take?.seconds} lsdj runs=${runs()}"); snap("take $gb")
      // The stand-in sound card plays a minute at once, so "playing" is held by hand to see LSDj wait.
      r.runOnUiThread { vm.takePlaying = true; vm.takeAt = 21.0 }; step(200); println("PAINT held lsdj runs=${runs()}"); snap("held $gb"); r.runOnUiThread { vm.takePlaying = false; vm.takeAt = 0.0 }; step(200); println("PAINT let go lsdj runs=${runs()}")
      r.runOnUiThread { vm.playTake(); vm.seekTake(1.0) }; step(100); println("PAINT playing=${vm.takePlaying} at=${vm.takeAt} lsdj runs=${runs()}"); snap("playing $gb")
      for (k in 1..200) { Thread.sleep(50); step(50); if (!vm.takePlaying) break }; println("PAINT end playing=${vm.takePlaying} at=${vm.takeAt} lsdj runs=${runs()}")
      r.runOnUiThread { vm.playTake(); vm.playTake() }; step(200); println("PAINT paused playing=${vm.takePlaying} lsdj runs=${runs()}")
      r.runOnUiThread { vm.playTake() }; step(100); r.runOnUiThread { vm.dropTake() }; step(300); println("PAINT dropped playing=${vm.takePlaying} take=${vm.take} lsdj runs=${runs()}")
      r.runOnUiThread { vm.closeLsdj(false) }; step(300); scen.close() }
    board("takeBack", 3, 2) }
  /** Record on the music bar: play, record across a skip, stop, the take's window, save it as WAV. */
  fun songRecord() { val rom = File(out, "../lsdj.gb"); val files = File(out, "../prj").listFiles()?.sortedBy { it.name }; if (!rom.exists() || files.isNullOrEmpty()) { println("REC none"); return }
    val app = RuntimeEnvironment.getApplication()
    for (gb in listOf(true, false)) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); start("nosave" to true, "gbMode" to gb); hit("Later")
      var sav = LsdjSave.empty(LsdjSave.readFile(files[0].readBytes()).song); files.forEach { sav = sav.with(LsdjSave.readFile(it.readBytes()))!!.first }
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500)
      r.runOnUiThread { val l = vm.lsdj!!; vm.playSong("slot:0", l.file(0), l.songs.map { "slot:${it.slot}" to l.file(it.slot) } + ("working" to l.working())) }; Thread.sleep(400); step(200)
      r.runOnUiThread { vm.toggleRecord() }; Thread.sleep(600); step(200); snap("rec $gb")
      r.runOnUiThread { vm.skipSong(1) }; Thread.sleep(600); step(200)
      r.runOnUiThread { vm.toggleRecord() }; step(600); println("REC $gb take=${vm.take?.seconds} secs=${vm.recordedSecs} playing=${vm.playingName}")
      snap("take $gb")
      if (gb) { r.runOnUiThread { vm.keepTake(true) }; for (k in 1..30) { Thread.sleep(300); step(100); if (vm.audioProgress == null && vm.take == null) break }; println("REC saved: ${vm.message} take=${vm.take}") } else r.runOnUiThread { vm.dropTake() }
      r.runOnUiThread { vm.stopSong() }; step(300); back() }
    board("songRecord", 2, 4) }
  /** The Player theme's menu music as a WAV (one whole loop, played twice so the seam can be heard). */
  fun menuMusic() { val t0 = System.nanoTime(); val p = MenuMusic.render(); println("MENU ${p.size / 2 / MenuMusic.RATE} s in ${(System.nanoTime() - t0) / 1_000_000} ms, peak ${p.maxOf { kotlin.math.abs(it.toInt()) }}")
    File(out, "menuMusic.wav").writeBytes(GbApu.wav(p + p, MenuMusic.RATE)) }
  /**
   * The 3DS theme's music as you'd hear it going round the app (ctrMusic.wav): Library, Camera, the camera on (the beat),
   * a colour shot building up, with cues (photos landing, a save, an unlock); the start builds up a part a bar, the 3D slide's drums, something being made, back to the menu. Peak and loudness per stop.
   */
  fun ctrMusic() { val t0 = System.nanoTime()
    val stops = listOf("library" to (CtrMusic.Tune.HOME to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.LEAD, CtrMusic.Part.ARP)), "camera" to (CtrMusic.Tune.CAMERA to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP)), "camera on" to (CtrMusic.Tune.CAMERA to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP, CtrMusic.Part.BEAT)),
      "color 1" to (CtrMusic.Tune.CAMERA to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP, CtrMusic.Part.BEAT, CtrMusic.Part.DRUMS)), "color 2" to (CtrMusic.Tune.CAMERA to CtrMusic.Part.entries.toSet()),
      "busy" to (CtrMusic.Tune.BUSY to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.LEAD, CtrMusic.Part.BEAT)), "settings" to (CtrMusic.Tune.CALM to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP, CtrMusic.Part.LEAD)))
    val m = CtrMusic.Mixer().apply { warm(*CtrMusic.Tune.entries.toTypedArray()) }; val all = ArrayList<Short>(); val chunk = ShortArray(CtrMusic.RATE / 10 * 2)
    for ((name, mix) in stops) { val from = all.size
      repeat(80) { k ->
        // Photos landing during "library", a save in "color 1", an unlock in "settings".
        if (name == "library" && k in 20..60 && k % 4 == 0) m.cue(CtrMusic.Cue.NOTE)
        if (name == "color 1" && k == 30) m.cue(CtrMusic.Cue.FILL)
        if (name == "camera on" && k % 20 == 10) m.cue(CtrMusic.Cue.SNAP)
        if (name == "busy" && k == 40) m.cue(CtrMusic.Cue.DROP)
        if (name == "settings" && k == 20) m.cue(CtrMusic.Cue.FANFARE)
        m.fill(chunk, mix.first, mix.second); chunk.forEach { all += it } }
      val part = all.subList(from, all.size); println("CTRM $name peak ${part.maxOf { kotlin.math.abs(it.toInt()) }} rms ${kotlin.math.sqrt(part.sumOf { it.toDouble() * it } / part.size).toInt()}") }
    println("CTRM ${all.size / 2 / CtrMusic.RATE} s made in ${(System.nanoTime() - t0) / 1_000_000} ms")
    File(out, "ctrMusic.wav").writeBytes(GbApu.wav(all.toShortArray(), CtrMusic.RATE)) }
  /** Settings' calm tune next to the menu's, two times round each (calm.wav, home.wav). */
  fun ctrCalm() { val m = CtrMusic.Mixer().apply { warm(CtrMusic.Tune.CALM, CtrMusic.Tune.HOME) }
    for ((name, t, parts) in listOf(Triple("calm", CtrMusic.Tune.CALM, setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP, CtrMusic.Part.LEAD)), Triple("home", CtrMusic.Tune.HOME, setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.LEAD)))) {
      m.reset(); val all = ArrayList<Short>(); val c = ShortArray(CtrMusic.RATE / 10 * 2); repeat(400) { m.fill(c, t, parts); c.forEach { all += it } }; File(out, "$name.wav").writeBytes(GbApu.wav(all.toShortArray(), CtrMusic.RATE)) } }
  /** The Player theme's own sounds, in stereo, one after another (playerSounds.wav), to compare by ear. */
  fun playerSounds() { val order = listOf(Sfx.CLICK, Sfx.CLICK, Sfx.OPEN, Sfx.CLOSE, Sfx.POP, Sfx.SAVED, Sfx.DELETED, Sfx.DETECTED, Sfx.HEAVENLY, Sfx.SHUTTER, Sfx.PRINT, Sfx.WARNING, Sfx.ERROR, Sfx.STAMP, Sfx.EXPLODE, Sfx.LAND, Sfx.SWISH)
    val gap = ShortArray(PlayerSounds.RATE / 3 * 2); val pcm = order.flatMap { PlayerSounds.sound(it)!!.toList() + gap.toList() }
    val b = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(PlayerSounds.RATE).putInt(PlayerSounds.RATE * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
    pcm.forEach { b.putShort(it) }; File(out, "playerSounds.wav").writeBytes(b.array())
    order.distinct().forEach { s -> val p = PlayerSounds.sound(s)!!; println("PSND $s ${p.size / 2 * 1000 / PlayerSounds.RATE}ms peak ${p.maxOf { kotlin.math.abs(it.toInt()) }} rms ${kotlin.math.sqrt(p.sumOf { it.toDouble() * it } / p.size).toInt()}") } }
  /** The shutter in every theme, one after another (Game Boy, Color, Advance, Super, Player), as a WAV. */
  fun shutters() { val gap = ShortArray(22050 / 2); val all = ArrayList<Short>()
    for (e in listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB, IntroStyle.GBP)) { val p = SoundFx().also { it.era = e }.synth(Sfx.SHUTTER); println("SHUT $e ${p.size * 1000 / 22050} ms peak ${p.maxOf { kotlin.math.abs(it.toInt()) }}"); all += p.toList(); all += gap.toList() }
    val m = all.toShortArray(); File(out, "shutters.wav").writeBytes(GbApu.wav(ShortArray(m.size * 2) { m[it / 2] }, 22050)) }
  /** The Player intro's sound as a WAV, to listen to without a phone. */
  fun playerSound() { File(out, "playerSound.wav").writeBytes(GbApu.wav(PlayerBoot.render(), PlayerBoot.RATE)) }
  /** The print dialog (one photo, three photos) and the printers list, in Retro mode and plain. */
  fun printPanel() { for (gb in listOf(true, false)) { start("gbMode" to gb); hit("Later"); epson(); vm.addPrinter(SavedPrinter(PrinterModel.QL, "Label printer", "192.0.2.11", 9100, PrinterModel.QL.media.first().id)); step(200)
    hit(photos[0].title, last = false); hit("Print"); Thread.sleep(500); snap("print $gb"); back(); back()
    toPage("SETTINGS"); hit("Printers"); Thread.sleep(400); snap("printers $gb"); back(); back() }; board("printPanel", 2, 4) }
  /** The printer screens in every look: Print for a photo, the Printers list, Settings → Printers. */
  fun printLooks() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("OFF", "DMG", "SGB", "GBA", "GBP")) {
      start("gbMode" to (look != "OFF"), "intro" to look, "theme" to (if (look == "OFF") "DMG" else look)); hit("Later"); epson()
      vm.addPrinter(SavedPrinter(PrinterModel.QL, "Label printer", "192.0.2.11", 9100, PrinterModel.QL.media.first().id)); step(200)
      hit(photos[0].title, last = false); step(300); hit("Print"); Thread.sleep(500); step(600); snap("print $look")
      hit("Printers…"); Thread.sleep(400); step(600); snap("printers $look")
      r.runOnUiThread { vm.stopDiscovery() }; step(300); hit("Add by address…"); step(500); snap("search over $look"); scen.close(); step(200) }
    board("printLooks", 3, 7) }
  /** Saving a photo, its original and a GIF: each says where it went (printed). */
  fun saveCheck() { start(); hit("Later")
    for ((what, go) in listOf<Pair<String, () -> Any>>("photo" to { vm.savePhoto(photos[0]) }, "original" to { vm.saveOriginal(photos[0]) }, "gif" to { vm.saveAnimation(photos.take(3), 200) })) {
      vm.message = null; r.runOnUiThread { go() }; var seen: String? = null; repeat(30) { step(200); if (seen == null) seen = vm.message }; println("SAVECHECK $what: $seen") }
    snap("after"); board("saveCheck", 3, 1) }
  /** Making photos and a GIF ready to share: the URIs come back (printed). */
  fun shareCheck() { start(); hit("Later")
    val all = kotlinx.coroutines.runBlocking { vm.shareAllUris(photos.take(2)) }; println("SHARECHECK photos: ${all?.size} ${vm.message}")
    val gif = kotlinx.coroutines.runBlocking { vm.animationFile(photos.take(3), 200) }; println("SHARECHECK gif: ${gif != null} ${vm.message}")
    snap("after"); board("shareCheck", 3, 1) }
  /** The Player look's plug-in effects: Sparkles and Ring as glass cubes. */
  fun plugCubes() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (l in listOf(PlugLook.SPARKLES, PlugLook.RING)) { start("gbMode" to true, "intro" to "GBP", "theme" to "GBP"); hit("Later"); step(500)
      r.runOnUiThread { vm.pickPlugLook(l) }; step(60); sheet("plugCubes${l.name}", 12, 100, 12, 3); scen.close(); step(200) } }
  /** The Player look's flying photos as glass blocks: Keep from an open photo, a picture taken, the envelope drop. */
  fun glassFly() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    val gbp = arrayOf<Pair<String, Any>>("gbMode" to true, "intro" to "GBP", "theme" to "GBP")
    start(*gbp); hit("Later"); hit(photos[0].title, last = false); step(1500); hit("Keep"); step(16); sheet("glassKeep", 12, 70, 12, 3); scen.close(); step(200)
    start(*gbp, "phoneCamera" to true); hit("Later"); toPage("CAMERA"); step(900); vm.previewShot(vm.finder ?: androidx.compose.ui.geometry.Rect(200f, 400f, 880f, 1000f)); sheet("glassShot", 12, 60, 12, 3); scen.close(); step(200)
    start(*gbp); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playExtra(Extra.Kind.POST, List(2) { photos[it] }) }; step(16); sheet("glassPost", 12, 120, 12, 3); scen.close(); step(200)
    start(*gbp); hit("Later"); vm.framesCame(fakeRom()); step(60); sheet("glassFrames", 12, 160, 12, 3); scen.close(); step(200)
    start(*gbp); hit("Later"); val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }; r.runOnUiThread { vm.previewRevive(ps[4].index) }; step(16); sheet("glassRevive", 12, 90, 12, 3); scen.close(); step(200) }
  /** Move all and frames read in, in the Player look (photos as glass blocks in their spots). */
  fun glassSpots() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    val gbp = arrayOf<Pair<String, Any>>("gbMode" to true, "intro" to "GBP", "theme" to "GBP")
    start(*gbp); hit("Later"); vm.framesCame(fakeRom()); step(60); sheet("spotFrames", 8, 260, 8, 3); scen.close(); step(200)
    start(*gbp); hit("Later"); r.runOnUiThread { vm.previewMove() }; step(16); sheet("spotMove", 8, 260, 8, 3); scen.close(); step(200) }
  /** Player look: combining with coloured glass, splitting, and the CRT screen (on the Library and in Settings). */
  fun crtAndTint() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    val gbp = arrayOf<Pair<String, Any>>("gbMode" to true, "intro" to "GBP", "theme" to "GBP")
    start(*gbp); hit("Later"); r.runOnUiThread { vm.previewCombine() }; step(16); sheet("tintCombine", 10, 140, 10, 3); scen.close(); step(200)
    start(*gbp, "gbGrid" to true); hit("Later"); step(600); snap("crt cartridge"); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(900); snap("crt settings"); hit("Look"); step(900); snap("crt look")
    board("crtScreen", 3, 3); scen.close(); step(200) }
  /** Player look: Burst, for a colour photo, a double exposure and a panorama. */
  private fun burst(name: String, mix: CombineMix) { inLook(IntroStyle.GBP, 9); r.runOnUiThread { vm.pickCombineLook(CombineLook.BURST) }; step(200)
    if (mix == CombineMix.LIGHT) r.runOnUiThread { vm.previewCombine() } else { val ph = vm.save!!.photos.filter { !it.empty && !it.deleted }.take(if (mix == CombineMix.BESIDE) 3 else 2)
      val w = if (mix == CombineMix.BESIDE) 128 * ph.size else 128; val px = ByteArray(w * 112) { i -> val x = i % w; val y = i / w; if (mix == CombineMix.BESIDE) ph[x / 128].pixels[y * 128 + x % 128] else maxOf(ph[0].pixels[i], ph[1].pixels[i]) }
      val res = CameraSave.Photo(CameraSave.PREVIEW, -1, w, 112, px, false, false, label = "Merged"); r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playCombine(ph, emptyList(), res, mix) } } }
    // Its own copy: the test's phone clock runs twice as fast as its frames, so the app's time limit would cut the end off.
    step(16); r.runOnUiThread { vm.combining!!.let { c -> vm.combining = Combining(c.shots, c.channels, c.result, c.look, c.right, c.mix, c.frameMs, false, c.at) } }; step(1150)
    sheet(name, 24, 125, 12, 3) }
  fun burstColor() = burst("burstColor", CombineMix.LIGHT)
  fun burstDouble() = burst("burstDouble", CombineMix.DARKEN)
  fun burstPano() = burst("burstPano", CombineMix.BESIDE)
  /** Player look: Jostle, the blocks that won't merge until they do. */
  fun jostle() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "intro" to "GBP", "theme" to "GBP", "combineLook" to CombineLook.JOSTLE.ordinal); hit("Later"); r.runOnUiThread { vm.previewCombine() }; step(16); sheet("jostle", 24, 110, 12, 3); scen.close(); step(200)
    start("gbMode" to true, "intro" to "GBP", "theme" to "GBP", "combineLook" to CombineLook.JOSTLE.ordinal); hit("Later"); r.runOnUiThread { vm.previewCombine() }; step(16); sheet("bloom", 40, 110, 10, 3); scen.close(); step(200) }
  /** The Player's CRT choices, the Look page, and an open photo (no overlay). */
  fun tvScreens() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (k in TvScreen.entries) { start("gbMode" to true, "intro" to "GBP", "theme" to "GBP", "tvScreen" to k.ordinal); hit("Later"); step(600); snap(k.label)
      if (k == TvScreen.PHOSPHOR) { hit(photos[0].title, last = false); step(1500); snap("photo open"); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(900); hit("Look"); step(900); snap("look") }
      scen.close(); step(200) }
    board("tvScreens", 1, 6) }
  /** Every effect style in one look, a few moments of each: the animation sweep's overview. */
  fun matrix(t: IntroStyle) { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(t) }; step(1200); vm.message = null; step(200)
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    val glass = t == IntroStyle.GBP
    val list = mutableListOf<Pair<String, () -> Unit>>()
    for (l in DeleteLook.entries - DeleteLook.OFF) list += "delete ${l.label}" to { vm.pickDeleteLook(l); vm.previewDelete(ps[4].index) }
    for (l in EraseLook.entries - EraseLook.OFF) list += "erase ${l.label}" to { vm.pickEraseLook(l); vm.previewErase(ps[6].index, ps[7].index) }
    for (l in ReviveLook.entries - ReviveLook.OFF) list += "revive ${l.label}" to { vm.pickReviveLook(l); vm.previewRevive(ps[4].index) }
    for (l in PlugLook.entries.filter { it.overlay }) list += "plug ${l.label}" to { vm.pickPlugLook(l) }
    if (!glass) for (l in BundleLook.entries) list += "bundle ${l.label}" to { vm.pickBundleLook(l); vm.previewBundle() }
    for (l in CombineLook.shownIn(vm.playerLook, vm.ctrLook) - CombineLook.OFF) list += "combine ${l.label}" to { vm.pickCombineLook(l); vm.previewCombine() }
    for (l in SaveStyle.shownIn(glass) - SaveStyle.OFF) list += "save ${l.label}" to { vm.pickSaveStyle(l); vm.previewSave() }
    list += "print" to { vm.previewPrint() }
    list += "move all" to { vm.previewMove() }
    for ((n, f) in list) { r.runOnUiThread { f() }; step(150); got += "$n 150" to front(); step(300); got += "$n 450" to front(); step(400); got += "$n 850" to front(); step(500); got += "$n 1350" to front(); step(2600) }
    board("matrix${t.name}", 4, 12) }
  /** The styles reworked in 0.4.35, in the Player and 3DS looks. */
  fun reworked() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (t in listOf(IntroStyle.GBP, IntroStyle.CTR)) {
      many(12); r.runOnUiThread { vm.pickTheme(t) }; step(1200); vm.message = null; step(200)
      val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
      val list = listOf<Pair<String, () -> Unit>>(
        "shred" to { vm.pickDeleteLook(DeleteLook.SHRED); vm.previewDelete(ps[4].index) },
        "fall" to { vm.pickDeleteLook(DeleteLook.FALL); vm.previewDelete(ps[4].index) },
        "develop" to { vm.pickReviveLook(ReviveLook.DEVELOP); vm.previewRevive(ps[4].index) },
        "wipe" to { vm.pickEraseLook(EraseLook.WIPE); vm.previewErase(ps[6].index, ps[7].index) },
        "combine" to { vm.pickCombineLook(CombineLook.COLLIDE); vm.previewCombine() })
      for ((n, f) in list) { r.runOnUiThread { f() }; for (ms in listOf(120, 220, 260, 300)) { step(ms.toLong()); got += "${t.name} $n" to front() }; step(2600) }
      scen.close(); step(200) }
    board("reworked", 3, 8) }
  /** Bits knocking what they land in: a read into the tile (each look), and a send onto the dock / Library row. */
  fun rattle() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later")
    for (t in listOf(IntroStyle.DMG, IntroStyle.SGB)) {
      r.runOnUiThread { vm.pickTheme(t) }; step(1200); vm.message = null; step(200)
      r.runOnUiThread { vm.pickLoadEffect(LoadEffect.BITS); val p = photos.take(3); val l = CamViewModel.LiveRead(3); vm.live = l
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { for ((i, q) in p.withIndex()) { kotlinx.coroutines.delay(120); l.photos[i] = q }; kotlinx.coroutines.delay(20000); if (vm.live === l) vm.live = null } }
      step(300)
      for (k in 0 until 12) { step(50); got += "${t.name} read" to front() }; step(2500); r.runOnUiThread { vm.live = null }; step(300) }
    for (t in listOf(IntroStyle.SGB, IntroStyle.DMG)) {
      many(12); r.runOnUiThread { vm.pickTheme(t); vm.pickSendLook(SendLook.BITS) }; step(1200); vm.message = null; step(200)
      r.runOnUiThread { vm.previewSend() }; step(150)
      for (k in 0 until 12) { step(60); got += "${t.name} send" to front() }; step(3000); scen.close(); step(200) }
    board("rattle", 3, 12) }
  /** Settings → Effects in every look: each list with the look's own first; then with two picks of its own. */
  fun fxRows() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true); hit("Later"); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200)
    for (t in IntroStyle.entries.drop(1)) { r.runOnUiThread { vm.pickTheme(t); vm.clearFxPicks(); vm.openSettings(null) }; step(700); r.runOnUiThread { vm.openSettings("EFFECTS") }; step(1000); vm.message = null
      got += "${t.label}" to front()
      r.onRoot().performTouchInput { swipeUp(startY = height * 0.85f, endY = height * 0.25f, durationMillis = 300) }; step(600); got += "${t.label} 2" to front()
      r.runOnUiThread { vm.pickDeleteLook(DeleteLook.FALL); vm.pickCombineLook(CombineLook.SPIN) }; step(500); got += "${t.label} picked" to front()
      println("FX ${t.label}: custom=${vm.fxPicked} load=${vm.loadEffect} send=${vm.sendLookNow} combine=${vm.combineLookNow} page=${vm.pageLook} save=${vm.saveStyleNow}") }
    board("fxRows", 3, 6) }
  /** The button that puts every effect back to the look's own: there with a pick, gone after it's pressed. */
  fun fxReset() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "deleteLook" to 2, "pageLook" to 2); hit("Later"); println("FX kept: ${vm.deleteLook} ${vm.pageLook}")
    r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200)
    for (t in listOf(IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) { r.runOnUiThread { vm.pickTheme(t); vm.pickDeleteLook(DeleteLook.FALL); vm.openSettings(null) }; step(700)
      r.runOnUiThread { vm.openSettings("EFFECTS") }; step(1000); got += "${t.label}" to front()
      hit("Use ${t.label} for all"); step(500); got += "${t.label} pressed" to front(); println("FX ${t.label} after: ${vm.fxPicked} ${vm.deleteLook}") }
    board("fxReset", 3, 6) }
  fun matrixDMG() = matrix(IntroStyle.DMG)
  fun matrixGBP() = matrix(IntroStyle.GBP)
  fun matrixCTR() = matrix(IntroStyle.CTR)
  fun crtFull() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "intro" to "GBP", "theme" to "GBP", "gbGrid" to true); hit("Later"); step(600); snap("crt"); board("crtFull", 1, 1) }
  /** Wrong, damaged and huge files, opened from every place that takes one: what Handheld Studio says (WRONG lines), and nothing crashes. */
  fun wrongFiles() { val app = RuntimeEnvironment.getApplication(); val d = File(app.cacheDir, "wrong").apply { deleteRecursively(); mkdirs() }
    val rnd = java.util.Random(4); fun noise(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }
    val cam = save(6); val pic = jpeg(Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888))
    val files = linkedMapOf("empty.sav" to ByteArray(0), "note.txt" to "hello".toByteArray(), "picture.jpg" to pic, "noise128k.sav" to noise(131072), "blank128k.sav" to ByteArray(131072) { -1 }, "lsdj.sav" to LsdjSave.empty(LsdjRescue.blank(9)).bytes,
      "half.sav" to cam.copyOf(65536), "longer.sav" to cam + noise(500), "game.gb" to ByteArray(0x8000), "broken.lsdsng" to noise(40), "broken.mpo" to noise(5000), "broken.avi" to noise(5000), "broken.zip" to noise(5000), "broken.mp4" to noise(5000), "broken.heic" to noise(5000), "good.sav" to cam)
    val all = files.map { (n, b) -> File(d, n).apply { writeBytes(b) } } + File(d, "film.bin").apply { java.io.RandomAccessFile(this, "rw").use { it.setLength(900L shl 20) } } + File(d, "gone.sav")
    start("nosave" to true); hit("Later"); step(500)
    fun wait(name: String, go: () -> Unit) { vm.message = null; vm.save = null; r.runOnUiThread { go() }; var n = 0; while (n++ < 60) { Thread.sleep(25); step(50); if (vm.message != null && n > 8) break }
      println("\nWRONG $name -> ${vm.message ?: "(nothing)"}${vm.save?.let { " [${it.activeCount} photos shown]" } ?: ""}${vm.importAsk?.let { " [asks 3D]" } ?: ""} busy=${vm.busy}"); vm.importAsk = null; vm.message = null }
    for (f in all) { val u = android.net.Uri.fromFile(f)
      wait("open ${f.name}") { vm.openSaveFile(u) }; wait("share ${f.name}") { vm.openShared(listOf(u)) }; wait("restore ${f.name}") { vm.restoreSave(u) }; wait("songs ${f.name}") { vm.addSongs(listOf(u)) }; wait("3D ${f.name}") { vm.openStereoFiles(listOf(u)) } }
    wait("games") { vm.openGames(all.map { android.net.Uri.fromFile(it) }) }
    println("\nWRONG kept in 3D photos: ${vm.ownStereoFiles.map { it.name }}, 3DS theme unlocked=${IntroStyle.CTR in vm.unlocked}")
    // A phone photo taken upright: stored on its side, with a note which way is up.
    val side = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).also { android.graphics.Canvas(it).apply { drawColor(0xFFFFFFFF.toInt()); for (i in 0 until 60) drawRect(i * 5f, i * i / 12f, i * 5f + 30, 300f, Paint().apply { color = 0xFF000000.toInt() or i * 0x40302 }) } }
    val up = File(d, "upright.jpg")
    // Every note a photo can have: the corner that was top left when taken must be top left again.
    for (n in 1..8) { up.writeBytes(jpeg(Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).also { b -> android.graphics.Canvas(b).apply { drawColor(0xFFFFFFFF.toInt())
        val (x, y) = when (n) { 1, 5 -> 0 to 0; 2, 6 -> 0 to 1; 3, 7 -> 1 to 1; else -> 1 to 0 }.let { (a, c) -> if (n == 2) 1 to 0 else if (n == 4) 0 to 1 else if (n == 6) 0 to 1 else if (n == 8) 1 to 0 else a to c }
        drawRect(x * 300f, y * 200f, x * 300f + 100, y * 200f + 100, Paint().apply { color = 0xFF000000.toInt() }) } }))
      android.media.ExifInterface(up.path).apply { setAttribute("Orientation", "$n"); saveAttributes() }
      val p = vm.readPicture(android.net.Uri.fromFile(up)); println("\nTURNED $n: ${p.width} x ${p.height}, top left ${if (p.getPixel(20, 20) and 255 < 90) "right" else "WRONG"}") }
    up.writeBytes(jpeg(side)); android.media.ExifInterface(up.path).apply { setAttribute("Orientation", "6"); saveAttributes() }
    wait("share upright.jpg") { vm.openShared(listOf(android.net.Uri.fromFile(up))) }; println("\nWRONG upright is ${vm.converting?.let { "${it.width} x ${it.height}" }}"); step(1500); snap("add picture")
    board("wrongFiles", 1, 1) }
  /** A library of [n] photos, some with very long names: how long everyday things take (MANY lines), and whether it looks right. */
  fun manyLib() { val app = RuntimeEnvironment.getApplication(); val n = 1000; File(app.filesDir, "library").deleteRecursively()
    val base = CameraSave(save(30)).photos.filter { !it.empty }; val day = 86_400_000L; val now = System.currentTimeMillis()
    for (i in 0 until n) { val p = base[i % base.size]; val px = p.pixels.copyOf().also { it[i % 4000] = 3; it[4000 + i / 4000] = 1; it[5000 + i] = 2 }
      Library.add(app, CameraSave.Photo(i % 100, -1, 128, 112, px, deleted = false, empty = false, label = if (i % 7 == 0) "The very long name of a photo from the summer holiday by the sea $i" else "Photo $i"), now - i * day / 12) }
    fun <T> time(what: String, f: () -> T): T { val t = System.nanoTime(); return f().also { println("\nMANY $what: ${(System.nanoTime() - t) / 1_000_000} ms") } }
    time("first load") { Library.load(app) }; time("load again") { Library.load(app) }
    for (look in listOf("DMG", "CTR")) { start("gbMode" to true, "intro" to look, "theme" to look); hit("Later"); step(600)
      time("$look open the page") { r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(1500) }; snap("$look library")
      time("$look one still second") { step(1000) }
      val grid = r.onAllNodes(hasScrollAction()).fetchSemanticsNodes().maxByOrNull { it.size.height }!!
      time("$look scroll 20 screens") { repeat(20) { r.runOnUiThread { grid.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.ScrollBy)?.action?.invoke(0f, 1800f) }; step(100) } }; snap("$look far down")
      time("$look rename") { r.runOnUiThread { vm.renameLibrary(vm.libraryPhotos[3], "New name") }; step(100) }
      time("$look favorite list") { println("\nMANY shown ${vm.libraryPhotos.size}") }
      time("$look delete 200") { r.runOnUiThread { vm.removeFromLibrary(vm.libraryPhotos.take(200)) }; repeat(30) { Thread.sleep(20); step(100) } }
      println("\nMANY left ${vm.library.count { it.binnedAt == null }} says ${vm.message ?: vm.undoOffer}"); snap("$look after delete")
      r.runOnUiThread { vm.wantPage = Page.ALBUM }; step(800); Library.unbin(app, vm.library.map { it.id }) }
    for (n in listOf(3, 100, 1000)) { var got2: List<android.net.Uri>? = null; val t = System.nanoTime(); r.runOnUiThread { kotlinx.coroutines.MainScope().launch { got2 = vm.shareAllUris(vm.libraryPhotos.take(n)) } }
      var w = 0; while (got2 == null && w++ < 4000) { Thread.sleep(10); step(20) }
      println("\nMANY share $n: ${got2?.size} file(s), ${got2?.firstOrNull()?.lastPathSegment}, on disk ${File(app.cacheDir, "share").listFiles()!!.sumOf { it.length() } / 1024} KB in ${(System.nanoTime() - t) / 1_000_000} ms, says ${vm.message}") }
    board("manyLib", 2, 3) }
  /** Edge cases, checked in code (EDGE lines): effects cut short by a rotation or a page switch must still finish. */
  fun edgeCases() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "GBP", "CTR")) {
      start("gbMode" to true, "intro" to look, "theme" to look); hit("Later"); step(800)
      // 1. Rotated (the screen made again) halfway through sending.
      r.runOnUiThread { vm.previewSend() }; step(300); scen.recreate(); scen.onActivity { act = it }; repeat(60) { step(200) }
      println("EDGE $look rotate-mid-send: fxPlaying=${vm.fxPlaying}")
      // 2. Another page picked halfway through moving all.
      r.runOnUiThread { vm.previewMove() }; step(300); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; repeat(60) { step(200) }
      println("EDGE $look page-mid-move: fxPlaying=${vm.fxPlaying}")
      r.runOnUiThread { vm.wantPage = Page.ALBUM }; step(800)
      // 3. Delete preview twice in a row, then rotate.
      r.runOnUiThread { vm.previewDelete(CameraSave.ERASE_PREVIEW); vm.previewDelete(CameraSave.ERASE_PREVIEW) }; step(200); scen.recreate(); scen.onActivity { act = it }; repeat(40) { step(200) }
      println("EDGE $look double-delete-rotate: fxPlaying=${vm.fxPlaying} exploding=${vm.exploding}")
      // 4. A full cartridge read in, scrolled while it arrives.
      val f = File(RuntimeEnvironment.getApplication().cacheDir, "full.sav"); f.writeBytes(save(30)); vm.openSaveFile(Uri.fromFile(f)); step(300)
      repeat(4) { r.onRoot().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.3f, durationMillis = 200) }; step(250) }
      repeat(60) { step(200) }; snap("$look full")
      println("EDGE $look full-scrolled: photos=${vm.save?.activeCount} fxPlaying=${vm.fxPlaying} busy=${vm.busy}")
      scen.close(); step(200) }
    board("edgeCases", 3, 3) }
  /** Pulling the reader out: every overlay's ending in a pixel look, the Player and the 3DS. */
  fun unplugs() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true); hit("Later")
    for (t in listOf(IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) { r.runOnUiThread { vm.pickTheme(t) }; step(900)
      for (l in listOf(PlugLook.SPARKLES, PlugLook.RING)) { r.runOnUiThread { vm.pickPlugLook(l) }; val was = vm.unplugCount; var w = 0; while (vm.unplugCount == was && w++ < 400) step(16)
        for (k in 0 until 8) { step(if (k == 0) 60 else 96); got += "${t.label} ${l.label} ${60 + k * 96}" to front() }; step(1200) } }
    board("unplugs", 4, 8) }
  /** Circuit, Plug and Bubble in and out, each at home; then in the looks that draw them otherwise. */
  fun plugFilm(name: String, l: List<Pair<String, PlugLook>>) { many(3)
    for ((look, p) in l) { r.runOnUiThread { vm.pickTheme(IntroStyle.valueOf(look)) }; step(900); r.runOnUiThread { vm.plugFx.set(p); vm.plugCount++ }
      for (k in 0 until 12) { step(if (k == 0) 90 else 96); got += "$look ${p.label} ${90 + k * 96}" to front() }
      step(600); r.runOnUiThread { vm.unplugCount++ }
      for (k in 0 until 12) { step(if (k == 0) 90 else 96); got += "out ${90 + k * 96}" to front() }; step(900) }
    board(name, 4, 12) }
  fun plugHome() = plugFilm("plugHome", listOf("GBA" to PlugLook.CIRCUIT, "SGB" to PlugLook.PLUG, "CTR" to PlugLook.BUBBLE))
  fun plugAway() = plugFilm("plugAway", listOf("GBP" to PlugLook.PLUG, "CTR" to PlugLook.PLUG, "DMG" to PlugLook.BUBBLE, "GBP" to PlugLook.CIRCUIT))
  /** Blink's unplug: the screen switching off, in the Game Boy and 3DS looks. */
  fun unplugBlink() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "CTR")) { start("gbMode" to true, "intro" to look, "theme" to look); hit("Later"); step(500)
      r.runOnUiThread { vm.pickPlugLook(PlugLook.BLINK) }; step(1150); sheet("unplugBlink$look", 24, 40, 12, 3); println("UNPLUG ${vm.unplugCount}"); scen.close(); step(200) } }
  /** Printers: Remove, then Undo puts it back, in two looks. */
  fun printerUndo() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "CTR")) {
      start("gbMode" to true, "intro" to look, "theme" to look); hit("Later"); epson()
      vm.addPrinter(SavedPrinter(PrinterModel.QL, "Label printer", "192.0.2.11", 9100, PrinterModel.QL.media.first().id)); step(200)
      hit(photos[0].title, last = false); step(300); hit("Print"); Thread.sleep(500); step(600)
      hit("Printers…"); Thread.sleep(400); step(600); r.runOnUiThread { vm.stopDiscovery() }; step(300); snap("before $look")
      hit("Remove"); step(500); snap("removed $look"); hit("Undo"); step(500); snap("undone $look"); scen.close(); step(200) }
    board("printerUndo", 3, 6) }
  /** The print effect in each look, 100 ms apart. */
  fun printFx() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "GBC", "SGB", "GBA", "GBP", "CTR")) {
      start("gbMode" to true, "intro" to look, "theme" to look); hit("Later"); step(600)
      vm.previewPrint(); step(16); sheet("printFx-$look", 16, 100, 8, 4); scen.close(); step(200) } }
  /** Every page in every look, for the page-by-page sweep: one row per look. */
  fun tour() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((look, dark) in listOf("OFF" to false, "DMG" to false, "GBC" to false, "SGB" to false, "GBA" to false, "GBP" to false, "CTR" to false, "CTR" to true)) {
      start("gbMode" to (look != "OFF"), "intro" to look, "theme" to (if (look == "OFF") "DMG" else look), "ctrDark" to (if (dark) "DARK" else "LIGHT")); hit("Later"); step(400)
      vm.addToLibrary(photos.take(3)); step(1500); vm.message = null
      val name = look + if (dark) " dark" else ""
      for (pg in listOf(Page.ALBUM, Page.LIBRARY, Page.CAMERA, Page.FRAMES, Page.SONGS, Page.STEREO, Page.SETTINGS)) {
        r.runOnUiThread { vm.wantPage = pg }; step(1400); vm.message = null; step(200); snap("$name ${pg.label}") }
      scen.close(); step(200) }
    board("tour", 4, 7) }
  /** The Player look's empty page: cubes fly in to an envelope; a tap turns them into a question mark and back. */
  fun blockEmpty() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "intro" to "GBP", "theme" to "GBP"); hit("Later"); r.runOnUiThread { vm.wantPage = Page.STEREO }; step(150)
    sheet("blockEmptyIn", 8, 220, 8, 3); step(1500)
    r.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("again") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == "Again" }).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    sheet("blockEmptyTap", 16, 250, 8, 3) }
  /** A cartridge with no photos, in four looks: the same empty page as the Library's. */
  fun emptyCart() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "GBC", "GBP", "CTR")) { start("nosave" to true, "gbMode" to true, "intro" to look, "theme" to look); hit("Later")
      val f = File(RuntimeEnvironment.getApplication().cacheDir, "empty.sav"); f.writeBytes(save(0)); vm.openSaveFile(Uri.fromFile(f)); step(2500); vm.message = null; step(1500); snap(look); scen.close(); step(200) }
    board("emptyCart", 3, 4) }
  /** The empty page's moth in the 3DS look, light and dark. */
  fun ctrMoth() { for (dark in listOf("LIGHT", "DARK")) { start("gbMode" to true, "intro" to "CTR", "theme" to "CTR", "ctrDark" to dark); hit("Later")
    r.runOnUiThread { vm.wantPage = Page.STEREO }; step(700); sheet("ctrMoth$dark", 8, 330, 8, 2); scen.close(); step(200) } }
  /** The Player look's empty page left alone: frames 40 ms apart for a clip (cubePlay/NNN.png). */
  fun cubePlay() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "intro" to "GBP", "theme" to "GBP"); hit("Later"); r.runOnUiThread { vm.wantPage = Page.STEREO }; step(100)
    File(out, "cubePlay").mkdirs(); repeat(200) { k -> step(40); java.io.FileOutputStream(File(out, "cubePlay/%03d.png".format(k))).use { o -> frame().compress(Bitmap.CompressFormat.PNG, 100, o) } } }
  /** Every Settings page, scrolled through, in a few looks: for reading the whole of it at once. */
  fun settingsTour() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).putBoolean("songsUnlocked", true).putBoolean("stereoUnlocked", true).commit()
    for (look in listOf("DMG", "GBP", "CTR")) { start("gbMode" to true, "intro" to look, "theme" to look); hit("Later")
      r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); snap("$look list")
      for (pg in listOf("LOOK", "SOUND", "EFFECTS", "CARTRIDGE", "PHOTOS", "SONGS", "STEREO", "ABOUT")) {
        r.runOnUiThread { vm.openSettings(pg) }; step(1000); snap("$look $pg")
        repeat(3) { k -> r.onRoot().performTouchInput { swipeUp(startY = height * 0.85f, endY = height * 0.25f, durationMillis = 300) }; step(700); snap("$look $pg ${k + 2}") }
        r.runOnUiThread { vm.openSettings(null) }; step(700) }
      scen.close(); step(200) }
    board("settingsTour", 3, 25) }
  /** The empty 3D page in each look: its title and the envelope's size. */
  fun emptyLooks() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "GBA", "GBP", "CTR")) { start("gbMode" to true, "intro" to look, "theme" to look); hit("Later")
      r.runOnUiThread { vm.wantPage = Page.STEREO }; step(5000); snap(look); scen.close(); step(200) }
    board("emptyLooks", 3, 4) }
  /** The Songs page with a made-up LSDj save, in each look. */
  /** 3D photos: the owner's own .MPO files next to the output folder (3ds/, never in the repo): the page, the dialog, every output. */
  /** The 3DS Back tab: coming up as a page opens; held and let go on it; held, slid off and let go (stays); then the way out. */
  fun ctrBack() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later"); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR) }; step(1200); vm.message = null; hit("Settings"); step(900)
    val said = mutableListOf<String>(); vm.heard = { said += it.name }
    fun shot(n: String) { val b = front(); val h = b.height; got += n to Bitmap.createBitmap(b, 0, h * 74 / 100, b.width * 6 / 10, h - h * 74 / 100) }
    r.runOnUiThread { vm.openSettings("LOOK") }; for (k in 1..7) { step(64); shot("in ${k * 64}") }; step(900); shot("rest")
    val tab = r.onNode(hasText("Back") and hasClickAction(), useUnmergedTree = false)
    tab.performTouchInput { down(center) }; for (k in 1..4) { step(64); shot("held ${k * 64}") }
    tab.performTouchInput { moveTo(center + androidx.compose.ui.geometry.Offset(width * 2f, -height * 2f)) }; step(300); shot("slid off")
    tab.performTouchInput { up() }; for (k in 1..6) { step(64); shot("dropped ${k * 64}") }; step(900); shot("still here ${vm.settingsPage}")
    tab.performTouchInput { down(center) }; step(200); tab.performTouchInput { up() }; for (k in 1..5) { step(48); shot("out ${k * 48}") }; step(600); shot("gone ${vm.settingsPage}")
    println("HEARD $said"); File(out, "ctrBack.txt").writeText("$said\n"); board("ctrBack", 2, 7) }
  /** Changing LSDj's console both ways while it runs, every frame drawn: the old screen must not read the new machine. */
  fun lsdjSwitch() { val rom = File(out, "../lsdj.gb"); val f = File(out, "../prj").listFiles()!!.first(); rom.copyTo(File(RuntimeEnvironment.getApplication().filesDir, "lsdj.gb"), overwrite = true)
    start("nosave" to true, "gbMode" to true, "theme" to "GBC"); vm.message = null
    r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), LsdjSave.empty(LsdjSave.readFile(f.readBytes()).song).bytes) }; step(1500)
    r.runOnUiThread { vm.openLsdj() }; for (k in 1..30) { Thread.sleep(100); step(50); if (vm.lsdjMachine != null) break }
    Thread.sleep(3000); step(300); snap("color")
    for (n in listOf("original", "color again")) { r.runOnUiThread { vm.toggleLsdjColor() }; repeat(25) { Thread.sleep(40); step(16); front() }; Thread.sleep(2500); step(300); snap(n) }
    r.runOnUiThread { vm.closeLsdj(false) }; step(300); board("lsdjSwitch", 3, 3) }
  /** The menu or dock in every theme, with Songs in it. */
  fun menuOrder() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "GBC", "GBA", "SGB", "GBP", "CTR", null)) { start("gbMode" to (look != null), "theme" to (look ?: "DMG"), "songsUnlocked" to true); hit("Later"); vm.message = null; step(1500)
      if (!vm.docked) { hit("MENU", last = false); step(600) }; snap(look ?: "plain"); scen.close() }
    board("menuOrder", 2, 7) }
  /** The 3DS start-up going, then the app building up after it; and when each is heard. */
  fun ctrOpening() { many(9); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR); vm.pickCtrDark(CtrDark.LIGHT) }; step(2500); vm.message = null; step(300)
    fun run(name: String, n: Int, ms: Long) = repeat(n) { step(ms); got += "$name intro=${vm.introStartedAt != null} t=${vm.buildT}" to front() }
    r.runOnUiThread { vm.playIntro() }; for (k in 0..80) { step(50); if (vm.buildT == 0L) break }; run("goes", 6, 80); run("builds", 12, 150); step(1500); run("done", 1, 100)
    board("ctrOpening", 3, 10); fun peak(p: ShortArray) = p.maxOf { kotlin.math.abs(it.toInt()) }
    File(out, "ctrOpening.txt").writeText("peak: build ${peak(CtrSounds.build(7))}, start-up ${peak(CtrSounds.boot())}") }
  /** A tap on a song: its actions, and LSDj opened from there. */
  fun songTap() { val rom = File(out, "../lsdj.gb"); val f = File(out, "../prj").listFiles()!!.first(); rom.copyTo(File(RuntimeEnvironment.getApplication().filesDir, "lsdj.gb"), overwrite = true)
    start("nosave" to true, "gbMode" to true); vm.message = null
    r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), LsdjSave.empty(LsdjSave.readFile(f.readBytes()).song).bytes) }; step(1500)
    hit("Not saved yet"); snap("tapped"); hit("Open in LSDj Not saved yet"); for (k in 1..30) { Thread.sleep(100); step(50); if (vm.lsdjMachine != null) break }
    Thread.sleep(3500); step(300); snap("opened"); r.runOnUiThread { vm.closeLsdj(false) }; step(300); board("songTap", 3, 2) }
  /** LSDj on each theme's own screen, as the console it runs as, then its settings open; and tapping a song. */
  fun lsdjLooks() { val rom = File(out, "../lsdj.gb"); val f = File(out, "../prj").listFiles()!!.first(); val app = RuntimeEnvironment.getApplication(); val log = StringBuilder()
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("DMG", "SGB", "GBC", "GBA", "GBP", "CTR", null)) { rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true)
      start("nosave" to true, "gbMode" to (look != null), "theme" to (look ?: "DMG")); hit("Later"); if (look == "SGB" || look == "GBP") { withBorders(); step(2500) }; vm.message = null
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), LsdjSave.empty(LsdjSave.readFile(f.readBytes()).song).bytes) }; step(1500)
      r.runOnUiThread { vm.openLsdj() }; for (k in 1..30) { Thread.sleep(100); step(50); if (vm.lsdjMachine != null) break }
      Thread.sleep(3500); step(300); snap("${look ?: "plain"}"); hit("Screen and sound"); Thread.sleep(300); step(300); if (look == "SGB" || look == "GBC" || look == null) snap("${look ?: "plain"} settings")
      log.append("$look color=${vm.lsdjMachine!!.color} lcd=${vm.lsdjLcd.label} border=${vm.lsdjBorder?.name} failed=${vm.lsdjMachine!!.failed}\n")
      if (look == "GBC") { r.runOnUiThread { vm.toggleLsdjColor() }; Thread.sleep(3500); step(300); snap("GBC as gray") ; r.runOnUiThread { vm.toggleLsdjColor() } }
      r.runOnUiThread { vm.closeLsdj(false) }; step(400); scen.close() }
    File(out, "lsdjLooks.txt").writeText(log.toString()); board("lsdjLooks", 2, 6) }
  /** Settings → Extras: hiding Songs and 3D, then deleting what they keep. */
  fun extras() { val app = RuntimeEnvironment.getApplication(); val p = app.getSharedPreferences("settings", 0); val log = StringBuilder()
    fun put() { File(app.filesDir, "songs").mkdirs(); for (n in listOf("ONE", "TWO")) File(app.filesDir, "songs/$n.lsdsng").writeBytes(LsdjSave.SongFile(n, 1, LsdjSave.empty(ByteArray(LsdjSave.SONG)).bytes.copyOf(LsdjSave.SONG)).bytes()); File(app.filesDir, "stereo").mkdirs(); File(app.filesDir, "stereo/HNI_0001.MPO").writeBytes(ByteArray(9)) }
    fun say(n: String) { log.append("$n: pages ${MenuPages.shown} ds ${MenuPages.stereo} 3d ${vm.has3d} files ${app.filesDir.walk().filter { it.isFile }.map { it.name }.filter { it.endsWith("sng") || it.endsWith("MPO") || it.startsWith("lsdj") }.toList()}\n") }
    for ((n, look) in listOf("gb" to "DMG", "plain" to null, "3ds" to "CTR")) { put(); File(app.filesDir, "lsdj.gb").writeBytes(ByteArray(64))
      p.edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).putBoolean("songsUnlocked", true).putBoolean("stereoOpen", true).commit()
      start("gbMode" to (look != null), "theme" to (look ?: "DMG")); hit("Later"); hit("Settings"); if (missed.lastOrNull() == "Settings") { hit("Menu"); hit("Settings") }; step(600); snap("$n settings")
      r.runOnUiThread { vm.openSettings("SONGS") }; step(1500); snap("$n songs"); say("$n start")
      hit("Open"); step(300); org.robolectric.Shadows.shadowOf(app).nextStartedActivity.let { println("PAINT ${if (it?.dataString == LsdjHelp.SITE) "link opens" else "FAIL link $it"} $n") }
      if (n == "gb") { r.runOnUiThread { vm.turnSongs(false); vm.turnStereo(false) }; step(400); say("off"); r.runOnUiThread { vm.turnSongs(true); vm.turnStereo(true) }; step(400); say("on again") }
      hit("Delete Songs' data…"); step(500); snap("$n delete songs"); hit("Delete"); repeat(10) { Thread.sleep(50); step(50) }; say("songs deleted")
      r.runOnUiThread { vm.openSettings("STEREO") }; step(1500); snap("$n 3d"); hit("Delete 3D photos' data…"); step(500); snap("$n delete 3d"); hit("Delete"); repeat(10) { Thread.sleep(50); step(50) }; say("3d deleted"); snap("$n after"); scen.close() }
    File(out, "extras.txt").writeText(log.toString()); board("extras", 3, 6) }
  /** The build-up's sound and the start-up's as WAVs. */
  fun ctrBuildSound() { fun wide(m: ShortArray) = ShortArray(m.size * 2) { m[it / 2] }
    val sgb = SoundFx().also { it.era = IntroStyle.SGB }; val gbc = SoundFx().also { it.era = IntroStyle.GBC }; val gba = SoundFx().also { it.era = IntroStyle.GBA }
    for ((n, pcm) in listOf("ctrBuild" to CtrSounds.build(1 + 6), "ctrBoot" to CtrSounds.boot(), "turnMosaic" to wide(sgb.turnPcm(true, 4, 620)), "turnFadeColor" to wide(gbc.turnPcm(false, 4, 440)), "turnFadeAdvance" to wide(gba.turnPcm(false, 16, 440)))) { val b = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(PlayerSounds.RATE).putInt(PlayerSounds.RATE * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
    pcm.forEach { b.putShort(it) }; File(out, "$n.wav").writeBytes(b.array()) } }
  /** The Camera page's 3D in every look (and not before a 3DS photo was opened), then its guide held upright and sideways both ways. */
  fun stereoCam() { val all = IntroStyle.entries.drop(1).map { it.name }.toSet(); val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0)
    for ((n, look) in listOf("locked" to "OFF", "gb" to "DMG", "plain" to null, "color" to "GBC", "player" to "GBP", "3ds" to "CTR")) {
      prefs.edit().putStringSet("unlocked", if (n == "locked") setOf("DMG") else all).commit()
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG")); hit("Later"); r.runOnUiThread { vm.wantPage = Page.CAMERA }; step(1500); if (n != "locked") hit("3D"); step(600); snap(n) }
    val pic = Bitmap.createBitmap(480, 640, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); val p = android.graphics.Paint(); c.drawColor(0xFF6FA8DC.toInt()); p.color = 0xFF4E7D3A.toInt(); c.drawRect(0f, 0f, 190f, 640f, p); p.color = 0xFF8A5A3B.toInt(); c.drawRect(120f, 280f, 330f, 340f, p) }.asImageBitmap()
    for ((h, t) in listOf(PhoneFrames.Hold.UPRIGHT to false, PhoneFrames.Hold.UPRIGHT to true, PhoneFrames.Hold.RIGHT_UP to false, PhoneFrames.Hold.RIGHT_UP to true, PhoneFrames.Hold.LEFT_UP to true)) {
      r.runOnUiThread { act.setContent { androidx.compose.material3.MaterialTheme { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(16.dp)) {
        Guide(slide = 0.6f, shown = 0.6f, height = 0.1f, roll = 1f).let { g -> StereoViewfinder(pic, g, 4f, t, 0, h, if (t) g.say else "Hold it level") } } } } }; step(400); snap("$h ${if (t) "shooting" else "ready"}") }
    board("stereoCam", 3, 5) }
  /** The one border maker: a new thin one with a pattern, a line and text, kept; the wide one beside it; one made up to 0.4.54 drawn on, then gone. */
  fun borderDMG() = borderMaker(IntroStyle.DMG); fun borderCTR() = borderMaker(IntroStyle.CTR)
  /** Borders as kept up to 0.4.54: one saved, and the picked one, not saved. */
  private val oldBorders = arrayOf<Pair<String, Any>>("savedBorders" to "[{\"name\":\"Old saved\",\"spec\":\"1,STRIPES,3,true,3,3,false,\\nSAVED ONE\\n\"}]", "frameSpec" to "2,DOTS,0,true,3,0,false,\nOLD ONE\n", "frame" to "MADE")
  private fun borderMaker(t: IntroStyle) { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().apply { oldBorders.forEach { putString(it.first, it.second as String) } }.commit(); inLook(t, 6); fun wait(n: Int) = repeat(n) { Thread.sleep(40); step(100) }
    r.runOnUiThread { vm.wantPage = Page.FRAMES }; wait(20); println("\nBORDER choices ${frameChoices(vm).map { it.label }}"); hit("New frame or border"); wait(6)
    fun tap(f: Float, g: Float) { r.onNodeWithContentDescription("Drawing").performTouchInput { down(androidx.compose.ui.geometry.Offset(width * f, height * g)); up() }; step(200) }
    hit("Fill"); hit("Checker"); tap(0.03f, 0.5f); hit("Line round photo"); hit("Text"); step(200); r.onNode(hasSetTextAction()).performTextInput("HELLO"); hit("♥"); step(200); tap(0.51f, 0.05f); snap("thin"); got += "thin all" to allWindows()
    hit("Border"); step(300); snap("wide"); hit("Frame"); step(300); hit("Keep"); wait(12); snap("kept"); println("\nBORDER kept ${vm.kept.map { "${it.name} ${it.around} ${it.own} ${it.shades}" }} frame ${vm.frame} said ${vm.message}"); vm.message = null
    hit("Old saved"); wait(8); snap("old saved"); println("\nBORDER picked ${frameName(vm)} left ${RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).all.keys.filter { "order" in it || it == "frameSpec" }}")
    r.runOnUiThread { vm.drawPicked() }; wait(6); snap("drawn on"); hit("Stamp"); tap(0.05f, 0.5f); hit("Keep"); wait(12); snap("replaced"); println("\nBORDER after ${vm.frame} choices ${frameChoices(vm).map { it.label }}"); board("border$t", 2, 4) }
  /** Draw: a stamp put down, dragged away again from its edge, Undo puts it back, a pen line fixes it. */
  fun stampMove() { inLook(IntroStyle.DMG, 2); var kept: ByteArray? = null; r.runOnUiThread { vm.drawing = Draw.Job(128, 112, ByteArray(128 * 112), "Draw", "Keep", null) { px, _ -> kept = px } }; step(400); hit("Stamp"); step(200)
    val pic = r.onNodeWithContentDescription("Drawing"); fun at(f: Float, g: Float) = androidx.compose.ui.geometry.Offset(pic.fetchSemanticsNode().size.width * f, pic.fetchSemanticsNode().size.height * g)
    fun drag(a: Pair<Float, Float>, b: Pair<Float, Float>) { pic.performTouchInput { down(at(a.first, a.second)); moveTo(at((a.first + b.first) / 2, (a.second + b.second) / 2)); moveTo(at(b.first, b.second)); up() }; step(200) }
    drag(0.2f to 0.2f, 0.25f to 0.25f); snap("placed"); hit("Move"); drag(0.27f to 0.27f, 0.72f to 0.72f); snap("moved"); hit("Stamp"); drag(0.2f to 0.75f, 0.2f to 0.8f); snap("second"); hit("Move"); drag(0.7f to 0.7f, 0.5f to 0.4f); snap("first again")
    hit("Undo"); step(200); snap("undo"); hit("Pen"); drag(0.1f to 0.5f, 0.9f to 0.5f); hit("Stamp"); drag(0.7f to 0.7f, 0.4f to 0.2f); snap("fixed by pen, new one"); hit("Keep"); println("\nSTAMP kept ${kept?.count { it > 0 }}"); board("stampMove", 2, 3) }
  /** Moving a stamp: pink lines and distances to the edges while dragged, the middle snapped to, arrows a pixel at a time, Middle across / down. */
  fun stampGuides() { inLook(IntroStyle.DMG, 2); r.runOnUiThread { vm.drawing = Draw.Job(128, 112, ByteArray(128 * 112), "Draw", "Keep", null) { _, _ -> } }; step(400); hit("Stamp"); step(200)
    val pic = r.onNodeWithContentDescription("Drawing"); fun at(f: Float, g: Float) = androidx.compose.ui.geometry.Offset(pic.fetchSemanticsNode().size.width * f, pic.fetchSemanticsNode().size.height * g)
    pic.performTouchInput { down(at(0.2f, 0.2f)); moveTo(at(0.25f, 0.3f)) }; step(200); snap("placing"); pic.performTouchInput { up() }; step(200); hit("Move")
    pic.performTouchInput { down(at(0.25f, 0.3f)); moveTo(at(0.4f, 0.45f)); moveTo(at(0.51f, 0.51f)) }; step(200); snap("dragged near the middle"); pic.performTouchInput { up() }; step(200); snap("let go")
    repeat(3) { r.onNodeWithContentDescription("Move right").performClick(); step(60) }; step(200); snap("three right")
    hit("Middle across"); step(300); snap("middle across"); step(2000); snap("lines gone"); board("stampGuides", 2, 3) }
  /** A 3D photo from a made-up slide (three depths, 21 frames): opens as a preview, asks when closed, Retake leaves nothing, Keep keeps it with its frames in between; the wiggle, its GIF, Cross-eyed and Parallel. */
  private fun fresh(t: IntroStyle) { inLook(t, 3); r.runOnUiThread { vm.wantPage = Page.CAMERA }; repeat(8) { Thread.sleep(40); step(120) }
    val w = 640; val h = 480; val far = java.util.Random(4).let { rnd -> IntArray(40) { rnd.nextInt() } }
    fun shot(k: Int): StereoShot { val s = 26f * k / 20; val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); val q = android.graphics.Paint(); c.drawColor(0xFF7FB2E0.toInt())
      for (layer in 0..2) for (i in 0 until 14) { val v = far[layer * 13 + i % 13]; q.color = 0xFF000000.toInt() or (v and 0xFFFFFF); val x = (i * 71 + layer * 29) % 680 - 20 - s * (0.6f + 0.4f * layer); val z = 30f + 22 * layer; val y = 60f + layer * 130 + (v ushr 24) % 70; c.drawRect(x, y, x + z, y + z, q) }
      val px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }; val yy = ByteArray(w * h); val u = ByteArray(w * h / 4); val vv = ByteArray(w * h / 4)
      for (i in px.indices) { val p = px[i]; val rr = p shr 16 and 255; val g = p shr 8 and 255; val bb = p and 255; val l = 0.299f * rr + 0.587f * g + 0.114f * bb; yy[i] = l.toInt().toByte()
        val x = i % w; val y = i / w; if (x % 2 == 0 && y % 2 == 0) { val j = y / 2 * (w / 2) + x / 2; u[j] = ((bb - l) / 1.772f + 128).toInt().coerceIn(0, 255).toByte(); vv[j] = ((rr - l) / 1.402f + 128).toInt().coerceIn(0, 255).toByte() } }
      return StereoShot(PhoneFrames.Frame(yy, u, vv, w, h, w, w / 2, 1, 0, false), null, -s / w, 0f, 10f) }
    val burst = (0..20).map(::shot); val fresh = File(RuntimeEnvironment.getApplication().cacheDir, "shot3d")
    fun make() { r.runOnUiThread { vm.make3d(burst) }; repeat(60) { if (vm.stereoFresh == null) { Thread.sleep(100); step(50) } }; repeat(14) { Thread.sleep(60); step(80) } }
    make(); println("\nFRESH ${t.name} own ${vm.stereoFiles.size} fresh ${vm.stereoFresh?.name} said ${vm.message}"); snap("preview"); back(); step(400); snap("closing")
    hit("Discard"); repeat(6) { Thread.sleep(40); step(100) }; println("\nFRESH discarded own ${vm.stereoFiles.size} left ${fresh.exists()}"); snap("discarded")
    make(); hit("Retake"); repeat(6) { Thread.sleep(40); step(100) }; println("\nFRESH retaken own ${vm.stereoFiles.size} left ${fresh.exists()}")
    make(); hit("Keep"); repeat(20) { Thread.sleep(60); step(80) }; println("\nFRESH kept own ${vm.stereoFiles.size} said ${vm.message}"); snap("kept")
    val f = vm.stereoFiles.firstOrNull(); if (f != null) { val mids = kotlinx.coroutines.runBlocking { vm.stereoBetween(f, vm.stereoPair(f)!!) }; println("\nFRESH between ${mids.map { "%.2f %dx%d".format(it.first, it.second.width, it.second.height) }}")
      hit("Wiggle GIF"); step(300); hit("Smooth"); step(300); snap("smooth off"); hit("Smooth"); hit("Cross-eyed"); repeat(4) { Thread.sleep(40); step(100) }; snap("cross-eyed"); hit("Parallel"); repeat(4) { Thread.sleep(40); step(100) }; hit("Dots"); step(200); snap("parallel") }
    board("fresh${t.name}", 2, 4) }
  fun freshDMG() = fresh(IntroStyle.DMG); fun freshCTR() = fresh(IntroStyle.CTR)
  /** Opened 3D photos are copied into Handheld Studio: after a new look for photos (as at every start) they're still there, once each, also with the opened file gone. */
  fun stereoKeep() { val app = RuntimeEnvironment.getApplication(); start(); hit("Later"); val log = StringBuilder()
    fun eye(dx: Int) = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF88AACC.toInt()); val p = android.graphics.Paint()
      for (i in 0 until 40) { p.color = 0xFF000000.toInt() or (i * 0x5A3C71 and 0xFFFFFF); c.drawRect((i * 53 % 300 + dx).toFloat(), (i * 37 % 220).toFloat(), (i * 53 % 300 + dx + 22).toFloat(), (i * 37 % 220 + 18).toFloat(), p) } }
    val files = listOf(4, 9).mapIndexed { i, d -> File(app.cacheDir, "HNI_000${i + 1}.MPO").apply { writeBytes(Stereo.mpo(jpeg(eye(0)), jpeg(eye(d)))) } }
    fun settle() { repeat(12) { Thread.sleep(50); step(48) } }
    fun say(n: String) { log.append("$n: ${vm.stereoFiles.map { it.name }}\n") }
    r.runOnUiThread { vm.openStereoFiles(files.map { android.net.Uri.fromFile(it) }) }; settle(); say("opened"); snap("opened")
    r.runOnUiThread { vm.openStereoFiles(files.map { android.net.Uri.fromFile(it) }) }; settle(); say("opened again")
    files.forEach { it.delete() }; r.runOnUiThread { vm.scanStereo() }; settle(); say("looked again, originals gone")
    r.runOnUiThread { vm.message = null; vm.wantPage = Page.STEREO }; step(1500); Thread.sleep(600); step(400); snap("page")
    r.runOnUiThread { vm.stereoOpen = vm.stereoFiles.first() }; repeat(30) { Thread.sleep(80); step(80) }; snap("still opens"); r.runOnUiThread { vm.stereoOpen = null }; step(300)
    r.runOnUiThread { vm.pickBinHours(0); vm.forgetPhotos(vm.stereoPhotos.take(1)) }; settle(); r.runOnUiThread { vm.scanStereo() }; settle(); say("one deleted")
    File(out, "stereoKeep.txt").writeText(log.toString()); board("stereoKeep", 2, 4) }
  /** A made-up 3DS video (two eyes, a tone) in the 3D viewer: playing, paused, and its export menus, in three looks. */
  fun stereoVideo() { val app = RuntimeEnvironment.getApplication()
    fun eye(t: Int, dx: Int) = Bitmap.createBitmap(480, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF7FB2E0.toInt()); val p = android.graphics.Paint()
      p.color = 0xFF4E7D3A.toInt(); c.drawRect(0f, 170f, 480f, 240f, p)
      for (i in 0 until 12) { p.color = 0xFF000000.toInt() or (i * 0x5A3C71 and 0xFFFFFF); val x = (i * 41 + t * 6) % 460f; c.drawRect(x + dx * (i % 3), 40f + i * 10, x + dx * (i % 3) + 30, 70f + i * 10, p) } }
    val f = File(app.cacheDir, "HNI_0042.AVI")
    StereoVideo.AviWriter(f, 480, 240, 50_000).use { w -> val blocks = StereoVideo.ima(ShortArray(16_000 * 2) { (6000 * kotlin.math.sin(it * 2 * Math.PI * 440 / 16_000)).toInt().toShort() })
      for (t in 0 until 40) { val per = blocks.size / 40; for (k in t * per until (t + 1) * per) w.sound(blocks[k]); w.frame(jpeg(eye(t, 0)), jpeg(eye(t, 4))) } }
    f.copyTo(File(out, f.name), true)
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((n, look) in listOf("plain" to null, "gb" to "DMG", "3ds" to "CTR")) {
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG"), "stereoOpen" to true); hit("Later")
      r.runOnUiThread { vm.openStereoFiles(listOf(android.net.Uri.fromFile(f))) }; repeat(20) { Thread.sleep(80); step(80) }; snap("tile $n")
      if (org.robolectric.shadows.ShadowDialog.getShownDialogs().none { it.isShowing }) hit("HNI_0042"); repeat(20) { Thread.sleep(80); step(80) }; snap("video $n")
      hit("Pause"); step(300); snap("paused $n")
      hit("Cross-eyed"); step(400); snap("cross-eyed $n"); hit("Dots"); hit("Point"); step(400); snap("dots + point $n")
      hit("3D glasses"); step(400); snap("glasses $n"); hit("TV side by side"); step(400); snap("tv side $n")
      hit("Point"); hit("Wiggle GIF"); step(300)
      // Each look closes its viewer: else the next look snaps this one's window again.
      r.runOnUiThread { vm.stereoOpen = null }; back(); step(800) }
    board("stereoVideo", 3, 8) }
  /** Rotate in the viewer (with a frame), its exported size, and adding a palette someone sent. */
  fun turnAndPalettes() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    var ph: List<CameraSave.Photo>? = null
    for (t in listOf(null, IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) { val n = t?.name ?: "plain"
      start("gbMode" to (t != null), "intro" to (t?.name ?: "OFF"), "theme" to (t?.name ?: "DMG")); hit("Later"); val one = ph ?: photos.filter { !it.empty }.take(1).also { ph = it }
      r.runOnUiThread { vm.addToLibrary(one); vm.wantPage = Page.LIBRARY }; repeat(20) { Thread.sleep(40); step(150) }; r.runOnUiThread { vm.message = null }; step(300)
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription(vm.libraryPhotos.first().title)).onFirst().performClick(); repeat(12) { Thread.sleep(50); step(100) }
      hit("Rotate"); repeat(8) { Thread.sleep(60); step(100) }; snap("rotated $n"); val b = vm.exportBitmap(vm.libraryPhotos.first()); val g = vm.exportBitmap(vm.libraryPhotos.first(), 0)
      println("\nTURN $n ${g.width}x${g.height} to ${b.width}x${b.height} corner right ${b.getPixel(b.width - 1, 0) == g.getPixel(0, 0) && b.getPixel(b.width / 3, 5) == g.getPixel(5, g.height - 1 - b.width / 3)}")
      hit("Rotate"); hit("Rotate"); hit("Rotate"); println("\nTURN $n back to ${vm.turnOf(vm.libraryPhotos.first())}"); back(); step(700)
      r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(900); r.runOnUiThread { vm.openSettings("PICTURES") }; step(900); snap("colors $n")
      hit("Add…"); r.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onLast().performTextInput("081820\n346856\n88c070\ne0f8d0"); step(500); snap("add $n"); hit("Add"); step(600); snap("added $n")
      println("\nPAL $n picked ${vm.palette.name} ${vm.palette.colors.map { "%06X".format(it) }}") }
    board("turnAndPalettes", 3, 4) }
  /**
   * Photos off a made-up New 3DS over Wi-Fi: wants an SMB 1 server on this computer (127.0.0.1:4450, share microSD =
   * the folder `card` next to `out`, user player, password sesame), reached through a line that can be cut. WIFI lines say what each try did.
   */
  fun wifi() { check(runCatching { java.net.Socket("127.0.0.1", 4450).close() }.isSuccess) { "tools/pretend_3ds.py isn't running" }; val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    val nin = File(out, "../card/DCIM/100NIN03"); nin.listFiles()?.forEach { it.delete() }; nin.mkdirs()
    fun eye(dx: Int, k: Int) = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); val rnd = java.util.Random(k * 7L); c.drawColor(0xFF000000.toInt() or rnd.nextInt(0xFFFFFF)); val p = android.graphics.Paint()
      repeat(60) { p.color = 0xFF000000.toInt() or rnd.nextInt(0xFFFFFF); c.drawCircle(rnd.nextInt(640) + dx * (1 + it % 3f), rnd.nextInt(480).toFloat(), 10f + rnd.nextInt(50), p) } }
    fun shot(k: Int) { File(nin, "HNI_%04d.MPO".format(k)).writeBytes(Stereo.mpo(jpeg(eye(0, k)), jpeg(eye(4, k)))); File(nin, "HNI_%04d.JPG".format(k)).writeBytes(jpeg(eye(0, k))) }
    for (k in 1..5) shot(k); File(nin, "HNI_0009.JPG").writeBytes(jpeg(eye(0, 9))); File(nin, "notes.txt").writeText("x")
    // The line to it: [left] bytes, then it breaks.
    val left = java.util.concurrent.atomic.AtomicLong(Long.MAX_VALUE); val open = java.util.Collections.synchronizedList(ArrayList<java.net.Socket>()); val line = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    fun pipe(a: java.net.Socket, b: java.net.Socket) = kotlin.concurrent.thread(isDaemon = true) { runCatching { val buf = ByteArray(8192); while (true) { val n = a.getInputStream().read(buf); if (n < 0) break; if (left.addAndGet(-n.toLong()) < 0) break; b.getOutputStream().write(buf, 0, n) } }; runCatching { a.close() }; runCatching { b.close() } }
    kotlin.concurrent.thread(isDaemon = true) { while (true) { val a = line.accept(); if (left.get() <= 0) { a.close(); continue }; val b = java.net.Socket("127.0.0.1", 4450); open += a; pipe(a, b); pipe(b, a) } }
    ConsoleShare.ports = listOf(line.localPort)
    val cm = app.getSystemService(android.net.ConnectivityManager::class.java); fun wifi(on: Boolean) { for (n in cm.allNetworks) { val c = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance(); if (on) Shadows.shadowOf(c).addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI); Shadows.shadowOf(cm).setNetworkCapabilities(n, c) } }
    fun wait(most: Int = 300) { var n = 0; while (vm.wifiOn && n++ < most) { Thread.sleep(50); step(50) }; step(300) }
    fun say(n: String) = println("\nWIFI $n: ${vm.wifiSays} | has ${vm.ownStereoFiles.map { it.name }.sorted()} | busy ${vm.busy} | hidden ${File(app.filesDir, "stereo").list()?.filter { it.startsWith(".") }}")
    start("gbMode" to false, "intro" to "OFF"); hit("Later"); wifi(false); r.runOnUiThread { vm.wifiOpen = true }; step(600); snap("first")
    r.runOnUiThread { vm.wifiConnect("127.0.0.1", "player", "wrong") }; step(200); say("no wifi"); wifi(true)
    r.runOnUiThread { vm.wifiConnect("127.0.0.1", "player", "wrong") }; wait(); say("wrong password"); snap("refused")
    // Breaks off in the third photo, then comes back.
    left.set(400_000); r.runOnUiThread { vm.wifiConnect("127.0.0.1", "player", "sesame") }; wait(1200); say("line cut"); snap("cut")
    left.set(0); r.runOnUiThread { vm.wifiGet(true) }; wait(1200); say("gone"); left.set(Long.MAX_VALUE)
    r.runOnUiThread { vm.wifiGet(true) }; var m = 0; while (vm.progress == null && vm.wifiOn && m++ < 200) { Thread.sleep(10); step(10) }; snap("coming"); wait(); say("the rest"); snap("done")
    r.runOnUiThread { vm.wifiGet(true) }; wait(); say("again")
    // A new photo while it's open changes nothing; gone and back brings it, by itself. One removed here stays away.
    File(app.filesDir, "stereo/HNI_0001.MPO").delete(); r.runOnUiThread { vm.scanStereo() }; repeat(10) { Thread.sleep(30); step(100) }; shot(6)
    r.runOnUiThread { vm.wifiLook(true) }; repeat(20) { Thread.sleep(40); step(1000) }; wait(); say("same visit")
    ConsoleShare.ports = listOf(1); repeat(20) { Thread.sleep(40); step(1000) }; ConsoleShare.ports = listOf(line.localPort); repeat(30) { Thread.sleep(60); step(1000) }; wait(); say("next visit")
    // A long video, stopped halfway.
    File(nin, "HNI_0010.AVI").outputStream().use { o -> val b = ByteArray(1 shl 20) { it.toByte() }; repeat(60) { o.write(b) } }
    r.runOnUiThread { vm.wifiGet(true) }; m = 0; while (File(app.filesDir, "stereo/.wifi").length() < 3_000_000 && vm.wifiOn && m++ < 800) { Thread.sleep(10); step(10) }; snap("video"); r.runOnUiThread { vm.wifiStop() }; wait(); say("stopped"); File(nin, "HNI_0010.AVI").delete()
    r.runOnUiThread { vm.wifiOpen = false }; step(600)
    for (t in listOf(null, "DMG", "GBP", "CTR")) { start("gbMode" to (t != null), "intro" to (t ?: "OFF"), "theme" to (t ?: "DMG")); hit("Later"); r.runOnUiThread { vm.wantPage = Page.STEREO }; repeat(14) { Thread.sleep(40); step(100) }; snap("page ${t ?: "plain"}")
      r.runOnUiThread { vm.wifiOpen = true }; step(700); snap("known ${t ?: "plain"}"); hit("Change 127.0.0.1…"); step(500); snap("login ${t ?: "plain"}"); r.runOnUiThread { vm.wifiOpen = false }; step(600) }
    r.runOnUiThread { vm.wifiForget() }; step(200); println("\nWIFI forgotten ${vm.wifiLogin} seen ${File(app.filesDir, "wifi-seen.txt").exists()}")
    board("wifi", 3, 6) }
  /** A homebrew 3DS over FTP, through the window: wants any FTP server over the folder `card` next to `out` on 127.0.0.1:4451, and one with the login player / sesame on 4452. */
  fun wifiHomebrew() { check(runCatching { java.net.Socket("127.0.0.1", 4452).close() }.isSuccess) { "tools/pretend_3ds.py isn't running" }; val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    val nin = File(out, "../card/DCIM/100NIN03"); nin.mkdirs(); nin.listFiles()?.forEach { it.delete() }
    for (k in 1..3) File(nin, "HNI_000$k.MPO").writeBytes(Stereo.mpo(jpeg(Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).also { it.eraseColor(-0x1000000 or k * 0x305020) }), jpeg(Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888))))
    val cm = app.getSystemService(android.net.ConnectivityManager::class.java); for (n in cm.allNetworks) { val c = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance(); Shadows.shadowOf(c).addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI); Shadows.shadowOf(cm).setNetworkCapabilities(n, c) }
    fun wait(most: Int = 300) { var n = 0; step(100); while (vm.wifiOn && n++ < most) { Thread.sleep(50); step(50) }; step(400) }
    fun say(n: String) = println("\nHOMEBREW $n: ${vm.wifiSays} | has ${vm.ownStereoFiles.map { it.name }.sorted()} | at ${vm.wifiLogin?.name}")
    // Two fields in a window never settle here (a plain Material one neither): found first, then used without waiting.
    fun signIn(user: String, password: String) { fun field(l: String) = r.onNode(hasText(l, ignoreCase = true) and androidx.compose.ui.test.hasSetTextAction()).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.SetText].action!!
      val u = field("User name"); val p = field("Password"); val go = r.onAllNodes(hasText("Get photos") and hasClickAction()).onLast().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!
      r.runOnUiThread { u(androidx.compose.ui.text.AnnotatedString(user)) }; step(200); r.runOnUiThread { p(androidx.compose.ui.text.AnnotatedString(password)) }; step(200); snap("typed"); r.runOnUiThread { go() } }
    for (t in listOf(null, "DMG", "CTR")) { start("wifiAuto" to false, "gbMode" to (t != null), "intro" to (t ?: "OFF"), "theme" to (t ?: "DMG")); hit("Later"); r.runOnUiThread { vm.wantPage = Page.STEREO }; step(900); val n = t ?: "plain"
      if (t == null) { vm.wifiHosts = listOf("127.0.0.1"); r.runOnUiThread { vm.wifiOpen = true }; step(700); hit("Homebrew"); step(400); snap("homebrew")
        ConsoleFtp.port = 1; hit("Get photos"); wait(); say("not there"); snap("not there")
        ConsoleFtp.port = 4452; hit("Get photos"); wait(); say("asks"); snap("asks"); signIn("player", "sesame"); wait(); say("signed in"); snap("done")
        // Its address changed: looked for again.
        File(app.filesDir, "stereo/HNI_0002.MPO").delete(); File(nin, "HNI_0004.MPO").writeBytes(File(nin, "HNI_0001.MPO").readBytes() + 0); vm.wifiLogin = ConsoleShare.Login("127.0.0.9", "player", "sesame", true); hit("Get photos"); wait(); say("moved") }
      else { r.runOnUiThread { vm.wifiOpen = true }; step(700); snap("known $n"); hit("Change…"); step(400); snap("change $n"); hit("New 3DS"); step(300); snap("other $n") }
      r.runOnUiThread { vm.wifiOpen = false }; step(500) }
    board("wifiHomebrew", 2, 6) }
  /** Kits against the real thing: wants the owner's own LSDj as lsdj.gb next to `out`. Its kits rewritten, which bank a kit number plays, and a kit made here played by LSDj. */
  fun kitsReal() { start("gbMode" to false); val rom = File(out, "../lsdj.gb").readBytes(); val kits = LsdjKits.read(rom)
    println("\nKITS ${kits.count { !it.empty }} of ${kits.size}: ${kits.filter { !it.empty }.joinToString { "${it.slot} ${it.name} ${it.samples.size}" }} first ${kits[0].samples.map { it.name + " " + it.steps.size }}")
    for (k in kits.filter { !it.empty }) { val again = LsdjKits.write(rom, k); val diff = rom.indices.filter { rom[it] != again[it] }; if (diff.isNotEmpty()) println("\nKITS ${k.slot} ${k.name} differs in ${diff.size}: ${diff.take(6).map { "%x %02x>%02x".format(it % 0x4000, rom[it], again[it]) }} last ${"%x".format(diff.last() % 0x4000)} used ${"%x".format(0x60 + LsdjKits.ROOM - k.free)}") }
    // A song: one kit note on the wave channel, every step.
    fun song(kit: Int, half: Boolean = false) = LsdjRescue.blank(9).also { b -> b[0x2040] = 1; b[0x3E82] = 1; b[0x3EA2] = 1
      byteArrayOf(2, 0x60, (kit or (if (half) 64 else 0)).toByte(), 0, 0, 0, 0, 3, 0, 0, 0, 0, 0, 0, 0, 0).copyInto(b, 0x3080)
      b[0x1290 + 2] = 0; b[0x2080] = 0; b[0] = 0x10; b[0x7000] = 0 }
    fun play(r: ByteArray, song: ByteArray, secs: Int): Pair<Set<Int>, ShortArray> { val asked = java.util.TreeSet<Int>(); val parts = ArrayList<ShortArray>()
      LsdjPlayer(r.size / 0x4000, r[0x147].toInt() and 255) { asked += it; r.copyOfRange(it * 0x4000, (it + 1) * 0x4000) }.song(LsdjSave.empty(song).bytes).stream(secs, quiet = 9.0) { pcm, _ -> parts += pcm.copyOf() }
      return asked to ShortArray(parts.sumOf { it.size }).also { a -> var o = 0; parts.forEach { it.copyInto(a, o); o += it.size } } }
    val banks = LsdjKits.banks(rom); val none = play(rom, LsdjRescue.blank(9), 1).first
    // Measured the second time round (the phrase is some 1.9 s): the first is under the press of Start. How long it sounds, and how strong a note is in it.
    fun heard(pcm: ShortArray): FloatArray { val l = FloatArray(pcm.size / 2) { pcm[2 * it].toFloat() }; val w = 220; fun loud(i: Int) = (i until minOf(i + w, l.size)).let { r -> r.maxOf { l[it] } - r.minOf { l[it] } > 1500 }
      var i = 44100; while (i + w < l.size && loud(i)) i += w; while (i + w < l.size && !loud(i)) i += w; val a = i; while (i + w < l.size && loud(i)) i += w; return l.copyOfRange(a, i) }
    fun note(p: FloatArray, f: Double): Double { val m = p.average(); var a = 0.0; var b = 0.0; p.forEachIndexed { i, v -> a += (v - m) * kotlin.math.sin(i * 2 * Math.PI * f / 44100); b += (v - m) * kotlin.math.cos(i * 2 * Math.PI * f / 44100) }; return kotlin.math.hypot(a, b) / maxOf(1, p.size) }
    fun best(p: FloatArray) = (200..1200 step 5).maxByOrNull { note(p, it.toDouble()) }
    for (n in listOf(0, 5, 20)) { val (b, pcm) = play(rom, song(n), 4); val p = heard(pcm); println("\nKITS number $n should be bank ${banks[n]}: asked ${b - none} lasts ${p.size * 1000 / 44100} ms, sample ${kits[n].samples[0].steps.size * 1000 / LsdjKits.RATE} ms") }
    val tone = FloatArray(16000) { (kotlin.math.sin(it * 2 * Math.PI * 500 / 48000) * 0.4).toFloat() }
    for ((n, half) in listOf(kits.first { it.empty }.slot to false, 40 to false, 21 to true)) { val made = LsdjKits.make(tone, 48000, half)!!; val r = LsdjKits.write(rom, LsdjKits.Kit(n, "MINE", listOf(LsdjKits.Sample("TON", made.steps))))
      val (b, pcm) = play(r, song(n, half), 4); val p = heard(pcm); File(out, "../kit$n$half.wav").outputStream().use { SongAudio.wav(SongAudio.Pcm.of(pcm, 44100), it) }
      println("\nKITS mine in $n half $half: bank ${banks[n]} asked ${b - none} lasts ${p.size * 1000 / 44100} ms of 333, loudest note ${best(p)} Hz of 500, 500 is ${"%.1f".format(note(p, 500.0) / maxOf(1.0, note(p, 740.0)))} x 740") }
    snap("done"); board("kitsReal", 2, 1) }
  /** The kits window, as someone would go through it: wants the owner's own LSDj as lsdj.gb next to `out`. KITS lines say what each step did. */
  fun kitsWindow() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).putBoolean("songsUnlocked", true).commit()
    val rom = File(out, "../lsdj.gb").readBytes(); File(app.filesDir, "lsdj.gb").writeBytes(rom)
    fun wav(name: String, secs: Double, hz: Double) = android.net.Uri.fromFile(File(app.cacheDir, name).also { f -> f.outputStream().use { o -> SongAudio.wav(SongAudio.Pcm.of(ShortArray((secs * 88200).toInt()) { (kotlin.math.sin(it / 2 * 2 * Math.PI * hz / 44100) * 9000).toInt().toShort() }, 44100), o) } })
    fun wait() { var n = 0; step(100); while ((vm.kitsBusy != null || vm.kitsJob?.isActive == true) && n++ < 300) { Thread.sleep(30); step(50) }; step(300) }
    fun say(n: String) = println("\nKITS $n: says ${vm.kitsSay} state ${vm.kitsState} undo ${vm.kitsBefore.size} open ${vm.kitOpen} kits ${vm.kits?.filter { !it.empty }?.drop(20)?.map { k -> k.name + k.samples.map { it.name } }} msg ${vm.message}")
    fun mine() = LsdjKits.read(File(app.filesDir, "lsdj.gb").readBytes())
    // A song on it that plays kit 22 (made below) and one that plays the TR-606.
    fun song(kit: Int) = LsdjRescue.blank(9).also { b -> b[0x2040] = 1; b[0x3080] = 2; b[0x3082] = kit.toByte(); b[0] = 0x10; b[0x7000] = 0 }
    val save = LsdjSave.empty(LsdjRescue.blank(9)).with(LsdjSave.SongFile("TUNE", 1, song(21)))!!.first.with(LsdjSave.SongFile("BEAT", 1, song(0)))!!.first; val sav = File(app.cacheDir, "songs.sav").apply { writeBytes(save.bytes) }
    start("gbMode" to false, "intro" to "OFF"); hit("Later"); r.runOnUiThread { vm.openSaveFile(android.net.Uri.fromFile(sav)); vm.wantPage = Page.SONGS }; repeat(20) { Thread.sleep(50); step(80) }; snap("page")
    hit("Make music"); hit("LSDj drum kits"); repeat(20) { Thread.sleep(50); step(50) }; say("opened"); snap("list")
    hit("New kit"); wait(); say("new"); snap("new kit")
    r.runOnUiThread { vm.addSamples(21, listOf(wav("Kick 01.wav", 0.3, 90.0), wav("Kick 02.wav", 0.2, 200.0), wav("Bell.wav", 1.0, 880.0)), false) }; step(20); snap("making"); wait(); say("three added"); snap("samples")
    r.runOnUiThread { vm.addSamples(21, listOf(wav("Long.wav", 4.0, 300.0), wav("More.wav", 0.1, 300.0)), false) }; wait(); say("too much"); snap("full")
    hit("Undo"); wait(); say("undone"); hit("Half speed"); step(300); snap("half")
    r.runOnUiThread { vm.addSamples(21, listOf(android.net.Uri.fromFile(File(app.cacheDir, "nope.wav"))), false) }; wait(); say("not there")
    File(app.cacheDir, "quiet.wav").outputStream().use { SongAudio.wav(SongAudio.Pcm.of(ShortArray(20000), 44100), it) }; r.runOnUiThread { vm.addSamples(21, listOf(android.net.Uri.fromFile(File(app.cacheDir, "quiet.wav"))), false) }; wait(); say("silent")
    hit("More KI2"); step(300); snap("menu"); hit("Delete KI2"); wait(); say("one deleted"); hit("Rename"); step(300); snap("rename"); back(); step(400)
    hit("Back"); step(400); say("back"); snap("list after"); println("\nKITS in the file ${mine()[21].let { k -> k.name + k.samples.map { it.name } }}, others untouched ${(0..20).all { n -> val at = LsdjKits.banks(rom)[n] * 0x4000; val now = File(app.filesDir, "lsdj.gb").readBytes(); (at until at + 0x4000).all { now[it] == rom[it] } }}")
    hit("Save"); wait(); say("saved"); hit("Close"); step(500); say("closed")
    // Another version: the same one here, in a .zip as they come; then one that isn't LSDj.
    File(app.cacheDir, "new.zip").outputStream().use { o -> java.util.zip.ZipOutputStream(o).use { z -> z.putNextEntry(java.util.zip.ZipEntry("readme.txt")); z.write(1); z.putNextEntry(java.util.zip.ZipEntry("lsdj.gb")); z.write(rom.copyOf().also { it[0x13C] = '5'.code.toByte() }) } }
    hit("Make music"); hit("LSDj drum kits"); repeat(20) { Thread.sleep(50); step(50) }; r.runOnUiThread { vm.moveLsdj(android.net.Uri.fromFile(File(app.cacheDir, "new.zip"))) }; wait(); say("moved"); snap("moved"); println("\nKITS after the move ${mine()[21].name} ${String(File(app.filesDir, "lsdj.gb").readBytes(), 0x134, 11)}")
    r.runOnUiThread { vm.moveLsdj(wav("Bell.wav", 0.1, 880.0)) }; wait(); say("not LSDj"); hit("Undo"); wait(); say("move undone")
    // Picking a game file again with kits only here: they go to Download first.
    hit("New kit"); wait(); hit("Back"); step(300); hit("Close"); step(300); r.runOnUiThread { vm.useLsdjRom(android.net.Uri.fromFile(File(out, "../lsdj.gb"))) }; repeat(20) { Thread.sleep(50); step(50) }; say("replaced"); println("\nKITS replaced ${mine().count { !it.empty }}")
    // An SD card with LSDj on it: the one with kits goes beside it.
    val card = File(app.cacheDir, "made-up-card").apply { deleteRecursively() }; File(card, "Games").mkdirs(); File(card, "Games/lsdj.gb").writeBytes(rom)
    org.robolectric.Robolectric.setupContentProvider(TestCard::class.java, "card"); TestCard.root = card; r.runOnUiThread { vm.useCard(android.provider.DocumentsContract.buildTreeDocumentUri("card", "card:")) }; repeat(20) { Thread.sleep(60); step(100) }
    hit("Make music"); hit("LSDj drum kits"); repeat(20) { Thread.sleep(50); step(50) }; hit("New kit"); wait(); hit("Back"); step(300); snap("card"); hit("Put on SD card"); wait(); say("to the card"); println("\nKITS card ${File(card, "Games").listFiles()!!.map { f -> f.name + " " + LsdjKits.read(f.readBytes()).count { !it.empty } }}")
    TestCard.full = ".gb"; hit("Put on SD card"); wait(); TestCard.full = null; say("card full"); println("\nKITS card ${File(card, "Games").list()!!.toList()}"); hit("Close"); step(500)
    // No LSDj here yet: Kits asks for it, then opens.
    r.runOnUiThread { vm.cardRoms = emptyList(); vm.forgetLsdjRom() }; step(300); hit("Make music"); hit("LSDj drum kits"); repeat(6) { Thread.sleep(50); step(50) }; say("none here"); r.runOnUiThread { vm.useLsdjRom(android.net.Uri.fromFile(File(out, "../lsdj.gb"))) }; repeat(20) { Thread.sleep(50); step(50) }; say("picked, ${vm.kits?.size}"); r.runOnUiThread { vm.closeKits() }; step(400)
    for (t in listOf("DMG", "SGB", "GBP", "CTR")) { start("gbMode" to true, "intro" to t, "theme" to t); hit("Later"); r.runOnUiThread { vm.wantPage = Page.SONGS }; step(900); if (t == "DMG") snap("page $t"); hit("Make music"); hit("LSDj drum kits"); repeat(20) { Thread.sleep(50); step(50) }; snap("list $t"); r.runOnUiThread { vm.kitOpen = 1 }; step(500); snap("kit $t"); r.runOnUiThread { vm.closeKits() }; step(500) }
    board("kitsWindow", 3, 7) }
  /** The camera cart's exposure: automatic, then by hand. EXPOSURE lines say what the buttons did. */
  fun exposure() { for (t in listOf("OFF", "DMG", "SGB", "GBP", "CTR")) { start("gbMode" to (t != "OFF"), "intro" to t, "theme" to (if (t == "OFF") "DMG" else t), "exposureHeld" to false, "liveExposure" to 0x18, "unlocked" to IntroStyle.entries.drop(1).map { it.name }.toSet()); hit("Later")
      r.runOnUiThread { vm.wantPage = Page.CAMERA }; step(1500); if (t == "OFF" || t == "DMG") snap("auto $t"); hit("Manual"); step(400); snap("by hand $t")
      if (t == "OFF") { val was = vm.liveExposure; hit("A bit lighter"); step(100); val up = vm.liveExposure; repeat(3) { hit("A bit darker"); step(80) }; println("\nEXPOSURE $was up $up down ${vm.liveExposure} ${LiveCapture.exposureText(vm.liveExposure)}"); repeat(12) { hit("A bit darker"); step(60) }; snap("shortest"); println("\nEXPOSURE shortest ${vm.liveExposure}"); hit("Auto"); step(200); println("\nEXPOSURE held ${vm.exposureHeld}") } }
    board("exposure", 2, 4) }
  /** Manual exposure with the colour filters: each shot keeps its own; without colour the usual one is untouched. */
  fun filterExposure() { for (t in listOf("DMG", "CTR")) { start("gbMode" to true, "intro" to t, "theme" to t, "exposureHeld" to true, "liveExposure" to 0x400, "liveColor" to true, "brightShot" to true, "unlocked" to IntroStyle.entries.drop(1).map { it.name }.toSet()); hit("Later")
      r.runOnUiThread { vm.wantPage = Page.CAMERA }; step(1500); val seen = ArrayList<Int>()
      for (k in 0..3) { r.runOnUiThread { setter("setRgbShots").invoke(vm, List(k) { photos[it].pixels }) }; step(300); repeat(k + 1) { hit("A bit lighter") }; seen += vm.exposureNow; snap("$t shot ${k + 1}") }
      r.runOnUiThread { setter("setRgbShots").invoke(vm, emptyList<ByteArray>()) }; step(300); println("\nFILTERS $seen back to red ${vm.exposureNow} usual ${vm.liveExposure}"); r.runOnUiThread { vm.toggleLiveColor() }; step(300); println("\nFILTERS off ${vm.exposureNow}"); scen.close() }
    board("filterExposure", 2, 8) }
  /** HDR shots on the Camera page: picked, being taken, taken (the camera is played by hand). HDRSHOTS lines say what was kept. */
  fun hdrShots() { for (t in listOf("OFF", "DMG", "GBP", "CTR")) { start("gbMode" to (t != "OFF"), "intro" to t, "theme" to (if (t == "OFF") "DMG" else t), "lapseEvery" to 10, "unlocked" to IntroStyle.entries.drop(1).map { it.name }.toSet()); hit("Later")
      r.runOnUiThread { vm.wantPage = Page.CAMERA; setter("setLiveFrame").invoke(vm, photos[1].pixels); setter("setLiveRunning").invoke(vm, true) }; step(1500); hit("5 shots"); println("\nHDRSHOTS $t lapse ${vm.lapseEvery} hdr ${vm.hdrShots} ${vm.hdrs}")
      snap("$t picked"); val had = vm.library.size; now("Take picture"); step(300); val take = vm.hdrTake; snap("$t taking"); println("\nHDRSHOTS at ${take?.exposures}")
      take?.shots?.complete(take.exposures.indices.map { k -> ByteArray(128 * 112) { i -> ((i % 128) / 24 - k + 1).coerceIn(0, 3).toByte() } }); repeat(12) { Thread.sleep(40); step(120) }; snap("$t taken")
      val it = vm.library.maxBy { l -> l.savedAt }; println("\nHDRSHOTS kept ${vm.library.size - had}: ${it.from} of ${it.parts?.size}, shades ${it.pixels.toSet().sorted()}, busy ${vm.hdrTake} ${vm.snapping}, said ${vm.message}")
      // Stopped halfway: nothing kept, and it can be taken again.
      now("Take picture"); step(200); vm.hdrTake?.shots?.complete(null); step(600); println("\nHDRSHOTS stopped: kept ${vm.library.size - had}, busy ${vm.hdrTake} ${vm.snapping}"); scen.close() }
    board("hdrShots", 2, 6) }
  /** GIF or MP4: in an animation's viewer and in Merge…, in four looks. */
  fun clipChoice() { for (t in listOf("OFF", "DMG", "GBP", "CTR")) { start("gbMode" to (t != "OFF"), "intro" to t, "theme" to (if (t == "OFF") "DMG" else t), "unlocked" to IntroStyle.entries.drop(1).map { it.name }.toSet()); hit("Later")
      r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(900); vm.keepAnimation(photos.drop(3).take(3), 250); repeat(20) { Thread.sleep(40); step(250) }; vm.message = null
      r.onAllNodes(hasContentDescription("Animation", substring = true) and hasClickAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); repeat(8) { Thread.sleep(40); step(250) }
      try { r.onAllNodes(hasText("MP4")).onFirst().performScrollTo() } catch (e: Throwable) { missed += "scroll" }; step(400); hit("MP4"); snap("$t viewer"); println("\nCLIPS $t ${vm.clips}"); back(); step(600)
      vm.merging = photos.drop(3).take(3); step(900); hit("Animation"); step(500); snap("$t merge"); scen.close() }
    board("clipChoice", 2, 8) }
  /** Player: a read from its first moment to its last, all 30 places there; then several picked. */
  fun playerRead() { start("intro" to "GBP", "theme" to "GBP", "nosave" to true, "unlocked" to IntroStyle.entries.drop(1).map { it.name }.toSet()); hit("Later"); vm.pickLoadEffect(LoadEffect.FLY)
    r.runOnUiThread { vm.finding = true }; step(500); snap("before the album"); val p = CameraSave(save(11)).photos.filter { !it.empty && !it.deleted }.take(11); val l = CamViewModel.LiveRead(p.size); r.runOnUiThread { vm.live = l; vm.finding = false }; step(300)
    for ((i, q) in p.withIndex()) { r.runOnUiThread { l.photos[i] = q }; step(200); if (i % 3 == 1) got += "photo $i in" to front() }; step(2500); snap("all in")
    r.runOnUiThread { vm.live = null; vm.partial = true; setter("setSave").invoke(vm, CameraSave(save(11))) }; step(200); snap("the rest"); r.runOnUiThread { vm.partial = false }; step(150); got += "just done" to front(); step(600); snap("done"); board("playerRead", 2, 8) }
  fun playerPick() { start("intro" to "GBP", "theme" to "GBP", "unlocked" to IntroStyle.entries.drop(1).map { it.name }.toSet()); hit("Later"); hit("01", long = true); for (k in 0 until 4) { step(70); got += "picked $k" to front() }; step(700); snap("one"); hit("02"); step(120); got += "second" to front(); step(700)
    hit("04"); hit("05"); step(900); snap("four"); hit("02"); step(800); snap("one let go"); board("playerPick", 2, 9) }
  /** A dozen photos on a day of another year: its heading keeps the whole count; all of them picked; one gone. */
  fun dayCount() { for (t in listOf("OFF", "DMG", "SGB", "CTR")) { start("gbMode" to (t != "OFF"), "intro" to t, "theme" to (if (t == "OFF") "DMG" else t), "unlocked" to IntroStyle.entries.drop(1).map { it.name }.toSet()); hit("Later")
      val app = RuntimeEnvironment.getApplication(); Library.load(app).forEach { Library.remove(app, it.id) }; val day = 1_700_000_000_000L
      photos.filter { !it.empty }.take(12).forEachIndexed { i, p -> Library.add(app, p, day + i * 1000) }; Library.add(app, photos[2], day - 86_400_000L * 3); setter("setLibrary").invoke(vm, Library.load(app))
      r.runOnUiThread { vm.wantPage = Page.LIBRARY }; repeat(12) { Thread.sleep(40); step(150) }; snap("$t"); hit("Select", last = false); step(500); snap("$t picked"); scen.close() }
    board("dayCount", 2, 8) }
  /** Combine colors with a fourth shot, each way to lay it over; kept, opened again. MIX lines say what was kept. */
  fun colorMix() { for (t in listOf("OFF", "DMG", "GBP", "CTR")) { start("gbMode" to (t != "OFF"), "intro" to t, "theme" to (if (t == "OFF") "DMG" else t), "unlocked" to IntroStyle.entries.drop(1).map { it.name }.toSet()); hit("Later")
      val px = (0..3).map { k -> ByteArray(128 * 112) { i -> val x = i % 128; val y = i / 128; val d = kotlin.math.hypot(x - 40.0 - k * 22, y - 56.0); (if (k == 3) (x + y) / 61 else if (d < 34) 0 else if (d < 44) 1 else 3).coerceIn(0, 3).toByte() } }
      r.runOnUiThread { vm.combineRequest = px.map { CameraSave.Photo(99, -1, 128, 112, it, deleted = false, empty = false, label = "Shot") } }; step(1200); snap("brightness $t")
      if (t == "OFF") { for (m in listOf("Multiply", "Screen", "Overlay", "Soft light")) { hit(m); step(300); snap(m) }; hit("Keep in library"); repeat(30) { Thread.sleep(40); step(150) }
        val it = Library.load(RuntimeEnvironment.getApplication()).last { l -> l.color != null }; println("\nMIX kept ${it.color!!.mix}") } }
    board("colorMix", 2, 4) }
  /** Frames round pictures of another size: every built-in one, wide, tall and cropped, as they'd be saved. */
  fun frameGrow() { start("gbMode" to false, "intro" to "OFF"); hit("Later")
    fun pic(w: Int, h: Int) = CameraSave.Photo(CameraSave.LIBRARY_BASE + 5, -1, w, h, ByteArray(w * h) { i -> val x = i % w; val y = i / w; (((kotlin.math.sin(x / 19.0) + kotlin.math.cos(y / 13.0)) + 2) * 0.99).toInt().coerceIn(0, 3).toByte() }, deleted = false, empty = false, label = "Panorama")
    val pal = vm.palette; fun bmp(px: IntArray, h: Int) = android.graphics.Bitmap.createBitmap(IntArray(px.size) { if (px[it] < 0) 0 else pal.argb(px[it]) }, 160, h, android.graphics.Bitmap.Config.ARGB_8888)
    val list = listOf("camera.gb", "pocket.gb").map { File(out, "../$it") }.filter { it.exists() }.flatMap { f -> val rom = f.readBytes(); fun banks(n: Int, k: Int) = rom.copyOfRange(n * 0x4000, (n + k) * 0x4000)
      (0 until CartFrames.COUNT).mapNotNull { CartFrames.decode(banks(CartFrames.FIRST_BANK, 2), it) }.map { bmp(it, 144) to 16 } + CartFrames.tall(banks(CartFrames.TALL_BANK, CartFrames.TALL_BANKS)).map { bmp(it, CartFrames.TALL_H) to CartFrames.TALL_TOP } }
    println("\nGROW ${list.size} frames")
    for ((n, s) in listOf("wide" to (331 to 112), "tall" to (128 to 300), "cropped" to (117 to 103))) { val p = pic(s.first, s.second); val t0 = System.nanoTime(); val all = list.map { (f, top) -> PhotoRenderer.export(p, pal, 1, FrameMode.CUSTOM, f, frameTop = top) }; println("\nGROW $n ${(System.nanoTime() - t0) / 1000000 / all.size.coerceAtLeast(1)} ms each")
      val cols = if (n == "wide") 5 else 11; val cw = all.maxOf { it.width } + 6; val chh = all.maxOf { it.height } + 6; val sheet = android.graphics.Bitmap.createBitmap(cw * cols, chh * ((all.size + cols - 1) / cols), android.graphics.Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(sheet); c.drawColor(0xFF606060.toInt()); all.forEachIndexed { i, b -> c.drawBitmap(b, (i % cols) * cw.toFloat(), (i / cols) * chh.toFloat(), null) }
      File(out, "../grow_$n.png").outputStream().use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
    // As someone sees it: a panorama in the library, opened with a frame on.
    val app = RuntimeEnvironment.getApplication(); r.runOnUiThread { vm.updateFrame(FrameMode.FLASHGBX) }; for ((a, b) in listOf(331 to 112, 128 to 300)) { Library.add(app, pic(a, b)); Thread.sleep(5) }
    for (t in listOf("OFF", "DMG", "GBP", "CTR")) { start("gbMode" to (t != "OFF"), "intro" to t, "theme" to (if (t == "OFF") "DMG" else t), "frame" to "FLASHGBX", "unlocked" to IntroStyle.entries.drop(1).map { it.name }.toSet()); hit("Later")
      r.runOnUiThread { vm.wantPage = Page.LIBRARY }; repeat(20) { Thread.sleep(50); step(80) }; if (t == "OFF") snap("library"); for (p in vm.libraryPhotos.filter { it.width == 331 || it.height == 300 }) { hit(p.title, last = p.width != 331); repeat(16) { Thread.sleep(50); step(80) }; snap("${p.width} $t"); back(); step(600) } }
    board("frameGrow", 2, 5) }
  /** Buttons a screen reader has no name for, on what's in front. UNNAMED lines. */
  fun unnamed(at: String) { r.onAllNodes(hasClickAction()).fetchSemanticsNodes(atLeastOneRootRequired = false).filter { n -> val c = n.config; val k = androidx.compose.ui.semantics.SemanticsProperties
      c.getOrNull(k.ContentDescription).isNullOrEmpty() && c.getOrNull(k.Text).isNullOrEmpty() && c.getOrNull(k.EditableText) == null && c.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == null }
    .forEach { println("\nUNNAMED $at: ${it.boundsInWindow} ${it.config.map { (k, _) -> k.name }}") }
    r.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetProgress)).fetchSemanticsNodes(atLeastOneRootRequired = false)
      .filter { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription).isNullOrEmpty() }.forEach { println("\nUNNAMED slider $at: ${it.boundsInWindow}") } }
  private val SETTINGS get() = Class.forName("dev.oddgadgets.handheldstudio.SettingsPage").enumConstants!!.map { (it as Enum<*>).name }.filter { it != "PRINTERS" }
  /** Every page and the windows a photo opens, in each look, for [unnamed]. */
  fun names() { fun rows(n: String, on: () -> Boolean, name: String) { val was = on(); hit(name, last = false); val a = on(); hit(name, last = false); println("\nROW $n $name: $was $a ${on()}") }
    for (t in listOf(null, "DMG", "GBA", "SGB", "GBP", "CTR")) { val n = t ?: "plain"; start("gbMode" to (t != null), "intro" to (t ?: "OFF"), "theme" to (t ?: "DMG"), "keepAsked" to true); hit("Later"); println("\nNAMES $n")
      for (p in Page.entries) { r.runOnUiThread { vm.wantPage = p }; step(1200); unnamed("$n ${p.name}") }
      for (g in SETTINGS) { if (vm.settingsPage != g) { r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(500); r.runOnUiThread { vm.openSettings(g) } }; step(700); println("\nAT $n ${vm.settingsPage}"); unnamed("$n settings $g") }
      r.runOnUiThread { vm.wantPage = Page.CAMERA }; step(900); rows(n, { vm.liveSharpen }, "Sharpen")
      // The words themselves, touched (not on the Camera page: it never sits still, and a touch waits for that).
      r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(900); r.runOnUiThread { vm.openSettings("SOUND") }; step(900); snap("sound $n"); run { val was = vm.haptics
        val n1 = r.onAllNodes(hasText("Haptics", ignoreCase = true)).fetchSemanticsNodes().firstOrNull(); val b1 = n1?.boundsInWindow
        if (b1 == null) println("\nROW $n words: no Haptics here") else { val v = act.window.decorView; val t = android.os.SystemClock.uptimeMillis()
          r.runOnUiThread { for (k in 0..1) v.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + k * 40, k, b1.center.x, b1.center.y, 0)) }; step(600); println("\nROW $n words: $was ${vm.haptics}") } }
      r.runOnUiThread { vm.addToLibrary(photos.take(4)); vm.wantPage = Page.ALBUM }; step(1500); rows(n, { vm.showDeleted }, "Show deleted photos"); hit(photos[0].title, last = false); repeat(10) { Thread.sleep(40); step(80) }; unnamed("$n viewer"); snap("viewer $n")
      if (t in listOf("DMG", "GBA", "SGB")) hit("Palette") else hit("Palette: ${vm.palette.short}"); step(300); unnamed("$n palettes"); back(); step(400) }
    board("names", 2, 6) }
  /** Handheld Studio as someone sees it who just installed it: every page and Settings page with nothing plugged in, kept or found. [looks]: which looks. */
  fun fresh(vararg looks: String?) { for (t in looks) { val n = t ?: "plain"; start("nosave" to true, "gbMode" to (t != null), "intro" to (t ?: "OFF"), "theme" to (t ?: "DMG"), "phoneCamera" to true, "songsOn" to true, "stereoOn" to true)
      snap("first $n"); hit("Later")
      for (p in Page.entries) { r.runOnUiThread { vm.wantPage = p }; step(1300); snap("${p.name} $n") }
      for (g in SETTINGS) { r.runOnUiThread { vm.openSettings(g) }; step(900); snap("$g $n") } } }
  fun freshPlain() { fresh(null); board("freshPlain", 2, 8) }
  fun freshSgb() { fresh("SGB"); board("freshSgb", 2, 8) }
  fun freshGbp() { fresh("GBP"); board("freshGbp", 2, 8) }
  fun freshCtr() { fresh("CTR"); board("freshCtr", 2, 8) }
  fun freshDmg() { fresh("DMG"); board("freshDmg", 2, 8) }
  /** What the camera wrote down with a photo (owner, comment, traded), in the viewer, from a Japanese camera too. INFO lines say what was read and kept. */
  fun photoInfo() { val app = RuntimeEnvironment.getApplication()
    fun mark(b: ByteArray, s: Int, name: IntArray, comment: IntArray, copy: Int) { val o = 0x2000 + s * 0x1000 + 0xF00
      for (at in listOf(0x55, 0x5C + 0x55)) "Magic".toByteArray().copyInto(b, o + at)
      name.forEachIndexed { i, v -> b[o + 4 + i] = v.toByte() }; comment.forEachIndexed { i, v -> b[o + 0x15 + i] = v.toByte() }; b[o + 0x33] = copy.toByte() }
    val long = IntArray(27) { if (it % 6 == 5) 0x87 else 0x88 + it % 26 }; val nine = IntArray(9) { 0x56 + it }
    for (t in listOf(null, "DMG", "SGB", "GBP", "CTR")) { start("gbMode" to (t != null), "intro" to (t ?: "OFF"), "theme" to (t ?: "DMG")); hit("Later"); val n = t ?: "plain"
      for (jp in if (t == null || t == "DMG") listOf(false, true) else listOf(false)) {
        val f = File(app.cacheDir, "info$n$jp.sav"); f.writeBytes(save(5).also { b -> for (s in 0 until 5) if (jp) mark(b, s, intArrayOf(0x5E, 0x85), intArrayOf(0x03, 0x20, 0x1A, 0x13), 0) else mark(b, s, nine, long, s % 2) })
        r.runOnUiThread { vm.openSaveFile(Uri.fromFile(f)) }; step(1500); val p = photos.first(); println("\nINFO $n ${if (jp) "jp" else "world"}: ${photos.map { it.info?.line }}")
        hit(p.title, last = false); repeat(12) { Thread.sleep(50); step(80) }; r.onAllNodes(hasText(p.info!!.line!!, ignoreCase = true)).fetchSemanticsNodes(false).ifEmpty { missed += "line"; emptyList() }; snap("viewer $n${if (jp) " jp" else ""}"); back()
        vm.addToLibrary(photos); repeat(10) { Thread.sleep(50); step(100) }; println("\nINFO kept: ${vm.libraryPhotos.map { it.info?.line }}") } }
    board("photoInfo", 2, 4) }
  /** A save whose photos have the camera's info blocks with checksums that add up: "Ada", hotspots on the first. */
  private fun signedSave(n: Int) = save(n).also { b -> for (s in 0 until n) { val o = 0x2000 + s * 0x1000 + 0xF00; for (i in 0 until 0xB8) b[o + i] = 0
    intArrayOf(0x56, 0x8B, 0x88).forEachIndexed { i, v -> b[o + 4 + i] = v.toByte() }; if (s == 0) b[o + 0x36] = 1; "Magic".toByteArray().copyInto(b, o + 0x55)
    var sum = 0x2F; var x = 0x15; for (i in 0 until 0x55) { val v = b[o + i].toInt() and 0xFF; sum += v; x = x xor v }; b[o + 0x5A] = sum.toByte(); b[o + 0x5B] = x.toByte(); b.copyInto(b, o + 0x5C, o, o + 0x5C) } }
  /** What's in the front window, without waiting for it to settle (a blinking cursor never does). */
  private fun inFront(): List<androidx.compose.ui.semantics.SemanticsNode> { val l = ArrayList<androidx.compose.ui.semantics.SemanticsNode>()
    fun walk(v: android.view.View) { if (v is androidx.compose.ui.node.RootForTest) l += v.semanticsOwner.nodesOf(true); if (v is android.view.ViewGroup) for (k in 0 until v.childCount) walk(v.getChildAt(k)) }
    org.robolectric.shadows.ShadowDialog.getShownDialogs().last { it.isShowing }.window?.decorView?.let(::walk); return l }
  /** The comment window: opens it, types each text (a picture of it called by its name), presses Write. */
  private fun comment(vararg texts: Pair<String, String>) { now("Comment"); step(600); val a = androidx.compose.ui.semantics.SemanticsActions
    for ((n, t) in texts) { r.runOnUiThread { inFront().last { a.SetText in it.config }.config[a.SetText].action!!(androidx.compose.ui.text.AnnotatedString(t)) }; step(300); got += n to front() }
    r.runOnUiThread { inFront().last { n -> a.OnClick in n.config && n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.any { it.text.equals("Write", true) } == true }.config[a.OnClick].action!!() }; soak() }
  private fun soak(n: Int = 40) = repeat(n) { Thread.sleep(15); step(60) }
  /** Comments: written on a backup's photo, kept, changed in the library, put back on. COMMENT lines say what's in the file. */
  fun comments() { val app = RuntimeEnvironment.getApplication(); val f = File(app.cacheDir, "c.sav"); f.writeBytes(signedSave(4)); val before = f.readBytes()
    fun file(): CameraSave { return CameraSave(f.readBytes()) }
    fun say(n: String) = println("\nCOMMENT $n: file ${file().photos.filter { !it.deleted }.map { it.info?.line }} sound ${(0 until 30).count { PhotoInfo.sound(file().infoBlock(it)) }} library ${vm.libraryPhotos.map { it.info?.line }} said ${vm.message}")
    start("gbMode" to false, "intro" to "OFF"); hit("Later"); r.runOnUiThread { vm.openSaveFile(Uri.fromFile(f)) }; soak(); say("start")
    val p = photos.first(); hit(p.title, last = false); soak(20); comment("emoji" to "Hi \uD83D\uDE00", "window" to "Holiday, day 1!"); snap("written"); say("written")
    val d = f.readBytes(); println("\nCOMMENT bytes changed: ${d.indices.filter { d[it] != before[it] }.map { "%X".format(it) }}")
    now("Keep"); soak(); back(); soak(10); r.runOnUiThread { vm.addToLibrary(photos.drop(1).take(1)); vm.wantPage = Page.LIBRARY }; soak(); say("kept")
    val l = vm.libraryPhotos.first { it.info?.comment?.isNotEmpty() == true }; hit(l.title, last = false); soak(20); comment("full" to "a".repeat(40), "sea" to "At the sea"); snap("library"); say("library")
    back(); soak(10); r.runOnUiThread { vm.putOnCamera(vm.libraryPhotos) }; soak(60); say("put on"); println("\nCOMMENT hotspots ${file().photos.filter { !it.deleted }.map { file().infoBlock(it.slot)[0x36] }}")
    board("comments", 2, 5) }
  /** Every look's own: photo 5 coming back ([ReviveLook.REWIND], the first row a look), and one deleted for good (the second). */
  fun comeBack() { for (t in listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)) { back2(t) }; board("comeBack", 6, 10) }
  fun comeBack2() { for (t in listOf(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)) { back2(t) }; board("comeBack2", 6, 10) }
  private fun back2(t: IntroStyle) { inLook(t, 9); val i = photos[4].index
    fun tile(n: String) { val b = front(); got += n to Bitmap.createBitmap(b, b.width * 20 / 100, b.height * 38 / 100, b.width * 60 / 100, b.height * 34 / 100) }
    // Held by hand: the harness's waits run faster than its drawing.
    for (k in 0 until 10) { val at = vm.deleteLook.backMs * k / 9 + 20; r.runOnUiThread { vm.reviving = setOf(i) }; step(at); tile("$t back $at"); r.runOnUiThread { vm.reviving = emptySet() }; step(300) }
    for (k in 0 until 10) { val l = when (vm.eraseLook) { EraseLook.GLITCH -> DeleteLook.GLITCH; EraseLook.SHRED -> DeleteLook.SHRED; EraseLook.WARP -> DeleteLook.WARP; else -> DeleteLook.EXPLODE }; if (vm.eraseLook == EraseLook.WIPE) { if (k == 0) r.runOnUiThread { vm.previewErase(i) }; step(110) } else { r.runOnUiThread { vm.outLook = l; vm.exploding = setOf(i) }; step(l.ms * k / 9 + 20) }
      tile("$t ${vm.eraseLook} $k"); if (vm.eraseLook != EraseLook.WIPE) { r.runOnUiThread { vm.exploding = emptySet() }; step(300) } }; step(1500) }
  /** One photo's whole story per look, in a row: before, deleted (three moments), at rest hidden and shown, recovered, deleted again, for good, after. */
  fun storyA() { for (t in listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)) story(t); board("storyA", 3, 13) }
  fun storyB() { for (t in listOf(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)) story(t); board("storyB", 3, 13) }
  /** Deleting with deleted photos shown: it should stay, marked, not go and come back. */
  fun storyC() { for (t in listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)) storyShown(t); board("storyC", 3, 6) }
  private fun storyShown(t: IntroStyle) { inLook(t, 9); val p = photos[4]; val i = p.index; val s = vm.save!!
    fun tile(n: String) { val b = front(); got += "$t $n" to Bitmap.createBitmap(b, b.width * 20 / 100, b.height * 38 / 100, b.width * 60 / 100, b.height * 34 / 100) }
    val marked = s.withAlbum(s.albumWithout(setOf(p.slot))); r.runOnUiThread { vm.showDeleted = true; vm.hold() }; step(500)
    for (f in listOf(0.3f, 0.6f, 0.8f, 0.97f)) { val l = if (vm.deleteLook.marks) vm.deleteLook else DeleteLook.STAMP; r.runOnUiThread { vm.save = s; vm.outLook = l; vm.stamping = true; vm.exploding = setOf(i) }; step((l.ms * f).toLong()); tile("$l ${(f * 100).toInt()}"); r.runOnUiThread { vm.exploding = emptySet() }; step(200) }
    r.runOnUiThread { vm.stamping = false; vm.save = marked }; step(80); tile("then"); step(700); tile("rest")
    r.runOnUiThread { vm.showDeleted = false; vm.save = s; vm.letGo() }; step(500) }
  /** The Library's story: kept, removed (bin hidden, then shown with its hours), recovered, removed, deleted for good. Real calls, frames at rest and in between. */
  fun storyLib() { for (t in listOf(IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) storyLibrary(t); board("storyLib", 3, 9) }
  fun storyLibFull() { full = true; storyLibrary(IntroStyle.DMG); board("storyLibFull", 3, 9) }
  private var full = false
  private fun storyLibrary(t: IntroStyle) { inLook(t, 6); r.runOnUiThread { vm.addToLibrary(photos) }; step(4000); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(2500)
    fun tile(n: String) { val b = front(); got += "$t $n" to (if (full) b else Bitmap.createBitmap(b, 0, b.height * 18 / 100, b.width, b.height * 40 / 100)) }
    fun lib(k: Int) = vm.libraryPhotos.filter { !it.deleted }[k]
    tile("kept"); val p = lib(1)
    r.runOnUiThread { vm.removeFromLibrary(listOf(p)) }; step(250); tile("removing"); step(2500); tile("removed")
    r.runOnUiThread { vm.toggleShowDeleted() }; step(900); tile("shown")
    r.runOnUiThread { vm.recoverPhotos(vm.libraryPhotos.filter { it.deleted }) }; step(300); tile("recovering"); step(2500); tile("back")
    r.runOnUiThread { vm.removeFromLibrary(listOf(lib(1))) }; step(250); tile("shown, removing"); step(2500); tile("in the bin")
    r.runOnUiThread { vm.forgetPhotos(vm.libraryPhotos.filter { it.deleted }) }; step(2500); tile("forever"); r.runOnUiThread { vm.toggleShowDeleted() }; step(500) }
  /** Marked in place, each look its own: marking, lying there, coming back, marked again, for good from there. */
  fun markA() { for (t in listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)) marked(t); board("markA", 3, 12) }
  fun markB() { for (t in listOf(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)) marked(t); board("markB", 3, 12) }
  fun markC() { for ((t, l) in listOf(IntroStyle.DMG to DeleteLook.SHRED, IntroStyle.DMG to DeleteLook.FALL, IntroStyle.GBC to DeleteLook.POOF, IntroStyle.CTR to DeleteLook.SHRED)) marked(t, l); board("markC", 3, 12) }
  private fun marked(t: IntroStyle, want: DeleteLook? = null) { inLook(t, 9); if (want != null) r.runOnUiThread { vm.pickDeleteLook(want) }; val p = photos[4]; val i = p.index; val s = vm.save!!
    fun tile(n: String) { val b = front(); got += "$t $n" to Bitmap.createBitmap(b, b.width * 20 / 100, b.height * 38 / 100, b.width * 60 / 100, b.height * 34 / 100) }
    val marked = s.withAlbum(s.albumWithout(setOf(p.slot))); val j = marked.photos.first { it.slot == p.slot }.index; r.runOnUiThread { vm.showDeleted = true; vm.hold() }; step(500)
    val l = vm.deleteLook; val ms = if (l.ownMark) l.markMs else l.ms
    for (f in listOf(0.25f, 0.5f, 0.75f)) { r.runOnUiThread { vm.save = s; vm.outLook = l; vm.stamping = true; vm.exploding = setOf(i) }; step((ms * f).toLong()); tile("$l ${(f * 100).toInt()}"); r.runOnUiThread { vm.exploding = emptySet() }; step(200) }
    r.runOnUiThread { vm.stamping = false; vm.save = marked }; step(900); tile("marked")
    for (f in listOf(0.35f, 0.7f)) { r.runOnUiThread { vm.save = s; vm.reviving = setOf(i) }; step((ms * f).toLong()); tile("back ${(f * 100).toInt()}"); r.runOnUiThread { vm.reviving = emptySet() }; step(100) }
    r.runOnUiThread { vm.save = s }; step(700); tile("back")
    r.runOnUiThread { vm.save = marked }; step(700)
    val e = when (vm.eraseLook) { EraseLook.GLITCH -> DeleteLook.GLITCH; EraseLook.SHRED -> DeleteLook.SHRED; EraseLook.WARP -> DeleteLook.WARP; else -> DeleteLook.EXPLODE }
    if (vm.eraseLook == EraseLook.WIPE) { r.runOnUiThread { vm.previewErase(j) }; for (k in 1..3) { step(130); tile("forever WIPE $k") }; step(1500) }
    else for (f in listOf(0.2f, 0.5f, 0.85f)) { r.runOnUiThread { vm.outLook = e; vm.stamping = false; vm.exploding = setOf(j) }; step((e.ms * f).toLong()); tile("forever $e ${(f * 100).toInt()}"); r.runOnUiThread { vm.exploding = emptySet() }; step(200) }
    r.runOnUiThread { vm.save = marked.withSlotWiped(p.slot) }; step(700); tile("after")
    r.runOnUiThread { vm.showDeleted = false; vm.save = s; vm.letGo(); if (want != null) vm.pickDeleteLook(null) }; step(500) }
  private fun story(t: IntroStyle) { inLook(t, 9); val p = photos[4]; val i = p.index; val s = vm.save!!
    fun tile(n: String) { val b = front(); got += "$t $n" to Bitmap.createBitmap(b, b.width * 20 / 100, b.height * 38 / 100, b.width * 60 / 100, b.height * 34 / 100) }
    val marked = s.withAlbum(s.albumWithout(setOf(p.slot))); val j = marked.photos.first { it.slot == p.slot }.index; r.runOnUiThread { vm.hold() }
    tile("before")
    for (f in listOf(0.3f, 0.6f, 0.95f)) { r.runOnUiThread { vm.outLook = vm.deleteLook; vm.stamping = true; vm.exploding = setOf(i) }; step((vm.deleteLook.ms * f).toLong()); tile("${vm.deleteLook} ${(f * 100).toInt()}"); r.runOnUiThread { vm.exploding = emptySet() }; step(200) }
    r.runOnUiThread { vm.stamping = false; vm.showDeleted = false; vm.save = marked }; step(600); tile("hidden")
    r.runOnUiThread { vm.showDeleted = true }; step(800); tile("shown")
    val back = vm.deleteLook.backMs.coerceAtLeast(300)
    for (f in listOf(0.3f, 0.7f)) { r.runOnUiThread { vm.save = s; vm.reviving = setOf(i) }; step((back * f).toLong()); tile("back ${(f * 100).toInt()}"); r.runOnUiThread { vm.reviving = emptySet() }; step(100) }
    r.runOnUiThread { vm.save = s }; step(700); tile("back")
    r.runOnUiThread { vm.save = marked }; step(600)
    val l = when (vm.eraseLook) { EraseLook.GLITCH -> DeleteLook.GLITCH; EraseLook.SHRED -> DeleteLook.SHRED; EraseLook.WARP -> DeleteLook.WARP; else -> DeleteLook.EXPLODE }
    if (vm.eraseLook == EraseLook.WIPE) { r.runOnUiThread { vm.previewErase(j) }; for (k in 1..3) { step(130); tile("forever WIPE $k") }; step(1500) }
    else for (f in listOf(0.3f, 0.6f, 0.9f)) { r.runOnUiThread { vm.outLook = l; vm.stamping = false; vm.exploding = setOf(j) }; step((l.ms * f).toLong()); tile("forever ${vm.eraseLook} ${(f * 100).toInt()}"); r.runOnUiThread { vm.exploding = emptySet() }; step(200) }
    r.runOnUiThread { vm.save = marked.withSlotWiped(p.slot) }; step(700); tile("after")
    r.runOnUiThread { vm.showDeleted = false; vm.save = s; vm.letGo() }; step(500) }
  /** Deleting in one look: marked (hidden, then with deleted photos shown), and for good; every [ms]. */
  private fun leaving(t: IntroStyle, name: String) { inLook(t, 9)
    fun tiles(n: String, k: Int, ms: Long) = repeat(k) { step(ms); val b = front(); got += "$n ${(it + 1) * ms}" to Bitmap.createBitmap(b, 0, b.height * 38 / 100, b.width, b.height * 34 / 100) }
    r.runOnUiThread { vm.previewDelete(photos[4].index) }; tiles("${vm.deleteLook}", 9, 100); step(900)
    r.runOnUiThread { vm.previewErase(photos[3].index, photos[4].index) }; tiles("for good", 9, 150); step(1200)
    // Waits run twice as fast as drawing in the harness, so a play is cut halfway: the late frames are held by hand.
    fun late(n: String, l: DeleteLook, vararg at: Long) { for (ms in at) { r.runOnUiThread { vm.outLook = l; vm.stamping = true; vm.exploding = setOf(photos[4].index) }; step(ms); val b = front(); got += "$n at $ms" to Bitmap.createBitmap(b, 0, b.height * 38 / 100, b.width, b.height * 34 / 100); r.runOnUiThread { vm.exploding = emptySet() }; step(500) } }
    got.clear(); if (t != IntroStyle.DMG) late("${vm.deleteLook}", vm.deleteLook, 450, 540, 620, 700, 780, 860, 930) else late("for good", DeleteLook.GLITCH, 150, 450, 700, 900, 1000, 1100, 1300, 1500, 1620, 1700, 1780, 1840)
    val s = vm.save!!; r.runOnUiThread { vm.showDeleted = true }; step(300); late("shown", vm.deleteLook, 620, 700, 900)
    // Already marked: that one dies too.
    r.runOnUiThread { vm.save = s.withAlbum(s.albumWithout(setOf(photos[1].slot, photos[4].slot))) }; step(600); val gone = vm.save!!.photos.filter { it.deleted && !it.empty }.map { it.index }.toSet()
    for (ms in listOf(0L, 60L, 500L, 900L, 1500L, 1700L)) { if (ms > 0) r.runOnUiThread { vm.outLook = DeleteLook.GLITCH; vm.exploding = gone }; step(ms); val b = front(); got += "marked at $ms" to Bitmap.createBitmap(b, 0, b.height * 50 / 100, b.width, b.height * 34 / 100); r.runOnUiThread { vm.exploding = emptySet() }; step(500) }
    board(name, 2, 6) }
  fun leavesDMG() = leaving(IntroStyle.DMG, "leavesDMG")
  fun leavesGBC() = leaving(IntroStyle.GBC, "leavesGBC")
  fun leavesGBA() = leaving(IntroStyle.GBA, "leavesGBA")
  /** Original's load, and the effects each look offers. */
  fun ownFx() { for (t in listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)) { inLook(t, 9); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); r.runOnUiThread { vm.openSettings("EFFECTS") }; step(900); snap("$t"); toEnd(); snap("$t end") }; board("ownFx", 2, 6) }
  /** Player: photos turning into the truck ([n] of them), and copies going onto the card. */
  private fun gcTruck(n: Int, name: String, right: Boolean = true) { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putBoolean("menuRight", right).commit(); inLook(IntroStyle.GBP, 9); val p = photos.take(n); later { vm.playSend(p, move = true, truck = true) }; peeks("t", 30, 100); board(name, 3, 10) }
  fun gcTruckOne() = gcTruck(1, "gcTruckOne")
  fun gcTruckNine() = gcTruck(9, "gcTruckNine", false)
  private fun gcCard(n: Int, name: String) { inLook(IntroStyle.GBP, 9); val p = photos.take(n); later { vm.playSave(SaveFx.Kind.PHOTO, p) }; peeks("t", 16, 90); board(name, 3, 8) }
  fun gcCardOne() = gcCard(1, "gcCardOne")
  fun gcCardNine() = gcCard(9, "gcCardNine")
  /** The sheet in a pixel look, and its photos flying together. */
  private fun rollIn(t: IntroStyle) { inLook(t, 9); val p = photos.take(9); r.runOnUiThread { vm.merging = p }; soak(); got += "$t" to front(); hit("Keep in library"); peeks("$t", 9, 230) }
  fun rollLooks() { rollIn(IntroStyle.DMG); rollIn(IntroStyle.GBP); board("rollLooks", 2, 10) }
  /** Merge's contact sheet: a whole roll, its options, kept and opened. */
  fun roll() { start("gbMode" to false); hit("Later"); val base = photos.filter { !it.empty }.take(12); val all = List(30) { base[it % base.size] }; r.runOnUiThread { vm.merging = all }; soak(); snap("opens")
    hit("Dark"); hit("Numbers"); soak(); snap("dark"); hit("Light"); hit("Numbers"); soak(); hit("Keep in library"); repeat(20) { Thread.sleep(50); step(200) }
    println("SHEET ${vm.library.firstOrNull()?.let { "${it.from} ${it.width}x${it.height} parts ${it.parts?.size}" }} msg ${vm.message}")
    r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(1500); snap("library"); r.runOnUiThread { vm.editMerge(vm.libraryPhotos.first()) }; soak(); snap("edit"); r.runOnUiThread { vm.merging = null }; step(500)
    val t0 = System.nanoTime(); r.runOnUiThread { vm.updateScale(10) }; val b = vm.exportBitmap(vm.libraryPhotos.first()); println("EXPORT ${b.width}x${b.height} ${(System.nanoTime() - t0) / 1000000} ms"); got += "sheet" to Bitmap.createScaledBitmap(b, 800, 800 * b.height / b.width, true); board("roll", 1, 5) }
  /** Color's own merge: they meet in grey, the colours wash over. */
  /** 3DS: the prints out of the screen and into one; an even look at every moment, by day and night. */
  fun popOut() { inLook(IntroStyle.CTR, 9); r.runOnUiThread { vm.previewCombine() }; peeks("${vm.combineLookNow}", 30, 100); board("popOut", 3, 10) }
  /** By night: a double exposure of two, a panorama of three, and eight at once. */
  fun popEnd() { org.robolectric.RuntimeEnvironment.setQualifiers("+night"); inLook(IntroStyle.CTR, 9)
    for ((n, mix) in listOf(2 to CombineMix.AVERAGE, 3 to CombineMix.BESIDE, 8 to CombineMix.AVERAGE)) { val ph = photos.take(n); val w = if (mix == CombineMix.BESIDE) 128 * n else 128
      val res = CameraSave.Photo(CameraSave.PREVIEW, -1, w, 112, ByteArray(w * 112) { ph[it % w / 128].pixels[it / w * 128 + it % 128] }, false, false, label = "Merged")
      r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playCombine(ph, emptyList(), res, mix) } }; step(350); for (k in 0 until 14) { step(130); got += "$n $mix $k" to front() }; repeat(16) { step(200) } }
    board("popEnd", 3, 14) }
  /** Reporting a problem and an idea, in every look. */
  fun report() { for (look in listOf("OFF", "DMG", "GBC", "GBA", "SGB", "GBP", "CTR")) {
    if (look == "OFF") start("gbMode" to false, "intro" to "OFF", "language" to "nl") else start("intro" to look, "theme" to look, "unlocked" to IntroStyle.entries.drop(1).map { it.name }.toSet())
    toEnd(); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); r.runOnUiThread { vm.openSettings("ABOUT") }; step(1500); snap("$look page")
    now("Report a problem…"); repeat(12) { Thread.sleep(30); step(100) }; got += "$look problem" to front(); now("See details"); repeat(6) { Thread.sleep(30); step(100) }; got += "$look details" to front(); scen.close() }; board("report", 3, 7) }
  /** The languages with their flags, in every look, by day and night. */
  fun flags() { for (night in listOf(false, true)) for (look in listOf("OFF", "DMG", "GBC", "GBA", "SGB", "GBP", "CTR")) { org.robolectric.RuntimeEnvironment.setQualifiers(if (night) "+night" else "+notnight")
    if (look == "OFF") start("gbMode" to false, "intro" to "OFF", "language" to "nl") else start("intro" to look, "theme" to look, "language" to "nl", "unlocked" to IntroStyle.entries.drop(1).map { it.name }.toSet())
    toEnd(); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); r.runOnUiThread { vm.openSettings("LOOK") }; step(1500); snap("$look $night"); scen.close() }; board("flags", 2, 7) }
  /** Pop out as a film: each frame a file of its own, evenly over its [Combining.ms]. */
  private fun popFilm(name: String, swings: Boolean) { inLook(IntroStyle.CTR, 9); if (vm.popSwing != swings) vm.togglePopSwing(); r.runOnUiThread { vm.previewCombine() }; step(16); var k = 0
    val dir = java.io.File("out/$name").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
    println("\nPOPMS ${vm.combining?.ms}"); while (vm.combining != null && k < 400) { val b = front(); java.io.File(dir, "%04d.jpg".format(k++)).outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 93, it) }; shadows(1); r.mainClock.advanceTimeBy(16) }
    println("\nPOPFILM " + dir.absolutePath + " " + dir.list()?.size); got += "end" to front(); board(name, 2, 1) }
  fun popFilm() = popFilm("popFilm", false); fun popSwing() = popFilm("popSwing", true)
  /** The Swing switch: there with Pop out, gone with another. */
  fun swingRow() { inLook(IntroStyle.CTR, 9); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); r.runOnUiThread { vm.openSettings("EFFECTS") }; step(1200); toEnd(); toEnd(-500f); snap("Pop out"); println("SWING ${vm.popSwing}"); r.runOnUiThread { vm.togglePopSwing() }; step(500); snap("on"); r.runOnUiThread { vm.pickCombineLook(CombineLook.LAYERS) }; step(500); snap("Layers"); board("swingRow", 2, 3) }
  fun paintIn() { inLook(IntroStyle.GBC, 9); r.runOnUiThread { vm.previewCombine() }; peeks("${vm.combineLookNow}", 20, 130); board("paintIn", 3, 10) }
  /** Scrolls the longest page there is to its end. */
  private fun toEnd(by: Float = 20000f) { r.onAllNodes(androidx.compose.ui.test.hasScrollAction(), useUnmergedTree = true).fetchSemanticsNodes().maxByOrNull { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f }
    ?.let { n -> r.runOnUiThread { n.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.ScrollBy)?.action?.invoke(0f, by) } }; step(500) }
  /** Every Settings page in the 3DS look, at its top and scrolled to its end: the page reaches the bottom, its last row clear of the Back tab. */
  private fun ctrPages(name: String, vararg pages: String) { start("gbMode" to true, "intro" to "CTR", "theme" to "CTR"); hit("Later"); vm.message = null; step(800); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200)
    for (p in pages) { r.runOnUiThread { vm.openSettings(p) }; step(1200); snap("$p top"); toEnd(); snap("$p end"); r.runOnUiThread { vm.openSettings(null) }; step(700) }; snap("list"); board(name, 2, 7) }
  /** Every page, and every Settings page at its top and its end, in one look, with photos on the cartridge and in the library. [look] null: the plain one. */
  private fun walk(look: IntroStyle?) { val n = look?.name ?: "plain"; if (look == null) many(9, "gbMode" to false, "intro" to "OFF") else inLook(look, 9); vm.message = null; step(900); vm.addToLibrary(photos.filter { !it.empty }.take(5)); repeat(12) { Thread.sleep(40); step(300) }
    for (p in Page.entries.filter { it != Page.SETTINGS }) { r.runOnUiThread { vm.wantPage = p }; repeat(5) { Thread.sleep(30); step(300) }; vm.message = null; step(500); snap(p.label) }; sheetOf("walk${n}Pages", 6)
    r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); snap("Settings")
    for (p in listOf("LOOK", "SOUND", "EFFECTS", "PICTURES", "CARTRIDGE", "PHOTOS", "SONGS", "STEREO", "ABOUT")) { r.runOnUiThread { vm.openSettings(p) }; step(1200); snap("$p top"); toEnd(); snap("$p end"); r.runOnUiThread { vm.openSettings(null) }; step(700) }; sheetOf("walk${n}Settings", 8) }
  private fun sheetOf(name: String, cols: Int) { board(name, 2, cols); got.clear() }
  fun walkPlain() = walk(null); fun walkDmg() = walk(IntroStyle.DMG); fun walkGbc() = walk(IntroStyle.GBC); fun walkGba() = walk(IntroStyle.GBA); fun walkSgb() = walk(IntroStyle.SGB); fun walkGbp() = walk(IntroStyle.GBP); fun walkCtr() = walk(IntroStyle.CTR)
  fun ctrPagesA() = ctrPages("ctrPagesA", "LOOK", "SOUND", "EFFECTS"); fun ctrPagesB() = ctrPages("ctrPagesB", "PICTURES", "CARTRIDGE", "PHOTOS", "SONGS", "STEREO", "ABOUT")
  /** The still point: a tap shows its cross, Set point and Cancel put it away, Point turns it on and off; every way to show a fresh one; Swap not beside Cross-eyed. */
  fun stereoPoint() { val app = RuntimeEnvironment.getApplication()
    fun eye(dx: Int) = Bitmap.createBitmap(400, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); val p = android.graphics.Paint(); val rnd = java.util.Random(3); c.drawColor(0xFF88AACC.toInt())
      repeat(150) { p.color = 0xFF000000.toInt() or rnd.nextInt(0xFFFFFF); val x = rnd.nextInt(400) + dx.toFloat(); val y = rnd.nextInt(240).toFloat(); c.drawRect(x, y, x + 20f, y + 20f, p) } }
    fun png(b: Bitmap) = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    val files = listOf("top" to 0, "top_right" to 6).map { (n, dx) -> File(app.cacheDir, "2026-01-02_10-20-30.400_$n.bmp").apply { writeBytes(png(eye(dx))) } }
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "theme" to "DMG"); hit("Later"); r.runOnUiThread { vm.openShared(files.map { Uri.fromFile(it) }) }; repeat(30) { Thread.sleep(30); step(60) }; r.runOnUiThread { if (vm.stereoOpen == null) vm.stereoOpen = vm.stereoFiles.first() }; repeat(12) { Thread.sleep(30); step(60) }
    fun tap() { r.onAllNodes(hasContentDescription("3D photo")).onFirst().performTouchInput { down(center + androidx.compose.ui.geometry.Offset(width * 0.2f, 0f)); up() }; step(400) }
    fun shot(n: String) { println("POINT $n on=${vm.stereoPoint}"); snap(n) }
    shot("opened"); tap(); shot("tapped"); hit("Set point"); step(300); shot("set"); tap(); shot("tapped again"); hit("Cancel"); step(300); shot("cancelled"); hit("Point"); step(300); shot("Point"); hit("Point"); step(300); shot("Point off")
    r.runOnUiThread { vm.pickStereoExport(Stereo.Layout.CROSS) }; step(500); Thread.sleep(300); step(300); shot("cross-eyed"); r.runOnUiThread { vm.stereoFresh = vm.stereoFiles.first() }; step(500); shot("just taken"); board("stereoPoint", 2, 5) }
  /** A fresh install (nothing unlocked, phone features off): the Camera page offers 3D at once, and a shot doesn't bring the 3DS theme. */
  fun cam3dFresh() { start("gbMode" to false); hit("Later"); r.runOnUiThread { vm.wantPage = Page.CAMERA }; step(1500); snap("camera")
    println("CAM3D has3d=${vm.has3d} unlocked=${vm.unlocked}"); hit("3D"); step(1200); snap("3D"); println("CAM3D in3d=${vm.camera3d} unlocked=${vm.unlocked}")
    r.runOnUiThread { vm.wantPage = Page.SETTINGS; vm.openSettings("STEREO") }; step(1200); snap("3D settings"); board("cam3dFresh", 3, 3) }
  /** Camera tapped again and again: cartridge, phone, 3D, round. */
  fun camTap() { val all = IntroStyle.entries.drop(1).map { it.name }.toSet(); RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", all).commit()
    start("gbMode" to false, "phoneCamera" to true); hit("Later"); r.runOnUiThread { vm.wantPage = Page.CAMERA }; step(1500); snap("first")
    for (k in 1..4) { println("CAMERA phone=${vm.phoneSource} 3d=${vm.camera3d} has3d=${vm.has3d}"); hit("Camera"); step(700); snap("tap $k") }; board("camTap", 3, 5) }
  /** The Player's glass cube as it turns, big, middling and small: its front has to be there all the way round. */
  fun glassTurns() { inLook(IntroStyle.GBP, 4); val p = photos.first(); val pic = PhotoRenderer.render(p, vm.palette).asImageBitmap()
    for (sz in listOf(300f, 80f)) for (empty in listOf(false, true)) { val n = 9; val b = Bitmap.createBitmap((n * sz * 1.25f).toInt(), (sz * 1.3f).toInt(), Bitmap.Config.ARGB_8888); b.eraseColor(0xFF0C1838.toInt())
      androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(androidx.compose.ui.unit.Density(2.6f), androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(b.asImageBitmap()), androidx.compose.ui.geometry.Size(b.width.toFloat(), b.height.toFloat())) {
        for (k in 0 until n) { val t = k * 0.18f; drawGlassCube(if (empty) null else pic, 0, 0, pic.width, pic.height, androidx.compose.ui.geometry.Offset((k + 0.5f) * sz * 1.25f, sz * 0.65f), sz, sz * 0.875f, t * 0.6f, t, 1f) } }
      got += "$sz ${if (empty) "empty" else "photo"}, turning" to Bitmap.createScaledBitmap(b, 2400, 2400 * b.height / b.width, false) }
    r.runOnUiThread { vm.addToLibrary(photos.take(12)); vm.wantPage = Page.LIBRARY }; step(2500); vm.message = null; step(300); board("glassTurns", 1, 1); got.clear(); snap("at rest"); board("glassRest", 2, 1) }
  private fun commentLooks(vararg looks: IntroStyle) { val app = RuntimeEnvironment.getApplication()
    for (t in looks) { inLook(t, 3); val f = File(app.cacheDir, "c$t.sav"); f.writeBytes(signedSave(4)); r.runOnUiThread { vm.openSaveFile(Uri.fromFile(f)) }; soak(); val p = photos.first()
      hit(p.title, last = false); soak(20); snap("$t photo")
      // Along to the button, as a finger would swipe the row.
      val row = inFront().filter { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) != null }.maxByOrNull { it.boundsInRoot.top }; r.runOnUiThread { row?.config?.get(androidx.compose.ui.semantics.SemanticsActions.ScrollBy)?.action?.invoke(4000f, 0f) }; step(1500); snap("$t button"); comment("$t window" to "Holiday, day 1!"); snap("$t after"); back(); step(500) } }
  /** The hotspot window in a look: empty, one added, its menu, tried halfway, and written to the opened save. SPOTS lines say what's in the file. */
  private fun spotLooks(vararg looks: Pair<IntroStyle?, String>) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((t, lang) in looks) { val n = t?.name ?: "plain"; val f = File(app.cacheDir, "h$n.sav"); f.writeBytes(signedSave(4)); val old = f.readBytes()
      start("gbMode" to (t != null), "intro" to (t?.name ?: "OFF"), "theme" to (t?.name ?: "DMG"), "language" to lang); hit("Later"); r.runOnUiThread { vm.openSaveFile(Uri.fromFile(f)) }; soak()
      val p = photos[1]; hit(p.title, last = false); soak(20); now("Hotspots"); step(800); snap("$n empty"); hit("Add"); step(300); hit("Add"); step(300)
      runCatching { r.onAllNodes(hasText(tr("Goes to: Nowhere"), ignoreCase = true)).onLast().performClick() }.onFailure { missed += "goes" }; step(500); snap("$n menu"); hit(photos[2].title); step(500)
      runCatching { r.onAllNodes(hasText(tr("Effect: None"), ignoreCase = true)).onLast().performClick() }.onFailure { missed += "effect" }; step(500); hit("Curtain"); step(500)
      val pic = { r.onAllNodes(androidx.compose.ui.test.hasContentDescription(tr(p.title))).onLast() }
      pic().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width * 4f / 16, height * 4f / 14), androidx.compose.ui.geometry.Offset(width * 9f / 16, height * 9f / 14), 300) }; step(400); snap("$n set")
      hit("Try"); step(400); pic().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 9f / 16, height * 9f / 14)); up() }; step(170); got += "$n trying" to front(); step(1200); snap("$n there"); hit("Try"); step(400); hit("Write"); soak(30)
      val d = f.readBytes(); val c = CameraSave(d); println("\nSPOTS $n ${PhotoInfo.hotspots(c.infoBlock(p.slot))} sound ${PhotoInfo.sound(c.infoBlock(p.slot))} changed ${d.indices.filter { d[it] != old[it] }.map { "%X".format(it) }} said ${vm.message}"); snap("$n after"); back(); soak(6) } }
  /** Each of the camera's effects while a hotspot is tried, a picture every 50 ms. */
  fun spotEffects() { val f = File(RuntimeEnvironment.getApplication().cacheDir, "e.sav"); val b = signedSave(3); fun wait(n: Int) = repeat(n) { Thread.sleep(25); step(60) }
    for (k in 0 until 7) { f.writeBytes(b.copyOf().also { d -> PhotoInfo.withHotspots(CameraSave(b).infoBlock(1), listOf(Hotspot(7, 6, null, k, 2)))!!.copyInto(d, 0x3F00) })
      start("gbMode" to false, "intro" to "OFF"); hit("Later"); r.runOnUiThread { vm.openSaveFile(Uri.fromFile(f)) }; wait(12); hit(photos[1].title, last = false); wait(8); now("Hotspots"); step(500); hit("Try"); step(400)
      val n = r.onAllNodes(androidx.compose.ui.test.hasContentDescription(photos[1].title)).onLast()
      n.performTouchInput { down(center); up() }; for (i in 0 until 9) { step(if (k == 3) 80 else 45); got += "${Hotspot.Effect.entries[k].label} $i" to front() }; back(); step(300); back(); soak(6) }
    board("spotEffects", 5, 9) }
  fun spotsA() { spotLooks(null to "en", IntroStyle.DMG to "nl", IntroStyle.GBC to "es"); board("spotsA", 2, 6) }
  fun spotsB() { spotLooks(IntroStyle.SGB to "ja", IntroStyle.GBP to "nl", IntroStyle.CTR to "en"); board("spotsB", 2, 6) }
  fun commentsA() { commentLooks(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA); board("commentsA", 2, 12) }
  fun commentsB() { commentLooks(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR); board("commentsB", 2, 12) }
  /** Tags: from a selection and the viewer, the Library's chips, one that's gone. TAGS lines say what each step did. */
  fun tags() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    fun say(n: String) = println("\nTAGS $n: ${vm.tags.map { (t, k) -> "$t ${k.size}" }} only ${vm.only} shown ${vm.shownOf(vm.libraryPhotos).size} of ${vm.libraryPhotos.size} chips ${vm.filtersOf(vm.libraryPhotos)}")
    start("gbMode" to false, "intro" to "OFF"); hit("Later"); r.runOnUiThread { vm.addToLibrary(photos.take(8)); vm.wantPage = Page.LIBRARY }; repeat(24) { Thread.sleep(40); step(150) }; r.runOnUiThread { vm.message = null; vm.tagging = vm.libraryPhotos.take(3) }; step(500); snap("window, empty")
    // Typed text with a cursor never settles here: both actions are fetched before typing.
    fun type(t: String, shot: String? = null) { val set = r.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onLast().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.SetText].action!!
      val done = r.onAllNodes(hasText("Done", ignoreCase = true) and hasClickAction()).onLast().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!
      r.runOnUiThread { set(androidx.compose.ui.text.AnnotatedString(t)) }; step(300); if (shot != null) snap(shot); r.runOnUiThread { done() }; step(500) }
    fun open(n: Int) { r.runOnUiThread { vm.tagging = vm.libraryPhotos.take(n) }; step(500) }
    type("Holiday"); say("added"); open(2); type("  holiday "); say("same again"); open(3); type("Cats and the garden of my neighbour", "window"); say("long")
    snap("library"); hit("Holiday"); step(500); say("only Holiday"); snap("only one"); hit(vm.shownOf(vm.libraryPhotos)[0].title, last = false); repeat(14) { Thread.sleep(50); step(80) }; snap("viewer"); back(); step(500)
    r.runOnUiThread { vm.tagging = vm.libraryPhotos.take(1) }; step(400); hit("Holiday"); step(200); say("one off"); snap("window with tags"); hit("Done"); step(300)
    r.runOnUiThread { vm.tag(vm.libraryPhotos, "Holiday", false) }; step(300); say("Holiday gone")
    start("gbMode" to false, "intro" to "OFF"); hit("Later"); step(300); say("after a restart"); r.runOnUiThread { vm.toggleFavorite(vm.libraryPhotos.take(2)); vm.tag(vm.libraryPhotos.takeLast(3), "Holiday", true) }
    for (t in listOf("DMG", "SGB", "GBP", "CTR")) { start("gbMode" to true, "intro" to t, "theme" to t); hit("Later"); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; repeat(20) { Thread.sleep(40); step(150) }; snap("library $t"); r.runOnUiThread { vm.tagging = vm.libraryPhotos.take(2) }; step(500); snap("window $t"); hit("Done"); step(400) }
    board("tags", 2, 7) }
  /** Favorites: stars on tiles, only those shown, the star in the viewer and in the bar while picking, in every look. */
  fun favorites() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    var three: List<CameraSave.Photo>? = null
    for (t in listOf(null) + IntroStyle.entries.drop(1)) { val n = t?.name ?: "plain"
      start("gbMode" to (t != null), "intro" to (t?.name ?: "OFF"), "theme" to (t?.name ?: "DMG")); hit("Later"); val ph = three ?: photos.filter { !it.empty }.take(6).also { three = it }
      r.runOnUiThread { vm.addToLibrary(ph); vm.wantPage = Page.LIBRARY }; repeat(20) { Thread.sleep(40); step(150) }; r.runOnUiThread { if (vm.favorites.isEmpty()) vm.toggleFavorite(vm.libraryPhotos.take(5).filterIndexed { i, _ -> i % 2 == 0 }); vm.message = null }; step(400); snap("stars $n")
      hit("Favorites"); step(600); snap("only $n"); println("\nFAV $n shown ${vm.shownOf(vm.libraryPhotos).size} of ${vm.libraryPhotos.size}")
      if (t == null || t == IntroStyle.DMG || t == IntroStyle.GBP || t == IntroStyle.CTR) { r.onAllNodes(androidx.compose.ui.test.hasContentDescription(vm.libraryPhotos.first().title)).onFirst().performClick(); repeat(12) { Thread.sleep(50); step(100) }; snap("viewer $n"); back(); step(700) }
      r.runOnUiThread { vm.only = null } }
    board("favorites", 3, 6) }
  /** A 3D screenshot as Luma3DS saves it (left, right and bottom as files, or zipped), the right eye darker and bluer: opened, lined up, both eyes alike (LIGHT lines). */
  fun stereoPairs() { val app = RuntimeEnvironment.getApplication(); val rnd = java.util.Random(3); val dots = List(150) { intArrayOf(rnd.nextInt(400), rnd.nextInt(240), rnd.nextInt(0xFFFFFF)) }
    fun eye(dx: Int, k: Float) = Bitmap.createBitmap(400, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); val p = android.graphics.Paint()
      fun ink(v: Int) = 0xFF000000.toInt() or ((v shr 16 and 255) * k * 0.95f).toInt().coerceAtMost(255).shl(16) or ((v shr 8 and 255) * k).toInt().coerceAtMost(255).shl(8) or ((v and 255) * k).toInt().coerceAtMost(255)
      c.drawColor(ink(0x88AACC)); for ((x, y, col) in dots) { p.color = ink(col); c.drawRect(x + dx.toFloat(), y.toFloat(), x + dx + 20f, y + 20f, p) } }
    fun png(b: Bitmap) = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    val shot = "2026-01-02_10-20-30.400"; val files = listOf("top" to eye(0, 1f), "top_right" to eye(6, 0.8f), "bot" to eye(50, 0.5f)).map { (n, b) -> File(app.cacheDir, "${shot}_$n.bmp").apply { writeBytes(png(b)) } }
    val zip = File(app.cacheDir, "shots.zip").apply { java.util.zip.ZipOutputStream(outputStream()).use { z -> for (f in files) { z.putNextEntry(java.util.zip.ZipEntry("luma/screenshots/${f.name}")); z.write(f.readBytes()) } } }
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((n, look) in listOf("plain" to null, "3ds" to "CTR")) {
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG"), "stereoOpen" to true); hit("Later")
      r.runOnUiThread { vm.openShared((if (look == null) files else listOf(zip)).map { android.net.Uri.fromFile(it) }) }; repeat(24) { Thread.sleep(80); step(80) }
      println("\nPAIR ${vm.stereoFiles.map { it.name }} asks ${vm.importAsk != null} says ${vm.message}"); snap("opened $n"); step(140); snap("other eye $n")
      hit("Parallel"); step(400); snap("parallel $n"); r.runOnUiThread { vm.stereoOpen = null }; back(); step(800) }
    val (l, r2) = eye(0, 1f) to eye(6, 0.8f); println("\nLIGHT before ${lightOf(l, r2, 6 to 0)?.toList()} after ${lightOf(l, lit(r2, lightOf(l, r2, 6 to 0)), 6 to 0)?.toList()}")
    board("stereoPairs", 2, 3) }
  /** A made-up 3DS video of someone walking by and coming closer: tapped halfway, followed; its GIF and what the depth does (FOLLOW lines). */
  fun stereoFollow() { val app = RuntimeEnvironment.getApplication(); val rnd = java.util.Random(3); val dots = List(260) { intArrayOf(rnd.nextInt(480), rnd.nextInt(240), 0xFF000000.toInt() or rnd.nextInt(0xFFFFFF)) }
    fun apart(t: Int) = 3 + t / 5
    fun eye(t: Int, right: Boolean) = Bitmap.createBitmap(480, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF9FB7C8.toInt()); val p = android.graphics.Paint()
      for ((x, y, col) in dots) { p.color = col; c.drawRect(x - if (right) 2f else 0f, y.toFloat(), x + 14f, y + 14f, p) }
      val x = 60f + t * 4 + if (right) apart(t) else 0; p.color = 0xFFE8C39E.toInt(); c.drawCircle(x + 40, 80f, 30f, p); p.color = 0xFFB03A48.toInt(); c.drawRect(x, 110f, x + 80, 240f, p)
      p.color = 0xFF20242C.toInt(); c.drawCircle(x + 30, 74f, 5f, p); c.drawCircle(x + 52, 74f, 5f, p); c.drawRect(x + 28, 92f, x + 54, 96f, p); p.color = 0xFFF2E9D8.toInt(); for (k in 0 until 5) c.drawRect(x, 120f + k * 24, x + 80, 128f + k * 24, p) }
    val f = File(app.cacheDir, "HNI_0043.AVI"); StereoVideo.AviWriter(f, 480, 240, 50_000).use { w -> for (t in 0 until 60) w.frame(jpeg(eye(t, false)), jpeg(eye(t, true))) }
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((n, look) in listOf("plain" to null, "gb" to "DMG", "3ds" to "CTR")) {
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG"), "stereoOpen" to true); hit("Later")
      r.runOnUiThread { vm.openStereoFiles(listOf(android.net.Uri.fromFile(f))) }; repeat(20) { Thread.sleep(80); step(80) }
      val file = vm.stereoOpen ?: vm.stereoFiles.first(); r.runOnUiThread { vm.setStereoDepth(file, androidx.compose.ui.geometry.Offset((60 + 30 * 4 + 40) / 480f, 84f / 240f), 30); vm.stereoOpen = file }
      hit("3D glasses"); for (k in 1..3) { repeat(12) { Thread.sleep(80); step(80) }; hit("Pause"); step(300); snap("$n $k"); hit("Play") }
      hit("Follow"); repeat(12) { Thread.sleep(80); step(80) }; hit("Pause"); snap("$n not following"); hit("Play"); hit("Follow"); hit("Wiggle GIF"); step(300)
      if (look == null) kotlinx.coroutines.runBlocking { val b = f.readBytes(); val a = StereoVideo.parse(b)!!; val t = vm.stereoTrack(file, b, a, vm.stereoDepth(file), 30)
        println("\nFOLLOW " + (0 until 60 step 6).joinToString { "$it: ${t.dx(it)}/${apart(it)}" } + " at " + (0 until 60 step 6).joinToString { "${Math.round(t.point(it)!!.first * 480)}/${100 + it * 4}" } + " box " + t.box(480, 240).toList())
        File(out, "follow.gif").writeBytes(StereoVideo.gif(b, a, t, 100)) }
      r.runOnUiThread { vm.stereoOpen = null }; back(); step(800) }
    board("stereoFollow", 3, 4) }
  /** The "Make it 3D?" question for made-up pictures: side by side, red / cyan and every other column, found by how they look (plain names), its wiggle caught on both eyes. */
  fun importAsk() { val app = RuntimeEnvironment.getApplication(); val rnd = java.util.Random(4)
    val tex = IntArray(400 * 300) { i -> 60 + (i / 400 / 6 * 37 + i % 400 / 6 * 53) % 120 }; for (k in 0 until 900) { val x = rnd.nextInt(396); val y = rnd.nextInt(296); val v = 40 + rnd.nextInt(200); for (dy in 0 until 4) for (dx in 0 until 4) tex[(y + dy) * 400 + x + dx] = v }
    fun grey(dx: Int, w: Int, h: Int) = IntArray(w * h) { i -> val v = tex[(i / w) % 300 * 400 + ((i % w) + dx).coerceIn(0, 399)]; 0xFF000000.toInt() or (v * 0x010101) }
    fun eye(dx: Int, w: Int, h: Int) = Bitmap.createBitmap(grey(dx, w, h), w, h, Bitmap.Config.ARGB_8888)
    fun png(b: Bitmap) = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    val sbs = Bitmap.createBitmap(640, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawBitmap(eye(0, 320, 240), 0f, 0f, null); c.drawBitmap(eye(6, 320, 240), 320f, 0f, null) }
    val l = grey(0, 400, 300); val rr = grey(6, 400, 300)
    val ana = Bitmap.createBitmap(Stereo.anaglyph(l, rr), 400, 300, Bitmap.Config.ARGB_8888)
    val cols = Bitmap.createBitmap(IntArray(400 * 300) { i -> if (i % 2 == 0) l[i] else rr[i] }, 400, 300, Bitmap.Config.ARGB_8888)
    val files = listOf("one.jpg" to jpeg(sbs), "two.png" to png(ana), "three.png" to png(cols)).map { (n, d) -> File(app.cacheDir, n).apply { writeBytes(d) } }
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((n, look) in listOf("plain" to null, "3ds" to "CTR")) {
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG"), "stereoOpen" to true); hit("Later")
      for (fl in files) { r.runOnUiThread { vm.openShared(listOf(android.net.Uri.fromFile(fl))) }; repeat(10) { Thread.sleep(60); step(60) }
        snap("${fl.name} $n"); r.runOnUiThread { vm.importAsk = null }; step(400) } }
    board("importAsk", 3, 3) }
  /** SD card photos coming in with the read's load-in effect (Pixels, Fly in, Fade), on the Cartridge page, in GB and 3DS looks. */
  fun cardLoad() { val app = RuntimeEnvironment.getApplication()
    fun eye(dx: Int, k: Int) = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF88AACC.toInt() + k * 0x203010); val p = Paint()
      for (i in 0 until 40) { p.color = 0xFF000000.toInt() or ((i + k) * 0x5A3C71 and 0xFFFFFF); c.drawRect((i * 53 % 300 + dx).toFloat(), (i * 37 % 220).toFloat(), (i * 53 % 300 + dx + 22).toFloat(), (i * 37 % 220 + 16).toFloat(), p) } }
    val files = (1..6).map { k -> File(app.cacheDir, "HNI_010$k.MPO").apply { writeBytes(Stereo.mpo(jpeg(eye(0, k)), jpeg(eye(5, k)))) } }
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((n, look, fx) in listOf(Triple("gb pixels", "DMG", "PIXELS"), Triple("gb fly", "DMG", "FLY"), Triple("3ds fade", "CTR", "FADE"))) {
      start("gbMode" to true, "intro" to look, "theme" to look, "stereoOpen" to true, "loadEffect" to LoadEffect.valueOf(fx).ordinal); hit("Later")
      app.filesDir.resolve("card").deleteRecursively()
      r.runOnUiThread { vm.sdOpen = true; vm.wantPage = Page.ALBUM }; step(1500)
      r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.readCardPhotos(files.map { StereoFile(it.name, android.net.Uri.fromFile(it), it.lastModified(), size = it.length()) }) } }
      var at = 0; for (t in listOf(100, 250, 450)) { while (at < t) { Thread.sleep(15); step(25); at += 25 }; Thread.sleep(120); got += "$n $t" to front() }
      repeat(40) { Thread.sleep(40); step(60) }; snap("$n in"); r.runOnUiThread { vm.sdOpen = false } }
    board("cardLoad", 3, 4) }
  /** The SD card's bin: a deleted card photo kept in Handheld Studio (as a delete leaves it), shown marked with Show deleted photos, open with Recover; then the Delete question for a card photo. */
  fun cardBin() { val app = RuntimeEnvironment.getApplication()
    fun eye(dx: Int, k: Int) = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF88AACC.toInt() + k * 0x203010); val p = Paint()
      for (i in 0 until 40) { p.color = 0xFF000000.toInt() or ((i + k) * 0x5A3C71 and 0xFFFFFF); c.drawRect((i * 53 % 300 + dx).toFloat(), (i * 37 % 220).toFloat(), (i * 53 % 300 + dx + 22).toFloat(), (i * 37 % 220 + 16).toFloat(), p) } }
    val files = (1..4).map { k -> File(app.cacheDir, "HNI_020$k.MPO").apply { writeBytes(Stereo.mpo(jpeg(eye(0, k)), jpeg(eye(5, k)))) } }
    val card = File(app.cacheDir, "made-up-card").apply { deleteRecursively() }; val nin = File(card, "DCIM/100NIN03").apply { mkdirs() }; files.forEach { it.copyTo(File(nin, it.name)) }
    org.robolectric.Robolectric.setupContentProvider(TestCard::class.java, "card"); TestCard.root = card; val tree = android.provider.DocumentsContract.buildTreeDocumentUri("card", "card:")
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((n, look) in listOf("plain" to null, "gb" to "DMG", "3ds" to "CTR")) {
      // One deleted an hour ago (between the card's own in age), as deleteCardStereo leaves it.
      val bin = app.filesDir.resolve("card-bin").apply { deleteRecursively() }
      val at = System.currentTimeMillis() - 3_600_000L; val data = Stereo.mpo(jpeg(eye(0, 9)), jpeg(eye(5, 9)))
      bin.resolve("$at-HNI_0205.MPO").apply { mkdirs(); resolve("0").writeBytes(data)
        resolve("meta.txt").writeText("HNI_0205.MPO\tcontent://example/HNI_0205.MPO\t${files[1].lastModified() + 1}\t${data.size}\t0\t$at\nDCIM/100NIN03\tHNI_0205.MPO") }
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG"), "stereoOpen" to true, "showDeleted" to true); hit("Later")
      r.runOnUiThread { vm.useStereoTree(tree) }
      repeat(20) { Thread.sleep(80); step(150) }; snap("card bin $n")
      hit("HNI_0205"); repeat(30) { Thread.sleep(60); step(80) }; snap("binned open $n"); back(); step(800)
      hit("HNI_0202", long = true); step(300); hit("Delete"); step(500); snap("delete asks $n"); hit("Cancel"); step(400) }
    // With the bin on Instant: the careful question, Cancel the big button.
    for ((n, look) in listOf("instant plain" to null, "instant gb" to "DMG", "instant 3ds" to "CTR")) {
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG"), "stereoOpen" to true, "binHours" to 0); hit("Later")
      r.runOnUiThread { vm.useStereoTree(tree) }
      repeat(20) { Thread.sleep(80); step(150) }; hit("HNI_0202", long = true); step(300); hit("Delete"); step(500); snap("delete asks $n"); back(); step(400) }
    board("cardBin", 3, 4) }
  /** The SD card opened on the Cartridge page (one photo there already kept), picking on it, then 3D photos in the Library and one open, in three looks. */
  fun sdCard() { val app = RuntimeEnvironment.getApplication()
    fun eye(dx: Int, k: Int) = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF88AACC.toInt() + k * 0x203010); val p = android.graphics.Paint()
      for (i in 0 until 40) { p.color = 0xFF000000.toInt() or ((i + k) * 0x5A3C71 and 0xFFFFFF); c.drawRect((i * 53 % 300 + dx).toFloat(), (i * 37 % 220).toFloat(), (i * 53 % 300 + dx + 22).toFloat(), (i * 37 % 220 + 18).toFloat(), p) } }
    val files = (1..4).map { k -> File(app.cacheDir, "HNI_000$k.MPO").apply { writeBytes(Stereo.mpo(jpeg(eye(0, k)), jpeg(eye(5, k)))) } }
    // A card as the phone hands one over, read and written the real way: photos (each with the left eye's JPG a 3DS adds), a 2D one, an LSDj save, a song, games.
    val card = File(app.cacheDir, "made-up-card").apply { deleteRecursively() }; val nin = File(card, "DCIM/100NIN03").apply { mkdirs() }
    files.forEachIndexed { k, f -> f.copyTo(File(nin, f.name)); File(nin, f.nameWithoutExtension + ".JPG").writeBytes(jpeg(eye(0, k + 1))) }; File(nin, "HNI_0009.JPG").writeBytes(jpeg(eye(0, 9)))
    File(card, "Music").mkdirs(); File(card, "Music/songs.sav").writeBytes(LsdjSave.empty(LsdjRescue.blank(9)).with(LsdjSave.SongFile("FIRST", 1, LsdjRescue.blank(9)))!!.first.bytes); File(card, "Music/one.lsdsng").writeBytes(LsdjSave.SongFile("ONE", 1, LsdjRescue.blank(9)).bytes()); File(card, "Music/not.sav").writeBytes(ByteArray(0x20000))
    File(card, "Games").mkdirs(); (0 until 12).forEach { File(card, "Games/game$it.gb").writeBytes(ByteArray(0x8000)) }
    org.robolectric.Robolectric.setupContentProvider(TestCard::class.java, "card"); TestCard.root = card; val tree = android.provider.DocumentsContract.buildTreeDocumentUri("card", "card:")
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for ((n, look) in listOf("plain" to null, "gb" to "DMG", "3ds" to "CTR")) {
      start("gbMode" to (look != null), "intro" to (look ?: "OFF"), "theme" to (look ?: "DMG"), "stereoOpen" to true); hit("Later")
      r.runOnUiThread { vm.openStereoFiles(listOf(android.net.Uri.fromFile(files[0]))) }; repeat(12) { Thread.sleep(50); step(48) }; r.runOnUiThread { vm.stereoOpen = null; vm.message = null }
      r.runOnUiThread { vm.wantPage = Page.ALBUM }; step(1500); snap("cartridge $n")
      r.runOnUiThread { vm.useCard(tree); vm.openCard() }; repeat(20) { Thread.sleep(80); step(150) }; snap("card $n")
      println("\nCARD $n photos ${vm.cardStereo.map { it.name }} games ${vm.cardGames.size} songs ${vm.cardSaves.map { it.path + " " + it.kind }} says ${vm.message}")
      hit("HNI_0002", long = true); hit("HNI_0003"); step(300); snap("card picked $n")
      hit("Cancel")
      if (look == null) { r.runOnUiThread { vm.copyToCard(vm.ownStereoFiles) }; repeat(20) { Thread.sleep(80); step(100) }; println("\nCARD copied ${nin.list()!!.sorted()} says ${vm.message}"); val new = vm.cardStereo.firstOrNull { it.name == "HNI_0010.MPO" }
        if (new != null) { r.runOnUiThread { vm.deleteCardStereo(listOf(vm.stereoPhotoOf(new))) }; repeat(20) { Thread.sleep(60); step(100) }; println("\nCARD deleted ${nin.list()!!.sorted()} says ${vm.undoOffer ?: vm.message} left ${vm.cardStereo.map { it.name }} bin ${vm.cardBin.map { it.f.name }}")
          r.runOnUiThread { vm.recoverCard(vm.cardBin.map { it.dir }) }; repeat(20) { Thread.sleep(60); step(100) }; println("\nCARD put back ${nin.list()!!.sorted()} left ${vm.cardStereo.map { it.name }} bin ${vm.cardBin.size}")
          // The card gives out for the photo but not for its JPG: the bin keeps it. No room for the copy: the photo stays.
          val again = { vm.cardStereo.first { it.name == "HNI_0010.MPO" } }
          r.runOnUiThread { vm.deleteCardStereo(listOf(vm.stereoPhotoOf(again()))) }; repeat(20) { Thread.sleep(60); step(100) }
          TestCard.full = ".MPO"; r.runOnUiThread { vm.recoverCard(vm.cardBin.map { it.dir }) }; repeat(20) { Thread.sleep(60); step(100) }; println("\nCARD full ${nin.list()!!.sorted()} bin ${vm.cardBin.size} says ${vm.message}")
          TestCard.full = null; r.runOnUiThread { vm.recoverCard(vm.cardBin.map { it.dir }) }; repeat(20) { Thread.sleep(60); step(100) }; println("\nCARD room again ${nin.list()!!.sorted()} bin ${vm.cardBin.size}")
          val bin = File(app.filesDir, "card-bin"); bin.deleteRecursively(); bin.writeText("x"); r.runOnUiThread { vm.deleteCardStereo(listOf(vm.stereoPhotoOf(again()))) }; repeat(20) { Thread.sleep(60); step(100) }; println("\nCARD no copy ${nin.list()!!.sorted()} says ${vm.message}"); bin.delete() } }
      // A flat one of a console's goes as it is; any other flat file doesn't.
      if (look == null) { val f = File(app.cacheDir, "HNI_0077.JPG").apply { writeBytes(jpeg(eye(0, 77))) }; r.runOnUiThread { vm.copyToCard(listOf(StereoFile(f.name, android.net.Uri.fromFile(f), f.lastModified(), flat = true, size = f.length()))) }; repeat(20) { Thread.sleep(60); step(100) }
        println("\nCARD flat ${nin.list()!!.sorted()} the same ${nin.listFiles()!!.count { it.readBytes().contentEquals(f.readBytes()) }} says ${vm.message}") }
      r.runOnUiThread { vm.wantPage = Page.STEREO }; Thread.sleep(600); step(1500); snap("library $n")
      hit("HNI_0001"); repeat(30) { Thread.sleep(80); step(80) }; snap("viewer $n"); r.runOnUiThread { vm.wantPage = Page.ALBUM }; step(800) }
    board("sdCard", 3, 5) }
  fun stereo() { val mpos = File(out, "../3ds").listFiles { f -> f.name.endsWith(".MPO", true) }!!.sorted()
    for (f in mpos) { val (lj, rj) = Stereo.split(f.readBytes())!!
      val l = android.graphics.BitmapFactory.decodeByteArray(lj, 0, lj.size); val rr = android.graphics.BitmapFactory.decodeByteArray(rj, 0, rj.size)
      val t0 = System.currentTimeMillis(); val (dx, dy) = Stereo.align(luma(l), luma(rr), l.width, l.height)
      println("STEREO ${f.name} ${l.width}x${l.height} shift $dx,$dy in ${System.currentTimeMillis() - t0} ms")
      val (x0, y0, cw, ch) = Stereo.overlap(l.width, l.height, dx, dy).toList()
      val a = Bitmap.createBitmap(l, x0, y0, cw, ch); val b = Bitmap.createBitmap(rr, x0 + dx, y0 + dy, cw, ch)
      File(out, "stereo-${f.nameWithoutExtension}.gif").writeBytes(Merge.gif(2, cw, ch, 140) { k -> IntArray(cw * ch).also { (if (k == 0) a else b).getPixels(it, 0, cw, 0, 0, cw, ch) } })
      File(out, "stereo-${f.nameWithoutExtension}-sbs.jpg").writeBytes(jpeg(sideBySide(l, rr)))
      File(out, "stereo-${f.nameWithoutExtension}-ana.jpg").writeBytes(jpeg(anaglyph(a, b))) }
    for (gb in listOf(true, false)) { start("gbMode" to gb); hit("Later")
      r.runOnUiThread { vm.openStereoFiles(mpos.map { android.net.Uri.fromFile(it) }) }; step(1500); snap("page $gb")
      r.runOnUiThread { vm.stereoOpen = vm.stereoFiles.first() }; Thread.sleep(1500); step(800); snap("dialog $gb")
      hit(Stereo.Layout.GLASSES.label); Thread.sleep(800); step(600); snap("glasses $gb"); back(); step(300) }
    board("stereo", 3, 3) }
  fun songs() { for (gb in listOf(true, false)) { start("gbMode" to gb, "songsUnlocked" to true); hit("Later")
      var sav = LsdjSave.empty(ByteArray(LsdjSave.SONG).also { for (m in listOf(0x1E78, 0x3E80, 0x7FF0)) { it[m] = 'r'.code.toByte(); it[m + 1] = 'b'.code.toByte() } })
      listOf("FIRST", "SUNRISE", "BOSSFITE").forEachIndexed { i, n -> val song = sav.working().song.copyOf(); val rnd = java.util.Random(i.toLong()); repeat(6000 + 4000 * i) { song[rnd.nextInt(0x1E00)] = rnd.nextInt(256).toByte() }
        sav = sav.with(LsdjSave.SongFile(n, i * 7, song))!!.first }
      r.runOnUiThread { vm.openSongsFile(android.net.Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500); snap("songs $gb")
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription("More 01  FIRST")).onFirst().performClick(); step(500); snap("menu $gb")
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription("Delete 01  FIRST")).onLast().performClick(); step(800); snap("delete $gb"); back(); step(300)
      // Kept in Handheld Studio: all of them, then one put back.
      r.runOnUiThread { vm.keepSongs(vm.lsdj!!.songs.map { vm.lsdj!!.file(it.slot) }) }; for (k in 1..30) { Thread.sleep(100); step(100); if (vm.keptSongs.size == 3) break }; vm.message = null; step(300)
      r.runOnUiThread { vm.deleteSong(0) }; Thread.sleep(400); step(600); vm.message = null
      r.onAllNodes(androidx.compose.ui.test.hasScrollToKeyAction()).onLast().performScrollToKey("keptLabel"); step(800); snap("kept $gb")
      r.runOnUiThread { vm.addSongFiles(listOf(vm.keptSongs.first { it.song.name == "FIRST" }.song as LsdjSave.SongFile)) }; Thread.sleep(400); step(600); println("KEPT ${vm.keptSongs.map { it.file.name }} slots ${vm.lsdj!!.songs.map { it.name }} msg ${vm.message}")
      vm.keptSongs.forEach { it.file.delete() }; back() }
    board("songs", 3, 6) }
  /** A made-up LSDj save gone wrong: one song deleted, one damaged; then its header wiped, opened from a file, a song put back into the repaired copy. */
  /** Rename, move, a second save's songs, and each channel as a file (that needs lsdj.gb and prj/a.lsdprj next to the output folder). */
  fun songTools() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    fun save(vararg names: String): LsdjSave { var s = LsdjSave.empty(LsdjRescue.blank(9)); names.forEach { n -> s = s.with(LsdjSave.SongFile(n, 1, LsdjRescue.blank(9).also { b -> n.forEachIndexed { i, c -> b[i] = c.code.toByte() } }))!!.first }; return s }
    fun wait(n: Int = 10) = repeat(n) { Thread.sleep(60); step(100) }
    val f = File(app.cacheDir, "one.sav").apply { writeBytes(save("FIRST", "SUNRISE", "BOSSFITE").bytes) }; val g = File(app.cacheDir, "two.sav").apply { writeBytes(save("SUNRISE", "RAIN", "NIGHT").bytes) }
    fun say(what: String) { println("\nTOOLS $what: ${vm.message} | ${vm.lsdj?.songs?.map { it.name }} | kept ${vm.keptSongs.map { it.song.name + "=" + it.file.name }}"); vm.message = null }
    for (t in listOf(null, IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) { val n = t?.name ?: "plain"
      start("gbMode" to (t != null), "intro" to (t?.name ?: "OFF"), "theme" to (t?.name ?: "DMG"), "songsUnlocked" to true); hit("Later")
      r.runOnUiThread { vm.openSaveFile(android.net.Uri.fromFile(f)) }; wait(); runCatching { r.onAllNodes(androidx.compose.ui.test.hasScrollToKeyAction()).onLast().performScrollToKey("savedLabel") }; step(600)
      hit("02  SUNRISE"); step(800); snap("menu $n"); hit("Rename"); step(800); snap("rename $n"); back(); step(700)
      hit("02  SUNRISE"); step(700); hit("Audio"); step(800); hit("Each channel"); step(400); snap("audio $n"); back(); step(700)
      if (t == null) {
        r.runOnUiThread { vm.moveSong(1, -1) }; wait(); say("up"); r.runOnUiThread { vm.renameSong(2, "BOSS 2") }; wait(); say("renamed"); snap("after")
        r.runOnUiThread { vm.addSongs(listOf(android.net.Uri.fromFile(g))) }; wait(); say("merged"); r.runOnUiThread { vm.addSongs(listOf(android.net.Uri.fromFile(g))) }; wait(); say("again")
        r.runOnUiThread { vm.keepSongs(listOf(vm.lsdj!!.file(0))) }; wait(); vm.message = null; r.runOnUiThread { vm.renameKept(vm.keptSongs.first(), "DAWN") }; wait(); say("kept renamed")
        r.runOnUiThread { vm.addSongFiles(List(40) { LsdjSave.SongFile("MANY$it", 0, LsdjRescue.blank(9)) }) }; wait(); say("too many"); r.runOnUiThread { vm.addSongFiles(listOf(LsdjSave.SongFile("ONEMORE", 0, LsdjRescue.blank(9)))) }; wait(); say("full")
        f.writeBytes(save("FIRST", "SUNRISE", "BOSSFITE").bytes)
        val rom = File(out, "../lsdj.gb"); val sf = File(out, "../prj/a.lsdprj")
        if (rom.exists()) { r.runOnUiThread { vm.useLsdjRom(android.net.Uri.fromFile(rom)) }; wait(20); say("rom"); val song = LsdjSave.readFile(sf.readBytes()); val got = ArrayList<List<android.net.Uri>>()
          for (apart in listOf(false, true)) { val t0 = System.nanoTime(); r.runOnUiThread { vm.songAudio(song, true, 20, apart) { got += it } }; var k = 0; while (got.size < (if (apart) 2 else 1) && k++ < 600) { Thread.sleep(50); step(50) }
            File(app.cacheDir, "share").listFiles()!!.sortedBy { it.name }.forEach { w -> val b = w.readBytes(); val pcm = ShortArray((b.size - 44) / 2); java.nio.ByteBuffer.wrap(b, 44, b.size - 44).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
              println("\nSOUND ${w.name} ${pcm.size / 2 / 44100.0} s peak ${pcm.maxOf { kotlin.math.abs(it.toInt()) }} in ${(System.nanoTime() - t0) / 1_000_000} ms"); w.copyTo(File(out, "../${w.name}"), true) } }
          println("\nLEFT ${File(app.cacheDir, "song").exists()} ${vm.audioProgress}") } } }
    board("songTools", 2, 5) }
  /** The views worked out between the eyes of real photos (3ds/ next to the output folder): left, a quarter, half, three quarters, right. */
  fun stereoViews() { File(out, "../3ds").listFiles()!!.filter { it.extension.equals("mpo", true) }.sortedBy { it.name }.forEach { f ->
      val b = f.readBytes(); val (l, r) = Stereo.eyes(b)?.let { (x, y) -> android.graphics.BitmapFactory.decodeByteArray(x, 0, x.size) to android.graphics.BitmapFactory.decodeByteArray(y, 0, y.size) } ?: return@forEach; val w = l.width; val h = l.height
      fun px(x: Bitmap) = IntArray(w * h).also { x.getPixels(it, 0, w, 0, 0, w, h) }
      val ll = luma(l); val rl = luma(r); val (dx, dy) = Stereo.lineUp(ll, rl, w, h, null, null, null); val t0 = System.nanoTime(); val m = StereoViews.match(ll, rl, w, h, dx, dy); val t1 = System.nanoTime()
      val lp = px(l); val rp = px(r); val v = listOf(.25f, .5f, .75f).map { t -> Bitmap.createBitmap(StereoViews.view(lp, rp, w, h, m, dy, t), w, h, Bitmap.Config.ARGB_8888) }
      println("\nVIEWS ${f.name} $w x $h line $dx,$dy sure ${m.sure} from ${m.left.min()} to ${m.left.max()} match ${(t1 - t0) / 1_000_000} ms views ${(System.nanoTime() - t1) / 1_000_000} ms")
      val lo = m.left.min(); val hi = m.left.max(); got += "${f.name} depth" to Bitmap.createScaledBitmap(Bitmap.createBitmap(IntArray(m.w * m.h) { i -> val g = ((m.left[i] - lo) / (hi - lo).coerceAtLeast(.01f) * 255).toInt(); -0x1000000 or (g * 0x10101) }, m.w, m.h, Bitmap.Config.ARGB_8888), w, h, false)
      got += "1/4" to v[0]; got += "half" to v[1]; got += "3/4" to v[2] }
    board("stereoViews", 1, 4) }
  /** Rotate (four frames) and the star given in the viewer (four), one theme a row. */
  private fun turnStar(vararg looks: IntroStyle?) { for (t in looks) { val n = t?.name ?: "plain"
      if (t == null) start("gbMode" to false, "intro" to "OFF") else inLook(t, 4)
      r.runOnUiThread { vm.favorites = emptySet(); vm.addToLibrary(photos.take(3)); vm.wantPage = Page.LIBRARY }; repeat(16) { Thread.sleep(40); step(150) }; r.runOnUiThread { vm.message = null }
      r.runOnUiThread { vm.toggleFavorite(vm.libraryPhotos.take(1)) }; repeat(2) { step(110); got += "$n tile star $it" to front() }; step(900); r.runOnUiThread { vm.toggleFavorite(vm.libraryPhotos.take(1)) }; step(500)
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription(vm.libraryPhotos.first().title)).onFirst().performClick(); repeat(12) { Thread.sleep(50); step(100) }
      var k = 0; r.runOnUiThread { vm.turnPhoto(vm.libraryPhotos.first()) }; repeat(9) { Thread.sleep(40); step(48); if (it >= 2 && k < 5) got += "$n turn ${k++}" to front() }; step(900)
      r.runOnUiThread { vm.toggleFavorite(vm.libraryPhotos.take(1)) }; repeat(4) { step(100); got += "$n star $it" to front() }; step(600); back(); step(600) }
    board("turnStar" + (looks[0]?.name ?: "plain"), 3, 11) }
  fun turnStarA() = turnStar(null, IntroStyle.DMG)
  fun turnStarB() = turnStar(IntroStyle.GBA, IntroStyle.SGB)
  fun turnStarC() = turnStar(IntroStyle.GBP, IntroStyle.CTR)
  /** The slide show: plain and 3D photos, on by itself, a swipe, a tap that ends it on the photo showing. */
  fun slideShow() { for (t in listOf(null, IntroStyle.DMG, IntroStyle.CTR)) { val n = t?.name ?: "plain"
      start("gbMode" to (t != null), "intro" to (t?.name ?: "OFF"), "theme" to (t?.name ?: "DMG")); hit("Later"); now("Photo 02"); repeat(6) { Thread.sleep(60); step(200) }; snap("viewer $n"); hit("Slide show"); repeat(6) { Thread.sleep(80); step(100) }; snap("first $n")
      repeat(12) { Thread.sleep(40); step(500) }; snap("second $n"); step(100); back(); step(900); snap("after $n") }; board("slideShow", 2, 4) }
  fun slideShow3d() {
    val mpos = File(out, "../3ds").listFiles { f -> f.name.endsWith(".MPO", true) }.orEmpty().sorted()
    if (mpos.isNotEmpty()) for (lay in listOf(null, Stereo.Layout.CROSS)) { val n = lay?.label ?: "wiggle"
      start("gbMode" to true, "intro" to "CTR", "theme" to "CTR"); hit("Later"); vm.stereoExportAs = lay; r.runOnUiThread { vm.openStereoFiles(mpos.map { android.net.Uri.fromFile(it) }) }; step(1500); r.runOnUiThread { vm.wantPage = Page.STEREO }; step(900)
      r.runOnUiThread { vm.stereoOpen = vm.stereoFiles.first() }; repeat(8) { Thread.sleep(200); step(200) }; snap("3D viewer $n"); hit("Slide show"); repeat(10) { Thread.sleep(150); step(60) }; snap("3D $n")
      repeat(14) { Thread.sleep(100); step(500) }; snap("3D next $n"); back(); step(900); snap("3D after $n") }
    board("slideShow3d", 2, 4) }
  fun songRescue() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    var sav = LsdjSave.empty(LsdjRescue.blank(9)); listOf("FIRST", "SUNRISE", "BOSSFITE", "RAIN").forEachIndexed { i, n -> val song = LsdjRescue.blank(9); val rnd = java.util.Random(i.toLong()); repeat(7000) { song[rnd.nextInt(0x1E00)] = rnd.nextInt(256).toByte() }
      sav = sav.with(LsdjSave.SongFile(n, i * 7, song))!!.first }
    val bad = sav.without(1).bytes.copyOf(); val at = LsdjSave.at(sav.songs[2].blocks[2]); for (i in 40 until 512) bad[at + i] = 0
    val wiped = bad.copyOf().also { it.fill(0, LsdjSave.HEADER, LsdjSave.FIRST) }; val f = File(app.cacheDir, "wiped.sav").apply { writeBytes(wiped) }
    for (t in listOf(null, IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) { val n = t?.name ?: "plain"
      start("gbMode" to (t != null), "intro" to (t?.name ?: "OFF"), "theme" to (t?.name ?: "DMG"), "songsUnlocked" to true); hit("Later")
      r.runOnUiThread { vm.openSongsFile(android.net.Uri.parse("content://example/lsdj.sav"), bad) }; repeat(12) { Thread.sleep(60); step(100) }
      runCatching { r.onAllNodes(androidx.compose.ui.test.hasScrollToKeyAction()).onLast().performScrollToKey("foundLabel") }; step(800); snap("found $n")
      if (t == null || t == IntroStyle.DMG) { r.runOnUiThread { vm.openSaveFile(android.net.Uri.fromFile(f)) }; repeat(16) { Thread.sleep(60); step(100) }; snap("wiped $n")
        println("\nRESCUED ${LsdjRescue.found(vm.lsdj!!).map { it.song.name + " " + it.read }} repaired ${vm.songsRepaired} says ${vm.message}")
        r.runOnUiThread { vm.deleteSong(vm.lsdj!!.songs[1].slot) }; repeat(10) { Thread.sleep(60); step(100) }; r.runOnUiThread { vm.putBackSong(LsdjRescue.found(vm.lsdj!!).first()) }; repeat(10) { Thread.sleep(60); step(100) }
        println("\nPUTBACK ${vm.lsdj!!.songs.map { it.name }} left ${LsdjRescue.found(vm.lsdj!!).size} says ${vm.message} original kept ${f.readBytes().contentEquals(wiped)}"); vm.message = null } }
    board("songRescue", 3, 3) }
  /**
   * LSDj songs to audio, with the owner's own ROM and songs (lsdj.gb and prj/ next to the output folder, never in the
   * repo): each played as the working song, written as lsdj_<file>.wav.
   */
  /** LSDj in Handheld Studio: opened on the save, a few keys, then leaving with a change (the question), in each look. */
  fun lsdjEditor() { val rom = File(out, "../lsdj.gb"); val files = File(out, "../prj").listFiles()?.sortedBy { it.name }; if (rom.exists().not() || files.isNullOrEmpty()) { println("EDIT none"); return }
    val app = RuntimeEnvironment.getApplication()
    app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (look in listOf("gb", "plain", "player")) { val gb = look != "plain"; rom.copyTo(File(app.filesDir, "lsdj.gb"), overwrite = true); start("nosave" to true, "gbMode" to gb); hit("Later")
      if (look == "player") { r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(2500); vm.message = null }
      val sav = LsdjSave.empty(LsdjSave.readFile(files[0].readBytes()).song)
      r.runOnUiThread { vm.openSongsFile(Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500)
      r.runOnUiThread { vm.openLsdj() }; for (k in 1..30) { Thread.sleep(100); step(50); if (vm.lsdjMachine != null) break }
      val m = vm.lsdjMachine!!; Thread.sleep(2500); step(100); snap("song $look")
      fun key(b: Int) { m.press(b); Thread.sleep(150); m.press(0); Thread.sleep(250); step(50) }
      key(0x14); key(0x14); snap("phrase $look"); key(0x80); key(0x11); key(0x11); Thread.sleep(300); step(100); snap("edited $look")
      println("EDIT changed=${vm.lsdjChanged()} failed=${m.failed} frames=${m.frames}")
      val d = org.robolectric.shadows.ShadowDialog.getShownDialogs().last { it.isShowing }; r.runOnUiThread { (d as androidx.activity.ComponentDialog).onBackPressedDispatcher.onBackPressed() }
      step(600); snap("ask $look")
      r.runOnUiThread { vm.closeLsdj(false) }; step(400) }
    board("lsdjEditor", 4, 12) }
  /** Songs stays hidden until the LSDj game file is opened; then a new song in LSDj (its own test skipped), quick taps, and what it says when closed in the background. */
  fun lsdjNew() { val rom = File(out, "../lsdj.gb"); if (!rom.exists()) { println("no lsdj.gb"); return }
    val app = RuntimeEnvironment.getApplication(); start(); hit("Later"); val log = StringBuilder()
    fun until(what: String, ms: Long = 40000, ok: () -> Boolean) { val t0 = System.currentTimeMillis(); while (!ok() && System.currentTimeMillis() - t0 < ms) { Thread.sleep(50); step(48) }; log.append("$what ${ok()} after ${System.currentTimeMillis() - t0} ms\n") }
    val sav = File(app.cacheDir, "x.sav").apply { writeBytes(LsdjSave.empty(ByteArray(LsdjSave.SONG)).bytes) }
    r.runOnUiThread { vm.openSaveFile(Uri.fromFile(sav)) }; step(1200); log.append("save only: page shown ${MenuPages.songs}, says ${vm.message}\n"); snap("save opened")
    r.runOnUiThread { vm.openSaveFile(Uri.fromFile(rom)) }; until("unlocked") { MenuPages.songs }; step(1500); snap("game file opened")
    r.runOnUiThread { vm.openLsdj() }; until("new song, first time") { vm.lsdjMachine != null }
    log.append("kept ${app.filesDir.list()!!.toList()}\n"); val m = vm.lsdjMachine!!; Thread.sleep(1500); step(100); snap("new song")
    fun tap(b: Int) { m.press(b); m.press(0) }
    val f0 = m.frames; val t0 = System.currentTimeMillis(); tap(Pad.A); Thread.sleep(200); m.press(Pad.SELECT); m.press(Pad.SELECT or Pad.RIGHT); m.press(0); Thread.sleep(300); tap(Pad.A); Thread.sleep(200); m.press(Pad.SELECT); m.press(Pad.SELECT or Pad.RIGHT); m.press(0); Thread.sleep(300)
    repeat(4) { tap(Pad.A); tap(Pad.DOWN) }; Thread.sleep(600); step(100); snap("4 quick notes"); log.append("frames ${m.frames - f0} in ${System.currentTimeMillis() - t0} ms, failed ${m.failed}\n")
    log.append("changed ${vm.lsdjChanged()}\n"); r.runOnUiThread { vm.closeLsdj(false) }; step(400)
    // With a save open: LSDj goes on with that one, New LSDj song leaves it alone and lands in the kept ones.
    fun check(what: String, ok: Boolean) { if (!ok) println("PAINT FAIL $what") }
    sav.writeBytes(LsdjSave.empty(LsdjSave.readFile(File(out, "../prj").listFiles()!!.minBy { it.name }.readBytes()).song).bytes); r.runOnUiThread { vm.message = null; vm.openSaveFile(Uri.fromFile(sav)) }; until("save open") { vm.lsdj?.let { LsdjSave.songLooksRight(it.bytes.copyOf(LsdjSave.SONG)) } == true }; r.runOnUiThread { vm.wantPage = Page.SONGS }; step(1500); snap("with a save")
    val was = vm.lsdj!!.bytes.copyOf(); val had = vm.keptSongs.size; snap("songs"); hit("Make music"); snap("make music"); hit("LSDj song"); until("new song by its button") { vm.lsdjMachine != null }; check("alone ${vm.machineSong?.name}", vm.machineSong != null); val n = vm.lsdjMachine!!; Thread.sleep(1500); step(100); snap("new beside it")
    n.press(Pad.A); n.press(0); Thread.sleep(300); n.press(Pad.A); n.press(0); Thread.sleep(400); check("changed", vm.lsdjChanged()); r.runOnUiThread { vm.closeLsdj(true) }; until("kept") { vm.keptSongs.size > had }; step(900); snap("kept"); check("kept ${vm.keptSongs.map { it.song.name }}", vm.keptSongs.size == had + 1); check("save left alone", vm.lsdj!!.bytes.contentEquals(was))
    run { val list = r.onAllNodes(androidx.compose.ui.test.hasScrollToKeyAction()).onLast(); list.performScrollToKey("makeLSDj"); step(500); fun y(m: androidx.compose.ui.test.SemanticsMatcher) = r.onAllNodes(m).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top
      val head = y(hasText("LSDj", ignoreCase = true)); val k = vm.keptSongs.first { it.song is LsdjSave.SongFile }; val song = r.onAllNodes(hasContentDescription(tr("Play") + " " + k.song.title.ifBlank { tr("(no name)") })).fetchSemanticsNodes().map { it.boundsInRoot.top }; snap("its place"); check("under LSDj $head $song", head != null && song.any { it > head }) }
    hit("LSDj"); until("the save's") { vm.lsdjMachine != null }; check("on the save", vm.machineSong == null); r.runOnUiThread { vm.closeLsdj(false) }; step(400); println("PAINT lsdjNew done, no words for ${missed - "Later"}")
    File(out, "lsdjNew$tag.txt").writeText(log.toString()); board("lsdjNew", 3, 4) }
  /** LSDj's own screens drawn by MiniGb (owner's lsdj.gb next to the output folder): boot, then each screen by its keys. */
  fun lsdjScreen() {
    val f = File(out, "../lsdj.gb"); if (!f.exists()) { println("no lsdj.gb"); return }
    val romBytes = f.readBytes(); val h = SgbBorder.Header(romBytes)
    val p = LsdjPlayer(romBytes.size / 0x4000, h.type) { n -> romBytes.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }
    val sf = File(out, "../prj").listFiles()?.sortedBy { it.name }?.first() ?: return
    val gb = MiniGb(romBytes.size / 0x4000, h.type) { n -> romBytes.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }
    gb.apu = GbApu(); gb.draws = true
    LsdjSave.empty(LsdjSave.readFile(sf.readBytes()).song).bytes.copyInto(gb.saveRam)
    val shots = ArrayList<Pair<String, IntArray>>()
    fun shot(n: String) { val shade = intArrayOf(0xFFE0F0D0.toInt(), 0xFF88C070.toInt(), 0xFF346856.toInt(), 0xFF081820.toInt()); shots += n to IntArray(160 * 144) { shade[gb.screen[it].toInt()] } }
    p.run(gb, 3.0); shot("boot")
    run { p.press(gb, 8); repeat(3) { val t0 = System.nanoTime(); p.run(gb, 10.0); gb.apu!!.drain(); println("SPEED 10 s of Game Boy (playing, drawn) in ${(System.nanoTime() - t0) / 1_000_000} ms") }; p.press(gb, 8) }
    fun key(b: Int, n: String) { p.press(gb, b); p.run(gb, 0.3); gb.apu!!.drain(); shot(n) }
    val R = 0x10; val L = 0x20; val U = 0x40; val D = 0x80; val A = 1; val B = 2; val SEL = 4; val ST = 8
    key(SEL or R, "chain"); key(SEL or R, "phrase"); key(SEL or R, "instr"); key(SEL or D, "table"); key(SEL or U, "back")
    key(SEL or L, "phrase2"); key(D, "down"); key(A or R, "edit")
    val cols = 4; val rows = (shots.size + cols - 1) / cols
    val sheet = Bitmap.createBitmap(cols * 170, rows * 154, Bitmap.Config.ARGB_8888); sheet.eraseColor(0xFF666666.toInt())
    shots.forEachIndexed { i, (n, px) -> sheet.setPixels(px, 0, 160, (i % cols) * 170 + 5, (i / cols) * 154 + 5, 160, 144); println("SHOT $i $n") }
    File(out, "lsdjScreen.png").outputStream().use { Bitmap.createScaledBitmap(sheet, sheet.width * 3, sheet.height * 3, false).compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
  /** [song] all at once. */
  private fun LsdjPlayer.render(sav: ByteArray, maxSeconds: Int, onePass: Boolean = false): ShortArray { val parts = ArrayList<ShortArray>(); val l = song(sav).record(maxSeconds, onePass = onePass) { parts += it }
    val all = ShortArray(parts.sumOf { it.size }); var o = 0; parts.forEach { it.copyInto(all, o); o += it.size }; return SongAudio.Pcm.of(all, GbRecorder.RATE, l.frames, l.fade).read(0, l.frames) }
  fun lsdjRender() {
    val f = File(out, "../lsdj.gb"); if (!f.exists()) { println("no lsdj.gb"); return }
    val romBytes = f.readBytes(); val h = SgbBorder.Header(romBytes)
    val p = LsdjPlayer(romBytes.size / 0x4000, h.type) { n -> romBytes.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }
    val fresh = LsdjSave.empty().bytes
    // Real songs (.lsdsng / .lsdprj next to the output folder, in prj/), each as the working song.
    File(out, "../prj").listFiles()?.sortedBy { it.name }?.forEach { sf ->
      val song = runCatching { LsdjSave.readFile(sf.readBytes()) }.getOrElse { e -> println("${sf.name}: ${e.message}"); return@forEach }
      println("${sf.name}: ${song.name} v${song.version}")
      val sav = fresh.copyOf(); song.song.copyInto(sav, 0)
      val t0 = System.nanoTime()
      val pc = p.render(sav, maxSeconds = 45)
      println("  ${pc.size / 2 / GbRecorder.RATE} s audio in ${(System.nanoTime() - t0) / 1_000_000} ms, peak ${pc.maxOfOrNull { kotlin.math.abs(it.toInt()) }}")
      File(out, "lsdj_${sf.nameWithoutExtension}.wav").writeBytes(GbApu.wav(pc, GbRecorder.RATE))
      val t1 = System.nanoTime(); val once = p.render(sav, maxSeconds = 300, onePass = true)
      println("  one pass: ${once.size / 2.0 / GbRecorder.RATE} s in ${(System.nanoTime() - t1) / 1_000_000} ms")
      File(out, "lsdj_${sf.nameWithoutExtension}_once.wav").writeBytes(GbApu.wav(once, GbRecorder.RATE))
      val hum = ArrayList<Short>(); p.song(sav).stream(maxSeconds = 20, hum = { true }) { c, _ -> c.forEach { hum += it } }
      File(out, "lsdj_${sf.nameWithoutExtension}_hum.wav").writeBytes(GbApu.wav(hum.toShortArray(), GbRecorder.RATE))
    }
  }
  /** The same song as a Game Boy and as a Color: the pitch must match (lsdj.gb and prj/ next to the output folder). */
  fun lsdjPitch() {
    val f = File(out, "../lsdj.gb"); if (!f.exists()) { println("no lsdj.gb"); return }
    val romBytes = f.readBytes(); val h = SgbBorder.Header(romBytes)
    val sf = File(out, "../prj").listFiles()?.minByOrNull { it.name } ?: return
    val song = LsdjSave.readFile(sf.readBytes()); val sav = LsdjSave.empty().bytes.copyOf(); song.song.copyInto(sav, 0)
    for (c in listOf(false, true)) {
      val p = LsdjPlayer(romBytes.size / 0x4000, h.type, color = c) { n -> romBytes.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }
      val pc = p.render(sav, maxSeconds = 15)
      File(out, "pitch_${if (c) "color" else "dmg"}.wav").writeBytes(GbApu.wav(pc, GbRecorder.RATE))
    }
  }
  fun epson() = vm.addPrinter(SavedPrinter(PrinterModel.EPSON, "Receipt printer", "192.0.2.10", 9100, PrinterModel.EPSON.media.first().id))
  /** Settings → Backup of Handheld Studio, and what a backup asks before it's put back. */
  private fun backupIn(vararg p: Pair<String, Any>) { start(*p); hit("Later"); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(900); r.runOnUiThread { vm.openSettings("ABOUT") }; step(900); snap("page")
    vm.restoreAsk = android.net.Uri.parse("file:///none") to AppBackup.About(1_790_000_000_000, 312, 8, 3, 1); step(900); snap("ask"); vm.restoreAsk = null; step(700) }
  /** Whose work it builds on, and a licence. */
  fun credits() { backupIn("gbMode" to false); toEnd(); got += "page" to front(); hit("Everyone and licenses"); step(500); got += "plain" to front(); hit("MIT", last = true); step(400); got += "MIT" to front(); back(); step(300); got += "back" to front(); back(); step(400); got += "closed" to front()
    for (t in listOf(IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) { inLook(t, 0); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(900); r.runOnUiThread { vm.openSettings("ABOUT") }; step(900); toEnd(); hit("Everyone and licenses"); step(500); got += "$t" to front() }
    board("credits", 2, 8) }
  fun backupAll() { backupIn("gbMode" to false); val three = photos.filter { !it.empty }.take(3); for (t in listOf(IntroStyle.DMG, IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)) { inLook(t, 0); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(900); r.runOnUiThread { vm.openSettings("ABOUT") }; step(900); snap("$t page")
      vm.restoreAsk = android.net.Uri.parse("file:///none") to AppBackup.About(1_790_000_000_000, 312, 8, 3, 1); step(900); snap("$t ask"); vm.restoreAsk = null; step(700) }
    // For real: kept, thrown away, put back.
    val lib = File(act.filesDir, "library"); r.runOnUiThread { vm.addToLibrary(three) }; repeat(80) { if (lib.list().orEmpty().count { it.endsWith(".gbcl") } < 3) { Thread.sleep(50); step(100) } }; val f = File(act.cacheDir, "all.zip")
    f.outputStream().use { AppBackup.write(act.filesDir, act.getSharedPreferences("settings", 0).all, it) }; val had = lib.list()!!.count { it.endsWith(".gbcl") }; lib.deleteRecursively()
    var again = 0; vm.restart = { again++ }; r.runOnUiThread { vm.openSaveFile(android.net.Uri.fromFile(f)) }; repeat(20) { Thread.sleep(50); step(50) }; val asked = vm.restoreAsk?.second
    hit("Restore"); repeat(40) { Thread.sleep(50); step(50) }
    println("\nRESTORE had $had asked $asked back ${lib.list()?.count { it.endsWith(".gbcl") }} restarts $again says ${act.getSharedPreferences("settings", 0).getString("restored", null)}")
    board("backupAll", 3, 5) }
  fun settings() { start("phoneCamera" to true); hit("Later"); toPage("SETTINGS"); for (n in listOf("Language", "Look", "Palettes", "Sound & feel", "Effects", "Photos & library", "Cartridge", "3D", "About")) { hit(n); snap(n); back() }; board("settings", 3, 9) }
  fun popups() { start(*oldBorders); hit("Later"); epson(); step(200); hit(photos[0].title, last = false); snap("viewer"); hit("Frame"); snap("frames"); hit("My border"); hit("Edit border"); snap("border"); hit("Cancel"); hit("Palette"); snap("palettes")
    hit("Print"); Thread.sleep(500); snap("print"); back(); back(); back()
    hit("Save all"); snap("save all"); back(); for (i in 0..2) if (i == 0) hit(photos[i].title, false, true) else hit(photos[i].title, false); snap("selected"); hit("Combine colors"); snap("combine"); back()
    hit("Delete"); snap("delete"); back(); hit("Merge…"); snap("merge"); hit("Animation"); snap("animation"); back(); back(); hit("Share all"); snap("share"); board("popups", 3, 6) }
  fun more() { start("phoneCamera" to true); vm.addToLibrary(photos.take(4)); step(3000); hit("MENU", last = false); step(900); hit("Erase the cartridge…"); step(700); snap("erase"); back(); hit("MENU", last = false); step(900); hit("Put a backup on the cartridge…"); snap("write"); back()
    toPage("Camera"); hit("Phone camera"); snap("phone camera"); toPage("Library"); step(3000); hit("From printer…"); snap("from printer"); back(); hit(vm.libraryPhotos[0].title, false); snap("library viewer"); back()
    hit(vm.libraryPhotos[1].title, false, true); snap("library selected"); board("more", 3, 6) }
  /** A backup being written: its photos hop into the port. */
  fun restore() { start(); val w = kotlinx.coroutines.CompletableDeferred<Boolean>(); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(3).mapIndexed { i, p -> CameraSave.Photo(CameraSave.RESTORE_BASE + i, -1, p.width, p.height, p.pixels, false, false) }, move = false, toCart = true, result = w) }
    sheet("restore", 24, 100) }
  fun send(n: Int, name: String) { start(); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(9), move = false, count = n) }; sheet(name, 32, 90) }
  fun sendFew() = send(4, "sendFew")
  fun sendBox() = send(14, "sendBox")
  fun sendSack() = send(30, "sendSack")
  fun unpack() { start(); vm.addToLibrary(photos.take(5)); step(3000); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; sheet("unpack", 32, 90) }
  /** The page and an open pop-up over it, as on screen. */
  fun both(): Bitmap { val b = frame().copy(Bitmap.Config.ARGB_8888, true); org.robolectric.shadows.ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }?.window?.decorView?.let { d -> if (d.width > 0) android.graphics.Canvas(b).let { c -> c.drawColor(0x60000000); d.draw(c) } }; return b }
  /** The Library's own bar and questions. */
  fun libpops() { start(); hit("Later"); vm.addToLibrary(photos.take(4)); step(3000); toPage("Library"); step(5000); snap("library"); val t = vm.libraryPhotos.map { it.title }; hit(t[0], false, true); hit(t[1], false); hit(t[2], false); snap("selected")
    hit("Print"); snap("no printer"); back(); hit("Put on cartridge"); snap("put"); back(); hit("Remove"); step(1500); snap("removed"); toPage("Library"); hit(vm.libraryPhotos[0].title, false); snap("viewer"); board("libpops", 3, 6) }
  fun popupsPlain() { start("gbMode" to false, *oldBorders); hit("Later"); epson(); step(200); hit(photos[0].title, last = false); snap("viewer"); hit("Frame: My border"); snap("frames"); hit("Edit border"); snap("border"); hit("Cancel"); hit("Print"); Thread.sleep(500); snap("print"); back(); back()
    hit("Save all"); snap("save all"); back(); hit(photos[0].title, false, true); hit(photos[1].title, false); hit(photos[2].title, false); snap("selected"); hit("Combine colors"); snap("combine"); back(); hit("Delete"); snap("delete"); back(); hit("Merge…"); snap("merge"); back(); board("popupsPlain", 3, 5) }
  /** Opening a photo out of its tile, and closing it. */
  fun open() { start(); hit("Later"); r.mainClock.autoAdvance = false
    r.onAllNodes(hasClickAction() and hasContentDescription(photos[4].title)).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    for (i in 0 until 10) { step(33); got += "$i" to both() }; step(600); Thread.sleep(300); step(100); got += "open" to both()
    val d = org.robolectric.shadows.ShadowDialog.getShownDialogs().last { it.isShowing }; r.runOnUiThread { (d as androidx.activity.ComponentDialog).onBackPressedDispatcher.onBackPressed() }
    for (i in 0 until 9) { step(33); got += "c$i" to both() }; board("open", 5, 10) }
  /** The viewer opening from a tile with a Super Game Boy border on: the photo grows, the border unfolds round it. */
  fun growBorder() { withBorders(); r.mainClock.autoAdvance = false
    r.onAllNodes(hasClickAction() and hasContentDescription(photos[4].title)).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    for (i in 0 until 14) { step(40); got += "$i" to both() }; step(600); Thread.sleep(300); step(100); got += "open" to both(); board("growBorder", 5, 15) }
  /** Photos from the library into an opened backup. */
  fun toFile() { start(); hit("Later"); vm.addToLibrary(photos.take(5)); step(3000); toPage("Library"); step(6000); vm.message = null
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(vm.libraryPhotos.take(3), move = false, toFile = true) }; sheet("toFile", 32, 90) }
  /** Every action for real on an opened backup: which animation plays, what it says, and what's in the file after. */
  fun actions() {
    start(); hit("Later"); val log = StringBuilder(); val file = File(RuntimeEnvironment.getApplication().cacheDir, "demo.sav")
    fun act(name: String, ms: Long = 4000, what: () -> Unit) {
      vm.message = null; vm.undoOffer = null; val seen = LinkedHashSet<String>(); what(); var t = 0L
      while (t < ms) { step(48); t += 48
        vm.sending?.let { seen += (if (it.toCart) "fly to port" else if (it.toFile) "fly to Cartridge" else "fly to Library") + " x" + it.photos.size + "/" + it.count }
        vm.combining?.let { seen += "combine" }; vm.splitting?.let { seen += "split" }; vm.wiping?.let { seen += "wipe" }
        vm.saving?.let { seen += "save " + it.kind + " x" + it.photos.size }
        if (vm.reviving.isNotEmpty()) seen += "return " + vm.reviving; if (vm.exploding.isNotEmpty()) seen += (if (vm.stamping) "stamp " else "explode ") + vm.exploding
        (vm.message ?: vm.undoOffer)?.let { seen += "“$it”" }
        if (vm.arrivalPlaying.isNotEmpty()) seen += "arrive x" + vm.arrivalPlaying.size; if (vm.menuPeek) seen += "menu:" + vm.landPage }
      val disk = CameraSave(file.readBytes()).photos.count { !it.deleted && !it.empty }
      log.append(name.padEnd(34) + seen.joinToString(" > ").ifEmpty { "-" } + " | " + (vm.message ?: vm.undoOffer) + " | shown " + (vm.save?.activeCount) + " file " + disk + " lib " + vm.library.count { it.binnedAt == null } + "\n"); File(out, "actions.txt").writeText(log.toString()) }
    act("keep 1") { vm.addToLibrary(photos.take(1)) }
    act("keep same again") { vm.addToLibrary(photos.take(1)) }
    act("keep 4 (1 there already)") { vm.addToLibrary(photos.take(4)) }
    act("bin 1 of library") { vm.removeFromLibrary(vm.libraryPhotos.take(1)) }
    act("keep all (1 in bin)") { vm.addToLibrary(photos) }
    act("put 1, no info block") { vm.putOnCamera(vm.libraryPhotos.take(1)) }
    act("delete 2") { vm.deletePhotos(photos.take(2)) }
    act("undo") { vm.undoDelete() }
    act("delete 3") { vm.deletePhotos(photos.take(3)) }
    vm.toggleShowDeleted(); step(200)
    act("recover 1") { vm.recoverPhotos(vm.save!!.photos.filter { it.deleted && !it.empty }.take(1)) }
    act("delete 1 forever") { vm.forgetPhotos(vm.save!!.photos.filter { it.deleted && !it.empty }.take(1)) }
    // A save the Game Boy wrote itself has its mark in every slot.
    file.writeBytes(file.readBytes().also { b -> for (s in 0 until 30) for (o in listOf(0xF55, 0xF55 + 0x5C)) "Magic".toByteArray().copyInto(b, 0x2000 + s * 0x1000 + o) })
    vm.openSaveFile(Uri.fromFile(file)); step(1500)
    act("put 1") { vm.putOnCamera(vm.libraryPhotos.take(1)) }
    act("put 3") { vm.putOnCamera(vm.libraryPhotos.take(3)) }
    act("save 1") { vm.savePhoto(photos[0]) }
    act("save original") { vm.saveOriginal(photos[0]) }
    act("save all") { vm.saveAll(photos) }
    act("save all again") { vm.saveAll(photos) }
    act("back up") { vm.exportSav() }
    val f = setter("setLostLeft")
    fun lose(n: Int) = f.invoke(vm, (0 until n).map { i -> CameraSave.Photo(CameraSave.LOST_BASE + i, -1, 128, 112, shot(20 + i), deleted = false, empty = false, label = "Overwritten $i") to 1 })
    lose(2); step(300)
    act("put back 1 overwritten") { vm.putBack(vm.lost.take(1)) }
    act("remove 1 overwritten") { vm.forgetLost(vm.lost.take(1)) }
    var k = 40; while (vm.save!!.activeCount < 30) { val n = minOf(5, 30 - vm.save!!.activeCount); lose(5); f.invoke(vm, (0 until n).map { i -> CameraSave.Photo(CameraSave.LOST_BASE + i, -1, 128, 112, shot(k + i).also { it[0] = (k % 4).toByte(); it[1] = (k / 4 % 4).toByte(); it[2] = i.toByte().rem(4).toByte(); it[3] = (i / 4).toByte() }, deleted = false, empty = false) to 1 }); k += 5; val had = vm.save!!.activeCount; vm.putBack(vm.lost); step(2500); if (vm.save!!.activeCount == had) { log.append("stuck: " + vm.message + "\n"); break } }
    act("put 1 when full") { vm.putOnCamera(vm.libraryPhotos.take(1)) }
    lose(1); step(100)
    act("put back when full") { vm.putBack(vm.lost) }
    toPage("Library"); step(4000)
    act("on Library: keep new", 6000) { vm.addToLibrary(vm.save!!.photos.filter { !it.empty && !it.deleted }.takeLast(12)) }
    act("on Library: put 1 when full") { vm.putOnCamera(vm.libraryPhotos.take(1)) }
    act("on Library: bin 2") { vm.removeFromLibrary(vm.libraryPhotos.filter { !it.deleted }.take(2)) }
    act("on Library: undo") { vm.undoDelete() }
    act("on Library: bin 1") { vm.removeFromLibrary(vm.libraryPhotos.filter { !it.deleted }.take(1)) }
    act("on Library: delete forever") { vm.forgetPhotos(vm.libraryPhotos.filter { it.deleted }.take(1)) }
  }
  fun printing(n: Int, name: String) { start(); hit("Later"); vm.previewPrint(); step(16)
    val f = setter("setPrinting"); f.invoke(vm, Printing(photos.take(n))); sheet(name, 24, if (n == 1) 66 else 120) }
  fun print1() = printing(1, "print1")
  fun print3() = printing(3, "print3")
  /** The envelope up close: open, filling, shaken. */
  fun envelope() { start(); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(4), move = false) }; sheet("envelope", 24, 60) }
  fun gulp() { start("bundleLook" to 1); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(4), move = false) }; sheet("gulp", 24, 90) }
  /** The flap up close, 24 ms a frame: [from] ms in. */
  fun flap(name: String, from: Long, n: Int = 24) { step(from); var o: Bitmap? = null; lateinit var c: android.graphics.Canvas
    for (i in 0 until n) { val f = frame(); val x = f.width / 4; val w = f.width / 2; val h = f.width * 6 / 10
      if (o == null) { o = Bitmap.createBitmap(8 * (w / 2 + 6), (n / 8) * (h / 2 + 6), Bitmap.Config.ARGB_8888); c = android.graphics.Canvas(o) }
      c.drawBitmap(Bitmap.createScaledBitmap(Bitmap.createBitmap(f, x, 0, w, h), w / 2, h / 2, true), ((i % 8) * (w / 2 + 6)).toFloat(), ((i / 8) * (h / 2 + 6)).toFloat(), null); step(24) }
    File(out, name + tag + ".png").outputStream().use { o!!.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  fun flapShut() { start(); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(4), move = false) }; flap("flapShut", 820) }
fun flapOpen() { start(); hit("Later"); vm.addToLibrary(photos.take(5)); step(3000); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; var t = 0; while (vm.arrivalPlaying.isEmpty() && t++ < 200) step(16); flap("flapOpen", 480, 32) }
  /** Every bundle by how much is in it: shut, and open with the photos in. */
  fun stuffed() { start(); val pal = vm.palette; val shades = List(4) { androidx.compose.ui.graphics.Color(pal.argb(it)) }
    val pics = photos.take(9).map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() }
    val counts = listOf(2, 4, 7, 10, 11, 15, 20, 21, 25, 30); val cw = 640; val ch = 800; val b = Bitmap.createBitmap(5 * cw, 4 * ch, Bitmap.Config.ARGB_8888); android.graphics.Canvas(b).drawColor(0xFFF0F0F0.toInt())
    val cell = 4f; val photo = androidx.compose.ui.geometry.Size(320f, 280f)
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(android.graphics.Canvas(b)), androidx.compose.ui.geometry.Size(b.width + 0f, b.height + 0f)) {
      counts.forEachIndexed { i, n -> for (o in 0..1) { val k = Bundle.of(n); val w = round(photo.width * k.wide / cell) * cell; val h = round(photo.height * k.high / cell) * cell
        val at = androidx.compose.ui.geometry.Offset(round((i % 5 * cw + (cw - w) / 2) / cell) * cell, ((i / 5 * 2 + o) * ch + 176f)); val m = min(n, 9)
        drawBundle(k, shades, at, w, h, cell, open = o.toFloat(), down = false, full = Bundle.stuffed(n)) { if (o == 1) for (q in m - 1 downTo 0) drawPhoto(pics[q], androidx.compose.ui.geometry.Offset(at.x + w / 2 + fan(q, m, 320f), at.y + 140 - peek(q, m, 280f)), photo, cell, shades[3]) } } } }
    File(out, "stuffed$tag.png").outputStream().use { Bitmap.createScaledBitmap(b, b.width * 5 / 8, b.height * 5 / 8, true).compress(Bitmap.CompressFormat.PNG, 100, it) } }
  fun unpackMany() { start(); hit("Later"); vm.addToLibrary((0 until 26).map { i -> CameraSave.Photo(200 + i, -1, 128, 112, shot(i).also { it[0] = (i % 4).toByte(); it[1] = (i / 4 % 4).toByte(); it[2] = (i / 16).toByte() }, deleted = false, empty = false, label = "Made up $i") })
    step(4200); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; var t = 0; while (vm.arrivalPlaying.isEmpty() && t++ < 200) step(16); sheet("unpackMany", 32, 90) }
  fun mailOpen() { start(); hit("Later"); vm.addToLibrary(fresh(24)); step(4200); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; var t = 0; while (vm.arrivalPlaying.isEmpty() && t++ < 200) step(16); flap("mailOpen", 480, 24) }
  fun gulpTurn() { start("bundleLook" to 1); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(4), move = false) }; flap("gulpTurn", 1240, 24) }
  /** The tall mailer folding shut, close up. */
  fun mailShut() { start(); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend((0 until 25).map { photos[it % photos.size] }, move = false) }; flap("mailShut", 820) }
  /** [what] started, then interrupted in every way at every moment: anything still hanging [settle] ms later is a bug. */
  fun interrupted(name: String, moments: List<Long>, library: Boolean = false, prepare: () -> Unit = {}, what: () -> Unit) {
    start("phoneCamera" to true); hit("Later"); val log = StringBuilder(); var n = 0
    val ways = linkedMapOf<String, () -> Unit>("nothing" to { }, "back" to { back() }, "Library" to { toPage("Library") }, "Cartridge" to { toPage("Cartridge") }, "Camera" to { toPage("Camera") }, "Settings" to { toPage("Settings") },
      "menu" to { hit("MENU", last = false); step(300); back() }, "again" to { what() }, "plain look" to { vm.toggleGbMode(); step(400); vm.toggleGbMode() },
      "recreate" to { scen.recreate(); scen.onActivity { act = it } }, "away" to { scen.moveToState(androidx.lifecycle.Lifecycle.State.CREATED); step(3000); scen.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED) })
    for ((w, f) in ways) for (at in moments) { missed.clear()
      try { if (!vm.gbMode) vm.toggleGbMode(); home(); toPage(if (library) "Library" else "Cartridge"); missed.clear(); prepare(); step(200); vm.message = null; vm.undoOffer = null
        val had = vm.library.size; what(); step(at); f(); var t = 0; val left = { listOfNotNull("sending".takeIf { vm.sending != null }, "combining".takeIf { vm.combining != null }, "splitting".takeIf { vm.splitting != null }, "printing".takeIf { vm.printing != null }, "saving".takeIf { vm.saving != null }, "wiping".takeIf { vm.wiping != null },
          "exploding".takeIf { vm.exploding.isNotEmpty() }, "reviving".takeIf { vm.reviving.isNotEmpty() }, "menu".takeIf { vm.menuPeek }, "extra".takeIf { vm.extra != null }, "frames".takeIf { vm.framesOut != null || vm.framesDue.isNotEmpty() }, "parcel".takeIf { Parcel.busy }, "shots".takeIf { vm.shots.isNotEmpty() }, "page".takeIf { vm.pageTurn != null || vm.pageSwap != null }, "deleted".takeIf { vm.deletedTurn != 0 }, "arrivals ${vm.arrivals.size}".takeIf { vm.arrivals.isNotEmpty() }, "arriving ${vm.arrivalPlaying.size}".takeIf { vm.arrivalPlaying.isNotEmpty() }) }
        while (left().isNotEmpty() && t < 14000) { step(96); t += 96 }
        val bad = left(); log.append((if (bad.isEmpty()) "ok   " else "HANGS") + " $w @$at".padEnd(20) + " settled $t, library +" + (vm.library.size - had) + ", " + (vm.message ?: vm.undoOffer) + " " + bad.joinToString() + (if (missed.isEmpty()) "" else " missed " + missed) + "\n")
      } catch (e: Throwable) { log.append("CRASH $w @$at " + e + "\n" + e.stackTrace.take(6).joinToString("\n") + "\n") }
      File(out, "int_$name.txt").writeText(log.toString()); step(600); n++ } }
  /** Out of whatever is open, back to a page with the menu on it. */
  fun home() { var k = 0; while (k++ < 4 && r.onAllNodes(hasText("MENU") and hasClickAction()).fetchSemanticsNodes().isEmpty()) back() }
  fun fresh(n: Int): List<CameraSave.Photo> = List(n) { i -> val u = uniq++; CameraSave.Photo(200 + i, -1, 128, 112, shot(u % 20).also { p -> for (b in 0 until 8) p[b] = (u shr (2 * b) and 3).toByte() }, deleted = false, empty = false, label = "Made up $u") }
  var uniq = 1
  fun intKeep1() = interrupted("keep1", listOf(300, 1500, 2700)) { vm.addToLibrary(fresh(1)) }
  fun intKeep5() = interrupted("keep5", listOf(300, 1500, 2700)) { vm.addToLibrary(fresh(5)) }
  fun intLib5() = interrupted("lib5", listOf(400, 1500, 2700), library = true) { vm.addToLibrary(fresh(5)) }
  fun intGif() = interrupted("gif", listOf(400, 1500, 2700)) { vm.keepAnimation(fresh(3), 250) }
  fun intGifLib() = interrupted("gifLib", listOf(400, 1500, 2700), library = true) { vm.keepAnimation(fresh(3), 250) }
  fun intSplit() = interrupted("split", listOf(200, 900), library = true, prepare = { vm.keepAnimation(fresh(3), 250); step(6000) }) { vm.splitParts(vm.library.first { it.parts != null }.id) }
  fun intPrint() = interrupted("print", listOf(200, 1000)) { vm.previewPrint() }
  fun intSave() = interrupted("save", listOf(200, 900)) { vm.savePhoto(photos[0]) }
  fun intFile() = interrupted("file", listOf(400, 1800), library = true, prepare = { if (vm.libraryPhotos.isEmpty()) { vm.addToLibrary(photos.take(3)); step(5000) } }) { vm.putOnCamera(vm.libraryPhotos.take(1)) }
  fun intDelete() = interrupted("delete", listOf(200, 900)) { vm.deletePhotos(photos.take(1)) }
  fun turn(look: Int) { start("pageLook" to look); hit("Later"); hit("MENU", last = false); step(900); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; sheet("turn$look", 16, 32, 8) }
  fun turnSlide() = turn(0)
  fun turnWipe() = turn(1)
  fun turnIris() = turn(2)
  fun shotFly() { start("phoneCamera" to true); hit("Later"); toPage("CAMERA"); step(900); vm.previewShot(vm.finder!!); sheet("shotFly", 16, 50, 8) }
  fun deletedTurn() { start(); hit("Later"); vm.deletePhotos(photos.take(4)); step(5000); vm.toggleShowDeleted(); sheet("deletedOn", 8, 48, 8); step(600); vm.toggleShowDeleted(); sheet("deletedOff", 8, 48, 8) }
  fun extra(kind: Extra.Kind, n: Int, name: String) { start(); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playExtra(kind, List(n) { photos[it % photos.size] }) }; step(16); sheet(name, 24, if (kind == Extra.Kind.POST) 50 else 72, 8) }
  fun post1() = extra(Extra.Kind.POST, 1, "post1")
  fun post25() = extra(Extra.Kind.POST, 25, "post25")
  fun filmRun() = extra(Extra.Kind.FILM, 6, "filmRun")
  fun backupFile() { start(); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSave(SaveFx.Kind.BACKUP) }; step(16); sheet("backupFile", 16, 80, 8) }
  fun palWipe() { start(); hit("Later"); hit(photos[0].title, last = false); step(1500); val was = vm.palette; vm.selectPalette((vm.palettes.indexOfFirst { it.name == was.name } + 3) % vm.palettes.size)
    for (k in 0 until 10) { Thread.sleep(40); step(48); got += "p$k" to front() }; board("palWipe", 4, 5) }
  fun newBits() { start(); r.runOnUiThread { act.setContent { androidx.compose.runtime.CompositionLocalProvider(LocalGbLook provides true, LocalScreenGrid provides GridSpec(4, false, show = false)) { androidx.compose.material3.MaterialTheme(colorScheme = paletteAccentScheme(vm.palette, false)) {
      androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color.White).padding(20.dp)) {
        UpdateCard(vm, Release("9.9.9", "Notes", "", 1L, ""), 0.1f, {}); UpdateCard(vm, Release("9.9.9", "Notes", "", 1L, ""), 0.6f, {}); PaperFeed(vm, photos[0], 1) } } } } }
    sheet("newBits", 6, 200, 6) }
  fun turnButton() { start("pageLook" to 0); hit("Later"); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; sheet("turnButton", 8, 40, 8) }
  fun turnMix() = interrupted("turn", listOf(60, 200)) { val all = r.onAllNodes(hasText("LIBRARY", ignoreCase = true) and hasClickAction()); if (all.fetchSemanticsNodes().isNotEmpty()) all.onFirst().performClick() }
  fun intPost() = interrupted("post", listOf(200, 700)) { kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playExtra(Extra.Kind.POST, photos.take(2)) } }
  fun intShot() = interrupted("shot", listOf(150, 450), prepare = { home(); toPage("CAMERA"); step(900) }) { vm.finder?.let { vm.previewShot(it) } }
  /** Scrolls [node] onto the screen (performScrollTo never ends in a row inside a page with the clock held) and taps it. */
  fun press(node: SemanticsNodeInteraction) { fun mid() = node.fetchSemanticsNode().boundsInRoot
    val up = r.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange) and hasAnyDescendant(SemanticsMatcher("it") { it.id == node.fetchSemanticsNode().id }))
    if (up.fetchSemanticsNodes().isNotEmpty()) { val dy = node.fetchSemanticsNode().positionInRoot.y - 900f; up.onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, dy) }; step(500) }
    val b = mid(); if (b.width > 8 && b.height > 8 && b.left >= 0 && b.right <= act.window.decorView.width) node.performClick() else node.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) }
  /** Everything that can be going on, for telling whether a tap did anything. */
  fun going() = listOfNotNull("sending".takeIf { vm.sending != null }, "combining".takeIf { vm.combining != null }, "printing".takeIf { vm.printing != null }, "saving".takeIf { vm.saving != null }, "wiping".takeIf { vm.wiping != null }, "exploding".takeIf { vm.exploding.isNotEmpty() },
    "menu".takeIf { vm.menuPeek }, "extra".takeIf { vm.extra != null }, "frames".takeIf { vm.framesOut != null }, "shots".takeIf { vm.shots.isNotEmpty() }, "page".takeIf { vm.pageTurn != null || vm.pageSwap != null }, "parcel".takeIf { Parcel.busy })
  fun rows(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
  fun moved(a: Bitmap, b: Bitmap): Int { if (a.width != b.width || a.height != b.height) return 99999; val x = rows(a); val y = rows(b); var n = 0; for (i in x.indices) if (x[i] != y[i]) n++; return n }
  /** Every chip and switch on the Effects page, tapped: how much of the screen moves, and which effect played. [loaded] false = no photos anywhere. */
  fun previews(loaded: Boolean, name: String, part: Int, of: Int, vararg p: Pair<String, Any>) { start(*p, *(if (loaded) arrayOf() else arrayOf<Pair<String, Any>>("nosave" to true))); hit("Later"); toPage("SETTINGS"); hit("Effects"); step(900)
    val log = StringBuilder("save ${vm.save != null}\n"); val sel = isSelectable() or isToggleable(); val n = r.onAllNodes(sel).fetchSemanticsNodes().size
    for (i in n * part / of until n * (part + 1) / of) { val node = r.onAllNodes(sel)[i]; val label = runCatching { node.fetchSemanticsNode().config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString() }.getOrNull() ?: "switch"
      try { press(node); var most = 0; val seen = LinkedHashSet<String>(); var was = front(); var t = 0; while (t < 2400) { step(100); t += 100; seen += going(); if (t % 400 == 0) { val f = front(); if (t > 100) most = maxOf(most, moved(was, f)); was = f } }
        log.append((if (most < 600 && seen.isEmpty()) "DEAD " else "ok   ") + "$i $label".padEnd(28) + " moved $most " + seen + "\n"); File(out, "$name$part.txt").writeText(log.toString()); var z = 0; while (going().isNotEmpty() && z++ < 40) step(100); step(200) } catch (e: Throwable) { log.append("CRASH $i $label ${e.toString().take(200)}\n") } }
    File(out, "$name$part.txt").writeText(log.toString() + "END\n") }
  fun prevLoaded0() = previews(true, "prevLoaded", 0, 4)
  fun prevEmpty0() = previews(false, "prevEmpty", 0, 4)
  fun prevLoaded1() = previews(true, "prevLoaded", 1, 4)
  fun prevEmpty1() = previews(false, "prevEmpty", 1, 4)
  fun prevLoaded2() = previews(true, "prevLoaded", 2, 4)
  fun prevEmpty2() = previews(false, "prevEmpty", 2, 4)
  fun prevLoaded3() = previews(true, "prevLoaded", 3, 4)
  fun prevEmpty3() = previews(false, "prevEmpty", 3, 4)
  /** Every button on a page ([where]), each tapped from a fresh page: what changed, or that nothing did. */
  fun sweep(where: String, gb: Boolean, name: String, loaded: Boolean = true, part: Int = 0, of: Int = 1, open: (() -> Unit)? = null) { start("gbMode" to gb, "phoneCamera" to true, *(if (loaded) arrayOf() else arrayOf<Pair<String, Any>>("nosave" to true))); hit("Later"); if (loaded) { vm.addToLibrary(fresh(3)); step(5000) }
    val log = StringBuilder(); var i = part; val file = "sw_$name$part.txt"
    fun fresh() { var k = 0; while (k++ < 6 && org.robolectric.shadows.ShadowDialog.getShownDialogs().any { it.isShowing }) back(); k = 0
      fun menu() = if (gb) hasText("MENU") and hasClickAction() else hasContentDescription("Menu")
      while (k++ < 5 && r.onAllNodes(menu()).fetchSemanticsNodes().isEmpty()) back()
      val (p, sub) = where.split("/").let { it[0] to it.getOrNull(1) }; r.onAllNodes(menu()).onFirst().performClick(); step(900); pick(p); step(300); if (sub != null) { val all = r.onAllNodes(hasText(sub, ignoreCase = true, substring = true) and hasClickAction()); val n = all.fetchSemanticsNodes(); all[n.indices.minByOrNull { n[it].boundsInRoot.left }!!].performClick(); step(800) }; step(500); open?.invoke(); vm.message = null; vm.undoOffer = null; step(400) }
    while (i < 90) { try { fresh() } catch (e: Throwable) { log.append("LOST $i ${e.toString().take(160)}\n"); break }
      val all = r.onAllNodes(hasClickAction()); val nodes = all.fetchSemanticsNodes(); if (i >= nodes.size) break
      val c = nodes[i].config; fun <T> g(k: androidx.compose.ui.semantics.SemanticsPropertyKey<T>) = c.getOrNull(k)
      val label = (g(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text } ?: g(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.joinToString() ?: "(no name)").take(40)
      val off = c.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
      try { val before = front(); val gone = act.isFinishing; press(all[i]); var most = 0; val seen = LinkedHashSet<String>(); repeat(9) { step(130); seen += going(); if (it % 4 == 3) most = maxOf(most, moved(before, front())) }
        val out = org.robolectric.Shadows.shadowOf(act).nextStartedActivityForResult?.intent?.action ?: org.robolectric.Shadows.shadowOf(act).nextStartedActivity?.action
        log.append((if (off) "off  " else if (most < 60 && seen.isEmpty() && out == null && vm.message == null) "DEAD " else "ok   ") + "$i $label".padEnd(46) + " moved $most " + seen + " " + (out ?: "") + " " + (vm.message ?: "") + "\n"); var z = 0; while (going().isNotEmpty() && z++ < 40) step(100); step(200)
      } catch (e: Throwable) { log.append("CRASH $i $label ${e.toString().take(300)}\n" + e.stackTrace.take(5).joinToString("\n") + "\n") }
      File(out, file).writeText(log.toString()); i += of }
    File(out, file).writeText(log.toString() + "END\n") }
  fun swCart0() = sweep("Cartridge", true, "cart", part = 0, of = 3)
  fun swCart1() = sweep("Cartridge", true, "cart", part = 1, of = 3)
  fun swCart2() = sweep("Cartridge", true, "cart", part = 2, of = 3)
  fun swNone0() = sweep("Cartridge", true, "none", false, part = 0, of = 1)
  fun swLib0() = sweep("Library", true, "lib", part = 0, of = 3)
  fun swLib1() = sweep("Library", true, "lib", part = 1, of = 3)
  fun swLib2() = sweep("Library", true, "lib", part = 2, of = 3)
  fun swCam0() = sweep("Camera", true, "cam", part = 0, of = 2)
  fun swCam1() = sweep("Camera", true, "cam", part = 1, of = 2)
  fun swSet0() = sweep("Settings", true, "set", part = 0, of = 1)
  fun swLook0() = sweep("Settings/Look", true, "look", part = 0, of = 2)
  fun swLook1() = sweep("Settings/Look", true, "look", part = 1, of = 2)
  fun swFeel0() = sweep("Settings/Sound & feel", true, "feel", part = 0, of = 1)
  fun swPals0() = sweep("Settings/Palettes", true, "pals", part = 0, of = 2)
  fun swPals1() = sweep("Settings/Palettes", true, "pals", part = 1, of = 2)
  fun swSetCart0() = sweep("Settings/Cartridge", true, "setCart", part = 0, of = 1)
  fun swAbout0() = sweep("Settings/Version & backup", true, "about", part = 0, of = 1)
  fun swCartPlain0() = sweep("Cartridge", false, "cartPlain", part = 0, of = 2)
  fun swCartPlain1() = sweep("Cartridge", false, "cartPlain", part = 1, of = 2)
  fun swLibPlain0() = sweep("Library", false, "libPlain", part = 0, of = 2)
  fun swLibPlain1() = sweep("Library", false, "libPlain", part = 1, of = 2)
  fun swSetPlain0() = sweep("Settings", false, "setPlain", part = 0, of = 1)
  /** A read from the cartridge: [n] photos coming off it, [gap] ms apart. */
  fun parcel(n: Int, gap: Long, name: String) { start(); hit("Later"); val p = List(n) { photos[it % photos.size].let { q -> CameraSave.Photo(it, -1, q.width, q.height, q.pixels, deleted = false, empty = false) } }
    val l = CamViewModel.LiveRead(n); vm.live = l; kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { for (q in p) { kotlinx.coroutines.delay(gap); l.photos[q.index] = q } }; sheet(name, 32, 110, 8) }
  fun parcel9() = parcel(9, 60, "parcel9")
  fun parcel15() = parcel(15, 90, "parcel15")
  fun parcelSlow() = parcel(3, 900, "parcelSlow")
  fun book() { start("saveStyle" to 4); vm.previewSave(); step(16); sheet("book", 24, 60) }
  fun growPrev() { start(); hit("Later"); vm.previewGrow(androidx.compose.ui.geometry.Offset(300f, 1500f)); step(16); sheet("growPrev", 16, 80, 8) }
  fun oneSend() { start(); hit("Later"); vm.addToLibrary(photos.take(1)); step(16); sheet("oneSend", 24, 110, 8) }
  fun oneLand() { start(); hit("Later"); vm.addToLibrary(photos.take(1)); step(3300); toPage("LIBRARY"); sheet("oneLand", 24, 90, 8) }
  fun moth() { start("nosave" to true); hit("Later"); toPage("LIBRARY"); sheet("moth", 16, 230, 8) }
  fun opens() { start(); hit("Later"); hit("MENU", last = false); step(900); r.onAllNodes(hasText("PRINT ALL PHOTOS…", ignoreCase = true) and hasClickAction()).onFirst().performClick(); got.clear(); for (k in 0 until 10) { step(32); got += "o$k" to both() }; board("opens", 5, 5) }
  fun vac(cart: Boolean, ok: Boolean, n: Int, name: String) { start("sendLook" to 4); hit("Later"); val res = kotlinx.coroutines.CompletableDeferred<Boolean>(); val m = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)
    m.launch { vm.playSend(photos.take(n), move = false, toCart = cart, result = if (cart) res else null) }; m.launch { kotlinx.coroutines.delay(1900); res.complete(ok) }; step(16); sheet(name, 32, 90, 8) }
  fun vacCart() = vac(true, true, 4, "vacCart")
  fun vacFail() = vac(true, false, 3, "vacFail")
  fun vacLib() = vac(false, true, 2, "vacLib")
  fun bitsIn() { start(); hit("Later"); vm.pickLoadEffect(LoadEffect.BITS); val l = CamViewModel.LiveRead(9); val p = photos; vm.live = l; kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { for (q in p) { kotlinx.coroutines.delay(150); l.photos[q.index] = q } }; sheet("bitsIn", 24, 90, 8) }
  fun fakeRom() = ByteArray(2 * 0x4000).also { b -> for (n in 0 until 18) { val at = if (n < 9) n * 0x688 else 0x4000 + (n - 9) * 0x688
    for (j in 0 until 96) for (y in 0 until 16) b[at + j * 16 + y] = (when (n % 4) { 0 -> 0x55 shl (y / 2 % 2); 1 -> if (y / 2 % 4 < 2) 0xCC else 0x33; 2 -> if (y % 2 == 0) 0xFF else 0x18; else -> 0x81 or (n * 7) }).toByte()
    for (j in 0 until 136) b[at + 96 * 16 + j] = (j % 96).toByte() } }
  fun framesPage() { start(); hit("Later"); vm.framesCame(fakeRom()); step(100); sheet("framesPage", 32, 110, 8) }
  fun framesOpen() { start(); hit("Later"); r.onAllNodes(hasContentDescription("Photo 1", substring = true) or hasText("01")).onFirst().performClick(); step(900); hit("Frame"); step(700); vm.framesCame(fakeRom()); got.clear(); for (k in 0 until 20) { step(110); got += "f$k" to both() }; board("framesOpen", 10, 4) }
  /** With sending off: landing on Library still previews. And with it on: hopping into the cartridge. */
  fun prevOff() = previews(false, "prevOff", 11, 20, "sendLook" to 2)
  fun prevOff2() = previews(false, "prevOff", 12, 20, "sendLook" to 2)
  fun prevHop() = previews(false, "prevHop", 11, 20)
  fun prevHop2() = previews(false, "prevHop", 12, 20)
  fun readIn(e: LoadEffect, n: Int) { vm.pickLoadEffect(e); val p = photos.take(n); val had = vm.save; val l = CamViewModel.LiveRead(n); vm.live = l; kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { for ((i, q) in p.withIndex()) { kotlinx.coroutines.delay(120); l.photos[i] = q }; var k = 0; while (Parcel.busy && k++ < 180) kotlinx.coroutines.delay(50); if (vm.live === l) vm.live = null } }
  fun intParcel() = interrupted("parcel", listOf(300, 1100, 1700)) { readIn(LoadEffect.PARCEL, 6) }
  fun intBits() = interrupted("bits", listOf(400, 900)) { readIn(LoadEffect.BITS, 4) }
  fun intVac() = interrupted("vac", listOf(300, 900)) { vm.pickSendLook(SendLook.VACUUM); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(3), move = false) } }
  fun intFrames() = interrupted("frames", listOf(300, 1300)) { vm.framesCame(fakeRom()) }
  fun swView0() = sweep("Cartridge", true, "view", part = 0, of = 4) { hit("01"); step(700) }
  fun swView1() = sweep("Cartridge", true, "view", part = 1, of = 4) { hit("01"); step(700) }
  fun swView2() = sweep("Cartridge", true, "view", part = 2, of = 4) { hit("01"); step(700) }
  fun swView3() = sweep("Cartridge", true, "view", part = 3, of = 4) { hit("01"); step(700) }
  fun swViewLib0() = sweep("Library", true, "viewLib", part = 0, of = 4) { r.onAllNodes(hasContentDescription("Made up", substring = true) and hasClickAction()).onFirst().performClick(); step(1400) }
  fun swViewLib1() = sweep("Library", true, "viewLib", part = 1, of = 4) { r.onAllNodes(hasContentDescription("Made up", substring = true) and hasClickAction()).onFirst().performClick(); step(1400) }
  fun swViewLib2() = sweep("Library", true, "viewLib", part = 2, of = 4) { r.onAllNodes(hasContentDescription("Made up", substring = true) and hasClickAction()).onFirst().performClick(); step(1400) }
  fun swViewLib3() = sweep("Library", true, "viewLib", part = 3, of = 4) { r.onAllNodes(hasContentDescription("Made up", substring = true) and hasClickAction()).onFirst().performClick(); step(1400) }
  fun swSel0() = sweep("Cartridge", true, "sel", part = 0, of = 2) { hit("01", long = true); hit("02"); step(400) }
  fun swSel1() = sweep("Cartridge", true, "sel", part = 1, of = 2) { hit("01", long = true); hit("02"); step(400) }
  fun swViewPlain0() = sweep("Cartridge", false, "viewPlain", part = 0, of = 3) { hit("01"); step(700) }
  fun swViewPlain1() = sweep("Cartridge", false, "viewPlain", part = 1, of = 3) { hit("01"); step(700) }
  fun swViewPlain2() = sweep("Cartridge", false, "viewPlain", part = 2, of = 3) { hit("01"); step(700) }
  fun truck(right: Boolean, n: Int, name: String) { start("menuRight" to right); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(n), move = true, truck = true) }; step(16); sheet(name, 40, 100, 8) }
  fun truckRight() = truck(true, 9, "truckRight")
  fun truckSpin() { start("truckSign" to 1); hit("Later"); kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(3), move = true, truck = true) }; step(1500); sheet("truckSpin", 32, 90, 8) }
  fun menuBoard() { start("phoneCamera" to true); hit("Later"); hit("MENU", last = false); step(900); snap("menu"); back(); hit(photos[0].title, last = false); step(500); snap("viewer"); board("menuBoard", 1, 2) }
  fun truckLeft() = truck(false, 2, "truckLeft")
  /** A full cartridge instead of nine photos. */
  fun many(n: Int, vararg p: Pair<String, Any>) { start(*p); hit("Later"); val f = File(RuntimeEnvironment.getApplication().cacheDir, "many.sav"); f.writeBytes(save(n)); vm.openSaveFile(Uri.fromFile(f)); step(1500) }
  fun drag(up: Float) { r.onAllNodes(hasScrollToIndexAction()).onFirst().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(width / 2f, height * 0.7f), androidx.compose.ui.geometry.Offset(width / 2f, height * 0.7f - up), 120) } }
  fun later(f: suspend () -> Unit) { kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { f() } }
  /** Everything kept while the page is halfway down: some are further up, some further down. */
  fun scoopAll() { many(30); drag(900f); step(900); later { vm.playSend(photos, move = false) }; step(16); sheet("scoopAll", 32, 75) }
  /** Scrolling while they're being picked up. */
  fun scoopScroll() { many(30); later { vm.playSend(photos.take(12), move = false) }; step(300); drag(500f); sheet("scoopScroll", 24, 60) }
  fun saveMany(st: Int, name: String) { many(12, "saveStyle" to st); step(300); later { vm.playSave(SaveFx.Kind.PHOTO, photos) }; step(16); sheet(name, 24, 100) }
  fun saveFolder() = saveMany(0, "saveFolder")
  fun savePhone() = saveMany(1, "savePhone")
  fun saveDrop() = saveMany(2, "saveDrop")
  fun saveBook() = saveMany(4, "saveBook")
  /** Deleting from an opened backup: the places stay; then Undo. */
  fun places() { many(12); drag(300f); step(700); snap("before"); vm.deletePhotos(listOf(photos[3], photos[7])); step(3500); snap("deleted"); vm.undoDelete(); step(3500); snap("undone"); vm.toggleShowDeleted(); step(900); vm.deletePhotos(listOf(photos[4])); step(3500); snap("shown"); toPage("LIBRARY"); step(900); toPage("CARTRIDGE"); step(900); snap("back again"); board("places", 2, 5) }
  /** The package while the page is scrolled: no second one. */
  fun sizeMenu() { start("gbMode" to false); hit("Later"); hit(photos[0].title, last = false); step(900); hit("Size: ×4"); step(500); snap("menu"); hit("×6"); step(500); snap("picked"); board("sizeMenu", 1, 2) }
  fun parcelScroll() { start(); hit("Later"); vm.pickLoadEffect(LoadEffect.PARCEL); val f = File(RuntimeEnvironment.getApplication().cacheDir, "many.sav"); f.writeBytes(save(30)); val e = RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0); vm.pickBackupEffect(-1); vm.openSaveFile(Uri.fromFile(f)); step(1900); drag(700f); sheet("parcelScroll", 32, 130) }
  /** Opening a backup with the button: the package comes out of the button, quicker than a read. */
  fun backupButton() { start(); hit("Later"); vm.pickLoadEffect(LoadEffect.PARCEL); vm.pickBackupEffect(-1)
    val f = File(RuntimeEnvironment.getApplication().cacheDir, "many.sav"); f.writeBytes(save(9))
    vm.openFrom = r.onAllNodes(hasText("Open a backup…")).onFirst().fetchSemanticsNode().boundsInRoot.center
    vm.openSaveFile(Uri.fromFile(f)); step(16); sheet("backupButton", 32, 90) }
  /** A phone picture kept: from the preview onto its own tile. */
  fun importPic() { start("phoneCamera" to true); hit("Later"); vm.addToLibrary(photos.take(4)); step(3000); toPage("Library"); step(1200)
    val f = File(RuntimeEnvironment.getApplication().cacheDir, "pic.png"); f.outputStream().use { shotPicture().compress(Bitmap.CompressFormat.PNG, 100, it) }
    vm.startConvert(Uri.fromFile(f)); step(1500); snap("preview"); r.onAllNodes(hasText("Keep in library")).onFirst().performClick(); sheet("importPic", 20, 50) }
  /** The Draw window: a pen stroke, a fill, a stamp, mirror; then kept. */
  fun drawTool() { start(); hit("Later"); vm.addToLibrary(photos.take(3)); step(3000); toPage("Library"); step(900)
    r.runOnUiThread { vm.drawPhoto(vm.library[0].photo(0)) }; step(700); snap("open")
    val pic = r.onAllNodes(hasContentDescription("Drawing")).onFirst()
    pic.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.1f, height * 0.2f)); moveTo(androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.5f)); moveTo(androidx.compose.ui.geometry.Offset(width * 0.4f, height * 0.8f)); up() }; step(300); snap("pen")
    hit("Stamp"); step(300); hit("×2"); pic.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.7f, height * 0.3f)); moveTo(androidx.compose.ui.geometry.Offset(width * 0.75f, height * 0.35f)); up() }; step(300); snap("stamp")
    hit("Text"); step(300); r.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onFirst().performTextInput("Hello!"); step(300)
    pic.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.85f)); up() }; step(300); snap("text")
    hit("Mirror"); step(300); snap("mirror"); hit("Undo"); step(300); snap("undo")
    r.onAllNodes(hasText("Keep in library")).onFirst().performClick(); step(16); sheet("drawKeep", 12, 60, 6); board("drawTool", 3, 3) }
  /** Text in the camera's own letters (camera.gb next to the output folder, never in the repo), ours beside it. */
  fun drawText() { val rom = File(out, "../camera.gb"); if (!rom.exists()) { println("TEXT no rom"); return }
    val app = RuntimeEnvironment.getApplication(); val bank = rom.readBytes().copyOfRange(CartFont.BANK * 0x4000, CartFont.BANK * 0x4000 + 0x4000)
    CartFont.find(bank)?.let { CartFont.store(app, it) } ?: run { println("TEXT not found"); return }
    start(); hit("Later"); vm.addToLibrary(photos.take(1)); step(3000); toPage("Library"); step(900)
    r.runOnUiThread { vm.drawPhoto(vm.library[0].photo(0)) }; step(700)
    val pic = r.onAllNodes(hasContentDescription("Drawing")).onFirst()
    hit("Text"); step(300); r.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onFirst().performTextInput("Hello!"); step(300)
    pic.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.15f)); up() }; step(300); snap("ours")
    hit("Camera"); step(300); hit("×1"); step(200)
    pic.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.85f)); up() }; step(300); snap("camera")
    board("drawText", 2, 1) }
  /** Your own picture as a border (covering, then repeated), and a drawn border. */
  fun myBorders() { val app = RuntimeEnvironment.getApplication(); val pic = Bitmap.createScaledBitmap(shotPicture(), 48, 30, false); KeptFrames.write(app, 7L, pic)
    KeptFrames.store(app, listOf(KeptFrame(7, "Pic", false))); start(); hit("Later"); toPage("Frames"); step(900)
    r.runOnUiThread { vm.useAs(vm.kept.first { it.id == 7L }, 1) }; step(600); snap("border")
    r.runOnUiThread { vm.placeMyFrame(vm.kept.first { it.id == 7L }.copy(tiled = true)) }; step(600); snap("repeat")
    r.runOnUiThread { vm.drawBorder() }; step(900)
    val c = r.onAllNodes(hasContentDescription("Drawing")).onFirst()
    c.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.05f, height * 0.05f)); moveTo(androidx.compose.ui.geometry.Offset(width * 0.95f, height * 0.9f)); up() }
    step(200); snap("draw"); r.onAllNodes(hasText("Keep")).onFirst().performClick(); step(900); snap("drawn"); board("myBorders", 2, 2) }
  /** Nothing unlocked yet, plain look: the first unlock (Game Boy) turns Retro mode on and walks to its switch; then Color. */
  fun unlockRetro() { start("nosave" to true, "gbMode" to false); r.runOnUiThread { vm.unlock(IntroStyle.DMG) }; sheet("unlockRetro", 32, 330, 8)
    r.runOnUiThread { vm.unlock(IntroStyle.GBC) }; sheet("unlockColor", 24, 330, 8) }
  /** Every console's theme: the bar and its edge in Retro mode, then the plain look's accents. */
  fun consoleThemes() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later"); val all = listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB, IntroStyle.GBP)
    all.forEach { t -> r.runOnUiThread { vm.pickTheme(t) }; step(400); snap(t.label) }
    r.runOnUiThread { vm.toggleGbMode() }; step(600)
    all.forEach { t -> r.runOnUiThread { vm.pickTheme(t) }; step(400); snap("plain " + t.label) }; board("consoleThemes", 2, 5) }
  /** Copy two photos of the open backup into another backup: they're there after, on top of its own. */
  fun copyToBackup() { start(); hit("Later"); val app = RuntimeEnvironment.getApplication(); val f2 = File(app.cacheDir, "other.sav"); f2.writeBytes(save(3))
    val before = CameraSave(f2.readBytes()).activeCount
    r.runOnUiThread { vm.copyTo(vm.save!!.photos.filter { !it.deleted && !it.empty }.take(2), Uri.fromFile(f2)) }; step(3000)
    val after = CameraSave(f2.readBytes())
    File(System.getProperty("frames.out")!!, "copyToBackup.txt").writeText("before $before after ${after.activeCount} same ${after.photos.filter { !it.deleted }.count { p -> vm.save!!.photos.any { it.pixels.contentEquals(p.pixels) } }} msg ${vm.message}\n")
    snap("after"); board("copyToBackup", 2, 1) }
  /** Player intro: the hesitation, caught every 90 ms: up onto its edge, hanging there, back down, twice. */
  fun playerRock() { start("nosave" to true, "introOn" to true, "intro" to "GBP", "theme" to "GBP"); r.runOnUiThread { vm.playIntro() }
    step(GBP_HOP / 2 - 20); for (k in 0 until 15) { step(40); got += "${k * 80}" to front() }; board("playerRock", 3, 5) }
  fun playerIntro() { start("nosave" to true, "introOn" to true, "intro" to "GBP", "theme" to "GBP"); r.runOnUiThread { vm.playIntro() }; sheet("playerIntro", 50, 100, 10, k = 2) }
  /** A made-up Player border: a blue-green gradient with stripes around the black screen. */
  private fun playerBorder(): Bitmap = Bitmap.createBitmap(IntArray(304 * 224) { i -> val x = i % 304; val y = i / 304
    if (x in 32..271 && y in 32..191) 0xFF000000.toInt() else if ((x + y) / 6 % 2 == 0) (0xFF000000.toInt() or ((40 + y / 2) shl 8) or (120 + x / 4)) else 0xFF203060.toInt() }, 304, 224, Bitmap.Config.ARGB_8888)
  fun playerBorders() { val app = RuntimeEnvironment.getApplication(); KeptFrames.write(app, 9L, playerBorder())
    KeptFrames.store(app, listOf(KeptFrame(9, "Player Stripes", true, player = true))); app.getSharedPreferences("settings", 0).edit().putLong("around", 9L).commit(); start(); hit("Later")
    hit(photos[0].title, last = false); step(700); hit("Border"); step(500); snap("viewer"); hit("Stretch"); step(600); snap("stretched"); back(); step(500); toPage("Frames"); step(900); snap("page"); board("playerBorders", 2, 2) }
  fun superIntro() { start("nosave" to true, "introOn" to true, "intro" to "SGB", "theme" to "SGB"); r.runOnUiThread { vm.playIntro() }; sheet("superIntro", 24, 120) }
  fun intTruck() = interrupted("truck", listOf(500, 1500, 2700)) { kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { vm.playSend(photos.take(4), move = false, truck = true) } }
  /** A made-up Super Game Boy border: stripes and dots around a see-through hole. */
  private fun border(k: Int): Bitmap = Bitmap.createBitmap(IntArray(256 * 224) { i -> val x = i % 256; val y = i / 256
    if (x in 48..207 && y in 40..183) 0 else if (x in 44..211 && y in 36..187) 0xFFF8E8B0.toInt() else if (hypot((x % 32) - 16f, (y % 32) - 16f) < 7) listOf(0xFFF8D030, 0xFFF870A0)[k % 2].toInt() else if (y / 8 % 2 == 0) listOf(0xFF3048A0, 0xFF902858)[k % 2].toInt() else listOf(0xFF283C88, 0xFF782048)[k % 2].toInt() }, 256, 224, Bitmap.Config.ARGB_8888)
  private fun withBorders(vararg p: Pair<String, Any>) { val app = RuntimeEnvironment.getApplication(); for (k in 0..1) KeptFrames.write(app, 5L + k, border(k)); KeptFrames.write(app, 7L, shotPicture())
    KeptFrames.store(app, listOf(KeptFrame(5, "MADE UP GAME", true, palettes = listOf(listOf(0xFFF8E0, 0xF8D030, 0x3048A0, 0x182040), listOf(0xF8F8F8, 0xF870A0, 0x803060, 0x201028))), KeptFrame(6, "MADE UP GAME 2", true), KeptFrame(7, "My frame", false))); app.getSharedPreferences("settings", 0).edit().putLong("around", 5L).commit(); start(*p); hit("Later") }
  private fun shotPicture() = Bitmap.createBitmap(IntArray(320 * 200) { i -> val c = scene(2, i % 320 * 128 / 320, i / 320 * 112 / 200); 0xFF000000.toInt() or c }, 320, 200, Bitmap.Config.ARGB_8888)
  fun borders() { withBorders(); hit(photos[0].title, last = false); step(600); snap("viewer"); hit("Border"); step(400); snap("around"); hit("Frame"); step(300); hit("My frame"); step(300); snap("mine"); back(); vm.gameOffer = CamViewModel.GameOffer("MADE UP GAME", true, 0x8000); step(300); snap("offer"); board("borders", 3, 6) }
  fun bordersPlain() { withBorders("gbMode" to false); hit(photos[0].title, last = false); step(600); snap("viewer"); hit("Border: MADE UP GAME"); step(400); snap("around"); board("bordersPlain", 3, 2) }
  /** Something started with a photo open, as what's in front, every [ms]. */
  private fun strip(name: String, n: Int, ms: Long, cols: Int) { repeat(n) { step(ms); got += "${it * ms}" to front() }; board(name, 4, cols) }
  private fun touch(t: String) { r.mainClock.autoAdvance = false; r.onAllNodes(hasText(t, ignoreCase = true) and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); Thread.sleep(300) }
  fun viewSave() { withBorders(); hit(photos[0].title, last = false); step(600); Thread.sleep(400); step(300); touch("Save"); strip("viewSave", 18, 80, 9) }
  fun viewBook() { withBorders("saveStyle" to SaveStyle.BOOK.ordinal); hit(photos[0].title, last = false); step(600); Thread.sleep(400); step(300); touch("Save"); strip("viewBook", 16, 90, 8) }
  fun viewKeep() { withBorders(); hit(photos[0].title, last = false); step(600); Thread.sleep(400); step(300); touch("Keep"); strip("viewKeep", 18, 70, 9) }
  /** Colours of a frame and a border, the game's own palettes, a colour photo's viewer, Merge… and Combine colors lined up. */
  fun inks() { withBorders(); val app = RuntimeEnvironment.getApplication(); KeptFrames.store(app, KeptFrames.load(app).map { if (it.id == 5L) it.copy(palettes = listOf(listOf(0xFFF8E0, 0xF0A040, 0xA04020, 0x201008), listOf(0xE0F8F8, 0x60B0E0, 0x3050A0, 0x101030))) else it })
    vm.javaClass.declaredMethods.first { it.name.startsWith("setKept") }.apply { isAccessible = true }.invoke(vm, KeptFrames.load(app)); step(300)
    hit(photos[0].title, last = false); step(500); hit("Palette"); step(300); snap("game palettes"); hit("Game 1"); step(900); snap("game 1"); hit("Border"); step(300); hit("Colors: Own colors"); step(300); snap("border colors"); hit("As photo"); step(500); snap("same as photo")
    hit("Frame"); hit("My frame"); hit("Colors: Own colors"); step(300); hit("Gray"); step(500); snap("frame colors"); back()
    vm.combineRequest = photos.take(3); step(900); snap("combine"); back(); snap("back does nothing"); hit("Discard"); vm.merging = photos.take(3); step(900); hit("2"); step(300); snap("merge"); board("inks", 2, 5) }
  fun slots() { start("phoneCamera" to true, "colorStyle" to 2); hit("Later"); toPage("CAMERA"); step(900); snap("camera"); board("slots", 2, 2) }
  /** Every screen look in the viewer, all consoles unlocked. */
  fun screenLooks() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later"); hit(photos[0].title, last = false); step(700)
    listOf("Original", "Pocket", "Light", "Color", "Advance", "SP", "Smooth", "Soft", "CRT").forEach { hit(it); step(900); snap(it) }; board("screenLooks", 3, 5) }
  /** Each console theme's screen grid and settings boxes at full size (Look page). */
  fun consoleGrids() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbGrid" to true); hit("Later"); toPage("Settings"); step(900); hit("Look"); step(700)
    listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB).forEach { t -> r.runOnUiThread { vm.pickTheme(t) }; step(500); snap(t.label) }; board("consoleGrids", 1, 4) }
  /** Super and Player: their menus at the bottom, the Player look on two pages. */
  /** Each console theme's page and an open photo's window. */
  fun consoleWindows() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later")
    listOf(IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB, IntroStyle.GBP).forEach { t -> r.runOnUiThread { vm.pickTheme(t) }; step(600); snap(t.label)
      hit(photos[0].title, last = false); step(1000); snap(t.label + " photo"); back(); step(700) }
    board("consoleWindows", 2, 4) }
  /** Player cubes while the album scrolls, a little at a time: their sides should turn slowly. Then the dock's Menu. */
  fun cubeScroll() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(30); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(800); snap("top")
    for (k in 1..4) { drag(160f); step(700); snap("down $k") }
    r.runOnUiThread { vm.pickTheme(IntroStyle.SGB) }; step(600); hit("Menu", last = false); step(900); snap("Super menu")
    r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(600); hit("Menu", last = false); step(900); snap("Player menu"); board("cubeScroll", 1, 7) }
  /** Player: photos filling in (Fly in, Data bits, Package) land inside their glass blocks; the page is cut along the dock's curve. */
  fun playerFill() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later"); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(800)
    for (e in listOf(LoadEffect.FLY, LoadEffect.BITS, LoadEffect.PARCEL)) { vm.live = null; step(200); readIn(e, 9); for (k in 1..4) { step(500); snap("${e.label} $k") } }
    many(30); step(800); drag(400f); step(700); snap("curve"); board("playerFill", 2, 7) }
  /** Player: bigger blocks, a picked one come near, a stamp and an explosion moving the whole block; Advance's letters. */
  /** Player: three blocks picked, caught a beat apart: they sway and drift together, each a little behind the one before. */
  fun playerWave() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(900)
    fun tile(i: Int) = r.onAllNodes(hasContentDescription(vm.save!!.photos.first { it.index == i }.title) and hasClickAction()).onFirst().fetchSemanticsNode().boundsInRoot.center
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    val at = tile(ps[0].index); r.onRoot().performTouchInput { down(at) }; step(900); r.onRoot().performTouchInput { up() }; step(500)
    for (k in listOf(1, 4)) { val c = tile(ps[k].index); r.onRoot().performTouchInput { click(c) }; step(500) }
    for (k in 1..6) { step(450); got += "beat $k" to front() }; board("playerWave", 2, 6) }
  fun playerCubes() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(900); snap("blocks")
    fun tile(i: Int) = r.onAllNodes(hasContentDescription(vm.save!!.photos.first { it.index == i }.title) and hasClickAction()).onFirst().fetchSemanticsNode().boundsInRoot.center
    val at = tile(vm.save!!.photos.first().index); r.onRoot().performTouchInput { down(at) }; step(900); r.onRoot().performTouchInput { up() }; step(700); snap("picked")
    hit("Cancel", last = false); step(700)
    val two = vm.save!!.photos.filter { !it.deleted && !it.empty }.take(1)
    r.runOnUiThread { vm.deletePhotos(two) }; for (k in 1..4) { step(150); snap("stamp $k") }; step(2500)
    r.runOnUiThread { vm.toggleShowDeleted() }; step(600)
    val gone = vm.save!!.photos.filter { it.deleted && !it.empty }.take(1)
    r.runOnUiThread { vm.forgetPhotos(gone) }; for (k in 1..4) { step(180); snap("boom $k") }; step(2500); snap("after")
    r.runOnUiThread { vm.pickTheme(IntroStyle.GBA) }; step(900); snap("Advance"); board("playerCubes", 2, 6) }
  /** Survey: every effect caught twice mid-play in one theme, to see which still look like the Game Boy's in the others. */
  fun survey(t: IntroStyle) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(t) }; step(1200); vm.message = null; step(200)
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    val list = listOf<Pair<String, () -> Unit>>(
      "send" to { vm.previewSend() }, "package" to { vm.previewBundle() }, "move all" to { vm.previewMove() }, "save" to { vm.previewSave() },
      "combine" to { vm.previewCombine() }, "print" to { vm.previewPrint() }, "delete" to { vm.previewDelete(ps[4].index) }, "recover" to { vm.previewRevive(ps[4].index) },
      "erase" to { vm.previewErase(ps[6].index, ps[7].index) }, "plug in" to { vm.pickPlugLook(PlugLook.entries.first { it.overlay }) },
      "fly in" to { readIn(LoadEffect.FLY, 6) }, "package in" to { readIn(LoadEffect.PARCEL, 6) })
    for ((n, f) in list) { r.runOnUiThread { f() }; step(200); got += "$n 200" to front(); step(300); got += "$n 500" to front(); step(400); got += "$n 900" to front(); step(600); got += "$n 1500" to front(); step(3000); vm.message = null; vm.undoOffer = null; step(300) }
    board("survey${t.name}" + (if (vm.ctrDark == CtrDark.DARK) "dark" else ""), 3, 12) }
  /** (Scrolled with ScrollBy: performScrollTo waits for the picked photos to stop moving, and they never do.) The bar for picked photos in the Library, at its Remove: red where the look has a red, the rest not. */
  fun pickedDelete() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12, "gbMode" to true); vm.addToLibrary(photos.take(5)); step(3000); r.runOnUiThread { vm.wantPage = Page.LIBRARY }; step(4000)
    for ((t, dark) in listOf(IntroStyle.DMG to false, IntroStyle.GBC to false, IntroStyle.SGB to false, IntroStyle.GBP to false, IntroStyle.CTR to false, IntroStyle.CTR to true)) {
      r.runOnUiThread { vm.pickTheme(t); vm.pickCtrDark(if (dark) CtrDark.DARK else CtrDark.LIGHT) }; step(1500); vm.message = null
      hit(vm.libraryPhotos[1].title, last = false, long = true); step(300); try { r.onAllNodes(hasScrollAction() and hasAnyDescendant(hasText("Share", ignoreCase = true))).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(900f, 0f) } } catch (e: Throwable) { missed += "delete ${t.label}" }; step(300); snap(t.label + if (dark) " dark" else ""); hit("Cancel") }
    board("pickedDelete", 3, 6) }
  /** 3DS buttons in each page's colour, light then dark: chosen chips, main buttons, sliders, a warning. */
  fun ctrButtons() { many(12, "gbMode" to true); vm.addToLibrary(photos.take(5)); step(3000); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR) }
    for (dark in listOf(false, true)) { r.runOnUiThread { vm.pickCtrDark(if (dark) CtrDark.DARK else CtrDark.LIGHT); vm.wantPage = Page.ALBUM }; step(1800); vm.message = null
      hit(photos[1].title, last = false, long = true); snap("picked $dark"); hit("Cancel")
      for (p in listOf(Page.LIBRARY, Page.CAMERA, Page.FRAMES, Page.SETTINGS)) { r.runOnUiThread { vm.wantPage = p }; step(1800); if (p == Page.SETTINGS) { r.runOnUiThread { vm.openSettings("CARTRIDGE") }; step(900) }
        if (p == Page.LIBRARY) hit(vm.libraryPhotos[1].title, last = false, long = true); snap("$p $dark"); if (p == Page.LIBRARY) hit("Cancel") }
      r.runOnUiThread { vm.openSettings(null) }; step(500); hit("Menu", last = false); step(900); hit("Erase the cartridge…"); step(700); snap("erase $dark"); hit("Cancel"); step(500) }
    board("ctrButtons", 2, 6) }
  /** Every window on screen drawn over each other where it stands, pop-up menus too ([front] only has the dialog). */
  private fun allWindows(): Bitmap { val b = frame().copy(Bitmap.Config.ARGB_8888, true); val c = android.graphics.Canvas(b)
    for (v in android.view.inspector.WindowInspector.getGlobalWindowViews().drop(1)) { if (v.width == 0) continue; val at = IntArray(2); v.getLocationOnScreen(at); val lp = v.layoutParams as? android.view.WindowManager.LayoutParams
      if (v.width >= b.width && v.height >= b.height) c.drawColor(0x99000000.toInt())
      c.save(); c.translate((if (at[0] != 0) at[0] else lp?.x ?: 0).toFloat(), (if (at[1] != 0) at[1] else lp?.y ?: 0).toFloat()); v.draw(c); c.restore() }
    return b }
  /** The menus under a photo in the looks that have them: palette, frame, border, size. */
  /** The plain viewer with a frame on: every row of what can be changed. */
  fun viewerRows() { withBorders("gbMode" to false); step(1500); vm.message = null
    hit(photos[1].title); Thread.sleep(400); step(1200); got += "top" to allWindows()
    r.onAllNodes(hasText("Frame: ", substring = true) and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); step(900)
    r.onAllNodes(hasText("FlashGBX") and hasClickAction()).onLast().performClick(); Thread.sleep(300); step(1200); got += "framed" to allWindows()
    scen.close(); board("viewerRows", 2, 2) }
  fun photoMenus() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (t in listOf(null, IntroStyle.GBP, IntroStyle.CTR)) { withBorders("gbMode" to (t != null)); if (t != null) r.runOnUiThread { vm.pickTheme(t); vm.pickCtrDark(CtrDark.DARK) }; step(1500); vm.message = null; val n = t?.label ?: "Plain"
      r.runOnUiThread { vm.selectPalette(vm.palettes.size - 4) }
      for (m in listOf("Palette: ", "Size: ")) { hit(photos[1].title); step(600)
        val chip = r.onAllNodes(hasText(m, substring = true) and hasClickAction()); if (chip.fetchSemanticsNodes().isEmpty()) { back(); continue }
        chip.onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); step(900); got += "$n ${m.trim()}" to allWindows(); back(); step(300); back(); step(500) }
      scen.close() }
    board("photoMenus", 3, 8) }
  private fun inLook(t: IntroStyle, n: Int) { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(n); r.runOnUiThread { vm.pickTheme(t) }; step(1000); vm.message = null }
  private fun peeks(name: String, n: Int, ms: Long) { for (k in 1..n) { step(ms); got += "$name $k" to front() } }
  /** What answers a finger, per look: a button held and let go, the switch, picking photos, the menu, a window, another page. */
  private fun feel(t: IntroStyle) { inLook(t, 6); val v = act.window.decorView; var down = 0L
    fun touch(kind: Int, at: androidx.compose.ui.geometry.Offset) { val now = android.os.SystemClock.uptimeMillis(); if (kind == 0) down = now; r.runOnUiThread { v.dispatchTouchEvent(android.view.MotionEvent.obtain(down, now, kind, at.x, at.y, 0)) } }
    fun peek(name: String, n: Int, ms: Long) = peeks(name, n, ms)
    val share = r.onAllNodes(hasText("Share all", ignoreCase = true) and hasClickAction()).onFirst().fetchSemanticsNode().boundsInRoot.center
    touch(0, share); peek("held", 2, 60); touch(3, share); peek("let go", 2, 50); step(500)
    r.runOnUiThread { vm.toggleShowDeleted() }; peek("switch", 3, 60); step(900); r.runOnUiThread { vm.toggleShowDeleted() }; step(900)
    hit(vm.save!!.photos.first { !it.empty && !it.deleted }.title, last = false, long = true); now(vm.save!!.photos.filter { !it.empty && !it.deleted }[1].title); peek("pick", 3, 70); step(600); back(); step(500)
    runCatching { now("MENU") }.onFailure { missed += "menu" }; peek("menu", 4, 70); step(600); if (vm.save != null && missed.none { it == "menu" }) { back(); step(500) }
    r.runOnUiThread { vm.wantPage = Page.LIBRARY }; peek("page", 5, 90); step(900)
    r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1300); r.runOnUiThread { vm.openSettings("SOUND") }; peek("window", 4, 50); step(700); got += "window open" to front()
    val d = org.robolectric.shadows.ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }; if (d is androidx.activity.ComponentDialog) r.runOnUiThread { d.onBackPressedDispatcher.onBackPressed() }; peek("shut", 3, 45)
    board("feel$t", 3, 14) }
  /** A look's intro from the start to the app. */
  private fun introOf(t: IntroStyle) { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "intro" to t.name, "theme" to t.name, "introOn" to true, "gbSounds" to false); r.runOnUiThread { vm.introStartedAt = null }; step(300); r.runOnUiThread { vm.introStartedAt = android.os.SystemClock.uptimeMillis() }; step(16)
    sheet("intro$t", 24, 130, 12, 3) }
  fun introDMG() = introOf(IntroStyle.DMG)
  fun introGBC() = introOf(IntroStyle.GBC)
  fun introGBA() = introOf(IntroStyle.GBA)
  fun introSGB() = introOf(IntroStyle.SGB)
  fun introGBP() = introOf(IntroStyle.GBP)
  fun introCTR() = introOf(IntroStyle.CTR)
  /** Player's block up close: at rest in the grid, picked, and turned. */
  fun glassUp() { inLook(IntroStyle.GBP, 9)
    run { step(400); val f = frame(); val n = r.onAllNodes(hasContentDescription(photos[0].title)).onFirst().fetchSemanticsNode().boundsInRoot
      got += "grid" to Bitmap.createBitmap(f, 0, n.top.toInt() - 20, f.width, (n.height * 2.4f).toInt())
      val pic = photos[1].let { ph -> Bitmap.createBitmap(ph.width, ph.height, Bitmap.Config.ARGB_8888).also { b -> for (y in 0 until ph.height) for (x in 0 until ph.width) b.setPixel(x, y, intArrayOf(0xFFF0E8C0.toInt(), 0xFFD8B860.toInt(), 0xFF785830.toInt(), 0xFF282020.toInt())[ph.pixels[y * ph.width + x].toInt() and 3]) } }
      val big = Bitmap.createBitmap(f.width, 380, Bitmap.Config.ARGB_8888); big.eraseColor(0xFF0A080C.toInt())
      androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(androidx.compose.ui.unit.Density(2.6f), androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(big.asImageBitmap()), androidx.compose.ui.geometry.Size(big.width.toFloat(), 380f)) {
        val w = size.width / 4.6f; for ((k, a) in listOf(0f to 0f, 0.15f to 0.45f, -0.3f to -0.7f).withIndex()) drawGlassCube(pic.asImageBitmap(), 0, 0, pic.width, pic.height, androidx.compose.ui.geometry.Offset(size.width * (0.2f + 0.3f * k), 190f), w, w * 0.875f, a.first, a.second, 1f, tint = if (k == 2) androidx.compose.ui.graphics.Color(0xFFFF2030) else null) }
      got += "turned" to big }
    hit(photos[1].title, last = false, long = true); step(900); val f = frame(); val n = r.onAllNodes(hasContentDescription(photos[0].title)).onFirst().fetchSemanticsNode().boundsInRoot
    got += "picked" to Bitmap.createBitmap(f, 0, n.top.toInt() - 60, f.width, (n.height * 2.4f).toInt()); step(500); got += "picked, a beat later" to Bitmap.createBitmap(frame(), 0, n.top.toInt() - 60, f.width, (n.height * 2.4f).toInt())
    board("glassUp", 1, 2) }
  /** Windows coming and going, 40 ms apart, per look: the delete question. */
  private fun opens(vararg l: IntroStyle?) { for (t in l) { if (t == null) { start("gbMode" to false) } else inLook(t, 6); val n = t?.name ?: "plain"
      hit(vm.save!!.photos.first { !it.empty && !it.deleted }.title, last = false, long = true); step(500); runCatching { now("Delete") }.onFailure { missed += "delete $n" }; peeks("$n open", 5, 40); step(700); got += "$n" to front()
      runCatching { now("Cancel") }.onFailure { missed += "cancel $n" }; peeks("$n shut", 4, 40); step(400) }
    board("opens" + (l[0]?.name ?: "plain"), 4, 10) }
  fun opensA() = opens(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)
  fun opensB() = opens(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR, null)
  /** The next photo in the viewer; the picking bar coming and going; the library closing up after one is deleted. */
  private fun moves(vararg l: IntroStyle?) { fun soak(n: Int = 40) { repeat(n) { Thread.sleep(10); step(16) } }
    fun half(b: Bitmap, from: Float, to: Float) = Bitmap.createBitmap(b, 0, (b.height * from).toInt(), b.width, (b.height * (to - from)).toInt())
    fun shots(name: String, n: Int, ms: Long, from: Float, to: Float) { for (k in 1..n) { step(ms); got += "$name $k" to half(front(), from, to) } }
    for (t in l) { if (t == null) start("gbMode" to false) else inLook(t, 6); val n = t?.name ?: "plain"
      now(photos[0].title); soak(80); now("Next"); Thread.sleep(700); shots("$n next", 6, 48, 0.1f, 0.6f); soak(); back(); step(600)
      hit(vm.save!!.photos.first { !it.empty && !it.deleted }.title, last = false, long = true); r.runOnUiThread { act.onBackPressedDispatcher.onBackPressed() }; shots("$n bar down", 3, 40, 0.6f, 1f); step(500)
      r.onAllNodes((hasText(photos[1].title, ignoreCase = true) or hasContentDescription(photos[1].title, ignoreCase = true)) and hasClickAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick); shots("$n bar up", 3, 40, 0.6f, 1f); r.runOnUiThread { act.onBackPressedDispatcher.onBackPressed() }; step(500)
      vm.addToLibrary(photos.take(6)); soak(120); vm.message = null; r.runOnUiThread { vm.wantPage = Page.LIBRARY }; soak(250); vm.message = null
      val had = vm.libraryPhotos.size; r.runOnUiThread { vm.removeFromLibrary(listOf(vm.libraryPhotos.first())) }
      var k = 0; while (k++ < 200 && vm.libraryPhotos.size == had) { step(16); Thread.sleep(5) }
      println("\nMOVES $n gone after ${k * 16} ms"); shots("$n close", 6, 48, 0.1f, 0.6f) }
    board("moves" + (l[0]?.name ?: "plain"), 4, 18) }
  /** The dock menus and the moves at their edges: More effects off, 3DS, sideways (suffix Wide); a picture that takes long; Next tapped fast. */
  fun edgeMenu() { inLook(IntroStyle.GBP, 6); r.runOnUiThread { vm.pickExtraFx(false) }; step(200); now("Menu"); peeks("effects off", 2, 32); back()
    if (tag.isEmpty()) { now(photos[0].title); repeat(80) { Thread.sleep(10); step(16) }; now("Next"); Thread.sleep(700); peeks("off, next", 2, 48); back(); step(400) }
    if (tag.isEmpty()) hit(vm.save!!.photos.first { !it.empty && !it.deleted }.title, last = false, long = true); got += "off, bar" to front(); r.runOnUiThread { act.onBackPressedDispatcher.onBackPressed() }; peeks("off, gone", 1, 32); r.runOnUiThread { vm.pickExtraFx(true) }
    inLook(IntroStyle.CTR, 6); now("Menu"); peeks("3DS", 3, 90); step(600); got += "3DS open" to front(); back(); board("edgeMenu", 3, 6) }
  /** Back with the menu open, on another page than the first: it closes the menu and stays on the page. */
  fun menuBack() { for (t in listOf(null, IntroStyle.GBC, IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)) { if (t == null) start("gbMode" to false) else inLook(t, 6)
      r.runOnUiThread { vm.wantPage = Page.FRAMES }; step(2500); now("Menu"); step(900); fun there() = r.onAllNodes(hasText("Back up cartridge", ignoreCase = true, substring = true)).fetchSemanticsNodes().any { val b = it.boundsInRoot; b.width > 0f && b.center.x in 0f..act.window.decorView.width.toFloat() }
      val was = there(); back(); step(600); got += (t?.name ?: "plain") to front(); println("\nBACK ${t ?: "plain"}: menu $was -> ${there()}, page ${vm.shownPage}") }
    board("menuBack", 3, 5) }
  /** Every page with nothing on it yet, no save open. */
  private fun empties(vararg l: IntroStyle?) { val c = RuntimeEnvironment.getApplication(); for (t in l) {
      c.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
      if (t == null) start("nosave" to true, "gbMode" to false) else start("nosave" to true, "gbMode" to true, "intro" to t.name, "theme" to t.name); runCatching { hit("Later") }
      for (p in listOf(Page.LIBRARY, Page.FRAMES, Page.STEREO, Page.SONGS)) { r.runOnUiThread { vm.wantPage = p }; step(2500); got += "${t?.name ?: "plain"} $p" to front() }
      scen.close(); step(200) }
    board("empties" + (l[0]?.name ?: "plain"), 4, 8) }
  fun emptiesA() = empties(null, IntroStyle.DMG, IntroStyle.GBA)
  fun emptiesB() = empties(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)
  /** A song moved down one place, then the first one deleted: the rows move over. */
  fun songMoves() { for (t in listOf(IntroStyle.DMG, IntroStyle.SGB, IntroStyle.GBP)) { inLook(t, 6)
      var sav = LsdjSave.empty(ByteArray(LsdjSave.SONG).also { for (m in listOf(0x1E78, 0x3E80, 0x7FF0)) { it[m] = 'r'.code.toByte(); it[m + 1] = 'b'.code.toByte() } })
      listOf("FIRST", "SUNRISE", "BOSSFITE").forEachIndexed { i, n -> sav = sav.with(LsdjSave.SongFile(n, i, sav.working().song.copyOf().also { it[i] = 9 }))!!.first }
      r.runOnUiThread { val f = File(RuntimeEnvironment.getApplication().cacheDir, "songs.sav"); f.writeBytes(sav.bytes); vm.openSongsFile(Uri.fromFile(f), sav.bytes); vm.wantPage = Page.SONGS }; step(2500); vm.message = null
      fun names() = vm.lsdj!!.songs.map { it.name }
      fun go(what: String, f: () -> Unit) { val was = names(); r.runOnUiThread { f() }; var k = 0; while (k++ < 200 && names() == was) { step(8); Thread.sleep(4) }
        println("\nSONGS $t $what $was -> ${names()}"); for (n in 1..5) { step(48); got += "$t $what $n" to front() }; step(900); vm.message = null }
      go("move") { vm.moveSong(0, 1) }; go("delete") { vm.deleteSong(0) } }
    board("songMoves", 3, 10) }
  /** The next 3D photo in the viewer (two made-up ones), then one that can't be read. */
  private fun nextStereo(vararg l: IntroStyle) { val app = RuntimeEnvironment.getApplication()
    fun eye(dx: Int, seed: Long, sky: Int) = Bitmap.createBitmap(400, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); val p = android.graphics.Paint(); val rnd = java.util.Random(seed); c.drawColor(sky)
      repeat(150) { p.color = 0xFF000000.toInt() or rnd.nextInt(0xFFFFFF); val x = rnd.nextInt(400) + dx.toFloat(); val y = rnd.nextInt(240).toFloat(); c.drawRect(x, y, x + 20f, y + 20f, p) } }
    fun png(b: Bitmap) = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    val files = (0..1).flatMap { k -> listOf("top" to 0, "top_right" to 6).map { (n, dx) -> File(app.cacheDir, "2026-01-02_10-20-3$k.400_$n.bmp").apply { writeBytes(png(eye(dx, 3L + k, if (k == 0) 0xFF88AACC.toInt() else 0xFFCC8855.toInt()))) } } }
    for (t in l) { inLook(t, 6); r.runOnUiThread { vm.openShared(files.map { Uri.fromFile(it) }) }; repeat(30) { Thread.sleep(30); step(60) }
      val all = vm.stereoFiles; r.runOnUiThread { vm.stereoOpen = null }; step(500); r.runOnUiThread { vm.stereoOpen = all.first() }; repeat(30) { Thread.sleep(30); step(30) }
      println("\nSTEREO $t ${all.map { it.name }}"); got += "$t before" to front(); now(if (r.onAllNodes(hasContentDescription("Next") and hasClickAction() and isEnabled()).fetchSemanticsNodes().isEmpty()) "Previous" else "Next")
      step(16); got += "$t waits" to front(); Thread.sleep(1200); for (n in 1..7) { step(40); got += "$t $n" to front() }; repeat(12) { Thread.sleep(20); step(60) }; got += "$t after" to front(); r.runOnUiThread { vm.stereoOpen = null }; step(500) }
    board("nextStereo" + l[0].name, 4, 10) }
  fun nextStereoA() = nextStereo(IntroStyle.SGB, IntroStyle.GBA)
  fun nextStereoB() = nextStereo(IntroStyle.GBP, IntroStyle.CTR)
  /** Options that come and go: the viewer's palettes and what a TV look adds, a settings group; then a photo deleted on the cartridge. */
  private fun opensUps(vararg l: IntroStyle?) { fun half(b: Bitmap) = Bitmap.createBitmap(b, 0, b.height / 3, b.width, b.height - b.height / 3)
    fun shots(name: String, n: Int, ms: Long) { for (k in 1..n) { step(ms); got += "$name $k" to half(front()) } }
    for (t in l) { if (t == null) start("gbMode" to false) else inLook(t, 6); val n = t?.name ?: "plain"
      r.runOnUiThread { vm.updateLcd(vm.lcd.copy(enabled = false)) }; now(photos[0].title); repeat(60) { Thread.sleep(8); step(16) }
      r.runOnUiThread { vm.updateLcd(vm.lcd.copy(enabled = true, crt = true)) }; shots("$n TV", 5, 40); step(700); r.runOnUiThread { vm.updateLcd(vm.lcd.copy(enabled = false)) }; shots("$n off", 3, 48); step(600); back(); step(500)
      if (t != null) { r.runOnUiThread { vm.toggleGbSounds() }; step(200); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); r.runOnUiThread { vm.openSettings("SOUND") }; step(1200); r.runOnUiThread { vm.toggleGbSounds() }; shots("$n sounds", 4, 48) } }
    board("opensUps" + (l[0]?.name ?: "plain"), 4, 12) }
  /** Two photos deleted on the Cartridge page keep their places; then Show deleted photos on and off: those come last, so nothing else moves. */
  private fun cartClose(vararg l: IntroStyle) { for (t in l) { inLook(t, 9)
      r.runOnUiThread { vm.deletePhotos(vm.save!!.photos.filter { !it.empty && !it.deleted }.let { listOf(it[0], it[4]) }) }; repeat(60) { step(40); Thread.sleep(6) }
      r.runOnUiThread { vm.message = null; vm.letGo() }; step(900); got += "$t closed" to front()
      for (on in listOf("on", "off")) { hit("Show deleted photos"); for (n in 1..5) { step(48); got += "$t $on $n" to front() }; step(900) }
      println("\nCART $t ${vm.cartPlaces.map { it.first }}") }
    board("cartClose" + l[0].name, 3, 11) }
  fun cartCloseA() = cartClose(IntroStyle.GBC, IntroStyle.SGB)
  fun cartCloseB() = cartClose(IntroStyle.GBP, IntroStyle.CTR)
  fun opensUpsA() = opensUps(IntroStyle.DMG, IntroStyle.SGB, null)
  fun opensUpsB() = opensUps(IntroStyle.GBP, IntroStyle.CTR)
  /** The same in the windows and on the Camera page: exposure by hand, Text in Draw, a printer's paper. */
  private fun opensMore(vararg l: IntroStyle) { fun shots(name: String, n: Int, ms: Long) { for (k in 1..n) { step(ms); got += "$name $k" to front() } }
    fun go(vararg t: String) { for (x in t) if (runCatching { now(x) }.isSuccess) return; println("\nOPENS no ${t.toList()}") }
    for (t in l) { inLook(t, 6); r.runOnUiThread { vm.wantPage = Page.CAMERA }; step(1500); go("Manual"); shots("$t by hand", 3, 60); step(600); go("Auto"); shots("$t auto", 2, 60); step(600)
      r.runOnUiThread { vm.drawing = Draw.Job(128, 112, ByteArray(128 * 112), "Draw", "Keep", null) { _, _ -> } }; step(900); go("Text"); shots("$t text", 3, 60); r.runOnUiThread { vm.drawing = null }; step(600)
      if (vm.printers.isEmpty()) r.runOnUiThread { vm.addPrinter(SavedPrinter(PrinterModel.QL, "Label printer", "192.0.2.11", 9100, PrinterModel.QL.media.first().id)) }
      r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); go("Printers"); step(900); go("Change"); shots("$t paper", 3, 60); step(500); back(); step(300) }
    board("opensMore" + l[0].name, 4, 11) }
  fun opensMoreA() = opensMore(IntroStyle.GBC, IntroStyle.SGB)
  fun opensMoreB() = opensMore(IntroStyle.GBP, IntroStyle.CTR)
  /** Print, Merge and Combine colors: what a choice there brings. */
  private fun opensLast(vararg l: IntroStyle) { fun shots(name: String, n: Int, ms: Long) { for (k in 1..n) { step(ms); got += "$name $k" to front() } }
    fun go(what: String, f: () -> Unit) { runCatching(f).onFailure { println("\nOPENS no $what: ${it.message?.take(120)}") } }
    fun soak() = repeat(40) { Thread.sleep(8); step(20) }
    for (t in l) { inLook(t, 6); if (vm.printers.isEmpty()) r.runOnUiThread { vm.addPrinter(SavedPrinter(PrinterModel.QL, "Label printer", "192.0.2.11", 9100, PrinterModel.QL.media.first().id)) }
      go("print") { hit(photos[0].title, last = false); step(500); hit("Print"); soak(); got += "$t print" to front(); now("Change"); shots("$t size", 3, 60); step(500); got += "$t print open" to front(); back(); step(300); back(); step(300) }
      r.runOnUiThread { vm.merging = vm.save!!.photos.filter { !it.empty && !it.deleted }.take(3) }; soak(); got += "$t merge" to front()
      go("add") { now("Add…"); shots("$t add", 3, 60); step(500) }; go("animation") { now("Animation"); shots("$t animation", 3, 60) }; soak(); got += "$t settled" to front(); r.runOnUiThread { vm.merging = null }; step(500) }
    board("opensLast" + l[0].name, 4, 13) }
  fun opensLastA() = opensLast(IntroStyle.DMG, IntroStyle.SGB)
  fun opensLastB() = opensLast(IntroStyle.GBP, IntroStyle.CTR)
  /** Draw's Paper with a camera's own pages (camera.gb and pocket.gb next to the output folder, never in the repo): stamp first, then paper under it, Undo. */
  fun drawPaper() { val l = listOf("camera.gb", "pocket.gb").map { File(out, "../$it") }.filter { it.exists() }.flatMap { f -> val rom = f.readBytes(); CartAlbum.find { n -> rom.copyOfRange(n * 0x4000, (n + 1) * 0x4000) } }
    println("\nPAPER ${l.size} pictures, ${CartAlbum.pages(l).size} pages, different ${CartAlbum.pages(l).distinctBy { it.contentHashCode() }.size}")
    for (px in CartAlbum.pages(l).distinctBy { it.contentHashCode() }) got += "page" to Bitmap.createBitmap(IntArray(px.size) { intArrayOf(-1, 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())[px[it].toInt()] }, 128, 112, Bitmap.Config.ARGB_8888)
    for (t in listOf(IntroStyle.DMG, IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)) { inLook(t, 3); r.runOnUiThread { vm.cameraAlbum = if (t == IntroStyle.SGB) emptyMap() else mapOf("Camera" to l); vm.drawPhoto(photos[0]) }; step(900)
      now("Stamp"); step(400); val d = r.onNodeWithContentDescription("Drawing").fetchSemanticsNode().boundsInRoot; println("\nPAPER $t drawing $d")
      r.onNodeWithContentDescription("Drawing").performTouchInput { down(center); up() }; step(400)
      now("Paper"); step(700); got += "$t paper" to front(); front().let { b -> got += "$t row" to Bitmap.createBitmap(b, 0, b.height * 7 / 10, b.width, b.height / 6) }; now("Blank"); step(400); got += "$t blank" to front(); if (t != IntroStyle.SGB) { now("Page 1"); step(400); got += "$t lined" to front(); now("Page 3"); step(400); got += "$t calendar" to front() }
      now("Undo"); step(400); got += "$t undo" to front(); r.runOnUiThread { vm.drawing = null }; step(500) }
    board("drawPaper", 3, 10) }
  fun edgeNext() { inLook(IntroStyle.SGB, 6); now(photos[0].title); repeat(120) { Thread.sleep(15); step(16) }; now("Next"); Thread.sleep(3500); peeks("next", 6, 48); step(500)
    println("\nNEXT ${vm.save!!.photos.size}"); repeat(3) { now("Next"); step(32) }; Thread.sleep(3500); peeks("fast", 5, 60); step(600); Thread.sleep(500); step(300); got += "settled" to front(); board("edgeNext", 3, 6) }
  fun movesA() = moves(IntroStyle.DMG, IntroStyle.GBC)
  fun movesB() = moves(IntroStyle.GBA, IntroStyle.SGB)
  fun movesC() = moves(IntroStyle.GBP, IntroStyle.CTR, null)
  /** Super: the dock's wood, on the page and with its Menu open. */
  fun superWood() { inLook(IntroStyle.SGB, 6); fun low(n: String) { val f = front(); got += n to Bitmap.createBitmap(f, 0, f.height * 3 / 4, f.width, f.height / 4) }
    low("dock"); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1500); low("settings"); now("Menu"); step(900); got += "menu" to front(); board("superWood", 3, 3) }
  /** Player: the Menu panel opening, its icons turning in, and the bar after the intro. */
  fun menuTurns() { inLook(IntroStyle.GBP, 6); now("Menu"); peeks("menu", 8, 64); step(600); back(); step(500)
    scen.close(); step(200)
    scen = ActivityScenario.launch(MainActivity::class.java); scen.onActivity { act = it }; vm = ViewModelProvider(act)[CamViewModel::class.java]
    r.runOnUiThread { vm.playIntro() }; step(100); r.runOnUiThread { vm.introStartedAt = null }; peeks("bar", 8, 64); board("menuTurns", 3, 8) }
  /** One button up close in every look: at rest, held, let go. */
  private fun press(vararg looks: IntroStyle) { for (t in looks) { inLook(t, 6); val v = act.window.decorView; var down = 0L
      for (name in listOf("Share all", "Open a backup")) { val n = r.onAllNodes(hasText(name, substring = true, ignoreCase = true) and hasClickAction()).onFirst().fetchSemanticsNode().boundsInRoot
        fun touch(kind: Int) { val now = android.os.SystemClock.uptimeMillis(); if (kind == 0) down = now; r.runOnUiThread { v.dispatchTouchEvent(android.view.MotionEvent.obtain(down, now, kind, n.center.x, n.center.y, 0)) } }
        fun shot(l: String) { val f = frame(); val m = 24; val x = (n.left.toInt() - m).coerceAtLeast(0); val y = (n.top.toInt() - m).coerceAtLeast(0); got += "$t $l" to Bitmap.createBitmap(f, x, y, minOf(460, f.width - x), minOf(n.height.toInt() + 2 * m, f.height - y)) }
        shot("rest"); touch(0); step(48); shot("48"); step(150); shot("200"); touch(3); step(48); shot("up 48"); step(100); shot("up 150"); step(600) }
      scen.close(); step(200) }
    board("press${looks[0]}", 1, 5) }
  /** Everything else that can be pressed, held: a photo, the switch, a settings row, a chip, the back button. */
  private fun pressMore(vararg looks: IntroStyle) { for (t in looks) { inLook(t, 6); val v = act.window.decorView
      fun held(l: String, m: androidx.compose.ui.test.SemanticsMatcher) { val n = runCatching { r.onAllNodes(m and hasClickAction()).onFirst().fetchSemanticsNode().boundsInRoot }.getOrNull() ?: run { missed += "$t $l"; return }
        val t0 = android.os.SystemClock.uptimeMillis(); fun touch(kind: Int) = r.runOnUiThread { v.dispatchTouchEvent(android.view.MotionEvent.obtain(t0, android.os.SystemClock.uptimeMillis(), kind, n.center.x, n.center.y, 0)) }
        fun shot(k: String) { val f = frame(); val x = (n.left.toInt() - 20).coerceAtLeast(0); val y = (n.top.toInt() - 20).coerceAtLeast(0); got += "$t $k" to Bitmap.createBitmap(f, x, y, minOf(440, f.width - x), minOf(n.height.toInt() + 40, 260, f.height - y)) }
        shot(l); touch(0); step(180); shot("held"); touch(3); step(600) }
      held("photo", hasContentDescription(vm.save!!.photos.first { !it.empty && !it.deleted }.title)); held("switch", hasText("Show deleted photos", ignoreCase = true) or hasContentDescription("Show deleted photos"))
      r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1600); held("row", hasText("Sound & feel", substring = true, ignoreCase = true))
      r.runOnUiThread { vm.openSettings("LOOK") }; step(1800); held("chip", androidx.compose.ui.test.isSelectable() or androidx.compose.ui.test.isSelected()); if (t != IntroStyle.CTR) held("back", hasContentDescription("Back"))
      else held("back", hasText("Back"))
      scen.close(); step(200) }
    board("more${looks[0]}", 1, 10) }
  fun moreA() = pressMore(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)
  fun moreB() = pressMore(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)
  fun pressA() = press(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)
  fun pressB() = press(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)
  fun feelDMG() = feel(IntroStyle.DMG)
  fun feelGBC() = feel(IntroStyle.GBC)
  fun feelGBA() = feel(IntroStyle.GBA)
  fun feelSGB() = feel(IntroStyle.SGB)
  fun feelGBP() = feel(IntroStyle.GBP)
  fun feelCTR() = feel(IntroStyle.CTR)
  /** Player: a block breaks down whole, glass and all (Shredder, Explode), and is built back up (Develop). */
  fun blockBreaks() { inLook(IntroStyle.GBP, 9); r.runOnUiThread { if (!vm.showDeleted) vm.toggleShowDeleted() }; step(500)
    for ((k, l) in listOf(DeleteLook.SHRED, DeleteLook.EXPLODE).withIndex()) { r.runOnUiThread { vm.pickDeleteLook(l); vm.deletePhotos(vm.save!!.photos.filter { !it.empty && !it.deleted }.let { listOf(it[k], it[k + 3]) }) }; peeks(l.label, 6, 170); step(1500); vm.message = null }
    r.runOnUiThread { vm.pickReviveLook(ReviveLook.DEVELOP); vm.recoverPhotos(vm.save!!.photos.filter { it.deleted && !it.empty }) }; peeks("Develop", 6, 150); board("blockBreaks", 2, 6) }
  /** Player: Wipe takes the blocks with it; and every load-in builds its blocks from nothing. */
  fun blockBuilds() { inLook(IntroStyle.GBP, 9)
    r.runOnUiThread { vm.pickEraseLook(EraseLook.WIPE); vm.previewErase(*vm.save!!.photos.filter { !it.empty }.map { it.index }.toIntArray()) }; peeks("Wipe", 6, 200); step(2500); vm.message = null
    // One photo at a time, held until it's in, as a read does.
    for (e in listOf(LoadEffect.FLY, LoadEffect.ROWS, LoadEffect.SCANLINE, LoadEffect.SHUFFLE)) { r.runOnUiThread { vm.pickLoadEffect(e); vm.live = null }; step(200)
      val l = CamViewModel.LiveRead(6); r.runOnUiThread { vm.live = l; l.photos[0] = photos[0]; l.photos[4] = photos[4] }; peeks(e.label, 6, if (e == LoadEffect.FLY) 200 else 110) }
    r.runOnUiThread { vm.live = null }; step(300)
    board("blockBuilds", 2, 6) }
  /** A look's own effects, nothing picked: sending four, deleting, merging, and a read coming in. */
  private fun ownFx(t: IntroStyle) { inLook(t, 9); fun ph() = vm.save!!.photos.filter { !it.empty && !it.deleted }
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(ph().take(4), move = false) } }; peeks("send ${vm.sendLookNow}", 7, 330); step(4000)
    r.runOnUiThread { vm.previewDelete(ph()[4].index) }; peeks("delete ${vm.deleteLook}", 7, 140); step(1500)
    r.runOnUiThread { vm.previewCombine() }; peeks("merge ${vm.combineLookNow}", 7, 260); step(3000)
    val l = CamViewModel.LiveRead(6); r.runOnUiThread { vm.live = l; l.photos[0] = photos[0]; l.photos[4] = photos[4] }; peeks("load ${vm.loadEffect}", 7, 130); board("own$t", 2, 7) }
  /** Saving in a look: Super's floppy disk, Color's drop; one photo, then three. */
  private fun savesIn(t: IntroStyle) { inLook(t, 9); fun ph() = vm.save!!.photos.filter { !it.empty && !it.deleted }
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSave(SaveFx.Kind.PHOTO, ph().take(1)) } }; peeks("save ${vm.saveStyleNow}", 6, 180); step(3000)
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSave(SaveFx.Kind.PHOTO, ph().take(3)) } }; peeks("three", 6, 220); step(3000)
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(ph().take(4), move = false) } }; peeks("send ${vm.sendLookNow} ${vm.bundleLook}", 6, 330); board("saves$t", 3, 6) }
  fun savesSGB() = savesIn(IntroStyle.SGB); fun savesGBC() = savesIn(IntroStyle.GBC)
  fun ownDMG() = ownFx(IntroStyle.DMG)
  fun ownGBA() = ownFx(IntroStyle.GBA)
  fun ownGBP() = ownFx(IntroStyle.GBP)
  fun ownGBC() = ownFx(IntroStyle.GBC)
  fun ownSGB() = ownFx(IntroStyle.SGB)
  fun ownCTR() = ownFx(IntroStyle.CTR)
  /** Every effect next to its look's page, by day and by night: do they share colours? */
  private fun match(t: IntroStyle) { for (night in listOf(false, true)) { if (night) { scen.close(); org.robolectric.RuntimeEnvironment.setQualifiers("+night") }
    val w = if (night) "night" else "day"; inLook(t, 9); got += "$w page" to front(); fun ph() = vm.save!!.photos.filter { !it.empty && !it.deleted }
    fun fx(name: String, waits: List<Long>, rest: Long = 4000, go: suspend () -> Unit) { later(go); for ((i, ms) in waits.withIndex()) { step(ms); got += "$w $name ${i + 1}" to front() }; step(rest); vm.message = null; repeat(3) { Thread.sleep(30); step(100) } }
    fx("send", listOf(700, 500, 700)) { vm.playSend(ph().take(4), move = false) }
    fx("cart", listOf(900, 900), 7000) { vm.previewCart() }
    fx("truck", listOf(900, 700), 6000) { vm.playSend(ph().take(1), move = true, truck = true) }
    fx("save", listOf(500, 500)) { vm.previewSave() }
    fx("print", listOf(500, 700)) { vm.previewPrint() }
    fx("merge", listOf(500, 700)) { vm.previewCombine() }
    fx("delete", listOf(250, 300), 1500) { vm.previewDelete(ph()[4].index) }
    r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); got += "$w settings" to front() }
    board("match$t", 3, 17) }
  /** A file of gb-printer-web's Export, opened; and opened again. */
  fun webIn() { start("gbMode" to true); hit("Later"); val s = photos.filter { !it.empty }.take(5)
    val f = File(RuntimeEnvironment.getApplication().cacheDir, "web.json"); f.writeText(StringBuilder().also { o -> GbPrinterWeb.write(s.mapIndexed { i, p -> GbPrinterWeb.Pic(p, "Holiday ${i + 1}", 1_700_000_000_000 + i * 86_400_000L, if (i < 2) listOf("Cats") else emptyList(), i == 1, if (i == 2) 1 else 0) }, Palettes.builtIn[1], o) }.toString())
    f.copyTo(File(out, "web.json"), true)
    r.runOnUiThread { vm.openSaveFile(Uri.fromFile(f)) }; repeat(6) { Thread.sleep(60); step(250); got += "in $it" to front() }; repeat(20) { Thread.sleep(40); step(150) }; snap("there")
    println("WEBIN ${vm.library.map { it.from }} fav=${vm.favorites.size} tags=${vm.tags} turns=${vm.turns.size}")
    r.runOnUiThread { vm.openSaveFile(Uri.fromFile(f)) }; repeat(8) { Thread.sleep(40); step(100) }; snap("again"); board("webIn", 2, 8) }
  /** A made-up Mario Paint save (or the real one in MARIO_PAINT_SRM) opened: the drawing and its animation in the library and the viewer; opened again. */
  /** Pictures and an animation on their way into a Mario Paint save: from the viewer, whole, as they are and edge to edge, flat, and one that doesn't fit. */
  private fun toPaint(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).putBoolean("paintSaveSeen", true).commit(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    val d = MarioPaintTest.blank(); val rnd = java.util.Random(4); for (y in 4 until 172) for (x in 4 until 252) MarioPaintTest.dot(d, 0x6000, x, y, 7); for (y in 4 until 84) for (x in 4 until 124) for (k in 0..3) MarioPaintTest.dot(d, 0, x + k % 2 * 128, y + k / 2 * 88, 1 + rnd.nextInt(15)); val file = MarioPaintTest.pack(MarioPaintTest.blank())
    for (l in looks) { val n = l?.name ?: "plain"; start("gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later"); missed.clear()
      val c = shots(); val g = c.grey(); fun photo(l2: ColorCombine.Layers?, moves: Int = 0) = CameraSave.Photo(97, -1, 128, 112, g, deleted = false, empty = false, color = l2, parts = if (moves > 0) List(moves) { k -> CameraSave.Part(128, 112, ByteArray(g.size) { i -> g[(i + k * 6) % g.size] }, null) } else null, frameMs = if (moves > 0) 200 else 0)
      fun open(p: CameraSave.Photo) { r.runOnUiThread { vm.toPaint(p) }; step(900) }
      open(photo(null)); snap("$n photo"); hit("×1"); snap("$n as it is"); hit("Filled"); snap("$n edge"); r.runOnUiThread { vm.painting!!.save = Uri.fromFile(File(RuntimeEnvironment.getApplication().cacheDir, "Mario Paint.srm").also { it.writeBytes(file) }) }; step(300); hit("Save"); repeat(40) { if (vm.message == null) { Thread.sleep(60); step(100) } }; println("PAINT $n saved: ${vm.message}, busy ${vm.busy}, open ${vm.painting != null}"); vm.message = null; r.runOnUiThread { vm.painting = null }; step(500)
      open(photo(c)); snap("$n color"); hit("Dithered"); snap("$n dithered"); r.runOnUiThread { vm.painting!!.full = true }; step(300); snap("$n too much"); hit("Leave out its animation"); hit("Cancel"); println("PAINT $n closed ${vm.painting == null}")
      open(photo(null, 5)); snap("$n moving"); hit("9 pictures"); snap("$n nine"); hit("Cancel"); println("PAINT $n no words for $missed"); scen.close() }
    board(name, 3, 9) }
  /** The Library's Mario Paint tab: none before there's something for it; a save opened goes there and lands there, Photos keeps to photos, the Library's button goes round the tabs, what's removed can be recovered there, a colouring page lands there, and the viewer stays in its tab. */
  private fun paintTab(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    val d = MarioPaintTest.blank(); for (y in 30 until 90) for (x in 40 until 160) MarioPaintTest.dot(d, 0x6000, x, y, 1 + x / 20); for (k in 0..3) for (y in 20 until 50) for (x in 20 + k * 12 until 50 + k * 12) MarioPaintTest.dot(d, 0, x + k % 2 * 128, y + k / 2 * 88, 7); d[0x5FFE] = 6
    val save = File(app.cacheDir, "paint.srm").also { it.writeBytes(MarioPaintTest.pack(d)) }; val game = File(app.cacheDir, "paint.sfc").also { it.writeBytes(MarioPaintTest.game(0x50000, 0x72400)) }
    for (l in looks) { val n = l?.name ?: "plain"; Library.load(app).forEach { Library.remove(app, it.id) }; File(app.filesDir, MarioPaint.FILE).delete(); app.filesDir.listFiles()!!.filter { it.name.startsWith("album_") }.forEach { it.delete() }
      start("gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later"); missed.clear()
      fun wait(ms: Int = 24) = repeat(ms) { Thread.sleep(40); step(120) }
      fun tell(w: String) = println("PAINT $n $w: page ${vm.shownPage} tabs ${vm.libraryTabs} library ${vm.library.map { "${it.width}x${it.height}${if (it.binnedAt != null) " bin" else ""}" }} arriving ${vm.arrivals.size} says ${vm.message}")
      vm.addToLibrary(photos.filter { !it.empty }.take(4)); wait(40); vm.message = null
      r.runOnUiThread { vm.wantPage = Page.LIBRARY }; wait(12); tell("before"); got += "$n before" to front()
      r.runOnUiThread { vm.openSaveFile(Uri.fromFile(save)) }; for (k in 0..60) { if (vm.shownPage == Page.PAINT) break; Thread.sleep(40); step(60) }; step(500); got += "$n landing" to allWindows(); wait(30); tell("opened"); vm.message = null; step(300); got += "$n tab" to front()
      r.onAllNodes(hasClickAction() and hasContentDescription(tr("Mario Paint") + " · ", substring = true)).onFirst().performClick(); Thread.sleep(300); step(900); got += "$n viewer" to front(); hit("Draw"); step(900); println("PAINT $n draws ${vm.drawing?.w}"); got += "$n draw" to front(); back(); step(500)
      hit("Photos"); wait(10); tell("photos"); got += "$n photos" to front()
      if (vm.docked) { val seen = ArrayList<Page>(); repeat(2) { r.onAllNodes(hasClickAction() and hasContentDescription(tr("Library"))).onFirst().performClick(); wait(10); seen += vm.shownPage }; println("PAINT $n button goes $seen") }
      r.runOnUiThread { vm.wantPage = Page.PAINT }; wait(10); r.runOnUiThread { vm.removeFromLibrary(vm.libraryPhotos.filter { it.paint }.take(1)) }; wait(30); vm.message = null; tell("removed"); got += "$n removed" to front(); r.runOnUiThread { if (!vm.showDeletedOn) vm.toggleShowDeleted() }; wait(6); r.runOnUiThread { vm.recoverPhotos(vm.libraryPhotos.filter { it.deleted }) }; wait(30); tell("recovered"); r.runOnUiThread { if (vm.showDeletedOn) vm.toggleShowDeleted() }
      vm.message = null; r.runOnUiThread { vm.wantPage = Page.LIBRARY }; wait(10); r.runOnUiThread { vm.openSaveFile(Uri.fromFile(game)) }; for (k in 0..80) { if (vm.albumOpen) break; Thread.sleep(40); step(60) }; step(700); tell("game"); got += "$n game" to front()
      r.onAllNodes(hasContentDescription(tr("Mario Paint")) and hasClickAction()).onLast().performClick(); step(300); hit("Keep"); wait(30); tell("kept"); vm.message = null; step(300); got += "$n kept" to front()
      r.runOnUiThread { vm.findStereo(); vm.wantPage = Page.LIBRARY }; wait(10); got += "$n three" to front(); if (vm.docked) { val seen = ArrayList<Page>(); repeat(3) { r.onAllNodes(hasClickAction() and hasContentDescription(tr("Library"))).onFirst().performClick(); wait(10); seen += vm.shownPage }; println("PAINT $n three tabs go $seen") }
      r.runOnUiThread { vm.turnStereo(false) }; println("PAINT $n no words for $missed"); scen.close() }
    board(name, 2, 9) }
  fun paintTabA() = paintTab("paintTabA", null, IntroStyle.DMG)
  fun paintTabB() = paintTab("paintTabB", IntroStyle.GBC, IntroStyle.GBA)
  fun paintTabC() = paintTab("paintTabC", IntroStyle.SGB, IntroStyle.GBP)
  fun paintTabD() = paintTab("paintTabD", IntroStyle.CTR)
  /** Flat photo files (a DSi's) in Photos among the drawn ones, 3D ones only in 3D: opened, picked together, shared, saved, removed, undone, recovered and gone for good; then the Mario Paint tab's switch. */
  private fun flatPhotos(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    fun eye(dx: Int, k: Int) = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF88AACC.toInt()); val p = android.graphics.Paint()
      for (i in 0 until 40) { p.color = 0xFF000000.toInt() or (i * (0x5A3C71 + k * 991) and 0xFFFFFF); c.drawRect((i * 53 % 600 + dx).toFloat(), (i * 37 % 440).toFloat(), (i * 53 % 600 + dx + 44).toFloat(), (i * 37 % 440 + 36).toFloat(), p) } }
    val flat = List(2) { File(app.cacheDir, "HNI_000${it + 1}.JPG").apply { writeBytes(jpeg(eye(0, it))) } }; val deep = File(app.cacheDir, "HNI_0009.MPO").apply { writeBytes(Stereo.mpo(jpeg(eye(0, 5)), jpeg(eye(6, 5)))) }
    for (l in looks) { val n = l?.name ?: "plain"; Library.load(app).forEach { Library.remove(app, it.id) }; File(app.filesDir, "stereo").deleteRecursively()
      app.getSharedPreferences("settings", 0).edit().remove("stereoOpen").remove("paintOn").remove("binHours").commit()
      start("gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later"); missed.clear()
      fun wait(ms: Int = 24) = repeat(ms) { Thread.sleep(40); step(120) }
      fun own() = vm.photosOf(Page.LIBRARY)
      fun files() = own().count { it.stereo != null }
      fun tell(w: String) = println("PAINT $n $w: page ${vm.shownPage} tabs ${vm.libraryTabs} photos ${own().size} of them files ${files()} bin ${vm.binnedOf(Page.LIBRARY)} | 3D ${vm.photosOf(Page.STEREO).size} | says ${vm.message ?: vm.undoOffer}")
      vm.addToLibrary(photos.filter { !it.empty }.take(4)); wait(40); vm.message = null
      r.runOnUiThread { vm.openStereoFiles(flat.map { Uri.fromFile(it) }) }; wait(); tell("flat opened"); check(files() == 2 && vm.shownPage == Page.LIBRARY && Page.STEREO !in vm.libraryTabs) { "flat ones are in Photos" }; got += "$n photos" to front()
      r.onAllNodes(hasClickAction() and hasContentDescription("HNI_0001", substring = true)).onFirst().performClick(); Thread.sleep(500); step(900); got += "$n viewer" to front()
      // Something new in the library while it's open: it stays.
      r.runOnUiThread { vm.addToLibrary(photos.filter { !it.empty }.drop(4).take(1)) }; wait(30); vm.message = null; println("PAINT $n viewer stays ${vm.photoOpen}"); back(); step(700)
      r.onAllNodes(hasClickAction() and hasContentDescription("HNI_0001", substring = true)).onFirst().performTouchInput { longClick() }; step(500); got += "$n one picked" to front(); hit("All"); step(500); got += "$n all picked" to front(); hit("Save"); wait(12); got += "$n save" to front(); r.runOnUiThread { vm.saveAsk = null }; step(500); r.onAllNodes(hasClickAction() and hasText(tr("Cancel"), ignoreCase = true)).onLast().performClick(); step(500)
      val all = own(); val shared = ArrayList<Uri>(); var done = false; r.runOnUiThread { kotlinx.coroutines.MainScope().launch { shared += vm.shareAllUris(all).orEmpty(); done = true } }; for (k in 0..60) { if (done) break; wait(1) }
      println("PAINT $n shared ${shared.map { it.lastPathSegment }}"); println("PAINT $n sizes ${all.map { p -> vm.exportBitmap(p).let { "${it.width}x${it.height}" } }}")
      vm.message = null; r.runOnUiThread { vm.removeFromLibrary(all) }; wait(40); tell("removed"); check(own().isEmpty() && vm.binnedOf(Page.LIBRARY) == all.size) { "all in the bin" }
      r.runOnUiThread { vm.undoDelete() }; wait(40); vm.undoOffer = null; tell("undone"); check(own().size == all.size && files() == 2) { "all back" }
      r.runOnUiThread { vm.removeFromLibrary(own().filter { it.stereo != null } + own().first { it.stereo == null }) }; wait(40); vm.undoOffer = null; r.runOnUiThread { if (!vm.showDeletedOn) vm.toggleShowDeleted() }; wait(20); got += "$n bin" to front()
      r.runOnUiThread { vm.recoverPhotos(own().filter { it.deleted && it.stereo?.name != "HNI_0002.JPG" }) }; wait(40); tell("recovered"); check(vm.binnedOf(Page.LIBRARY) == 1) { "one left in the bin" }
      r.runOnUiThread { vm.forgetPhotos(own().filter { it.deleted }) }; wait(50); tell("for good"); check(files() == 1 && vm.binnedOf(Page.LIBRARY) == 0) { "one gone for good" }; r.runOnUiThread { if (vm.showDeletedOn) vm.toggleShowDeleted() }; wait(12); vm.message = null
      r.runOnUiThread { vm.openStereoFiles(listOf(Uri.fromFile(deep))) }; wait(30); tell("3D opened"); vm.stereoOpen = null; step(500); got += "$n three" to front(); check(vm.photosOf(Page.STEREO).size == 1 && files() == 1) { "3D apart" }
      r.runOnUiThread { vm.wipeStereo(false) }; wait(20); tell("3D wiped"); check(files() == 1 && vm.photosOf(Page.STEREO).isEmpty()) { "flat ones stay" }; vm.message = null
      // The switch.
      val d = MarioPaintTest.blank(); for (y in 30 until 90) for (x in 40 until 160) MarioPaintTest.dot(d, 0x6000, x, y, 1 + x / 20); val save = File(app.cacheDir, "flat.srm").also { it.writeBytes(MarioPaintTest.pack(d)) }
      check(!vm.paintFound) { "nothing of it yet" }; r.runOnUiThread { vm.openSaveFile(Uri.fromFile(save)) }; wait(50); vm.message = null; tell("painting"); check(Page.PAINT in vm.libraryTabs) { "its tab" }
      r.runOnUiThread { vm.wantPage = Page.SETTINGS }; wait(10); r.runOnUiThread { vm.openSettings("PHOTOS") }; wait(10); got += "$n switch" to front(); r.runOnUiThread { vm.turnPaint(false) }; wait(4); r.runOnUiThread { vm.openSettings(null); vm.wantPage = Page.LIBRARY }; wait(12); tell("off"); check(Page.PAINT !in vm.libraryTabs && vm.library.any { it.paint }) { "hidden, kept" }; got += "$n off" to front()
      MarioPaintTest.dot(d, 0x6000, 9, 9, 3); save.writeBytes(MarioPaintTest.pack(d)); r.runOnUiThread { vm.openSaveFile(Uri.fromFile(save)) }; wait(50); vm.message = null; tell("another"); check(Page.PAINT in vm.libraryTabs) { "back on" }
      println("PAINT $n no words for $missed"); scen.close() }
    board(name, 2, 8) }
  fun flatPhotosA() = flatPhotos("flatPhotosA", null, IntroStyle.DMG)
  fun flatPhotosB() = flatPhotos("flatPhotosB", IntroStyle.GBC, IntroStyle.GBA)
  fun flatPhotosC() = flatPhotos("flatPhotosC", IntroStyle.SGB, IntroStyle.GBP)
  fun flatPhotosD() = flatPhotos("flatPhotosD", IntroStyle.CTR)
  /** GIFs opened: one of Game Boy photos (its first is in the library as a still) comes in as it is, opened again it's there already; any other is framed while it plays, in grey and in colour. */
  private fun gifs(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    fun file(n: String, b: ByteArray) = File(app.cacheDir, n).also { it.writeBytes(b) }.let(Uri::fromFile)
    val greys = intArrayOf(-1, 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt()); val g = shots().grey(); val still = List(4) { k -> ByteArray(g.size) { i -> g[(i + k * 6) % g.size] } }
    val exact = file("photos.gif", Merge.gif(still.map { px -> IntArray(256 * 224) { greys[px[it / 512 * 128 + it % 256 / 2].toInt()] } }, 256, 224, 200))
    val other = file("ball.gif", Merge.gif(List(8) { k -> IntArray(300 * 200) { val x = it % 300; val y = it / 300; val dx = x - 60 - k * 25; val dy = y - 100; if (dx * dx + dy * dy < 1600) 0xFFE02020.toInt() else 0xFF000000.toInt() or (x / 30 * 25 shl 8) or (200 - y / 20 * 16) } }, 300, 200, 120))
    for (l in looks) { val n = l?.name ?: "plain"; Library.load(app).forEach { Library.remove(app, it.id) }; Library.add(app, CameraSave.Photo(98, -1, 128, 112, still[0], deleted = false, empty = false))
      start("gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later"); missed.clear()
      fun wait(of: () -> Boolean) { for (i in 0..60) { if (of()) break; Thread.sleep(50); step(80) } }
      fun open(u: Uri) { vm.message = null; r.runOnUiThread { vm.openShared(listOf(u)) }; wait { vm.message != null || vm.converting != null }; step(700) }
      fun tell(w: String) = println("PAINT $n $w: ${vm.library.map { "${it.from} ${it.width}x${it.height} parts ${it.parts?.size} ms ${it.frameMs}${if (it.color != null) " color" else ""}" }} says ${vm.message}, busy ${vm.busy}")
      open(exact); tell("exact"); got += "$n in" to front(); r.onAllNodes(hasClickAction() and hasContentDescription(tr("Animation"), substring = true)).onFirst().performClick(); Thread.sleep(300); step(900); got += "$n viewer" to front(); back(); step(500); open(exact); tell("again")
      open(other); got += "$n framing" to front(); Thread.sleep(200); step(500); got += "$n later" to front(); hit("Color photo"); step(400); got += "$n colors" to front(); vm.message = null; hit("Keep in library"); wait { vm.message != null }; step(900); tell("other"); got += "$n kept" to front()
      println("PAINT $n no words for $missed"); scen.close() }
    board(name, 2, 7) }
  fun gifsA() = gifs("gifsA", null, IntroStyle.DMG)
  fun gifsB() = gifs("gifsB", IntroStyle.GBC, IntroStyle.GBA)
  fun gifsC() = gifs("gifsC", IntroStyle.SGB, IntroStyle.GBP)
  fun gifsD() = gifs("gifsD", IntroStyle.CTR)
  fun toPaintA() = toPaint("toPaintA", null, IntroStyle.DMG)
  fun toPaintB() = toPaint("toPaintB", IntroStyle.GBC, IntroStyle.GBA)
  fun toPaintC() = toPaint("toPaintC", IntroStyle.SGB, IntroStyle.GBP)
  fun toPaintD() = toPaint("toPaintD", IntroStyle.CTR)
  fun marioPaint() { val d = MarioPaintTest.blank(); fun disc(at: Int, cx: Int, cy: Int, rad: Int, c: Int) { for (y in cy - rad..cy + rad) for (x in cx - rad..cx + rad) if ((x - cx) * (x - cx) + (y - cy) * (y - cy) <= rad * rad) MarioPaintTest.dot(d, at, x, y, c) }
    for (c in 1..15) disc(0x6000, 24 + (c - 1) % 5 * 50, 40 + (c - 1) / 5 * 48, 18, c); for (i in 0..3) disc(0, 40 + i % 2 * 128 + i * 12, 40 + i / 2 * 88, 14, 7); d[0x5FFE] = 6
    val f = File(RuntimeEnvironment.getApplication().cacheDir, "paint.srm")
    for (l in listOf(null, IntroStyle.GBP)) { val n = l?.name ?: "plain"; f.writeBytes(MarioPaintTest.pack(d)); start("gbMode" to (l != null), "theme" to (l ?: IntroStyle.DMG).name); hit("Later"); Library.load(RuntimeEnvironment.getApplication()).forEach { Library.remove(RuntimeEnvironment.getApplication(), it.id) }; setter("setLibrary").invoke(vm, Library.load(RuntimeEnvironment.getApplication()))
      fun open() { r.runOnUiThread { vm.openSaveFile(Uri.fromFile(f)) }; repeat(24) { Thread.sleep(60); step(120) } }
      open(); got += "$n in" to front(); println("PAINT $n: ${vm.library.map { "${it.from} ${it.width}x${it.height} parts ${it.parts?.size} ms ${it.frameMs}" }} says ${vm.message}"); open(); println("PAINT $n again: ${vm.library.size} says ${vm.message}"); vm.message = null; step(400)
      for (k in 0..1) { r.onAllNodes(hasClickAction() and hasContentDescription(vm.libraryPhotos[k].title)).onFirst().performClick(); Thread.sleep(300); step(900); got += "viewer $k" to front(); hit("To Mario Paint"); got += "to Mario Paint $k" to front(); println("PAINT $n on its way: ${vm.painting?.count}, missed $missed"); hit("Cancel"); step(400) }
      System.getenv("MARIO_PAINT_SRM")?.let { p -> File(p).copyTo(f, true); open(); println("PAINT $n real: ${vm.library.size} says ${vm.message}"); vm.message = null; got += "real" to front() }; missed.clear(); scen.close() }
    board("marioPaint", 3, 6) }
  /** Mario Paint's game file (made up, or the real one in MARIO_PAINT_SFC) opened in every look: its pictures come up, one is kept and lands, its stamps and letters in Draw on a grey and a colour photo. */
  private fun paintGame(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    val f = File(app.cacheDir, "paint.sfc"); f.writeBytes(System.getenv("MARIO_PAINT_SFC")?.let { File(it).readBytes() } ?: MarioPaintTest.game(0x50000, 0x72400))
    for (l in looks) { val n = l?.name ?: "plain"; File(app.filesDir, MarioPaint.FILE).delete(); app.filesDir.listFiles()!!.filter { it.name.startsWith("album_") }.forEach { it.delete() }; Library.load(app).forEach { Library.remove(app, it.id) }
      start("gbMode" to (l != null), "theme" to (l ?: IntroStyle.DMG).name); hit("Later"); missed.clear()
      fun open() { r.runOnUiThread { vm.openSaveFile(Uri.fromFile(f)) }; repeat(30) { Thread.sleep(60); step(100) } }
      open(); println("PAINT $n: stamps ${vm.stamps.map { it.first to it.second.size }} pictures ${vm.cameraAlbum.mapValues { it.value.size }} open ${vm.albumOpen} page ${vm.shownPage} says ${vm.message}"); got += "$n opened" to allWindows()
      r.onAllNodes(hasContentDescription("Mario Paint")).onFirst().performClick(); step(300); got += "$n picked" to front(); vm.message = null
      now("Keep"); for (k in 1..3) { Thread.sleep(80); step(220); got += "$n lands $k" to allWindows() }; step(2500); println("PAINT $n kept: ${vm.library.map { "${it.from} ${it.width}x${it.height}" }} says ${vm.message}"); vm.message = null
      open(); println("PAINT $n again: says ${vm.message}"); hit("Close"); vm.message = null
      fun put(x: Float, y: Float) { r.onAllNodes(hasContentDescription(tr("Drawing"))).onFirst().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * x, height * y)); up() }; step(200) }
      val zero = shots(); for (color in listOf(false, true)) { var over: IntArray? = null; r.runOnUiThread { vm.drawing = Draw.Job(128, 112, zero.grey(), "Draw", "Keep", color = zero.takeIf { color }) { _, o -> over = o } }; step(900)
        hit("Stamp"); hit("Mario Paint"); hit("×2"); put(0.25f, 0.3f); if (color) { val p = vm.palettes[vm.paletteOrder[2]].short; r.onAllNodes(hasText(p) and hasClickAction()).onFirst().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); step(200) }; put(0.7f, 0.3f)
        got += "$n ${if (color) "color" else "grey"}" to front(); if (color) { hit("Move"); put(0.7f, 0.3f); hit("Own colors"); got += "$n own again" to front() }
        hit("Text"); hit("Mario Paint"); r.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onFirst().performTextInput("Hello É 12!"); step(200); put(0.5f, 0.8f); got += "$n text" to front(); hit("Keep"); step(600) }
      scen.close() }
    board(name, 3, 9) }
  fun paintGameA() = paintGame("paintGameA", null, IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)
  fun paintGameB() = paintGame("paintGameB", IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)
  /** Mario Paint's songs: a save comes in before its game, Play asks for the game and goes on; the audio window, a WAV and a MIDI, a new name, then a save with only a song, and Songs' data deleted. */
  private fun paintSongs(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    fun file(n: String, b: ByteArray) = File(app.cacheDir, n).also { it.writeBytes(b) }.let(Uri::fromFile)
    val tune = PaintSongTest.song(24, true, 80, *List(12) { listOf(it * 2, it % 3, it, 1 + it) }.toTypedArray())
    val drawn = MarioPaintTest.blank().also { d -> for (y in 0 until 60) for (x in 0 until 60) MarioPaintTest.dot(d, 0x6000, 40 + x, 40 + y, 1); tune.copyInto(d, 0xB800) }
    val game = paintRom(tune)
    val save = System.getenv("MARIO_PAINT_SRM")?.let { File(it).readBytes() } ?: MarioPaintTest.pack(drawn)
    for (l in looks) { val n = l?.name ?: "plain"; app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      start("nosave" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later"); missed.clear()
      fun wait(k: Int = 20) = repeat(k) { Thread.sleep(40); step(100) }
      fun until(k: Int = 300, ok: () -> Boolean) { var i = 0; while (!ok() && i++ < k) { Thread.sleep(25); step(40) } }
      val sav = file("my tune.srm", save); val rom = file("paint.sfc", game)
      r.runOnUiThread { vm.openSaveFile(sav) }; until { vm.message != null }; wait(8); println("PAINT $n save: ${vm.message} | songs ${vm.songsUnlocked} kept ${vm.keptSongs.map { it.file.name + " " + it.song.name }}"); snap("$n save")
      r.runOnUiThread { vm.message = null; vm.wantPage = Page.SONGS }; wait(20); snap("$n songs")
      r.runOnUiThread { vm.playSong("kept:${vm.keptSongs[0].file.name}", vm.keptSongs[0].song) }; until { vm.playedSecs > 0.2 }; println("PAINT $n play without the game: ${vm.playingSong}"); r.runOnUiThread { vm.stopSong() }; wait(3)
      r.runOnUiThread { vm.message = null; vm.usePaintGame(sav) }; until { vm.message != null }; println("PAINT $n wrong file: ${vm.message}")
      r.runOnUiThread { vm.message = null; vm.playSong("kept:${vm.keptSongs[0].file.name}", vm.keptSongs[0].song) }; until { vm.playedSecs > 0.2 }; println("PAINT $n ours ${vm.playingSong} ${vm.playedSecs} says ${vm.message} asks ${vm.lsdjRomWanted}"); snap("$n ours")
      r.runOnUiThread { vm.stopSong(); vm.message = null; vm.usePaintGame(rom) }; until { vm.message != null }; println("PAINT $n added: ${vm.message}"); r.runOnUiThread { vm.message = null; vm.playSong("kept:${vm.keptSongs[0].file.name}", vm.keptSongs[0].song) }
      until { vm.playedSecs > 0.2 }; println("PAINT $n plays ${vm.playingSong} ${vm.playedSecs} says ${vm.message} own ${vm.paintSound?.songs?.map { it.name }}"); vm.message = null; snap("$n plays"); toEnd(); snap("$n end")
      val before = vm.playingSong; r.runOnUiThread { val s = vm.paintSound!!.songs; vm.playSong("paint:${s[0].name}", s[0], s.map { "paint:${it.name}" to it }) }; wait(6); println("PAINT $n from $before to ${vm.playingSong} skip ${vm.canSkip}"); r.runOnUiThread { vm.stopSong() }; wait(3)
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription(tr("More"), substring = true) and androidx.compose.ui.test.hasContentDescription("Mario Paint 1", substring = true)).onLast().performClick(); step(500); snap("$n more")
      r.onAllNodes(androidx.compose.ui.test.hasContentDescription(tr("Save to"), substring = true) and androidx.compose.ui.test.hasContentDescription("Mario Paint 1", substring = true)).onLast().performClick(); step(900); hit("Audio file…"); snap("$n audio"); hit("Cancel"); step(500)
      for (k in 0..3) { val got = ArrayList<Uri>(); vm.message = null; r.runOnUiThread { val s = vm.paintSound!!.songs[0]; when (k) { 0 -> vm.songAudio(s, true, 0); 1 -> vm.songAudio(s, true, 0, apart = true); 2 -> vm.songAudio(s, false, 0, score = Score.MIDI); else -> vm.songAudio(s, true, 0) { got += it } } }; until(600) { vm.message != null || got.isNotEmpty() }; println("PAINT $n file $k: ${vm.message} $got") }
      snap("$n made"); vm.message = null
      r.runOnUiThread { vm.renameKept(vm.keptSongs[0], "Été, new") }; until { vm.keptSongs.firstOrNull()?.song?.name == "Été, new" }; println("PAINT $n named ${vm.keptSongs.map { it.file.name + " " + it.song.name }}")
      // The same save again: nothing twice; then one with only a song.
      r.runOnUiThread { vm.message = null; vm.openSaveFile(sav) }; until { vm.message != null }; wait(6); println("PAINT $n again: ${vm.message} kept ${vm.keptSongs.size}")
      val only = MarioPaintTest.blank().also { PaintSongTest.song(9, false, 20, listOf(0, 0, 4, 4), listOf(5, 1, 6, 7)).copyInto(it, 0xB800) }; r.runOnUiThread { vm.message = null; vm.openSaveFile(file("only.sav", MarioPaintTest.pack(only))) }; until { vm.message != null }; wait(20); println("PAINT $n only a song: ${vm.message} kept ${vm.keptSongs.map { it.song.name }}"); snap("$n only")
      r.runOnUiThread { vm.message = null; vm.openSaveFile(file("none.sav", MarioPaintTest.pack(MarioPaintTest.blank()))) }; until { vm.message != null }; println("PAINT $n empty: ${vm.message}")
      r.runOnUiThread { vm.message = null; vm.openSaveFile(rom) }; until { vm.message != null }; println("PAINT $n game again: ${vm.message}")
      r.runOnUiThread { vm.message = null; vm.wantPage = Page.SETTINGS }; wait(12); r.runOnUiThread { vm.openSettings("SONGS") }; wait(8); snap("$n songs settings"); val k0 = vm.keptSongs[0].song as PaintSong; hit("Handheld Studio"); wait(4); println("PAINT $n default ours ${vm.band(k0) === OwnSounds}, a song for the game's ${vm.band(k0.playedOn(false)) === vm.paintSound}"); snap("$n ours picked"); hit("Mario Paint"); wait(4); println("PAINT $n default the game's ${vm.band(k0) === vm.paintSound}, a song for ours ${vm.band(k0.playedOn(true)) === OwnSounds}"); hit("Delete Songs' data…"); step(800); snap("$n wipe"); hit("Delete"); wait(8); println("PAINT $n wiped: ${vm.message} kept ${vm.keptSongs.size} sound ${vm.paintSound != null} ${vm.paintSoundFile.exists()} songs ${vm.songsUnlocked}")
      // The game first: it opens Songs by itself.
      r.runOnUiThread { vm.openSettings(null); vm.message = null; vm.openSaveFile(rom) }; until { vm.message != null }; wait(12); println("PAINT $n game first: ${vm.message} songs ${vm.songsUnlocked}"); snap("$n game first")
      println("PAINT $n no words for $missed"); scen.close() }
    board(name, 2, 11) }
  /** Making a Mario Paint song: new without its game, notes tapped down, one too many, erased, back and forward, played from a step, kept, changed again, into a save, thrown away, and one Android closed the app on. */
  private fun songEditor(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    fun file(n: String, b: ByteArray) = File(app.cacheDir, n).also { it.writeBytes(b) }.let(Uri::fromFile)
    val tune = PaintSongTest.song(24, true, 80, *List(12) { listOf(it * 2, it % 3, it, 1 + it) }.toTypedArray())
    val game = paintRom(tune)
    val save = MarioPaintTest.pack(MarioPaintTest.blank().also { d -> for (y in 0 until 60) for (x in 0 until 60) MarioPaintTest.dot(d, 0x6000, 40 + x, 40 + y, 1); PaintSongTest.song(9, true, 30, listOf(0, 0, 2, 5)).copyInto(d, 0xB800) })
    fun check(what: String, ok: Boolean) { if (!ok) println("PAINT FAIL $what") }
    for (l in looks) { val n = l?.name ?: "plain"; app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      start("nosave" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later"); missed.clear()
      fun wait(k: Int = 12) = repeat(k) { Thread.sleep(40); step(100) }
      fun until(k: Int = 300, ok: () -> Boolean) { var i = 0; while (!ok() && i++ < k) { Thread.sleep(25); step(40) } }
      /** A tap on the staff, by step and height as it's laid out. */
      fun tap(st: Int, note: Int?) { val node = r.onNode(hasContentDescription(tr("Staff"))); val sz = node.fetchSemanticsNode().size; val d = act.resources.displayMetrics.density; val top = 24 * d; val row = minOf((sz.height - top) / 15, 26 * d); val stepW = maxOf(row * 1.9f, 36 * d) + 4 * d
        val x = 8 * d + (st + 0.5f) * stepW; val y = if (note == null) top / 2 else top + (sz.height - top - row * 15) / 2 + row * (14 - note); node.performTouchInput { down(androidx.compose.ui.geometry.Offset(x, y)); up() }; step(500) }
      r.runOnUiThread { vm.openSaveFile(file("my tune.srm", save)) }; until { vm.message != null }; r.runOnUiThread { vm.message = null; vm.wantPage = Page.SONGS }; wait(20); snap("$n songs")
      // A drag starts after 8 dp, as on a phone; the test setup waits for 16, more than a line of the staff with the phone on its side.
      android.view.ViewConfiguration.get(act).let { c -> org.robolectric.shadow.api.Shadow.extract<Any>(c).let { s -> s.javaClass.getDeclaredField("touchSlop").run { isAccessible = true; setInt(s, (8 * act.resources.displayMetrics.density).toInt()) } }; check("$n slop", android.view.ViewConfiguration.get(act).scaledTouchSlop == (8 * act.resources.displayMetrics.density).toInt()) }
      hit("Make music"); hit("Mario Paint song"); wait(); snap("$n new"); check("$n opened", vm.songEdit != null); val e = vm.songEdit!!
      tap(0, 8); tap(1, 13); tap(2, 1); check("$n three notes ${e.song.notes}", e.song.notes == 3 && e.song.has(0, 8) && e.song.has(1, 13) && e.song.has(2, 1))
      hit("Yoshi"); tap(3, 5); hit("Heart"); tap(3, 7); hit("Car"); tap(3, 9); hit("Dog"); tap(3, 11); snap("$n full"); check("$n four at once ${e.song.notes}", e.song.notes == 6 && !e.song.has(3, 11)); check("$n car", e.song.note(3, 0)?.instrument == 13)
      hit("Eraser"); tap(3, 7); check("$n erased", !e.song.has(3, 7)); hit("Undo"); check("$n undone", e.song.has(3, 7)); hit("Redo"); check("$n redone", !e.song.has(3, 7))
      // Dragged: the middle of three right above each other goes over the top one to the next free line, one step back; onto a taken line it stays; sideways nothing moves.
      fun drag(st: Int, from: Float, to: Float, side: Float = 0f, shot: String? = null) { val node = r.onNode(hasContentDescription(tr("Staff"))); val sz = node.fetchSemanticsNode().size; val d = act.resources.displayMetrics.density; val top = 24 * d; val row = minOf((sz.height - top) / 15, 26 * d); val stepW = maxOf(row * 1.9f, 36 * d) + 4 * d
        fun y(k: Float) = top + (sz.height - top - row * 15) / 2 + row * (14 - k)
        val x = 8 * d + (st + 0.5f) * stepW
        node.performTouchInput { down(androidx.compose.ui.geometry.Offset(x, y(from))) }; for (k in 1..12) { node.performTouchInput { moveTo(androidx.compose.ui.geometry.Offset(x + side * stepW * k / 12, y(from + (to - from) * k / 12))) }; step(16) }; shot?.let { snap(it) }; node.performTouchInput { up() }; step(500) }
      val flat = e.song; hit("Yoshi"); tap(4, 6); hit("Heart"); tap(4, 7); hit("Car"); tap(4, 8); val stack = e.song; fun at(h: Int) = (0..2).firstNotNullOfOrNull { v -> e.song.note(4, v)?.takeIf { it.note == h }?.instrument }
      val heart = at(7)
      drag(4, 7f, 8f); check("$n stays off a taken line", e.song === stack); drag(4, 7f, 9f, shot = "$n held"); check("$n dragged past ${at(9)}", at(9) == heart && at(6) != null && at(8) != null && at(7) == null && e.song.notes == stack.notes); snap("$n dragged")
      hit("Undo"); check("$n one step back", e.song === stack); drag(4, 6.3f, 1f); check("$n lowest one down", at(1) != null && at(6) == null && at(7) == heart); hit("Undo"); drag(4, 7f, 7.2f, side = -2f); check("$n sideways", e.song === stack); drag(4, 7f, 7f, side = 2f); drag(4, 11f, 13f); check("$n nothing there", e.song === stack)
      hit("Undo"); hit("Undo"); hit("Undo"); check("$n unstacked", e.song === flat)
      for (k in 0..13) { hit(PaintPlayer.NAMES[k]); tap(k % 8, 2 + k % 12) }; tap(5, null); check("$n from ${e.from}", e.from == 5); hit("3/4"); check("$n beats", e.song.beats == 3); snap("$n more")
      hit("Play"); until { vm.playedSecs > 0.1 }; check("$n plays on ours", vm.playingSong == EDITING && vm.paintSound == null && !vm.lsdjRomWanted); snap("$n ours"); hit("Stop"); wait(2); r.runOnUiThread { vm.message = null; vm.usePaintGame(file("paint.sfc", game)) }; until { vm.paintSound != null }; hit("Play"); until { vm.playingSong != null }; wait(4); println("PAINT $n plays ${vm.playingSong} at ${vm.heardStep()} says ${vm.message}"); vm.message = null
      // Round and round, or it's over before the switch is looked at.
      val once = vm.songEdit!!.song; r.runOnUiThread { vm.songEdit!!.change(once.looping(true)); vm.playEdit(0) }; until { vm.playingSong != null }
      hit("Mario Paint"); wait(2); snap("$n whose"); println("PAINT $n before the switch ${vm.playingSong}"); hit("Handheld Studio"); until { vm.playingSong != null }; wait(3); check("$n made for ours ${vm.playingSong}", vm.songEdit!!.song.ours == true && vm.band(vm.songEdit!!.song) === OwnSounds && vm.playingSong == EDITING); snap("$n for ours"); hit("Undo"); wait(3); check("$n undone", vm.songEdit!!.song.ours == null && vm.band(vm.songEdit!!.song) === vm.paintSound); hit("Redo"); wait(2); check("$n goes on", vm.playingSong == EDITING); r.runOnUiThread { vm.stopSong() }; wait(2); val room = vm.songEdit!!.song; r.runOnUiThread { vm.songEdit!!.change(room.put(0, 8, 1)!!.let { it.put(0, 6, 2) ?: it }.let { it.put(0, 4, 3) ?: it }); vm.songEdit!!.from = 0 }; wait(3); hit("Dog"); tap(0, 12); snap("$n full, button there"); r.runOnUiThread { vm.songEdit!!.change(room); vm.songEdit!!.from = 5 }; r.runOnUiThread { vm.songEdit!!.change(vm.songEdit!!.song.looping(false)); vm.playEdit(0) }; until { vm.playingSong != null }
      check("$n plays the edit", vm.playingSong == "editing"); snap("$n playing"); hit("Loop"); wait(3); check("$n loops", e.song.loops); if (vm.playingSong != null) hit("Stop"); wait(3); check("$n stopped", vm.playingSong == null)
      hit("End here"); check("$n ends ${e.song.steps}", e.song.steps == 6); snap("$n end"); val made = e.song; hit("Clear"); check("$n cleared", e.song.notes == 0 && e.song.steps == 6); snap("$n clear"); hit("Undo"); check("$n back", e.song === made)
      hit("Save"); until { vm.message != null }; wait(); println("PAINT $n kept: ${vm.message} ${vm.keptSongs.map { it.song.name }}"); check("$n closed", vm.songEdit == null && vm.keptSongs.size == 2); check("$n kept for ours", vm.keptSongs.map { (it.song as PaintSong).ours }.toSet() == setOf(null, true)); vm.message = null; snap("$n kept")
      // Changed again: the same file, one song still.
      val k = vm.keptSongs.first { it.song.name == made.name }; r.runOnUiThread { vm.editSong(k.song as PaintSong, k.file) }; wait(); hit("Mario"); tap(4, 13); hit("Close"); wait(3); snap("$n keep?"); hit("Keep"); until { vm.message != null }; wait(3); check("$n same file", vm.keptSongs.size == 2 && (vm.keptSongs.first { it.file == k.file }.song as PaintSong).has(4, 13)); vm.message = null
      // Closed with nothing changed: no question. Thrown away: as it was.
      r.runOnUiThread { vm.editSong(k.song as PaintSong, k.file) }; wait(4); hit("Close"); wait(4); check("$n closes by itself", vm.songEdit == null)
      r.runOnUiThread { vm.editSong(vm.paintSound!!.songs[0]) }; wait(); snap("$n game's"); hit("Clear"); hit("Mario"); tap(1, 3); hit("Close"); wait(3); hit("Throw away"); wait(4); check("$n thrown away", vm.songEdit == null && vm.keptSongs.size == 2)
      // Into a save: its drawing stays.
      val uri = file("into.srm", save); r.runOnUiThread { vm.message = null; vm.songToSave(made, uri) }; until { vm.message != null }; println("PAINT $n into a save: ${vm.message}"); check("$n written ${vm.message}", vm.message!!.startsWith("Saved in") && MarioPaint.read(File(uri.path!!).readBytes()) != null && !File(uri.path!!).readBytes().contentEquals(save)); vm.message = null
      // Parked when the app goes away, and there again after.
      r.runOnUiThread { vm.editSong() }; wait(4); tap(2, 6); r.runOnUiThread { vm.parkEdit() }; val f = File(app.filesDir, "song-open.paintsong"); check("$n parked", f.exists() && PaintSong.read(f.readBytes())!!.has(2, 6)); hit("Close"); wait(3); hit("Throw away"); wait(4); check("$n not parked any more", !f.exists())
      println("PAINT $n done, no words for $missed"); scen.close() }
    board(name, 2, 12) }
  /** Fill with Mario Paint's colours and patterns: on a drawing of its in full colour (its own, then a palette, then our dots), undone; the pen after it; then on a grey photo in shades. */
  private fun paintFill(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    fun file(n: String, b: ByteArray) = File(app.cacheDir, n).also { it.writeBytes(b) }.let(Uri::fromFile)
    fun check(what: String, ok: Boolean) { if (!ok) println("PAINT FAIL $what") }
    fun away() { hit("Close"); step(300); hit("Throw away") }
    val save = MarioPaintTest.pack(MarioPaintTest.blank().also { d -> for (y in 0 until 100) for (x in 0 until 140) if (x < 3 || y < 3 || x > 136 || y > 96 || x in 70..72) MarioPaintTest.dot(d, 0x6000, 40 + x, 40 + y, 13) })
    val game = System.getenv("MARIO_PAINT_SFC")?.let { File(it).readBytes() } ?: MarioPaintTest.game(0x50000, 0x72400)
    for (l in looks) { val n = l?.name ?: "plain"; app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      start("nosave" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later")
      fun wait(k: Int = 12) = repeat(k) { Thread.sleep(40); step(100) }
      fun until(k: Int = 300, ok: () -> Boolean) { var i = 0; while (!ok() && i++ < k) { Thread.sleep(25); step(40) } }
      fun at(x: Float, y: Float) { r.onAllNodes(hasContentDescription(tr("Drawing"))).onFirst().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * x, height * y)); up() }; step(300) }
      r.runOnUiThread { vm.openSaveFile(file("a.srm", save)) }; until { vm.library.isNotEmpty() }; wait(); r.runOnUiThread { vm.drawPhoto(vm.libraryPhotos[0]) }; wait(6); missed.clear(); hit("Fill"); snap("$n no game"); at(0.3f, 0.5f); away(); wait(4)
      r.runOnUiThread { vm.openSaveFile(file("paint.sfc", game)) }; until { vm.paintFills.isNotEmpty() }; wait(20); check("$n 90 fills ${vm.paintFills.size}", vm.paintFills.size == 90); back(); wait(4); vm.message = null
      r.runOnUiThread { vm.drawPhoto(vm.libraryPhotos.first { it.color != null }) }; wait(6); hit("Fill"); hit("Mario Paint"); hit("Pattern 1"); at(0.3f, 0.5f); hit("Pattern 32"); at(0.55f, 0.5f); hit("Pattern 81"); at(0.95f, 0.95f); snap("$n filled")
      hit("Undo", last = false); snap("$n undone"); hit("Dots"); at(0.95f, 0.95f); hit("Mario Paint"); r.runOnUiThread { }; hit("Pen"); r.onAllNodes(hasContentDescription(tr("Drawing"))).onFirst().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.1f, height * 0.9f)); moveTo(androidx.compose.ui.geometry.Offset(width * 0.9f, height * 0.1f)); up() }; step(300); snap("$n pen")
      val had = vm.library.size; hit("Keep in library"); until { vm.library.size > had }; wait(); val kept = vm.library.filter { it.color?.over != null }.maxBy { it.savedAt }.color!!.over!!; check("$n kept ${kept.distinct().size}", kept.distinct().size >= 5 && kept.any { it == vm.paintFills[0].argb!![0] })
      r.runOnUiThread { vm.drawPhoto(CameraSave(save(11)).photos.filter { !it.empty && !it.deleted }[3]) }; wait(6); hit("Fill"); hit("Mario Paint"); at(0.05f, 0.05f); at(0.5f, 0.9f); snap("$n grey"); away(); wait(3)
      println("PAINT $n done, no words for $missed"); scen.close() }
    board(name, 2, 10) }
  fun paintFillA() = paintFill("paintFillA", null, IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)
  fun paintFillB() = paintFill("paintFillB", IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)
  /** A song under an animation: from one save it comes picked; None and back; a new name, a change and a deleted song; no chip for a GIF or a still photo; the game asked for when it's needed. */
  private fun songVideo(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    fun file(n: String, b: ByteArray) = File(app.cacheDir, n).also { it.writeBytes(b) }.let(Uri::fromFile)
    fun check(what: String, ok: Boolean) { if (!ok) println("PAINT FAIL $what") }
    val tune = PaintSongTest.song(9, false, 150, listOf(0, 0, 2, 5), listOf(4, 1, 3, 9)); val game = PaintSongTest.game(0xC00E4, 0x17310, tune).also { r -> MarioPaintTest.game(0x50000, 0x72400).let { g -> g.copyInto(r, 0x50000, 0x50000, 0x60000); g.copyInto(r, 0x72000, 0x72000, 0x78000); g.copyInto(r, 0x7FC0, 0x7FC0, 0x7FE0) } }
    val save = MarioPaintTest.pack(MarioPaintTest.blank().also { d -> for (y in 0 until 60) for (x in 0 until 60) { MarioPaintTest.dot(d, 0x6000, 40 + x, 40 + y, 1); for (n in 0..3) MarioPaintTest.dot(d, 0, 20 + n % 2 * 128 + x, 10 + n / 2 * 88 + y / (n + 1), 7) }; PaintSongTest.song(24, true, 80, *List(12) { listOf(it * 2, it % 3, it, 1 + it) }.toTypedArray()).copyInto(d, 0xB800) })
    for (l in looks) { val n = l?.name ?: "plain"; app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      start("nosave" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later"); missed.clear()
      fun wait(k: Int = 12) = repeat(k) { Thread.sleep(40); step(100) }
      fun until(k: Int = 300, ok: () -> Boolean) { var i = 0; while (!ok() && i++ < k) { Thread.sleep(25); step(40) } }
      fun anim() = vm.libraryPhotos.first { it.frames != null }
      fun chips() = r.onAllNodes(hasText(tr("Song: X").replace("X", ""), substring = true)).fetchSemanticsNodes().size
      r.runOnUiThread { vm.openSaveFile(file("my tune.srm", save)) }; until { vm.library.size >= 2 && vm.keptSongs.isNotEmpty() }; wait(20); vm.message = null; check("$n linked ${anim().song} ${vm.keptSongs.map { it.song.key }}", vm.songOf(anim().song)?.name == "my tune")
      r.runOnUiThread { vm.wantPage = Page.PAINT }; val tile = hasClickAction() and hasContentDescription(tr("Mario Paint animation"), substring = true, ignoreCase = true); wait(20); until { r.onAllNodes(tile).fetchSemanticsNodes().isNotEmpty() }; r.onAllNodes(tile).onFirst().performClick(); wait(20)
      try { r.onAllNodes(hasText("MP4")).onFirst().performScrollTo() } catch (e: Throwable) { missed += "scroll" }; step(400); check("$n none for a GIF", chips() == 0); snap("$n gif"); hit("MP4"); wait(3); check("$n chip", chips() == 1); snap("$n song")
      // Heard in the preview: the note in its corner, the frames by the song's clock; gone with the window.
      hit("Play its song"); until { vm.playedSecs > 0.1 }; wait(4); check("$n sings ${vm.playingSong}", vm.playingSong?.startsWith("reel") == true); snap("$n sings"); hit("Stop"); wait(2); check("$n hushed", vm.playingSong == null)
      hit("Play its song"); until { vm.playingSong != null }; r.runOnUiThread { vm.pickSong(anim(), null) }; wait(6); check("$n no song, no sound", vm.playingSong == null); r.runOnUiThread { vm.pickSong(anim(), vm.keptSongs[0].song) }; wait(6)
      r.onAllNodes(hasText("my tune", substring = true, ignoreCase = true) and hasClickAction()).onFirst().performClick(); step(500); snap("$n menu"); hit("None"); wait(6); check("$n none", anim().song == null); snap("$n none"); r.runOnUiThread { vm.pickSong(anim(), vm.keptSongs[0].song) }; wait(6); check("$n back", anim().song != null); snap("$n again")
      hit("Save"); until(200) { vm.message != null }; wait(6); check("$n on ours", vm.paintSound == null && vm.pendingPlay == null); snap("$n saved"); println("PAINT $n export: ${vm.message} busy ${vm.busy}"); vm.message = null; back(); wait(4)
      r.runOnUiThread { vm.renameKept(vm.keptSongs[0], "other") }; wait(8); check("$n renamed", vm.songOf(anim().song)?.name == "other")
      r.runOnUiThread { val k = vm.keptSongs[0]; vm.editSong(k.song as PaintSong, k.file); vm.songEdit!!.let { it.change(it.song.put(1, 1, 1)!!) }; vm.closeEdit(true) }; wait(12); vm.message = null; check("$n changed ${vm.songOf(anim().song)?.key}", (vm.songOf(anim().song) as? PaintSong)?.has(1, 1) == true)
      r.runOnUiThread { vm.forgetKept(vm.keptSongs[0]) }; wait(8); check("$n deleted", vm.songOf(anim().song) == null); r.runOnUiThread { vm.wantPage = Page.PAINT }; wait(4)
      println("PAINT $n done, no words for $missed"); scen.close() }
    board(name, 2, 12) }
  fun songVideoA() = songVideo("songVideoA", null, IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)
  fun songVideoB() = songVideo("songVideoB", IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)
  /** Mario Paint: the file in MARIO_PAINT_SFC, else a made-up one with [tune] in it. */
  fun paintRom(tune: ByteArray): ByteArray = System.getenv("MARIO_PAINT_SFC")?.let { File(it).readBytes() } ?: PaintSongTest.game(0xC00E4, 0x17310, tune).also { r -> MarioPaintTest.game(0x50000, 0x72400).let { g -> g.copyInto(r, 0x50000, 0x50000, 0x60000); g.copyInto(r, 0x72000, 0x72000, 0x78000); g.copyInto(r, 0x7FC0, 0x7FC0, 0x7FE0) } }
  /** The Player look in the GameCube's own letters: a made-up IPL.bin, or the owner's (IPL_BIN); added in Settings, every page in [langs], a wrong file, off again; opened in a pixel look it brings the look along. */
  private fun cubeFont(name: String, vararg langs: String) { val app = RuntimeEnvironment.getApplication(); val f = File(app.cacheDir, "IPL.bin"); f.writeBytes(System.getenv("IPL_BIN")?.let { File(it).readBytes() } ?: CubeFontTest.ipl())
    fun check(what: String, ok: Boolean) { if (!ok) println("PAINT FAIL $what") }
    fun until(k: Int = 400, ok: () -> Boolean) { var i = 0; while (!ok() && i++ < k) { Thread.sleep(25); step(40) } }
    for (l in langs) { app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      start("nosave" to true, "gbMode" to true, "intro" to "GBP", "theme" to "GBP", "language" to l); hit("Later"); missed.clear()
      fun look(what: String) { r.runOnUiThread { vm.message = null; vm.wantPage = Page.SETTINGS }; step(1500); hit("Look"); step(900); snap("$l $what") }
      look("without"); check("$l row", r.onAllNodes(hasText(tr("GameCube font"))).fetchSemanticsNodes().isNotEmpty())
      r.runOnUiThread { vm.useCubeFont(Uri.fromFile(File(app.cacheDir, "wrong.bin").also { it.writeBytes(ByteArray(5000)) })) }; until { vm.message != null && vm.busy == null }; check("$l wrong ${vm.message}", vm.cubeFont == null)
      r.runOnUiThread { vm.message = null; vm.useCubeFont(Uri.fromFile(f)) }; until { vm.cubeFont != null && vm.busy == null }; step(900); check("$l added ${vm.message}", vm.message == "GameCube font added."); snap("$l with"); check("$l kept", File(app.filesDir, CubeFont.FILE).exists() && File(app.filesDir, "fonts").list()!!.count { it.startsWith("cube-") } == 2 && CubeFont.ready(app) != null)
      for (p in Page.entries) { r.runOnUiThread { vm.message = null; vm.wantPage = p }; step(1600); if (vm.shownPage == p) snap("$l ${p.name.lowercase()}") }
      look("again"); hit("Remove"); step(600); until { !File(app.filesDir, CubeFont.FILE).exists() }; check("$l removed", vm.cubeFont == null && File(app.filesDir, "fonts").list()!!.none { it.startsWith("cube-") }); println("PAINT $l done, no words for $missed"); scen.close() }
    if (langs[0] == "en") { app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", setOf("DMG")).commit(); start("nosave" to true, "gbMode" to true, "intro" to "DMG", "theme" to "DMG", "language" to "en"); hit("Later"); r.runOnUiThread { vm.openSaveFile(Uri.fromFile(f)) }; until { vm.theme == IntroStyle.GBP }; check("opened ${vm.theme} ${vm.message}", vm.theme == IntroStyle.GBP && vm.cubeFont != null); scen.close() }
    board(name, 2, 12) }
  fun cubeFontA() = cubeFont("cubeFontA", "en", "nl", "de")
  fun cubeFontB() = cubeFont("cubeFontB", "ja", "fr", "es")
  /** The song editor on its side, on a tablet and with big letters. */
  fun songEditorSizes() { val app = RuntimeEnvironment.getApplication(); val f = File(app.cacheDir, "paint.sfc"); f.writeBytes(paintRom(PaintSongTest.song(24, true, 80, *List(12) { listOf(it * 2, it % 3, it, 1 + it) }.toTypedArray())))
    for ((q, big) in listOf("w800dp-h360dp-land" to 1f, "w800dp-h1200dp-port" to 1f, "w360dp-h640dp-port" to 1.6f, "w600dp-h260dp-land" to 1f)) for (l in listOf(null, IntroStyle.SGB, IntroStyle.GBP)) { org.robolectric.RuntimeEnvironment.setQualifiers("+$q"); org.robolectric.RuntimeEnvironment.setFontScale(big)
      start("gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name); hit("Later"); r.runOnUiThread { vm.usePaintGame(Uri.fromFile(f)) }; repeat(400) { if (vm.paintSound == null) { Thread.sleep(40); step(60) } }; r.runOnUiThread { vm.message = null; vm.wantPage = Page.SONGS }; repeat(6) { Thread.sleep(40); step(100) }
      vm.message = null; r.runOnUiThread { vm.stopSong(); vm.editSong(vm.paintSound!!.songs[0]) }; repeat(8) { Thread.sleep(40); step(100) }; snap("$q $l"); scen.close() }
    board("songEditorSizes", 2, 6) }
  fun songEditorA() = songEditor("songEditorA", null, IntroStyle.DMG)
  fun songEditorB() = songEditor("songEditorB", IntroStyle.GBC, IntroStyle.GBA)
  fun songEditorC() = songEditor("songEditorC", IntroStyle.SGB, IntroStyle.GBP)
  /** The window for a nanoloop in the reader (no way to write to it), and what's said after its backup. */
  /** An EZ-Flash Junior in the reader: the offer, the saves on its card, and what it says when it can't. */
  fun juniorA() = junior("juniorA", null, IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)
  fun juniorB() = junior("juniorB", IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)
  private fun junior(name: String, vararg looks: IntroStyle?) { val lang = listOf("en", "nl", "de", "ja", "es", "fr", "it", "pt")
    fun entry(n: String, kind: CardGames.Kind, game: Boolean = false) = CardGames.Entry(n, kind, if (kind == CardGames.Kind.NONE) null else GameCard.Item("SAVER", "$n.sav", 0x20000, null), if (game) GameCard.Item("", "$n.gb", 0x100000, null) else null)
    val song = LsdjSave.SongFile("NIGHT", 0, ByteArray(LsdjSave.SONG))
    for (l in looks) { val n = l?.name ?: "plain"; val i = l?.ordinal ?: 0; fun check(what: String, ok: Boolean) { if (!ok) println("PAINT FAIL $n $what") }
      start("gbMode" to (l != null), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[i % lang.size]); hit("Later"); missed.clear()
      vm.gameOffer = CamViewModel.GameOffer(JuniorCard.NAME, false, 0, card = true); step(500); snap("$n offer"); vm.gameOffer = null
      vm.cardView = CardView(true, listOf(entry("lsdj9_2_L", CardGames.Kind.SONGS), entry("photo", CardGames.Kind.CAMERA))); step(500); snap("$n two")
      vm.cardView = CardView(true, listOf(entry("lsdj9_2_L", CardGames.Kind.SONGS), entry("lsdj(SAV3)", CardGames.Kind.SONG)), song); step(500); snap("$n put")
      r.runOnUiThread { vm.turnLsdjTool(true) }; val all = List(12) { k -> entry(if (k == 1) "A very long name for a copy that goes on and on (World) (Rev 2)" else "lsdj(SAV${k + 1})", CardGames.Kind.entries[k % 4], game = k % 4 != 2) }
      vm.cardView = CardView(false, all); step(500); snap("$n tool"); hit(tr("More") + " lsdj(SAV1)"); snap("$n menu"); hit("Duplicate"); snap("$n copy"); hit("Cancel"); hit(tr("More") + " lsdj(SAV1)"); hit("Delete"); snap("$n delete"); hit("Cancel")
      hit("Close"); step(400); check("stays open", vm.cardView == null)
      r.runOnUiThread { vm.homeNewer = true }; step(400); snap("$n newer"); hit("Cancel"); check("asks on", !vm.homeNewer); vm.songBack = song to CardHome(true, all[0], ""); step(400); snap("$n back"); hit("Not now"); check("back stays", vm.songBack == null)
      println("PAINT $n done, no words for $missed"); scen.close() }
    board(name, 2, 10) }
  fun nanoOffer() { val lang = listOf("en", "es", "ja", "nl", "de", "fr", "pt", "it")
    for ((i, l) in (listOf(null) + IntroStyle.entries.filter { it != IntroStyle.OFF }).withIndex()) { val n = l?.name ?: "plain"
      start("gbMode" to (l != null), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[i % lang.size]); hit("Later"); missed.clear()
      vm.gameOffer = CamViewModel.GameOffer("NANOLOOP", false, NanoCart.FLASH); step(500); snap("$n nanoloop")
      println("PAINT $n ${if (r.onAllNodes(hasText(tr("Put a backup on it…"), ignoreCase = true)).fetchSemanticsNodes().isEmpty()) "only reads" else "FAIL offers to write"}")
      vm.gameOffer = null; vm.message = "Saved. ${3} of 8 banks have music."; step(500); snap("$n saved"); vm.message = "Couldn't find its music. Nothing was changed."; step(500); snap("$n not found")
      vm.message = null; vm.gameOffer = CamViewModel.GameOffer("Game Boy Advance", false, 0, advance = true); step(500); snap("$n advance"); if (r.onAllNodes(hasText(tr("Back up nanoloop two"), ignoreCase = true)).fetchSemanticsNodes().size != 1) println("PAINT FAIL $n no backup")
      println("PAINT $n done, no words for $missed"); scen.close() }
    board("nanoOffer", 2, 8) }
  fun songEditorD() = songEditor("songEditorD", IntroStyle.CTR)
  fun paintSongsA() = paintSongs("paintSongsA", null, IntroStyle.DMG)
  fun paintSongsB() = paintSongs("paintSongsB", IntroStyle.GBC, IntroStyle.GBA)
  fun paintSongsC() = paintSongs("paintSongsC", IntroStyle.SGB, IntroStyle.GBP)
  fun paintSongsD() = paintSongs("paintSongsD", IntroStyle.CTR)
  /** A folder as an SD card, for the app's own card scan. */
  class CardFolder : android.content.ContentProvider() {
    companion object { lateinit var root: File }
    private fun at(u: Uri) = File(root, android.provider.DocumentsContract.getDocumentId(u).removePrefix("/"))
    override fun onCreate() = true
    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): android.database.Cursor { val cols = p!!; val c = android.database.MatrixCursor(cols); val dir = u.lastPathSegment == "children"; val d = at(u)
      for (f in if (dir) d.listFiles()!!.sorted() else listOf(d)) c.addRow(cols.map { k -> when (k) { "document_id" -> "/" + f.relativeTo(root).path; "_display_name" -> f.name; "mime_type" -> if (f.isDirectory) "vnd.android.document/directory" else "application/octet-stream"; "last_modified" -> f.lastModified(); "_size" -> f.length(); else -> null } }); return c }
    override fun openFile(u: Uri, m: String) = android.os.ParcelFileDescriptor.open(at(u), android.os.ParcelFileDescriptor.MODE_READ_ONLY)
    override fun getType(u: Uri) = "application/octet-stream"
    override fun insert(u: Uri, v: android.content.ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(u: Uri, v: android.content.ContentValues?, s: String?, a: Array<out String>?) = 0
  }
  /** An SD card with Mario Paint, two saves (one twice as long as it should be) and things that aren't: its button, what comes in, and everything done with those pictures after. */
  private fun paintCard(name: String, l: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    val card = File(app.cacheDir, "testcard").apply { deleteRecursively(); mkdirs() }; CardFolder.root = card; org.robolectric.Robolectric.buildContentProvider(CardFolder::class.java).create("test.card")
    fun d(k: Int) = MarioPaintTest.blank().also { d -> for (y in 0 until 60) for (x in 0 until 60) { MarioPaintTest.dot(d, 0x6000, 40 + x, 40 + y, k); for (n in 0..3) if (k == 1) MarioPaintTest.dot(d, 0, 20 + n % 2 * 128 + x, 10 + n / 2 * 88 + y / (n + 1), 7) } }
    File(card, "Games").mkdir(); File(card, "sd2snes/saves").mkdirs(); File(card, "Games/Paint.sfc").writeBytes(MarioPaintTest.game(0x50000, 0x72400)); File(card, "Games/Other.sfc").writeBytes(ByteArray(0x100000)); File(card, "Games/Short.smc").writeBytes(ByteArray(300))
    File(card, "sd2snes/saves/a.srm").writeBytes(MarioPaintTest.pack(d(1))); File(card, "sd2snes/saves/b.sav").writeBytes(MarioPaintTest.pack(d(4)).let { it + it }); File(card, "sd2snes/saves/empty.srm").writeBytes(MarioPaintTest.pack(MarioPaintTest.blank())); File(card, "sd2snes/saves/other.srm").writeBytes(ByteArray(0x8000) { it.toByte() }); File(card, "sd2snes/saves/zero.srm").writeBytes(ByteArray(0))
    start("gbMode" to (l != null), "theme" to (l ?: IntroStyle.DMG).name); hit("Later"); missed.clear(); fun wait(n: Int = 30) = repeat(n) { Thread.sleep(50); step(100) }
    r.runOnUiThread { vm.useStereoTree(android.provider.DocumentsContract.buildTreeDocumentUri("test.card", "/")) }; wait(); println("CARD $name: games ${vm.cardPaint?.games?.size} saves ${vm.cardPaint?.saves?.size} lsdj ${vm.cardSaves.size} says ${vm.message}"); vm.message = null; snap("card")
    hit("Mario Paint"); wait(); println("CARD $name in: ${vm.library.map { "${it.from} ${it.width}x${it.height} parts ${it.parts?.size}" }} stamps ${vm.stamps.map { it.second.size }} says ${vm.message}"); snap("in"); vm.message = null
    r.runOnUiThread { vm.openCardPaint() }; wait(); println("CARD $name again: ${vm.library.size} says ${vm.message}"); vm.message = null
    for ((k, part) in listOf("still" to false, "moves" to true)) { fun pic() = vm.libraryPhotos.first { (it.parts != null) == part }
      fun view() { r.onAllNodes(hasClickAction() and hasContentDescription(pic().title)).onFirst().performClick(); Thread.sleep(200); step(900) }
      if (!part) { view(); hit("Colors…"); snap("$k colors"); back() } else { view(); println("CARD $name animation colors: ${r.onAllNodes(hasText("Colors…", ignoreCase = true)).fetchSemanticsNodes().size}"); back() }; if (!part) { view(); hit("Draw"); hit("Stamp"); hit("Mario Paint"); hit("×3"); r.onAllNodes(hasContentDescription(tr("Drawing"))).onFirst().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.7f, height * 0.6f)); up() }; step(200); snap("$k draw"); hit("Keep in library"); wait(12); println("CARD $name drawn: ${vm.library.size} says ${vm.message}"); vm.message = null }
      else { view(); hit("Edit"); snap("$k edit"); back(); view(); hit("Split into photos"); wait(12); println("CARD $name split: ${vm.library.size} ${vm.library.count { it.parts != null }} says ${vm.message}"); vm.message = null }
      val b = vm.exportBitmap(vm.libraryPhotos.first()); println("CARD $name $k export ${b.width}x${b.height}") }
    val some = vm.libraryPhotos; r.runOnUiThread { vm.saveForPrinterWeb(some) }; wait(8); println("CARD $name web: ${some.count { GbPrinterWeb.fits(it) }} of ${some.size} says ${vm.message}"); vm.message = null
    println("CARD $name print: " + vm.printPreview(some.first { it.width == 248 }, PrinterModel.EPSON.media.first()).let { "${it.w}x${it.h}" })
    snap("end"); board(name, 2, 8) }
  fun paintCardA() = paintCard("paintCardA", null)
  fun paintCardB() = paintCard("paintCardB", IntroStyle.SGB)
  /** Retro mode written in Mario Paint's letters: the pages and Settings, in the Super look and Game Boy's. */
  fun paintFont() { val app = RuntimeEnvironment.getApplication(); CartFont.store(app, MarioPaint.sheets(System.getenv("MARIO_PAINT_SFC")?.let { File(it).readBytes() } ?: MarioPaintTest.game(0x50000, 0x72400))!!, MarioPaint.FILE)
    for (t in listOf(IntroStyle.SGB, IntroStyle.DMG)) { inLook(t, 6); r.runOnUiThread { vm.pickCameraFont("Mario Paint") }; step(1500)
      for (p in listOf(Page.ALBUM, Page.LIBRARY, Page.FRAMES, Page.CAMERA)) { r.runOnUiThread { vm.wantPage = p }; step(1500); vm.message = null; snap("$t $p") }
      r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); snap("$t settings"); for (p in listOf("LOOK", "EFFECTS", "ABOUT")) { r.runOnUiThread { vm.openSettings(p) }; step(1000); snap("$t $p"); r.runOnUiThread { vm.openSettings(null) }; step(500) }; scen.close() }
    board("paintFont", 2, 8) }
  /** Settings → Version & backup, to its end, in two looks. */
  fun aboutPage() { for (t in listOf(IntroStyle.DMG, IntroStyle.CTR)) { inLook(t, 3); r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1200); r.runOnUiThread { vm.openSettings("ABOUT") }; step(1000); snap("$t"); toEnd(); snap("$t end"); scen.close() }; board("aboutPage", 2, 4) }
  /** The truck, the printer and the save in every pixel look: each moves as its console could. */
  fun ownMoves() { for (t in listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB)) { inLook(t, 9); val p = photos.take(1)
      later { vm.playSend(p, move = true, truck = true) }; peeks("$t truck", 6, 170); step(6500); vm.message = null
      later { vm.previewPrint() }; step(700); peeks("$t print", 8, 140); step(2500); later { vm.previewSave() }; step(200); peeks("$t save", 4, 200); step(2500); scen.close() }
    board("ownMoves", 2, 18) }
  fun matchDMG() = match(IntroStyle.DMG)
  fun matchGBC() = match(IntroStyle.GBC)
  fun matchGBA() = match(IntroStyle.GBA)
  fun matchSGB() = match(IntroStyle.SGB)
  fun matchGBP() = match(IntroStyle.GBP)
  fun matchCTR() = match(IntroStyle.CTR)
  /** The effects only one console has: presents and Layers (3DS), Poof and Pile up (Super), Curtain (Color). */
  fun newFx() { fun ph() = vm.save!!.photos.filter { !it.empty && !it.deleted }
    inLook(IntroStyle.CTR, 9); val l = CamViewModel.LiveRead(6); r.runOnUiThread { vm.live = l; l.photos[0] = photos[0]; l.photos[4] = photos[4]; l.photos[5] = photos[5] }; peeks("Presents", 8, 120); r.runOnUiThread { vm.live = null }; step(600)
    r.runOnUiThread { vm.previewCombine() }; step(500); peeks("Layers", 8, 240); step(3000)
    r.runOnUiThread { vm.pickTheme(IntroStyle.SGB) }; step(1000); r.runOnUiThread { vm.previewDelete(ph()[4].index) }; peeks("Poof", 8, 95); step(1500)
    r.runOnUiThread { vm.previewCombine() }; step(600); peeks("Pile up", 8, 180); step(3000)
    r.runOnUiThread { vm.pickTheme(IntroStyle.GBC) }; step(1000); r.runOnUiThread { vm.turnPage(true, false) { vm.wantPage = Page.LIBRARY } }; peeks("Curtain", 8, 70); board("newFx", 2, 8) }
  /** Color's page switch, both ways and out of the menu. */
  fun curtain() { inLook(IntroStyle.GBC, 9); r.runOnUiThread { vm.turnPage(true, false) { vm.wantPage = Page.LIBRARY } }; peeks("on", 6, 85); step(800); r.runOnUiThread { vm.turnPage(false, false) { vm.wantPage = Page.ALBUM } }; peeks("back", 6, 85); board("curtain", 2, 6) }
  /** The 3D photo's window in every look: the wiggle, then the 3D glasses format. */
  fun view3d() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    fun eye(dx: Int) = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).also { b -> val c = android.graphics.Canvas(b); c.drawColor(0xFF88AACC.toInt()); val p = Paint()
      for (i in 0 until 40) { p.color = 0xFF000000.toInt() or (i * 0x5A3C71 and 0xFFFFFF); c.drawRect((i * 53 % 300 + dx).toFloat(), (i * 37 % 220).toFloat(), (i * 53 % 300 + dx + 22).toFloat(), (i * 37 % 220 + 18).toFloat(), p) } }
    val f = File(app.cacheDir, "HNI_0001.MPO").apply { writeBytes(Stereo.mpo(jpeg(eye(0)), jpeg(eye(6)))) }
    start("gbMode" to false); hit("Later"); r.runOnUiThread { vm.openStereoFiles(listOf(android.net.Uri.fromFile(f))) }; repeat(12) { Thread.sleep(50); step(48) }
    fun settle(n: Int = 8) = repeat(n) { Thread.sleep(40); step(60) }
    for (t in IntroStyle.entries) { r.runOnUiThread { vm.stereoOpen = null; if (t != IntroStyle.OFF) { if (!vm.gbMode) vm.toggleGbMode(); vm.pickTheme(t) } }; step(900); vm.message = null
      r.runOnUiThread { vm.pickStereoExport(null); vm.stereoOpen = vm.stereoFiles.first() }; settle(14); got += "${t.label} wiggle" to allWindows()
      r.runOnUiThread { vm.pickStereoExport(Stereo.Layout.GLASSES) }; settle(); got += "${t.label} glasses" to allWindows() }
    board("view3d", 2, 7) }
  /** Real 3DS photos (FRAMES_DIR/3ds, never in the repo): the depth each one keeps against how far its parts really are apart; then opened with it. */
  fun ownDepth3d() { val fs = File(out, "../3ds").listFiles { f -> f.name.endsWith(".MPO", true) }!!.sorted(); val log = StringBuilder()
    for (f in fs) { val b = f.readBytes(); val (l, rr) = Stereo.eyes(b)!!; val lb = android.graphics.BitmapFactory.decodeByteArray(l, 0, l.size); val rb = android.graphics.BitmapFactory.decodeByteArray(rr, 0, rr.size)
      val ll = luma(lb); val lr = luma(rb); val d = CtrPhoto.depth(b)
      val parts = listOf(0.25f, 0.5f, 0.75f).map { y -> listOf(0.2f, 0.4f, 0.6f, 0.8f).map { x -> Stereo.lineUp(ll, lr, lb.width, lb.height, x, y, d).first } }
      log.append("${f.name} ${lb.width}x${lb.height} depth=$d shift=${d?.let { CtrPhoto.toShift(it, lb.height) }} middle=${Stereo.align(ll, lr, lb.width, lb.height)} parts=$parts\n") }
    File(out, "ownDepth3d.txt").writeText(log.toString())
    RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true, "intro" to "DMG", "theme" to "DMG"); hit("Later"); r.runOnUiThread { vm.openStereoFiles(fs.take(2).map { android.net.Uri.fromFile(it) }) }; repeat(20) { Thread.sleep(50); step(48) }
    r.runOnUiThread { vm.pickStereoExport(Stereo.Layout.GLASSES); vm.message = null; vm.stereoOpen = vm.stereoFiles.first() }; repeat(25) { Thread.sleep(60); step(60) }; got += "own depth" to allWindows()
    r.runOnUiThread { vm.pickStereoExport(null) }; repeat(8) { Thread.sleep(40); step(60) }; got += "wiggle" to allWindows()
    if (!vm.stereoPoint) r.runOnUiThread { vm.turnStereoPoint(true) }; repeat(4) { step(60) }; got += "Point on, none set" to allWindows()
    r.runOnUiThread { vm.setStereoDepth(vm.stereoFiles.first(), androidx.compose.ui.geometry.Offset(0.3f, 0.6f)) }; repeat(15) { Thread.sleep(60); step(60) }; got += "own point" to allWindows()
    board("ownDepth3d", 1, 4) }
  /** The page scrolled while photos leave their tiles: Save, then the send, in a pixel look, the Player and the 3DS. */
  fun scrollFx() { inLook(IntroStyle.DMG, 30)
    fun ph() = vm.save!!.photos.filter { !it.empty && !it.deleted }.take(9)
    fun up(n: String) { for (k in 1..5) { if (k in 2..4) r.onRoot().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.55f, durationMillis = 60) }; step(110); got += "$n $k" to front() } }
    for (t in listOf(IntroStyle.DMG, IntroStyle.GBP, IntroStyle.CTR)) { r.runOnUiThread { vm.pickTheme(t) }; step(900)
      r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSave(SaveFx.Kind.PHOTO, ph()) } }; step(60); up("${t.label} save"); repeat(20) { step(200) }
      r.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.9f, durationMillis = 100) }; step(900)
      r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(ph().take(6), move = false) } }; step(500); up("${t.label} send"); repeat(30) { step(200) }
      r.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.9f, durationMillis = 100) }; step(900) }
    board("scrollFx", 3, 10) }
  /** Presents close up: an empty place, the box, the print coming out with its frame. */
  fun presents() { inLook(IntroStyle.CTR, 9); val l = CamViewModel.LiveRead(6); r.runOnUiThread { vm.live = l; l.photos[0] = photos[0]; l.photos[4] = photos[4] }; peeks("Presents", 12, 95); board("presents", 2, 6) }
  /** Player: the grid's blocks at rest, then the same blocks as they lift off for Save, Send and Combine: one cube ([GlassShell]). */
  fun oneCube() { inLook(IntroStyle.GBP, 9); fun ph() = vm.save!!.photos.filter { !it.empty && !it.deleted }
    got += "grid" to front()
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSave(SaveFx.Kind.PHOTO, ph().take(6)) } }; for (k in 0..4) { step(if (k == 0) 32 else 140); got += "save $k" to front() }; repeat(20) { step(200) }
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(ph().take(4), move = true) } }; for (k in 0..2) { step(if (k == 0) 48 else 260); got += "send $k" to front() }; repeat(30) { step(200) }
    r.runOnUiThread { vm.previewCombine() }; step(500); for (k in 0..1) { step(300); got += "combine $k" to front() }; repeat(20) { step(200) }
    hit("01", long = true); step(500); hit("05"); step(700); got += "picked" to front()
    board("oneCube", 2, 7) }
  /** The camera's tall frames off a ROM next to the output folder (never in the repo): on the Frames page, on a photo, in the strip. */
  fun tallFrames() { val rom = File(out, "../camera.gb"); if (!rom.exists()) { println("TALL no rom"); return }
    inLook(IntroStyle.DMG, 9); r.runOnUiThread { vm.openGames(listOf(android.net.Uri.fromFile(rom))) }
    var w = 0; while (vm.kept.none { "tall" in it.name } && w++ < 300) { Thread.sleep(50); step(50) }; repeat(60) { Thread.sleep(10); step(100) }; vm.message = null
    println("TALL ${vm.kept.map { it.name to it.top }}")
    val tall = vm.kept.filter { "tall" in it.name }; got += "page" to front()
    r.runOnUiThread { vm.pickAround(0L); vm.pickMyFrame(tall.first().id) }; step(600); got += "picked" to front()
    r.runOnUiThread { vm.wantPage = Page.ALBUM }; step(1200); hit("01"); repeat(12) { Thread.sleep(40); step(100) }; got += "photo" to allWindows()
    r.runOnUiThread { vm.pickMyFrame(tall.last().id) }; repeat(8) { Thread.sleep(40); step(100) }; got += "last" to allWindows()
    r.runOnUiThread { vm.pickTheme(IntroStyle.CTR) }; repeat(10) { Thread.sleep(40); step(120) }; got += "3DS" to allWindows()
    // One or the other: a border lets go of a tall frame, a tall frame of the border.
    r.runOnUiThread { vm.pickTheme(IntroStyle.GBP); vm.pickAround(vm.borders.first().id) }; repeat(10) { Thread.sleep(40); step(120) }; println("TALL border ${vm.frame} ${vm.around != 0L}"); got += "a border" to allWindows()
    r.runOnUiThread { vm.pickMyFrame(tall[2].id) }; repeat(10) { Thread.sleep(40); step(120) }; println("TALL frame ${vm.frame} ${vm.around != 0L}"); got += "Player" to allWindows()
    // Printing one: a roll, a cut label (too small for the grid) and a receipt.
    r.runOnUiThread { vm.pickTheme(IntroStyle.DMG); for ((m, id) in listOf(PrinterModel.QL to "62", PrinterModel.QL to "62x29", PrinterModel.EPSON to PrinterModel.EPSON.media.first().id)) vm.addPrinter(SavedPrinter(m, "Printer $id", "192.0.2.1${id.length}", 9100, id)) }; step(600)
    hit("Print"); repeat(10) { Thread.sleep(40); step(120) }; got += "print" to allWindows()
    board("tallFrames", 1, 8) }
  /** Draw's stamps by kind, off both cameras' ROMs next to the output folder (never in the repo), one of each put on. */
  fun stampKinds() { val roms = listOf("camera.gb", "pocket.gb").map { File(out, "../$it") }.filter { it.exists() }
    inLook(IntroStyle.DMG, 9); r.runOnUiThread { vm.addToLibrary(photos.take(2)) }; step(3000)
    for ((k, f) in roms.withIndex()) { r.runOnUiThread { vm.openGames(listOf(android.net.Uri.fromFile(f))) }; repeat(160) { Thread.sleep(25); step(50) }; println("STAMPS $k ${vm.stamps.map { it.first to it.second.size }}") }
    vm.message = null; r.runOnUiThread { vm.wantPage = Page.ALBUM; vm.pickAround(0L); vm.updateFrame(FrameMode.NONE) }; step(1500)
    hit("01"); repeat(8) { Thread.sleep(40); step(100) }; hit("Draw"); step(900); hit("Stamp"); step(400)
    for (n in listOf("Faces", "Pictures", "Symbols", "Handheld Studio")) { hit(n); step(400); got += n to allWindows() }
    for (t in listOf(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)) { r.runOnUiThread { vm.pickTheme(t) }; repeat(8) { Thread.sleep(30); step(120) }; hit("Pictures"); step(400); got += t.name to allWindows() }
    board("stampKinds", 1, 7) }
  /** Print with copies, in every look; then to a pretend printer on this computer that counts what it gets. */
  fun printCopies() { val got9 = java.util.concurrent.atomic.AtomicInteger(); val sizes = java.util.concurrent.CopyOnWriteArrayList<Int>(); val srv = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    Thread { runCatching { while (true) srv.accept().use { s -> sizes += s.getInputStream().readBytes().size; got9.incrementAndGet() } } }.apply { isDaemon = true }.start()
    for (t in listOf(IntroStyle.DMG, IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)) { inLook(t, 9)
      if (vm.printers.isEmpty()) r.runOnUiThread { vm.addPrinter(SavedPrinter(PrinterModel.EPSON, null, "127.0.0.1", srv.localPort, "80")) }; step(300)
      hit("01"); repeat(8) { Thread.sleep(40); step(100) }; hit("Print"); repeat(8) { Thread.sleep(40); step(100) }; hit("+"); step(300); hit("+"); step(300); got += t.name to allWindows()
      if (t == IntroStyle.DMG) { r.onNode(hasText("PRINT 3", ignoreCase = true) and hasClickAction()).performClick(); repeat(6) { Thread.sleep(30); step(420); got += "out $it" to allWindows(); println("COPIES out $it ${vm.printing?.photos?.size} ${vm.busy}") }; repeat(60) { Thread.sleep(50); step(150) }; got += "sent" to allWindows(); println("COPIES ${got9.get()} ${sizes.toSet().size} said ${vm.message}") }
      back(); step(600); back(); step(600) }
    srv.close(); board("printCopies", 1, 11) }
  /** Calibrating a printer in every look: by hand, a strip to a pretend printer, a made-up photo of it, the suggestion used, a row picked. */
  fun calDMG() = calibrate(IntroStyle.DMG); fun calGBA() = calibrate(IntroStyle.GBA); fun calGBP() = calibrate(IntroStyle.GBP); fun calCTR() = calibrate(IntroStyle.CTR)
  private fun calibrate(t: IntroStyle) { val jobs = java.util.concurrent.atomic.AtomicInteger(); val srv = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    Thread { runCatching { while (true) srv.accept().use { s -> s.getInputStream().readBytes(); jobs.incrementAndGet() } } }.apply { isDaemon = true }.start()
    fun wait(n: Int) = repeat(n) { Thread.sleep(40); step(100) }
    fun p() = vm.printers.first()
    fun down(y: Float) { r.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, y) }; wait(8) }
    inLook(t, 9); println("CAL start")
      if (vm.printers.isEmpty()) r.runOnUiThread { vm.addPrinter(SavedPrinter(PrinterModel.QL, null, "127.0.0.1", srv.localPort, "62")); vm.addPrinter(SavedPrinter(PrinterModel.EPSON, null, "192.0.2.10", 9100, "80")) }; step(300)
      r.runOnUiThread { vm.setPrintTone(p(), PrintJobs.Tone(1.0)); vm.wantPage = Page.SETTINGS }; wait(20); hit("Printers"); wait(8); got += t.name to allWindows()
      hit("Calibrate", last = false); wait(12); hit("+"); wait(4); hit("+"); wait(12); got += "by hand" to allWindows(); println("CAL ${t.name} by hand ${vm.printTone(p())} jobs ${jobs.get()} order ${vm.printers.map { it.model.name }}")
      if (vm.lastStrip(p()) == null) hit("Print test strip"); wait(40); println("CAL strip ${vm.lastStrip(p())} jobs ${jobs.get()} said ${vm.message}")
      // The photo: the print as it comes out, on a table, turned a little.
      val d = PrintJobs.calibration(p().media, vm.lastStrip(p())!!); val look = Bitmap.createBitmap(PrintJobs.thermalLook(d, ThermalProfile.QL), d.w, d.h, Bitmap.Config.ARGB_8888)
      val b = Bitmap.createBitmap(d.w * 5 / 2, d.h * 5 / 2, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); c.drawColor(0xFF6A5040.toInt()); val k = 2f
      c.translate(d.w * 1.25f, d.h * 1.25f); c.rotate(7f); c.scale(k, k); c.drawBitmap(look, -d.w / 2f, -d.h / 2f, null)
      val f = File(RuntimeEnvironment.getApplication().cacheDir, "strip-photo.png"); f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
      r.runOnUiThread { vm.readStrip(p(), Uri.fromFile(f)) }; repeat(200) { if (vm.stripSeen == null) { Thread.sleep(50); step(50) } }; wait(4)
      println("CAL photo ${vm.stripSeen?.best?.let { "${it.light} ${it.dark} ${it.lightAt} ${it.darkAt} ${it.off}" }} said ${vm.message}")
      down(1100f); got += "photo" to allWindows()
      r.onAllNodes(hasText("Use these", substring = true, ignoreCase = true) and hasClickAction()).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); wait(8); got += "used" to allWindows(); println("CAL used ${vm.printTone(p())}")
      down(1100f); got += "rows" to allWindows()
      now("4"); wait(4); println("CAL row 4 ${vm.printTone(p())} jobs ${jobs.get()}")
    srv.close(); board("cal${t.name}", 1, 5) }
  /** How long the screen pattern of each theme takes to draw, and how many pieces it is: printed, no picture. The size of a phone, drawn by the processor. */
  fun gridCost() { val w = 1080; val h = 2400; val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val scope = androidx.compose.ui.graphics.drawscope.CanvasDrawScope(); val canvas = androidx.compose.ui.graphics.Canvas(android.graphics.Canvas(b))
    for (t in listOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB, IntroStyle.GBP)) { fun once(): Unit = scope.draw(androidx.compose.ui.unit.Density(2.6f), androidx.compose.ui.unit.LayoutDirection.Ltr, canvas, androidx.compose.ui.geometry.Size(w.toFloat(), h.toFloat())) {
        consoleGrid(t, androidx.compose.ui.geometry.Offset.Zero, 6f, false, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.32f), 1f) }
      repeat(10) { once() }; val at = System.nanoTime(); repeat(20) { once() }; println("\nGRID ${t.name} ${(System.nanoTime() - at) / 20_000} us") }
    // The whole screen, drawn again and again: the Library with photos in it.
    }
  /** Counts what's drawn through it, by kind and by who asked (the first of our own files on the stack). */
  private class CountCanvas(b: Bitmap) : android.graphics.Canvas(b) { val n = java.util.TreeMap<String, Int>()
    private fun add(k: String) { val by = Throwable().stackTrace.firstOrNull { it.className.startsWith("dev.oddgadgets") && "CountCanvas" !in it.className }?.let { (it.fileName ?: "?") + ":" + it.lineNumber } ?: "compose"; n.merge("$k $by", 1, Int::plus) }
    override fun drawRect(l: Float, t: Float, r: Float, b: Float, p: Paint) { add("rect"); super.drawRect(l, t, r, b, p) }
    override fun drawPath(q: android.graphics.Path, p: Paint) { add("path"); super.drawPath(q, p) }
    override fun drawBitmap(b: Bitmap, s: android.graphics.Rect?, d: android.graphics.Rect, p: Paint?) { add("bitmap"); super.drawBitmap(b, s, d, p) }
    override fun clipPath(q: android.graphics.Path, o: android.graphics.Region.Op): Boolean { add("clipPath"); return super.clipPath(q, o) }
    override fun clipPath(q: android.graphics.Path): Boolean { add("clipPath"); return super.clipPath(q) }
    override fun saveLayer(l: Float, t: Float, r: Float, b: Float, p: Paint?, f: Int): Int { add("layer"); return super.saveLayer(l, t, r, b, p, f) } }
  private fun pageCost(t: IntroStyle, gone: Int = 0) { inLook(t, 30); r.runOnUiThread { if (!vm.gbGrid) vm.toggleGbGrid(); vm.wantPage = Page.ALBUM }; repeat(20) { Thread.sleep(40); step(100) }
    if (gone > 0) { r.runOnUiThread { if (!vm.showDeleted) vm.toggleShowDeleted(); vm.deletePhotos(vm.save!!.photos.filter { !it.empty }.take(gone)) }; repeat(30) { Thread.sleep(40); step(150) } }
    val v = android.view.inspector.WindowInspector.getGlobalWindowViews().first(); val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b)
    fun once() { r.runOnUiThread { v.draw(c) } }
    repeat(6) { once() }; val at = System.nanoTime(); repeat(12) { once() }; println("\nPAGE ${t.name} ${(System.nanoTime() - at) / 12_000} us")
    got += t.name to frame(); board("cost${t.name}", 1, 1)
    CountCanvas(b).let { k -> r.runOnUiThread { v.draw(k) }; println("COUNT ${t.name} ${k.n.values.sum()}"); k.n.entries.sortedByDescending { it.value }.take(12).forEach { println("COUNT   ${it.value} ${it.key}") } }
    // Scrolled a little each time: what a finger on the page costs.
    val list = r.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).onLast()
    val s0 = System.nanoTime(); repeat(24) { list.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, 23f) }; step(16); once() }; println("SCROLL ${t.name} ${(System.nanoTime() - s0) / 24_000} us") }
  /** Every load-in halfway, on one photo: to compare before and after a change to how they're drawn. */
  fun loadMid() { inLook(IntroStyle.GBA, 9); r.mainClock.autoAdvance = false; val p = vm.save!!.photos.first { !it.empty }
    val e0 = androidx.compose.runtime.mutableStateOf(LoadEffect.PIXELS);  r.runOnUiThread { act.setContentView(androidx.compose.ui.platform.ComposeView(act).apply { setContent { androidx.compose.runtime.key(e0.value) { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier) { LiveThumb(0, p, vm.palette, e0.value, { _, _ -> }) } } } }) }
    for (x in listOf(LoadEffect.PIXELS, LoadEffect.SHUFFLE, LoadEffect.ROWS, LoadEffect.DISSOLVE, LoadEffect.SPIRAL, LoadEffect.FLY)) { r.runOnUiThread { e0.value = x }; step(64); step(320); got += x.name to frame().let { Bitmap.createBitmap(it, 0, 0, it.width, it.width) } }
    board("loadMid", 2, 3) }
  /** Super: every page turn, caught four times; the bar at the bottom must stay whole. */
  fun superTurn() { inLook(IntroStyle.SGB, 9); r.runOnUiThread { if (!vm.gbGrid) vm.toggleGbGrid(); vm.wantPage = Page.ALBUM }; repeat(16) { Thread.sleep(40); step(100) }
    for ((k, l) in listOf(PageLook.IRIS, PageLook.MOSAIC, PageLook.CURTAIN, PageLook.SLIDE).withIndex()) { r.runOnUiThread { vm.pageFx.set(l); vm.wantPage = if (k % 2 == 0) Page.LIBRARY else Page.ALBUM }
      repeat(30) { if (vm.pageTurn == null) { Thread.sleep(10); step(16) } }; repeat(6) { Thread.sleep(30); step((l.ms / 6).toLong()); if (it in 1..4) got += "$l $it" to frame() }; repeat(10) { Thread.sleep(20); step(200) } }
    board("superTurn", 2, 8) }
  /** A backup of 30 coming in: pieces also go to the places under the screen, and scrolled to they're just there. */
  private fun below(t: IntroStyle, e: LoadEffect) { inLook(t, 6); r.runOnUiThread { vm.loadFx.set(e); vm.pickBackupEffect(-1); vm.wantPage = Page.ALBUM }; repeat(12) { Thread.sleep(40); step(100) }
    val f = File(RuntimeEnvironment.getApplication().cacheDir, "below.sav"); f.writeBytes(save(30)); r.runOnUiThread { vm.openSaveFile(Uri.fromFile(f)) }
    repeat(40) { if (vm.live == null) { Thread.sleep(25); step(50) } }; var most = 0
    repeat(26) { k -> Thread.sleep(20); step(120); val far = FlyIn.flights.filter { it.value.bounds().top > frame().height }.size + Parcel.drops.count { !it.value.down && it.value.bounds().top > frame().height }; most = maxOf(most, far)
      println("\nBELOW ${t.name} $k in ${vm.live?.photos?.size} flying ${FlyIn.flights.size} under the screen $far")
      if (k in listOf(8, 12, 14, 20)) got += "${e.label} $k" to frame()
      if (k == 25) println("\nBELOW ${t.name} not down ${Parcel.drops.filter { !it.value.down }.keys} landed ${Parcel.landed.sorted()}")
      if (k == 11) { r.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)).onLast().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, 700f) }; step(16); got += "scrolled" to frame() } }
    repeat(12) { Thread.sleep(30); step(150) }; got += "end" to frame()
    println("\nBELOW ${t.name} most $most"); board("below${t.name}", 2, 6) }
  fun belowDMG() = below(IntroStyle.DMG, LoadEffect.FLY); fun belowGBP() = below(IntroStyle.GBP, LoadEffect.FLY); fun belowGBC() = below(IntroStyle.GBC, LoadEffect.PARCEL)
  /** The most pieces one frame of each theme's own animations takes: sending, combining, photos coming in, another page. */
  private fun fxCost(t: IntroStyle) { inLook(t, 30); r.runOnUiThread { if (!vm.gbGrid) vm.toggleGbGrid(); vm.wantPage = Page.ALBUM }; repeat(16) { Thread.sleep(40); step(100) }
    val v = act.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
    fun most(name: String, n: Int, every: Long) { var top = 0; var who = ""; repeat(n) { Thread.sleep(15); step(every); val k = CountCanvas(b); r.runOnUiThread { v.draw(k) }; val c = k.n.values.sum(); if (c > top) { top = c; who = k.n.entries.sortedByDescending { it.value }.take(3).joinToString { "${it.value} ${it.key}" } } }; println("\nFXCOST ${t.name} $name $top: $who") }
    most("still", 2, 50)
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(vm.save!!.photos.filter { !it.empty }.take(9), move = false) } }; most("send ${vm.sendLookNow}", 14, 200); repeat(20) { step(400) }
    r.runOnUiThread { vm.turnPage(true, false) { vm.wantPage = Page.SETTINGS } }; most("page ${vm.pageLook}", 8, 70); repeat(5) { step(400) }
    val f = File(RuntimeEnvironment.getApplication().cacheDir, "again.sav"); f.writeBytes(save(28)); r.runOnUiThread { vm.pickBackupEffect(-1); vm.openSaveFile(Uri.fromFile(f)) }; most("load ${vm.loadEffect}", 24, 120) }
  /** How long a frame takes while many photos are deleted, come back and go for good: the slowest and the middle one, in ms. */
  private fun goneCost(t: IntroStyle) { inLook(t, 30); r.runOnUiThread { vm.wantPage = Page.ALBUM; vm.toggleShowDeleted() }; repeat(16) { Thread.sleep(40); step(100) }
    val v = act.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); val all = vm.save!!.photos.filter { !it.empty }.take(20)
    fun time(name: String, n: Int) { val ms = ArrayList<Double>(); repeat(n) { Thread.sleep(8); val at = System.nanoTime(); step(16); r.runOnUiThread { v.draw(c) }; ms += (System.nanoTime() - at) / 1e6 }; ms.sort(); println("\nGONE ${t.name} $name slowest ${"%.0f".format(ms.last())} middle ${"%.0f".format(ms[n / 2])} ms") }
    time("still", 30); r.runOnUiThread { vm.deletePhotos(all) }; time("delete", 130); repeat(20) { Thread.sleep(20); step(150) }
    val gone = vm.save!!.photos.filter { it.deleted }; r.runOnUiThread { vm.recoverPhotos(gone) }; time("back", 130); repeat(20) { Thread.sleep(20); step(150) }
    r.runOnUiThread { vm.deletePhotos(all) }; repeat(40) { Thread.sleep(20); step(150) }; time("still deleted", 30) ; r.runOnUiThread { vm.outLook = if (t == IntroStyle.DMG) DeleteLook.GLITCH else DeleteLook.TEAR; vm.exploding = vm.save!!.photos.filter { it.deleted }.map { it.index }.toSet() }; time("for good", 170) }
  fun goneFxDMG() = goneCost(IntroStyle.DMG); fun goneFxGBC() = goneCost(IntroStyle.GBC)
  fun fxDMG() = fxCost(IntroStyle.DMG); fun fxGBC() = fxCost(IntroStyle.GBC); fun fxGBA() = fxCost(IntroStyle.GBA); fun fxSGB() = fxCost(IntroStyle.SGB)
  /** The same with most photos marked as deleted, and shown. */
  fun goneDMG() = pageCost(IntroStyle.DMG, 24); fun goneGBC() = pageCost(IntroStyle.GBC, 24)
  fun costDMG() = pageCost(IntroStyle.DMG); fun costGBC() = pageCost(IntroStyle.GBC); fun costGBA() = pageCost(IntroStyle.GBA); fun costSGB() = pageCost(IntroStyle.SGB)
  /** Super: its own send is the vacuum. */
  fun superVacuum() { inLook(IntroStyle.SGB, 9); r.runOnUiThread { vm.pickSendLook(null); kotlinx.coroutines.MainScope().launch { vm.playSend(vm.save!!.photos.filter { !it.empty }.take(3), move = false) } }; peeks("${vm.sendLookNow}", 12, 260); board("superVacuum", 2, 6) }
  /** Skipping an intro stops its sound, in every look; watched to the end it rings out. Printed: which sounds play before and after the tap. */
  fun introSkip() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start("gbMode" to true); hit("Later"); if (!vm.gbSounds) r.runOnUiThread { vm.toggleGbSounds() }; if (!vm.soundsInSilent) r.runOnUiThread { vm.toggleSoundsInSilent() }; step(500)
    val fx = CamViewModel::class.java.getDeclaredField("fx").also { it.isAccessible = true }.get(vm); val log = StringBuilder("sounds on: ${vm.sounds}\n")
    val asked = ArrayList<Sfx>(); vm.heard = { asked += it }
    // Robolectric never lets a static track play: streaming ones stand in, so the app's own start and stop can be seen.
    fun stand() = android.media.AudioTrack.Builder().setAudioFormat(android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(22050).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
      .setTransferMode(android.media.AudioTrack.MODE_STREAM).setBufferSizeInBytes(8000).build()
    fun field(n: String) = SoundFx::class.java.getDeclaredField(n).also { it.isAccessible = true }.get(fx)
    fun playing() = (field("tracks") as Map<*, *>).filter { (k, v) -> (k as Sfx).name.startsWith("BOOT") && (v as android.media.AudioTrack).playState == 3 }.keys.map { "$it" } +
      listOfNotNull((field("ladderTrack") as android.media.AudioTrack?)?.takeIf { it.playState == 3 }?.let { "ladder" })
    for (t in IntroStyle.entries.drop(1)) { r.runOnUiThread { vm.pickTheme(t) }; step(900)
      for (climb in if (t == IntroStyle.GBA) listOf(true, false) else listOf(false)) {
        @Suppress("UNCHECKED_CAST") (field("tracks") as MutableMap<Sfx, android.media.AudioTrack>).let { m -> t.sound?.let { m[it] = stand() } }
        (field("tracks") as Map<*, *>).forEach { (k, v) -> if (k != t.sound) runCatching { (v as android.media.AudioTrack).stop() } }
        SoundFx::class.java.getDeclaredField("ladderTrack").also { it.isAccessible = true }.set(fx, if (climb) stand().also { it.play() } else null)
        r.runOnUiThread { vm.introOnce = t; vm.playIntro() }; var n = 0; asked.clear(); while (n++ < 200 && (if (climb) n < 5 else t.sound !in asked)) step(30)
        val before = playing(); val at = vm.introStartedAt?.let { android.os.SystemClock.uptimeMillis() - it }; back(); Thread.sleep(300); step(300); asked.clear(); log.append("$t ${if (climb) "while it climbs, " else ""}tapped at $at of ${t.ms}: before $before, after ${playing()}, intro gone ${vm.introStartedAt == null}\n")
        step(1500); r.runOnUiThread { vm.introOnce = null } }
      // Watched to the end: the chime is left alone.
      r.runOnUiThread { vm.introOnce = t; vm.playIntro() }; var k = 0; while (vm.introStartedAt != null && k++ < 200) step(50); log.append("$t watched to the end: still ringing ${playing()}\n"); r.runOnUiThread { vm.introOnce = null } }
    File(out, "introSkip.txt").writeText(log.toString()) }
  /** Buttons that delete are red in every look: Settings, Cartridge and the confirm window over it. */
  fun redButtons() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).putBoolean("songsUnlocked", true).commit()
    start("gbMode" to true); hit("Later")
    for ((t, dark) in listOf(IntroStyle.DMG to false, IntroStyle.SGB to false, IntroStyle.GBP to false, IntroStyle.CTR to false, IntroStyle.CTR to true)) {
      r.runOnUiThread { vm.pickTheme(t); vm.pickCtrDark(if (dark) CtrDark.DARK else CtrDark.LIGHT); vm.wantPage = Page.SETTINGS; vm.openSettings(null) }; step(1200)
      r.runOnUiThread { vm.openSettings("CARTRIDGE") }; step(1000)
      repeat(2) { r.onAllNodes(isRoot()).onLast().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.2f, durationMillis = 300) }; step(700) }
      vm.message = null; got += "${t.label} settings" to front(); r.runOnUiThread { vm.openSettings(null) }; step(800); hit("Menu", last = false); step(900); hit("Erase the cartridge…"); step(700); got += "${t.label} confirm" to front(); hit("Cancel"); step(700) }
    board("redButtons", 3, 10) }
  /** Every page of the app in one look ([t] null = Retro mode off): the main pages, the menu, an open photo, selecting, Settings. */
  fun tour(name: String, t: IntroStyle?, dark: Boolean = false) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet())
      .putString("ctrDark", if (dark) "DARK" else "LIGHT").putBoolean("songsUnlocked", true).putBoolean("stereoUnlocked", true).commit()
    many(12, "gbMode" to (t != null)); r.runOnUiThread { if (t != null) vm.pickTheme(t) }; step(1500); vm.message = null; step(300)
    fun shot(n: String) { vm.message = null; step(60); got += n to front() }
    fun up() { r.onAllNodes(isRoot()).onLast().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.25f, durationMillis = 300) }; step(700) }
    r.runOnUiThread { vm.addToLibrary(vm.save!!.photos.filter { !it.deleted && !it.empty }.take(7)) }; step(4000)
    for (pg in Page.entries) { r.runOnUiThread { vm.wantPage = pg }; step(1500); shot(pg.name); if (pg != Page.SETTINGS) { up(); shot("${pg.name} 2") } }
    for (pg in listOf("LOOK", "SOUND", "EFFECTS", "CARTRIDGE", "PRINTERS", "PHOTOS", "SONGS", "STEREO", "ABOUT")) { r.runOnUiThread { vm.openSettings(pg) }; step(1000); shot("set $pg"); up(); shot("set $pg 2"); r.runOnUiThread { vm.openSettings(null) }; step(700) }
    board("tour$name", 2, 13) }
  fun tourPlain() = tour("Plain", null)
  fun tourDMG() = tour("DMG", IntroStyle.DMG)
  fun tourGBC() = tour("GBC", IntroStyle.GBC)
  fun tourGBA() = tour("GBA", IntroStyle.GBA)
  fun tourSGB() = tour("SGB", IntroStyle.SGB)
  fun tourGBP() = tour("GBP", IntroStyle.GBP)
  fun tourCTR() = tour("CTR", IntroStyle.CTR)
  fun tourCTRdark() = tour("CTRdark", IntroStyle.CTR, dark = true)
  fun surveyDMG() = survey(IntroStyle.DMG)
  fun surveyGBC() = survey(IntroStyle.GBC)
  fun surveyGBA() = survey(IntroStyle.GBA)
  fun surveySGB() = survey(IntroStyle.SGB)
  fun surveyGBP() = survey(IntroStyle.GBP)
  fun surveyCTR() = survey(IntroStyle.CTR)
  fun surveyCTRdark() { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("ctrDark", "DARK").commit(); survey(IntroStyle.CTR) }
  fun bitsShred(t: IntroStyle) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(t); vm.pickSendLook(SendLook.BITS); vm.pickDeleteLook(DeleteLook.SHRED) }; step(1200); vm.message = null; step(200)
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(ps.take(2), move = false) } }; for (k in 1..5) { step(130); got += "bits ${k * 130}" to front() }; step(3000); vm.message = null
    r.runOnUiThread { vm.previewDelete(ps[4].index) }; for (k in 1..3) { step(260); got += "shred ${k * 260}" to front() }; step(2000)
    board("bitsShred${t.name}", 2, 8) }
  fun bitsCTR() = bitsShred(IntroStyle.CTR)
  fun bitsDMG() = bitsShred(IntroStyle.DMG)
  /** 3DS: the styles the survey doesn't show (dark page, so the light parts stand out). */
  fun surveyCTR2() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR) }; step(1200); vm.message = null; step(200)
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    val list = listOf<Pair<String, () -> Unit>>(
      "phone" to { vm.pickSaveStyle(SaveStyle.PHONE); vm.previewSave() }, "book" to { vm.pickSaveStyle(SaveStyle.BOOK); vm.previewSave() }, "drop" to { vm.pickSaveStyle(SaveStyle.DROP); vm.previewSave() },
      "vacuum" to { vm.pickSendLook(SendLook.VACUUM); vm.previewSend() }, "bits" to { vm.pickSendLook(SendLook.BITS); vm.previewSend() },
      "share" to { kotlinx.coroutines.MainScope().launch { vm.playExtra(Extra.Kind.POST, ps.take(2)) } }, "film" to { kotlinx.coroutines.MainScope().launch { vm.playExtra(Extra.Kind.FILM, ps) } },
      "shred" to { vm.pickDeleteLook(DeleteLook.SHRED); vm.previewDelete(ps[4].index) }, "explode" to { vm.pickDeleteLook(DeleteLook.EXPLODE); vm.previewDelete(ps[4].index) })
    for ((n, f) in list) { r.runOnUiThread { f() }; step(250); got += "$n 250" to front(); step(350); got += "$n 600" to front(); step(400); got += "$n 1000" to front(); step(3000); vm.message = null; vm.undoOffer = null; step(300) }
    board("surveyCTR2", 3, 9) }
  /** Player: glass cubes at set turns (a photo on the front), then photos turning into them: sent as Blocks, broken, flying in, copied. */
  /** Player: the slider's cube rolling square by square to a value far off (as when the finger lands there). */
  fun playerSlider() { start(); val v = androidx.compose.runtime.mutableFloatStateOf(0f)
    r.runOnUiThread { act.setContent { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF050818)).padding(24.dp)) {
      with(PlayerLook) { CubeSlider(v.floatValue, { v.floatValue = it }, 0f..1f, 0) } } } }
    step(300); r.runOnUiThread { v.floatValue = 0.8f }; for (k in 0 until 8) { step(35); got += "roll ${k + 1}" to front() }; step(1500); got += "still" to front()
    r.runOnUiThread { v.floatValue = 0.45f }; for (k in 0 until 5) { step(32); got += "back ${k + 1}" to front() }; step(1500); got += "still 2" to front()
    got.replaceAll { (n, b) -> n to Bitmap.createBitmap(b, 0, 0, b.width, b.height / 12) }; board("playerSlider", 2, 3) }
  fun glassCubes() { start(); val pic = PhotoRenderer.render(photos[0], vm.palette).asImageBitmap()
    r.runOnUiThread { act.setContent { androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF050818))) {
      val turns = listOf(0f to 0f, 0f to 0.5f, 0.4f to 0.6f, 0.9f to 1.2f, 1.6f to 2.2f, -0.5f to -0.8f, 2.5f to 0.3f, 0.2f to 3.1f, 3f to 3f)
      turns.forEachIndexed { k, (a, b) -> drawGlassCube(pic, 0, 0, pic.width, pic.height, androidx.compose.ui.geometry.Offset(size.width * (0.2f + 0.3f * (k % 3)), size.height * (0.15f + 0.22f * (k / 3))), 220f, 192f, a, b, 1f)
        drawGlassBit(pic, 32 * (k % 4), 28 * (k / 4 % 4), 32, 28, androidx.compose.ui.geometry.Offset(size.width * (0.08f + 0.1f * k), size.height * 0.8f), 70f, 61f, 1f, k * 0.45f) } } } }
    step(300); got += "cubes" to front(); board("glassCubes", 2, 1) }
  fun playerBits() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    fun peek(name: String, ms: Long) { step(ms); got += name to front() }
    many(12); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP); vm.pickSendLook(SendLook.BITS); vm.pickSaveStyle(SaveStyle.FOLDER) }; step(1200); vm.message = null
    r.runOnUiThread { vm.deletePhotos(vm.save!!.photos.filter { !it.empty }.take(1)) }; step(3000); r.runOnUiThread { vm.toggleShowDeleted() }; step(800); vm.message = null
    r.runOnUiThread { vm.forgetPhotos(vm.save!!.photos.filter { it.deleted && !it.empty }.take(1)) }; for (k in 1..4) peek("break $k", 110); step(3000); vm.message = null
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(vm.save!!.photos.filter { !it.deleted && !it.empty }.take(1), move = false) } }; for (k in 1..4) peek("send $k", 200); step(3000)
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSave(SaveFx.Kind.PHOTO, vm.save!!.photos.filter { !it.deleted && !it.empty }.drop(2).take(2)) } }; for (k in 1..6) peek("copy $k", 140); step(3000)
    vm.live = null; readIn(LoadEffect.FLY, 6); for (k in 1..4) peek("fly $k", 160); board("playerBits", 3, 6) }
  /** The Songs page in the Super and Player themes, with kept songs and the music bar. */
  /** Song files of the community: one opened (Songs comes with it), played, its songs listed, one picked, the next, renamed, the same again, a zip with more, a wrong one, audio of one, and which there are for a video. */
  private fun songFiles(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    fun file(n: String, b: ByteArray) = File(app.cacheDir, n).also { it.writeBytes(b) }.let(Uri::fromFile)
    fun zip(vararg f: Pair<String, ByteArray>) = java.io.ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { z -> for ((n, b) in f) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(b); z.closeEntry() } } }.toByteArray()
    for (l in looks) { val n = l?.name ?: "plain"; app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      start("nosave" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later")
      fun wait(k: Int = 12) = repeat(k) { Thread.sleep(40); step(100) }
      fun until(k: Int = 400, ok: () -> Boolean) { var i = 0; while (!ok() && i++ < k) { Thread.sleep(25); step(40) } }
      fun check(what: String, ok: Boolean) { if (!ok) println("PAINT FAIL $n $what | ${vm.message}") }
      missed.clear(); r.runOnUiThread { vm.openSaveFile(file("two.gbs", GbsTest.file())) }; until { vm.keptSongs.isNotEmpty() && MenuPages.songs }; wait(30); check("opened", vm.keptSongs.size == 1 && vm.message?.contains("GBS") == true); snap("$n opened"); vm.message = null
      val k = vm.keptSongs[0]; hit(tr("Play") + " Two tones"); until { vm.playedSecs > 0.2 }; check("plays the first", vm.playingName == "Two tones 2" && k.playing(vm.playingSong)); r.runOnUiThread { vm.skipSong(1) }; until { vm.playingName == "Two tones 3" }; check("next ${vm.playingName}", vm.playingName == "Two tones 3")
      hit(tr("Stop") + " Two tones"); wait(4); check("stops", vm.playingSong == null)
      hit(tr("Save to") + " Two tones"); snap("$n save to"); hit("Audio file…"); hit("hUGETracker"); snap("$n as uge"); hit("Cancel"); wait(2)
      hit(tr("More") + " Two tones"); snap("$n menu"); hit("All songs"); hit("${tr("Play")} ${tr("Song 1")}"); until { vm.playedSecs > 0.2 }; snap("$n list"); check("one picked", vm.playingName == "Two tones 1"); hit("Close"); r.runOnUiThread { vm.stopSong() }; wait(3)
      r.runOnUiThread { vm.renameKept(vm.keptSongs[0], "Été") }; until { vm.keptSongs[0].song.title == "Été" }; check("renamed ${vm.keptSongs[0].file.name}", vm.keptSongs.size == 1)
      r.runOnUiThread { vm.addSongs(listOf(file("again.gbs", GbsTest.file()))) }; until { vm.message != null }; check("again", vm.message == "Already kept." && vm.keptSongs.size == 1); vm.message = null
      r.runOnUiThread { vm.addSongs(listOf(file("pack.zip", zip("a/readme.txt" to ByteArray(9), *(1..9).map { "a/s$it.gbs" to GbsTest.file(title = "<?>", songs = it, first = 1) }.toTypedArray())))) }; until { vm.keptSongs.size == 10 }; check("zip ${vm.keptSongs.map { it.song.title }}", vm.keptSongs.size == 10); wait(4); vm.message = null; snap("$n pack")
      r.runOnUiThread { vm.addSongs(listOf(file("scale.uge", UgeTest.file("Scale in C")))) }; until { vm.keptSongs.size == 11 }; wait(4); vm.message = null; val u = vm.keptSongs.first { it.song is HugeSong }; check("uge about ${u.song.about()}", u.song.about() == "hUGETracker · 0:05 · Nobody")
      r.runOnUiThread { vm.playSong(u.first.first, u.first.second, u.queue) }; until { vm.playedSecs > 0.2 }; check("uge plays", vm.playingName == "Scale in C"); snap("$n uge"); r.runOnUiThread { vm.stopSong() }; wait(3)
      r.runOnUiThread { vm.songAudio(u.song, wav = true, seconds = 60) }; until { vm.message != null }; check("uge audio ${vm.message}", vm.message == "Saved Scale in C.wav to Download/Handheld Studio/hUGETracker."); vm.message = null
      r.runOnUiThread { vm.saveSong(u.song) }; until { vm.message != null }; check("uge saved", vm.message == "Saved Scale in C to Download/Handheld Studio/hUGETracker."); vm.message = null
      r.runOnUiThread { vm.addSongs(listOf(file("scale.tbm", TbmTest.file(songs = listOf("Up", "Down"), title = "A pair")))) }; until { vm.keptSongs.size == 12 }; wait(4); vm.message = null; val b = vm.keptSongs.first { it.song is TbmSong }; check("tbm about ${b.song.about()}", b.song.about() == "Trackerboy · 0:01 · ${tr("2 songs")} · Nobody")
      r.runOnUiThread { vm.playSong(b.first.first, b.first.second, b.queue) }; until { vm.playingName == "Down" }; check("tbm plays on", vm.playingName == "Down"); snap("$n tbm"); hit(tr("More") + " A pair"); hit("All songs"); snap("$n tbm list"); hit("Close"); r.runOnUiThread { vm.stopSong() }; wait(3)
      r.runOnUiThread { vm.songAudio(b.first.second, wav = false, seconds = 0, score = Score.UGE) }; until { vm.message != null }; check("tbm as uge ${vm.message}", vm.message == "Saved Up.uge to Download/Handheld Studio/Trackerboy."); vm.message = null
      r.runOnUiThread { vm.openSaveFile(file("tune.sav", CarillonTest.save(0x00 to 2, 0x80 to 1))) }; until { vm.keptSongs.size == 13 }; wait(4); vm.message = null; val c = vm.keptSongs.first { it.song.program == Carillon.NAME }; check("carillon about ${c.song.about()}", c.song.about() == "Carillon · ${tr("2 songs")}" && c.song.title == "tune")
      r.runOnUiThread { vm.playSong(c.first.first, c.first.second, c.queue) }; until { vm.playedSecs > 0.2 }; check("carillon plays ${vm.playingName}", vm.playingName == "tune 1"); snap("$n carillon"); r.runOnUiThread { vm.stopSong() }; wait(3)
      r.runOnUiThread { vm.addSongs(listOf(file("log.vgz", java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { it.write(VgmTest.file(loop = true)) } }.toByteArray()))) }; until { vm.keptSongs.size == 14 }; wait(4); vm.message = null; val g = vm.keptSongs.first { it.song is VgmSong }; check("vgm about ${g.song.about()} ${g.file.name}", g.song.about() == "VGM · 0:02 · Someone" && g.file.extension == "vgm")
      r.runOnUiThread { vm.playSong(g.first.first, g.first.second, g.queue) }; until { vm.playedSecs > 0.2 }; check("vgm plays", vm.playingName == "Two notes"); r.runOnUiThread { vm.stopSong() }; wait(3)
      r.runOnUiThread { vm.addSongs(listOf(file("bus.fur", java.io.ByteArrayOutputStream().also { o -> java.util.zip.DeflaterOutputStream(o).use { it.write(FurTest.file(name = "Night bus", songs = FurTest.two().take(1))) } }.toByteArray()))) }; until { vm.keptSongs.size == 15 }; wait(4); vm.message = null; val f = vm.keptSongs.first { it.song is FurSong }; check("fur about ${f.song.about()} ${f.file.name}", f.song.about() == "Furnace · 0:01 · Someone" && f.file.extension == "fur")
      r.runOnUiThread { vm.playSong(f.first.first, f.first.second, f.queue) }; until { vm.playedSecs > 0.2 }; check("fur plays", vm.playingName == "Night bus"); r.runOnUiThread { vm.stopSong() }; wait(3); step(300); snap("$n fur")
      vm.gameOffer = CamViewModel.GameOffer("CARILLON EDITOR", false, 0x8000); step(400); snap("$n carillon cart"); vm.gameOffer = null; step(300)
      run { val card = File(app.cacheDir, "card$n").apply { mkdirs() }; File(card, "CARILLON.SAV").writeBytes(CarillonTest.save(0x00 to 2)); File(card, "EMPTY.SAV").writeBytes(CarillonTest.save()); File(card, "x.gbs").writeBytes(GbsTest.file())
        org.robolectric.Robolectric.setupContentProvider(TestCard::class.java, "card"); TestCard.root = card; r.runOnUiThread { vm.useCard(android.provider.DocumentsContract.buildTreeDocumentUri("card", "card:")) }; until { vm.cardSaves.isNotEmpty() }; val l = vm.cardSaves.associate { it.path to it.program }
        check("card $l", l == mapOf("CARILLON.SAV" to "Carillon", "x.gbs" to "GBS")); var t: Tune? = null; r.runOnUiThread { kotlinx.coroutines.MainScope().launch { t = vm.cardSong(vm.cardSaves.first { it.program == Carillon.NAME }) } }; until { t != null }; check("from the card", t?.about() == "Carillon"); wait(4); vm.message = null }
      r.runOnUiThread { vm.addSongs(listOf(file("bad.gbs", ByteArray(600)))) }; until { vm.message != null }; check("bad", vm.message == "No song in that file."); vm.message = null
      r.runOnUiThread { vm.songAudio(k.song, wav = true, seconds = 2) }; until { vm.message != null }; check("audio", vm.message == "Saved Two tones 2.wav to Download/Handheld Studio/GBS."); vm.message = null
      r.runOnUiThread { vm.songAudio(k.song, wav = false, seconds = 2, score = Score.MIDI) }; until { vm.message != null }; check("midi", vm.message == "Saved Two tones 2.mid to Download/Handheld Studio/GBS."); vm.message = null
      r.runOnUiThread { vm.songAudio(k.song, wav = false, seconds = 2, score = Score.UGE) }; until { vm.message != null }; check("as uge ${vm.message}", vm.message == "Saved Two tones 2.uge to Download/Handheld Studio/GBS."); vm.message = null
      run { val got = ArrayList<Uri>(); r.runOnUiThread { vm.songAudio(k.song, wav = false, seconds = 2, score = Score.UGE) { got += it } }; until { got.isNotEmpty() || vm.message != null }; val b = got.firstOrNull()?.let { app.contentResolver.openInputStream(it)!!.readBytes() }; check("shared uge", b != null && HugeSong.read(b, "x")?.name == "Two tones 2") }
      check("for a video ${vm.videoSongs.size}", vm.videoSongs.size == 55)
      println("PAINT $n done, no words for $missed"); scen.close() }
    board(name, 2, 10) }
  fun songFilesA() = songFiles("songFilesA", null, IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA)
  fun songFilesB() = songFiles("songFilesB", IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)
  /** Favorites, playlists, the scope, loops and the sleep timer; then the music bar with what it can do, the Sound window, Save to, the way into LSDj, and the MIDI keyboard's window. */
  private fun lists(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it", "pt"); val rom = System.getenv("LSDJ_ROM")?.let { File(it) }
    fun file(n: String, b: ByteArray) = File(app.cacheDir, n).also { it.writeBytes(b) }.let(Uri::fromFile)
    for (l in looks) { val n = l?.name ?: "plain"; app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      start("nosave" to true, "songsUnlocked" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later")
      fun wait(k: Int = 12) = repeat(k) { Thread.sleep(40); step(100) }
      fun until(k: Int = 400, ok: () -> Boolean) { var i = 0; while (!ok() && i++ < k) { Thread.sleep(25); step(40) } }
      fun check(what: String, ok: Boolean) { if (!ok) println("PAINT FAIL $n $what | ${vm.message}") }
      missed.clear(); val tune = MidiSong.make(List(64) { MidiSong.Hit(0, 60 + it % 12, 100, it / 2.0, it / 2.0 + 0.4) }, 120.0, "Evening walk")!!
      r.runOnUiThread { vm.addSongs(listOf(file("two.gbs", GbsTest.file()), file("walk.uge", tune.bytes()))) }; until { vm.keptSongs.size == 2 }; r.runOnUiThread { vm.wantPage = Page.SONGS }; wait(20); vm.message = null
      val g = vm.keptSongs.first { it.song is GbsSong }; val u = vm.keptSongs.first { it.song is HugeSong }; r.runOnUiThread { vm.playSong(u.first.first, u.first.second, g.queue + u.queue) }; until { vm.playedSecs > 0.2 }; snap("$n bar")
      hit("Pause"); hit("Favorite"); until { vm.songLists.isNotEmpty() }; wait(3); check("star ${vm.songLists}", vm.songLists == listOf(SongList("", listOf(vm.playingSong!!)))); hit(tr("More") + " Two tones"); hit("All songs"); hit("${tr("More")} ${tr("Song 2")}"); hit("Playlists…"); snap("$n lists"); r.runOnUiThread { vm.putInList("On the bus", g.queue[1].first, g.queue[1].second, true) }; until { vm.songLists.size == 2 }; wait(4); snap("$n in lists"); hit("Close"); wait(2); hit("Close"); wait(3)
      r.runOnUiThread { vm.putInList("On the bus", u.first.first, u.first.second, true) }; until { vm.songLists[1].songs.size == 2 }; wait(2); hit(tr("Play") + " On the bus"); until { vm.playingName == "Two tones 2" && vm.playedSecs > 0.2 }; check("list plays ${vm.playingName}", vm.playingList == "On the bus"); r.runOnUiThread { vm.skipSong(1) }; until { vm.playedSecs > 0.2 && vm.playingName == "Evening walk" }; check("list goes on ${vm.playingName}", vm.playingName == "Evening walk"); hit("Scope"); until { vm.songScope.channels == 4 && vm.playedSecs > 1.5 }; snap("$n scope"); check("scope", vm.songScope.look(0, vm.heardFrames(), FloatArray(SongScope.WIDE))); hit("Record"); wait(4); hit(tr("Pulse 2")); wait(8); check("muted ${vm.songMute.muted}", vm.songMute.muted == 2); snap("$n muted"); r.runOnUiThread { vm.songMute.solo(1, 4) }; wait(4); check("solo", vm.songMute.muted == 13); r.runOnUiThread { vm.songMute.solo(1, 4) }; wait(2); check("all", vm.songMute.muted == 0); hit(tr("Pulse 2")); hit("Scope"); check("hidden", vm.songMute.muted == 0); hit("Scope"); wait(2); hit("Stop recording"); until { vm.take != null }
      // The song is all on Pulse 1: with only Pulse 2 on it's really silent for a while, and it comes back.
      val got = java.nio.ByteBuffer.wrap(vm.take!!.file.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().let { b -> ShortArray(b.limit()).also(b::get) }; var gap = 0; var longest = 0; var ends = 0
      for (i in got.indices step 2) if (kotlin.math.abs(got[i].toInt()) < 40) { gap++; if (gap > longest) { longest = gap; ends = i } } else gap = 0
      check("silent $longest of ${got.size / 2}", longest > 10000 && got.take(ends - 2 * longest).any { it > 1000 } && got.drop(ends).any { it > 1000 }); println("PAINT $n silent $longest of ${got.size / 2}")
      hit("Delete"); wait(3); hit("Sound"); snap("$n sound"); hit("Close"); wait(2); hit("Loops: 2"); hit("Loops: 3"); check("loops ${vm.songLoops}", vm.songLoops == 3); hit("Sleep timer"); hit("30 min"); wait(2); check("sleeps ${vm.sleepLeft}", vm.sleepLeft == 30); snap("$n timer"); r.runOnUiThread { vm.pickLoops(1) }; until(600) { vm.playingName != "Evening walk" }; check("goes on by itself ${vm.playingName} ${vm.playedSecs}", vm.playingName != "Evening walk" || vm.playingSong == null); r.runOnUiThread { vm.playList(vm.songLists[1]) }; until(600) { vm.playingName == "Evening walk" }; check("goes on to the next ${vm.playingName}", vm.playingName == "Evening walk"); r.runOnUiThread { vm.pickLoops(3) }
      hit(tr("More") + " On the bus"); hit("All songs"); snap("$n list open"); hit(tr("More") + " Evening walk"); hit("Move up"); until { vm.songLists[1].songs[0] == u.first.first }; check("moved ${vm.songLists}", vm.songLists[1].songs[0] == u.first.first); hit("Close"); wait(2); r.runOnUiThread { vm.renameKept(vm.keptSongs.first { it.song is HugeSong }, "Night walk") }; until { vm.songLists.all { l -> l.songs.any { "Night" in it } } && vm.songsOf(vm.songLists[1]).size == 2 }; check("follows ${vm.songLists}", vm.songLists.all { l -> l.songs.any { "Night" in it } } && vm.songsOf(vm.songLists[1]).size == 2)
      hit("Stop", last = true); wait(2); check("timer off", vm.sleepLeft == 0); r.runOnUiThread { vm.pickLoops(2); vm.turnScope(); vm.renameKept(vm.keptSongs.first { it.song is HugeSong }, "Evening walk") }; wait(12); r.runOnUiThread { vm.playSong(u.first.first, u.first.second, g.queue + u.queue) }; until { vm.playedSecs > 0.2 }
      // A one-line field in a window never comes to rest here (Google's own neither): last.
      hit(tr("More") + " Evening walk"); hit("Playlists…"); hit("New playlist"); snap("$n new list")
      println("PAINT $n done, no words for $missed"); scen.close() }
    board(name, 2, 7) }
  fun listsA() = lists("listsA", null)
  fun listsB() = lists("listsB", IntroStyle.DMG); fun listsE() = lists("listsE", IntroStyle.GBC)
  fun listsC() = lists("listsC", IntroStyle.GBA, IntroStyle.SGB)
  fun listsD() = lists("listsD", IntroStyle.GBP, IntroStyle.CTR)
  /** The rest of it. */
  private fun music(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it", "pt"); val rom = System.getenv("LSDJ_ROM")?.let { File(it) }
    fun file(n: String, b: ByteArray) = File(app.cacheDir, n).also { it.writeBytes(b) }.let(Uri::fromFile)
    for (l in looks) { val n = l?.name ?: "plain"; app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      start("nosave" to true, "songsUnlocked" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later")
      fun wait(k: Int = 12) = repeat(k) { Thread.sleep(40); step(100) }
      fun until(k: Int = 400, ok: () -> Boolean) { var i = 0; while (!ok() && i++ < k) { Thread.sleep(25); step(40) } }
      fun check(what: String, ok: Boolean) { if (!ok) println("PAINT FAIL $n $what | ${vm.message}") }
      missed.clear(); val tune = MidiSong.make(List(64) { MidiSong.Hit(0, 60 + it % 12, 100, it / 2.0, it / 2.0 + 0.4) }, 120.0, "Evening walk")!!
      r.runOnUiThread { vm.addSongs(listOf(file("two.gbs", GbsTest.file()), file("walk.uge", tune.bytes()))) }; until { vm.keptSongs.size == 2 }; r.runOnUiThread { vm.wantPage = Page.SONGS }; wait(20); vm.message = null
      val g = vm.keptSongs.first { it.song is GbsSong }; val u = vm.keptSongs.first { it.song is HugeSong }; r.runOnUiThread { vm.playSong(u.first.first, u.first.second, g.queue + u.queue) }; until { vm.playedSecs > 0.2 }; snap("$n bar")
      hit("Shuffle"); hit("Repeat"); check("turned", vm.songShuffle && vm.songRepeat == Repeat.ALL); hit("Pause"); check("paused", vm.songPaused); snap("$n paused"); hit("Play", last = true); wait(3)
      hit("Sound"); snap("$n sound"); hit("Softer"); check("softer", vm.songSound.soft == 1); hit("Close"); r.runOnUiThread { vm.stopSong(); vm.sound(SongSound()) }; wait(3)
      hit(tr("Save to") + " Evening walk"); snap("$n save to"); hit("Audio file…"); hit("GBS"); snap("$n as gbs"); hit("Cancel"); wait(2)
      r.runOnUiThread { vm.songAudio(tune, wav = false, seconds = 0, score = Score.GBS) }; until { vm.message != null }; check("gbs ${vm.message}", vm.message == "Saved Evening walk.gbs to Download/Handheld Studio/hUGETracker."); vm.message = null
      hit("Make music"); snap("$n make"); hit("MIDI keyboard"); wait(3); snap("$n keys"); hit("Cancel"); wait(2); r.runOnUiThread { vm.keepPlayed(MidiSong.make(List(8) { MidiSong.Hit(0, 72 - it, 100, it.toDouble(), it + 0.5) }, 120.0, tr("Keys"))!!) }; until { vm.mixAt is MixStep.Ready }; wait(3); snap("$n played"); check("played is kept", vm.keptSongs.any { it.song.name == tr("Keys") }); hit("Done"); hit("Add songs"); snap("$n add from"); hit("Cancel"); wait(2)
      println("PAINT $n done, no words for $missed"); scen.close() }
    board(name, 2, 12) }
  fun musicA() = music("musicA", null, IntroStyle.DMG)
  fun musicB() = music("musicB", IntroStyle.GBC, IntroStyle.GBA)
  fun musicC() = music("musicC", IntroStyle.SGB, IntroStyle.GBP, IntroStyle.CTR)
  /** An LSDj song out of others, tapped through from the start as somebody new to it would, with the owner's own LSDj (LSDJ_ROM). */
  private fun join(name: String, vararg looks: IntroStyle?) { val app = RuntimeEnvironment.getApplication(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it", "pt"); val rom = System.getenv("LSDJ_ROM")?.let { File(it) } ?: return println("PAINT FAIL no LSDJ_ROM")
    fun file(n: String, b: ByteArray) = File(app.cacheDir, n).also { it.writeBytes(b) }.let(Uri::fromFile)
    for (l in looks) { val n = l?.name ?: "plain"; app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { if (!it.name.startsWith("lsdj-new-")) it.deleteRecursively() }
      start("nosave" to true, "songsUnlocked" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later")
      fun wait(k: Int = 12) = repeat(k) { Thread.sleep(40); step(100) }
      fun until(k: Int = 1600, ok: () -> Boolean) { var i = 0; while (!ok() && i++ < k) { Thread.sleep(25); step(40) } }
      fun check(what: String, ok: Boolean) { if (!ok) println("PAINT FAIL $n $what | ${vm.message} | ${vm.mixAt} | ${vm.mix?.parts?.map { it.tune.name + " " + it.span }}") }
      missed.clear(); val tune = MidiSong.make(List(64) { MidiSong.Hit(0, 60 + it % 12, 100, it / 2.0, it / 2.0 + 0.4) } + List(32) { MidiSong.Hit(1, 36 + it % 5, 100, it.toDouble(), it + 0.8) }, 120.0, "Evening walk")!!
      val rnd = java.util.Random(1); val long = MidiSong.make(List(6000) { MidiSong.Hit(0, 48 + rnd.nextInt(40), 100, it / 8.0, it / 8.0 + 0.1) }, 120.0, "Endless")!!
      r.runOnUiThread { vm.addSongs(listOf(file("two.gbs", GbsTest.file()), file("walk.uge", tune.bytes()), file("long.uge", long.bytes()))) }; until { vm.keptSongs.size == 3 }; r.runOnUiThread { vm.wantPage = Page.SONGS }; wait(20); vm.message = null
      // Without LSDj it says so before anything else.
      snap("$n page"); hit("Make music"); snap("$n make"); hit("Remix or join songs"); until { vm.mixAt is MixStep.Need }; wait(3); snap("$n need"); check("asks for lsdj", (vm.mixAt as? MixStep.Need)?.wrong == false)
      // The file picker can't be used here: what it does with the file.
      vm.pendingPlay = (vm.mixAt as MixStep.Need).then; r.runOnUiThread { vm.useLsdjRom(Uri.fromFile(rom)) }; until { vm.mixAt is MixStep.Pick }; wait(4); vm.message = null; val pick = vm.mixAt as MixStep.Pick; hit("Two tones"); hit("Song 2"); hit("Evening walk"); wait(2); snap("$n pick"); check("ticked ${pick.picked.map { it.name }}", pick.picked.map { it.name } == listOf("Two tones 2", "Evening walk"))
      hit("${tr("Play")} Evening walk"); until { vm.playedSecs > 0.2 }; check("heard while picking", SongMix.own(vm.playingSong)); hit("Continue"); until { vm.mix?.made != null }; wait(4); snap("$n order"); check("made ${vm.mix?.made?.parts} ${vm.playingSong}", vm.mix?.parts?.size == 2 && vm.mix?.made?.parts?.all { it > 0 } == true && vm.playingSong == null)
      hit("${tr("More")} 2. Evening walk"); snap("$n menu"); hit("Move up"); wait(4); check("moved", vm.mix!!.parts[0].tune.name == "Evening walk"); hit("${tr("Pick a part")} 1. Evening walk"); wait(3)
      repeat(2) { hit(tr("From") + ", " + tr("a bit later")) }; hit(tr("Until") + ", " + tr("a bit earlier")); hit("Play this part"); until { vm.playedSecs > 0.3 }; check("part heard", vm.playingSong == "mix:cut"); val less = CHANNELS.filterIndexed { c, _ -> SongLsdj.channels(tune) shr c and 1 != 0 }.last(); hit(less); until { vm.playingSong == "mix:cut" && vm.playedSecs in 0.2..5.0 }; check("goes on without it", vm.playingSong == "mix:cut"); wait(3); snap("$n part"); hit("Done"); until { vm.mix?.made != null }; wait(3)
      check("cut", vm.mix!!.parts[0].let { it.from == 2 && it.to == it.bars - 1 && it.without.size == 1 } && vm.playingSong == null); hit("Play all"); until { vm.playedSecs > 0.3 }; check("whole heard", vm.playingSong == SongMix.KEY)
      // More than LSDj has room for.
      hit("Add songs"); until { vm.mixAt is MixStep.Pick }; wait(3); hit("Endless"); snap("$n add"); hit("Add"); until { vm.mix?.made != null && vm.mix!!.parts.size == 3 }; wait(4); snap("$n too long"); check("too long ${vm.mix?.made?.parts}", vm.mix!!.short); hit("${tr("More")} 3. Endless"); hit("Remove"); until { vm.mix?.made != null }; wait(3); check("fits", !vm.mix!!.short && vm.mix!!.parts.size == 2)
      hit("Cancel"); wait(2); snap("$n leaving"); hit("Back"); wait(2); check("still there", vm.mix?.parts?.size == 2); hit("Make song"); until { vm.mixAt is MixStep.Ready }; wait(4); snap("$n ready"); check("kept ${vm.keptSongs.map { it.song.name }}", vm.keptSongs.any { it.song.name == "MIX" && it.song is LsdjSave.SongFile } && vm.mix == null)
      hit("Save to…"); wait(3); snap("$n save to"); hit("New LSDj save"); until { vm.message != null }; check("new save ${vm.message}", vm.message == "Saved MIX.sav to Download/Handheld Studio/LSDj."); vm.message = null; wait(2); hit("${tr("More")} MIX"); snap("$n its menu"); hit("Remix or join…"); until { vm.mixAt is MixStep.Pick }; wait(3); snap("$n join"); check("ticked already ${(vm.mixAt as? MixStep.Pick)?.picked?.map { it.name }}", (vm.mixAt as? MixStep.Pick)?.picked?.map { it.name } == listOf("MIX")); hit("Cancel"); wait(2); check("closed", vm.mixAt == null)
      hit("${tr("More")} Two tones"); hit("Remix or join…"); until { vm.mixAt is MixStep.Pick }; wait(3); check("its songs", (vm.mixAt as? MixStep.Pick)?.open != null); snap("$n file"); hit("Cancel"); wait(2)
      // One song, straight in; and on into LSDj.
      hit("${tr("More")} Evening walk"); hit("Remix or join…"); until { vm.mixAt is MixStep.Pick }; wait(3); hit("Continue"); until { vm.mix?.made != null }; wait(4); snap("$n one"); hit("Make song"); until { vm.mixAt is MixStep.Ready }; wait(3); hit("Open in LSDj"); until { vm.lsdjMachine != null }; wait(8); check("lsdj has it ${vm.machineSong?.name}", vm.machineSong?.name == "EVENINGW" && vm.mixAt == null); r.runOnUiThread { vm.closeLsdj(false) }; wait(4)
      println("PAINT $n done, no words for $missed"); scen.close() }
    board(name, 2, 15) }
  fun joinA() = join("joinA", null, IntroStyle.DMG); fun joinB() = join("joinB", IntroStyle.GBC, IntroStyle.GBA)
  fun joinC() = join("joinC", IntroStyle.SGB, IntroStyle.GBP); fun joinD() = join("joinD", IntroStyle.CTR)
  /** The line under every song: what it was made with, its length if known. */
  fun songLines() { val app = RuntimeEnvironment.getApplication(); val lang = listOf("en", "nl", "es", "ja", "de", "fr", "it")
    for (l in listOf(null) + IntroStyle.entries.drop(1)) { val n = l?.name ?: "plain"; app.getSharedPreferences("settings", 0).edit().clear().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit(); app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
      start("nosave" to true, "songsUnlocked" to true, "gbMode" to (l != null), "intro" to (l?.name ?: "OFF"), "theme" to (l ?: IntroStyle.DMG).name, "language" to lang[(l?.ordinal ?: 0) % lang.size]); hit("Later")
      var sav = LsdjSave.empty(ByteArray(LsdjSave.SONG).also { for (m in listOf(0x1E78, 0x3E80, 0x7FF0)) { it[m] = 'r'.code.toByte(); it[m + 1] = 'b'.code.toByte() } })
      sav = sav.with(LsdjSave.SongFile("FIRST", 1, sav.working().song))!!.first
      File(app.filesDir, "songs").mkdirs(); File(app.filesDir, "songs/set for friday.lsdsng").writeBytes(LsdjSave.SongFile("BASS", 1, sav.working().song.copyOf().also { it[0] = 5 }).bytes()); File(app.filesDir, "songs/TWO.lsdsng").writeBytes(LsdjSave.SongFile("TWO", 1, sav.working().song.copyOf().also { it[0] = 6 }).bytes())
      File(app.filesDir, "songs/My tune.${PaintSong.ENDING}").writeBytes(PaintSong.of(PaintSongTest.song(40, false, 20, listOf(0, 0, 0, 1)), 0, "My tune")!!.bytes())
      r.runOnUiThread { vm.openSongsFile(android.net.Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500); r.runOnUiThread { vm.loadKept() }; for (k in 1..30) { Thread.sleep(50); step(100); if (vm.keptSongs.size == 3) break }; vm.message = null; step(1200)
      snap(n); println("PAINT lines $n ${vm.keptSongs.map { it.song.about() }}"); scen.close() }
    board("songLines", 2, 7) }
  fun songsThemes() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    for (theme in listOf(IntroStyle.SGB, IntroStyle.GBP, IntroStyle.GBA)) { start("nosave" to true); hit("Later"); r.runOnUiThread { vm.pickTheme(theme) }; step(2500); vm.message = null
      var sav = LsdjSave.empty(ByteArray(LsdjSave.SONG).also { for (m in listOf(0x1E78, 0x3E80, 0x7FF0)) { it[m] = 'r'.code.toByte(); it[m + 1] = 'b'.code.toByte() } })
      listOf("FIRST", "SUNRISE", "BOSSFITE").forEachIndexed { i, n -> val song = sav.working().song.copyOf(); val rnd = java.util.Random(i.toLong()); repeat(6000 + 4000 * i) { song[rnd.nextInt(0x1E00)] = rnd.nextInt(256).toByte() }
        sav = sav.with(LsdjSave.SongFile(n, i * 7, song))!!.first }
      r.runOnUiThread { vm.openSongsFile(android.net.Uri.parse("content://example/lsdj.sav"), sav.bytes) }; step(1500)
      r.runOnUiThread { vm.keepSongs(vm.lsdj!!.songs.map { vm.lsdj!!.file(it.slot) }) }; for (k in 1..30) { Thread.sleep(100); step(100); if (vm.keptSongs.size == 3) break }; vm.message = null; step(1200)
      snap("songs $theme"); vm.keptSongs.forEach { it.file.delete() } }
    board("songsThemes", 3, 3) }
  /** Mosaic and Fade (4 and 16 steps) drawn straight from drawTurn on two made-up pages, every 1/12 of the way. */
  fun pageLooks() {
    val w = 270; val h = 480
    fun page(seed: Int): androidx.compose.ui.graphics.ImageBitmap { val r = java.util.Random(seed.toLong()); val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
      val c = android.graphics.Canvas(b); c.drawColor(if (seed == 1) 0xFFC8B8D8.toInt() else 0xFFE8F0D0.toInt()); val p = android.graphics.Paint()
      for (k in 0 until 18) { p.color = (0xFF000000 or r.nextInt(0xFFFFFF).toLong()).toInt(); c.drawRect(r.nextInt(w).toFloat(), r.nextInt(h).toFloat(), r.nextInt(w).toFloat(), r.nextInt(h).toFloat(), p) }
      p.color = 0xFF202020.toInt(); p.textSize = 28f; c.drawText(if (seed == 1) "CARTRIDGE" else "LIBRARY", 20f, 50f, p); return b.asImageBitmap() }
    val old = page(1); val new = page(2)
    val cases = listOf(Triple(PageLook.MOSAIC, 4, "mosaic"), Triple(PageLook.FADE, 4, "fade 4"), Triple(PageLook.FADE, 16, "fade 16"), Triple(PageLook.IRIS, 1, "iris"))
    val cols = 13; val sheet = Bitmap.createBitmap(cols * (w + 6), cases.size * (h + 6), Bitmap.Config.ARGB_8888); sheet.eraseColor(0xFF666666.toInt())
    cases.forEachIndexed { row, (look, steps, _) ->
      for (k in 0 until cols) { val t = k / (cols - 1f); val img = androidx.compose.ui.graphics.ImageBitmap(w, h)
        val turn = PageTurn(look, true, steps = steps, change = null)
        androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), androidx.compose.ui.geometry.Size(w.toFloat(), h.toFloat())) {
          // The live page under the overlay is the new one.
          drawImage(new); drawTurn(turn, old, androidx.compose.ui.graphics.Color(0xFFF8F8F8), androidx.compose.ui.graphics.Color(0xFF202020), 3f, t, new) }
        val px = IntArray(w * h); img.readPixels(px); sheet.setPixels(px, 0, w, k * (w + 6) + 3, row * (h + 6) + 3, w, h) } }
    File(out, "pageLooks.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
  }
  /** Player: three photos and the rest empty blocks (free slots), then one deleted with Show deleted on. */
  fun playerEmpty() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(3); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(3000); vm.message = null; step(300); got += "empty" to front()
    board("playerEmpty", 1, 1) }
  /** Player: a send (copy, split, blocks one by one to the dock), a deleted block's cross, a save and a print. */
  fun playerSend() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    fun peek(name: String, ms: Long) { step(ms); got += name to front() }
    many(12); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP); vm.pickSendLook(SendLook.BITS); vm.pickSaveStyle(SaveStyle.FOLDER) }; step(1200); vm.message = null
    r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.playSend(vm.save!!.photos.filter { !it.deleted && !it.empty }.take(1), move = false) } }
    for ((k, ms) in listOf(150L, 250L, 200L, 300L, 300L, 300L).withIndex()) peek("send ${k + 1}", ms); step(3000)
    r.runOnUiThread { vm.deletePhotos(vm.save!!.photos.filter { !it.empty }.drop(4).take(1)) }; peek("stamp", 260); step(3000); r.runOnUiThread { vm.toggleShowDeleted() }; step(800); vm.message = null; snap("deleted")
    r.runOnUiThread { vm.previewPrint() }
    for (k in 1..4) peek("print $k", 260); step(3000)
    board("playerSend", 3, 4) }
  /** Player: a switch caught mid-roll (seen from above), then frames and borders in their glass blocks. */
  fun playerControls() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    withBorders(); vm.framesCame(fakeRom()); step(4000); r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(800)
    hit("Settings"); step(900); hit("Look"); step(900); snap("rest")
    r.runOnUiThread { vm.toggleGbGrid() }
    for (k in 1..4) { step(60); snap("roll $k") }
    step(600); snap("done"); hit("Frames"); step(1500); snap("Frames"); hit("Menu", last = false); step(900); snap("menu"); back(); step(500)
    r.runOnUiThread { vm.message = "Couldn't read the cartridge." }; step(1200); snap("error")
    r.runOnUiThread { vm.message = null }; step(5000); r.runOnUiThread { vm.message = "Saved 9 photos." }; step(1000); snap("message")
    r.runOnUiThread { vm.pickTheme(IntroStyle.SGB) }; step(600); r.runOnUiThread { vm.message = "Couldn't read the cartridge." }; step(1200); snap("Super error")
    board("playerControls", 2, 6) }
  /** 3DS: picked prints on the Cartridge, a picked frame in the frame row. */
  fun ctrPick() { many(9); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR) }; step(1500); vm.message = null; step(300)
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }; hit(ps[1].title, long = true); hit(ps[2].title); step(900); snap("picked"); hit("Cancel"); step(400)
    scen.close(); withBorders(); vm.framesCame(fakeRom()); step(5000); vm.message = null; hit("Frames"); step(1500); snap("frames"); r.runOnUiThread { vm.pickCtrDark(CtrDark.DARK) }; step(900); snap("frames dark"); board("ctrPick", 2, 3) }
  /** Every kind of pop-up in one look: a question, a warning, a layout of its own, a photo, name field, the border editor. */
  private fun windows(t: IntroStyle?) { withBorders("gbMode" to (t != null)); if (t != null) r.runOnUiThread { vm.pickTheme(t) }; step(1500); vm.message = null; step(300); val n = t?.name ?: "plain"; val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    r.runOnUiThread { vm.askSaveAll(ps.take(3)) }; step(900); snap("$n save"); back(); step(700)
    hit(photos[1].title, long = true); hit("Delete"); snap("$n delete"); back(); step(700); hit("Cancel")
    r.runOnUiThread { vm.merging = ps.take(3) }; step(1200); snap("$n merge"); back(); step(700)
    hit(photos[1].title); step(700); snap("$n viewer"); hit("Print"); step(700); snap("$n print"); back(); step(700); back(); step(700)
    r.runOnUiThread { vm.wantPage = Page.FRAMES }; step(2500); hit("Edit MADE UP GAME"); snap("$n name field"); hit("New frame or border"); step(700); snap("$n border editor"); board("windows$n", 3, 7) }
  // The rest of the walk (2026-12-28): windows in other languages, the menu, Draw, Report.
  private fun lang(code: String) { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putString("language", code).commit() }
  fun windowsNL() { lang("nl"); windows(IntroStyle.GBC) }
  fun windowsES() { lang("es"); windows(null) }
  fun moreWinNL() { lang("nl"); moreWindows("NL", IntroStyle.SGB) }
  fun moreWinES() { lang("es"); moreWindows("ES", IntroStyle.GBP) }
  private fun rest(name: String, t: IntroStyle?, dark: Boolean = false) { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).putString("ctrDark", if (dark) "DARK" else "LIGHT").commit()
    withBorders("gbMode" to (t != null)); if (t != null) r.runOnUiThread { vm.pickTheme(t) }; step(1500); vm.message = null; step(300)
    if (!vm.docked) { hit("MENU", last = false); step(900); snap("menu"); back(); step(700) }
    hit(photos[1].title); step(700); snap("viewer"); hit("Draw"); step(900); snap("draw"); hit("Text"); step(500); snap("draw text"); back(); step(700); back(); step(700)
    r.runOnUiThread { vm.wantPage = Page.SETTINGS }; step(1500); r.runOnUiThread { vm.openSettings("ABOUT") }; step(1000); hit("Report a problem…"); step(800); snap("report"); back(); step(600)
    r.runOnUiThread { vm.openSettings(null) }; step(1200); hit("Printers"); step(1200); snap("printers"); back(); step(600)
    board("rest$name", 2, 6) }
  fun restPlain() = rest("Plain", null)
  fun restDMG() = rest("DMG", IntroStyle.DMG)
  fun restGBA() = rest("GBA", IntroStyle.GBA)
  fun restSGB() = rest("SGB", IntroStyle.SGB)
  fun restGBP() = rest("GBP", IntroStyle.GBP)
  fun restCTR() = rest("CTR", IntroStyle.CTR)
  fun restCTRdark() = rest("CTRdark", IntroStyle.CTR, dark = true)
  /** What [windows] leaves out: the bar for picked photos, combine, animation, a photo with its palettes and frames, share. */
  private fun moreWindows(name: String, t: IntroStyle?, dark: Boolean = false) { RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    withBorders("gbMode" to (t != null)); if (t != null) r.runOnUiThread { vm.pickTheme(t); vm.pickCtrDark(if (dark) CtrDark.DARK else CtrDark.LIGHT) }; step(1500); vm.message = null; step(300)
    val ps = vm.save!!.photos.filter { !it.deleted && !it.empty }
    // The Game Boy looks fold palettes and frames open under a photo; the others have them in a menu (scene of its own).
    val menus = t in listOf(null, IntroStyle.GBP, IntroStyle.CTR)
    hit(photos[0].title, long = true); hit(photos[1].title); hit(photos[2].title); step(400); snap("selected"); hit("Combine colors"); step(1200); snap("combine"); back(); step(600)
    hit("Merge…"); step(900); hit("Animation"); step(700); snap("animation"); back(); step(600); hit("Cancel"); step(400)
    hit(photos[1].title); step(700); snap("viewer"); if (!menus) { hit("Palette"); snap("palettes"); hit("Frame"); snap("frame") }
    r.onAllNodes(isRoot()).onLast().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.3f, durationMillis = 300) }; step(700); snap("viewer down"); back(); step(500)
    hit("Share all"); step(700); snap("share")
    board("more$name", 3, 6) }
  fun moreWinPlain() = moreWindows("WinPlain", null)
  fun moreWinDMG() = moreWindows("WinDMG", IntroStyle.DMG)
  fun moreWinGBC() = moreWindows("WinGBC", IntroStyle.GBC)
  fun moreWinGBA() = moreWindows("WinGBA", IntroStyle.GBA)
  fun moreWinSGB() = moreWindows("WinSGB", IntroStyle.SGB)
  fun moreWinGBP() = moreWindows("WinGBP", IntroStyle.GBP)
  fun moreWinCTR() = moreWindows("WinCTR", IntroStyle.CTR)
  fun moreWinCTRdark() = moreWindows("WinCTRdark", IntroStyle.CTR, true)
  fun windowsGBC() = windows(IntroStyle.GBC)
  fun windowsSGB() = windows(IntroStyle.SGB)
  fun windowsPlain() = windows(null)
  fun windowsDMG() = windows(IntroStyle.DMG)
  fun windowsGBA() = windows(IntroStyle.GBA)
  fun windowsGBP() = windows(IntroStyle.GBP)
  fun windowsCTR() = windows(IntroStyle.CTR)
  /** Picking is one thing everywhere: photos and frames in each look, All turning into None. */
  private fun picking(t: IntroStyle?) { withBorders("gbMode" to (t != null)); if (t != null) r.runOnUiThread { vm.pickTheme(t) }; step(1500); vm.message = null; step(300); val n = t?.name ?: "plain"
    hit(photos[1].title, long = true); snap("$n photo"); hit("All"); snap("$n all"); hit("None"); snap("$n none")
    r.runOnUiThread { vm.wantPage = Page.FRAMES }; step(2500); hit("MADE UP GAME", long = true); hit("MADE UP GAME 2"); snap("$n frames"); hit("All"); snap("$n frames all"); board("picking$n", 3, 5) }
  fun pickingPlain() = picking(null)
  fun pickingDMG() = picking(IntroStyle.DMG)
  fun pickingGBP() = picking(IntroStyle.GBP)
  fun pickingCTR() = picking(IntroStyle.CTR)
  /** 3DS light to dark and back, on Settings and on Frames: every part follows at once. */
  fun ctrSwitch() { many(9); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR); vm.pickCtrDark(CtrDark.LIGHT) }; step(2500); vm.message = null; step(300); val log = StringBuilder()
    for (p in listOf("Settings", "Frames")) { hit(p); step(1500); if (p == "Settings") hit("Look")
      for (d in listOf(CtrDark.DARK, CtrDark.LIGHT)) { r.runOnUiThread { vm.pickCtrDark(d) }; for (ms in listOf(100L, 800L, 2500L)) { step(ms); got += "$p $d +$ms" to front(); log.append("$p $d +$ms dark=${CtrLook.dark}\n") } } }
    File(out, "ctrSwitch.txt").writeText(log.toString()); board("ctrSwitch", 3, 6) }
  /** 3DS motion, frame by frame: the start-up going and the app building up after it, a page change, a question coming and going, a menu, a pressed button; its sounds' levels. */
  fun ctrMoves() { many(9); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR); vm.pickCtrDark(CtrDark.DARK) }; step(2500); vm.message = null; step(300)
    fun run(name: String, n: Int, ms: Long) = repeat(n) { step(ms); got += "$name ${(it + 1) * ms}" to front() }
    r.runOnUiThread { vm.introOnce = IntroStyle.CTR; vm.playIntro() }; for (k in 0..120) { step(50); if (vm.buildT == 0L) break }; run("intro goes", 6, 110); run("builds", 6, 160); step(2500)
    now("Library"); run("page", 12, 45); step(1500); now("Cartridge"); run("back", 12, 45); step(2500)
    r.runOnUiThread { vm.askSaveAll(vm.save!!.photos.filter { !it.deleted && !it.empty }.take(3)) }; run("question", 6, 45); step(900); back0(); run("goes", 6, 32); step(600)
    board("ctrMoves", 3, 12)
    fun peak(p: ShortArray) = p.maxOf { kotlin.math.abs(it.toInt()) }
    File(out, "ctrMoves.txt").writeText("build ${peak(CtrSounds.build(7))} boot ${peak(CtrSounds.boot())}\n"); File(out, "ctrBuild.wav").writeBytes(GbApu.wav(CtrSounds.build(7), PlayerSounds.RATE)) }
  private fun back0() { val d = org.robolectric.shadows.ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }; r.runOnUiThread { if (d is androidx.activity.ComponentDialog) d.onBackPressedDispatcher.onBackPressed() else act.onBackPressedDispatcher.onBackPressed() } }
  /** The 3DS theme: Cartridge, Library, a photo, the dock's menu, Settings, DS photos. */
  fun ctrTheme() = ctrPages("ctrTheme", CtrDark.LIGHT)
  fun ctrDark() = ctrPages("ctrDark", CtrDark.DARK)
  /** The page's squares a second and a half apart through one step, light then dark. */
  fun ctrWall() { start("nosave" to true); hit("Later"); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR); vm.pickCtrDark(CtrDark.LIGHT) }; step(900); vm.message = null
    for (d in listOf(CtrDark.LIGHT, CtrDark.DARK)) { r.runOnUiThread { vm.pickCtrDark(d); act.setContent { CtrLook.dark = d == CtrDark.DARK; CtrControls.Backdrop(Page.SETTINGS, true) } }; step(300)
      for (k in 0 until 5) { snap("$d ${k * 2.5} s"); step(2500) } }
    board("ctrWall", 3, 5) }
  private fun ctrPages(name: String, look: CtrDark) { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    many(12); r.runOnUiThread { vm.pickTheme(IntroStyle.CTR); vm.pickCtrDark(look) }; step(1200); vm.message = null; snap("cartridge")
    hit(photos[0].title, last = false); step(900); snap("viewer"); back(); step(600)
    hit("Menu"); step(600); snap("menu"); back(); step(400)
    hit("Settings"); step(800); snap("settings"); hit("Look"); step(700); snap("look"); back(); step(400); hit("Sound & feel"); step(500); snap("sound"); back(); back(); step(400)
    hit("Library"); step(800); snap("library"); step(3000); snap("library 3 s on"); hit("Camera"); step(800); snap("camera"); board(name, 3, 5) }
  /** The camera's symbols as stamps, from the owner's camera.gb next to the output folder (never in the repo). */
  fun camSymbols() { val rom = File(out, "../camera.gb").readBytes(); fun bank(n: Int) = rom.copyOfRange(n * 0x4000, (n + 1) * 0x4000)
    val pics = CartPics.find(bank(CartStamps.BANK) + bank(CartStamps.BANK + 1)); println("PICS ${pics.size}")
    val l = pics + CartSymbols.find(bank(CartSymbols.BANK))
    println("SYMBOLS ${l.size}"); val bm = Bitmap.createBitmap(16 * 36, ((l.size + 15) / 16) * 36, Bitmap.Config.ARGB_8888); bm.eraseColor(0xFFC0C0FF.toInt())
    l.forEachIndexed { k, st -> for (i in st.px.indices) if (st.px[i] >= 0) bm.setPixel(k % 16 * 36 + 2 + i % st.w, k / 16 * 36 + 2 + i / st.w, intArrayOf(-1, 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())[st.px[i]]) }
    File(out, "camSymbols.png").outputStream().use { Bitmap.createScaledBitmap(bm, bm.width * 3, bm.height * 3, false).compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** Photo!'s fonts ([VwfFont]) from photo.gbc next to the output folder (never in the repo), a line of text in each. */
  fun photoFonts() { val f = File(out, "../photo.gbc"); if (!f.exists()) { println("PHOTOFONTS no rom"); return }
    val rom = f.readBytes(); val fonts = (1 until minOf(rom.size / 0x4000, 16)).flatMap { VwfFont.find(rom.copyOfRange(it * 0x4000, (it + 1) * 0x4000)) }
    println("PHOTOFONTS ${fonts.size} ${fonts.map { VwfFont.glyphs(it)?.size }}")
    val lines = listOf("Hello, Photo! 0123456789", "The quick brown fox jumps.", "ÀÉÎÕÜ àéîõü ß ñ ¿?")
    val stamps = fonts.mapNotNull { VwfFont.glyphs(it) }.flatMap { g -> lines.mapNotNull { Draw.textStamp(it, 3, false, g) } } +
      fonts.firstOrNull()?.let { VwfFont.icons(it) }.orEmpty().also { println("PHOTOICONS ${it.size}") }.chunked(16).map { row ->
        val w = row.sumOf { it.w + 3 }; Draw.Stamp(w, 8, IntArray(w * 8) { i -> var x = i % w; var r = -1
          for (st in row) { if (x < st.w) { r = st.px[(i / w) * st.w + x]; break }; x -= st.w + 3; if (x < 0) break }; r }) }
    val bm = Bitmap.createBitmap(200, stamps.size * 12 + 4, Bitmap.Config.ARGB_8888); bm.eraseColor(-1)
    stamps.forEachIndexed { k, st -> for (i in st.px.indices) if (st.px[i] >= 0 && 2 + i % st.w < 200) bm.setPixel(2 + i % st.w, 2 + k * 12 + i / st.w, intArrayOf(-1, 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())[st.px[i]]) }
    File(out, "photoFonts.png").outputStream().use { Bitmap.createScaledBitmap(bm, bm.width * 4, bm.height * 4, false).compress(Bitmap.CompressFormat.PNG, 100, it) }
    // A border as made up to 0.4.54 in each font (and Handheld Studio's).
    val named = fonts.mapIndexedNotNull { k, d -> VwfFont.glyphs(d)?.let { (if (k == 0) "Photo!" else "Photo! ${k + 1}") to it } }
    val borders = (listOf<Pair<String, Map<Int, PxGlyph>?>>("" to null) + named).map { (n, g) -> PhotoRenderer.madeFrame(FrameSpec(border = 1, top = "Hello, Photo! ❤️", bottom = "Summer 1998 ☀️", font = n), Palettes.builtIn[0], g) }
    val sheet = Bitmap.createBitmap(borders.size * 164, 144, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(sheet)
    borders.forEachIndexed { i, b -> c.drawBitmap(b, i * 164f, 0f, null) }
    File(out, "photoBorders.png").outputStream().use { Bitmap.createScaledBitmap(sheet, sheet.width * 3, sheet.height * 3, false).compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** The camera's small letters and its kanji out of each camera ROM next to the output folder (never in the repo), as Draw's text; then Draw with them. */
  fun camLetters() { val roms = listOf("camera.gb", "pocket.gb").map { File(out, "../$it") }.filter { it.exists() }.map { f -> f.readBytes().let { r -> { n: Int -> r.copyOfRange(n * 0x4000, (n + 1) * 0x4000) } } }
    val stamps = roms.flatMap { b -> val s = CartFont.findSmall(b(CartFont.SMALL_BANK)); val k = CartFont.findKanji(b(CartFont.BANK), b(CartFont.MORE_BANK)); val big = CartFont.find(b(CartFont.BANK))
      println("\nLETTERS small ${s?.size} kanji ${k?.size} kana ${k?.let(CartFont::hasKana)} big ${big?.size}")
      listOfNotNull(s?.let { Draw.textStamp("HELLO, SMALL WORLD! 0123456789 + - ?", 3, false, CartFont.smallGlyphs(it)) }) + (k?.let { d -> CartFont.kanjiGlyphs(d, big?.let(CartFont::glyphs)) }?.let { g ->
        listOf("Love 愛 & 友!", CartFont.KANJI.take(16), CartFont.KANJI.takeLast(16), "こんにちは カメラ ♥", "ざじずぜぞ ァィゥェォ、。").mapNotNull { Draw.textStamp(it, 3, false, g) } } ?: emptyList()) }
    val bm = Bitmap.createBitmap(300, stamps.size * 20 + 4, Bitmap.Config.ARGB_8888); bm.eraseColor(-1)
    stamps.forEachIndexed { k, st -> for (i in st.px.indices) if (st.px[i] >= 0 && 2 + i % st.w < 300) bm.setPixel(2 + i % st.w, 2 + k * 20 + i / st.w, 0xFF000000.toInt()) }
    File(out, "camSigns.png").outputStream().use { Bitmap.createScaledBitmap(bm, bm.width * 3, bm.height * 3, false).compress(Bitmap.CompressFormat.PNG, 100, it) }
    inLook(IntroStyle.DMG, 2); roms.firstOrNull()?.let { b -> r.runOnUiThread { kotlinx.coroutines.MainScope().launch { vm.keepSmallAndKanji(b(CartFont.SMALL_BANK), b(CartFont.BANK), b(CartFont.MORE_BANK)) } } }
    repeat(10) { Thread.sleep(40); step(100) }; r.runOnUiThread { vm.drawing = Draw.Job(160, 144, ByteArray(160 * 144) { 1 }, "Draw", "Keep") { _, _ -> } }; step(900); hit("Text"); step(300); hit("Kanji"); step(300); hit("四"); hit("五"); step(200)
    fun tap(f: Float, g: Float) { r.onNodeWithContentDescription("Drawing").performTouchInput { down(androidx.compose.ui.geometry.Offset(width * f, height * g)); up() }; step(200) }
    tap(0.5f, 0.3f); snap("kanji"); hit("Small"); step(300); tap(0.5f, 0.7f); snap("small"); board("camLetters", 2, 2) }
  /** The camera's own pictures ([CartAlbum]) of each camera ROM next to the output folder (never in the repo). */
  fun camAlbum() { val roms = listOf("camera.gb", "pocket.gb").map { File(out, "../$it") }.filter { it.exists() }
    val all = roms.flatMap { f -> val rom = f.readBytes(); CartAlbum.find { n -> rom.copyOfRange(n * 0x4000, (n + 1) * 0x4000) }.also { println("ALBUM ${f.name} ${it.size}") } }
    val bm = Bitmap.createBitmap(8 * 132, ((all.size + 7) / 8) * 116, Bitmap.Config.ARGB_8888); bm.eraseColor(0xFFC0C0FF.toInt())
    all.forEachIndexed { k, px -> for (i in px.indices) bm.setPixel(k % 8 * 132 + i % 128, k / 8 * 116 + i / 128, intArrayOf(-1, 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())[px[i].toInt()]) }
    File(out, "camAlbum.png").outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** The frames of each camera ROM next to the output folder (camera.gb, pocket.gb; never in the repo), one sheet. */
  fun camFrames() { val roms = listOf("camera.gb", "pocket.gb").map { File(out, "../$it") }.filter { it.exists() }
    val all = roms.flatMap { f -> val rom = f.readBytes(); val two = rom.copyOfRange(CartFrames.FIRST_BANK * 0x4000, (CartFrames.FIRST_BANK + 2) * 0x4000)
      (0 until CartFrames.COUNT).mapNotNull { CartFrames.decode(two, it) }.also { println("FRAMES ${f.name} ${it.size}") } }
    val bm = Bitmap.createBitmap(6 * 164, ((all.size + 5) / 6) * 148, Bitmap.Config.ARGB_8888); bm.eraseColor(0xFFC0C0FF.toInt())
    all.forEachIndexed { k, sh -> for (i in sh.indices) if (sh[i] >= 0) bm.setPixel(k % 6 * 164 + i % 160, k / 6 * 148 + i / 160, intArrayOf(-1, 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())[sh[i]]) }
    File(out, "camFrames.png").outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) } }
  /** Common emoji as pixel art ([EmojiPixels]) at 16 and 14 px, and in a border's band, to judge them. */
  fun emojiSheet() { val list = "😀😂😍😎😭😡👍👋🙏❤️💔⭐🔥🌈☀️🌙⚡❄️🌸🍀🐱🐶🐟🐸🦆🍕🍔🍰🍓☕🎂🎉🎈🎁🎮📷🎵💡🔒✈️🚗🏠⚽👻💀👾🤖".let { EmojiPixels.graphemes(it) }
    val pal = intArrayOf(-1, 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())
    val bm = Bitmap.createBitmap(12 * 40, ((list.size + 11) / 12) * 40 * 2, Bitmap.Config.ARGB_8888); bm.eraseColor(0xFFC0C0FF.toInt())
    for ((row, n) in listOf(0 to 16, 1 to 14)) list.forEachIndexed { k, g -> EmojiPixels.render(g, n)?.let { e -> for (i in e.indices) if (e[i] >= 0)
      bm.setPixel(k % 12 * 40 + 4 + i % n, (row * ((list.size + 11) / 12) + k / 12) * 40 + 4 + i / n, pal[e[i]]) } }
    println("EMOJI drawn ${list.count { EmojiPixels.render(it, 16) != null }} of ${list.size}")
    File(out, "emojiSheet.png").outputStream().use { Bitmap.createScaledBitmap(bm, bm.width * 3, bm.height * 3, false).compress(Bitmap.CompressFormat.PNG, 100, it) } }
  fun ctrIntro() { start("nosave" to true, "introOn" to true, "intro" to "CTR", "theme" to "CTR"); r.runOnUiThread { vm.playIntro() }; sheet("ctrIntro", 30, 150, 6, k = 2) }
  fun ctrSounds() { val all = Sfx.entries.filter { it.name.startsWith("BOOT").not() }.mapNotNull { CtrSounds.sound(it) } + listOf(CtrSounds.boot())
    val gap = ShortArray(PlayerSounds.RATE / 3 * 2); val pcm = all.flatMap { it.toList() + gap.toList() }
    val b = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(PlayerSounds.RATE).putInt(PlayerSounds.RATE * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
    pcm.forEach { b.putShort(it) }; File(out, "ctrSounds.wav").writeBytes(b.array()) }
  fun consoleDocks() { val app = RuntimeEnvironment.getApplication(); app.getSharedPreferences("settings", 0).edit().putStringSet("unlocked", IntroStyle.entries.drop(1).map { it.name }.toSet()).commit()
    start(); hit("Later"); r.runOnUiThread { vm.pickTheme(IntroStyle.SGB) }; step(500); snap("Super")
    r.runOnUiThread { vm.pickTheme(IntroStyle.GBP) }; step(500); snap("Player"); hit("Settings"); step(900); snap("Player settings"); hit("Look"); step(700); snap("Player look"); board("consoleDocks", 2, 4) }
}

/** An SD card for the scenes, as Android hands one over (a documents provider), over the folder [root]. */
class TestCard : android.content.ContentProvider() {
  companion object { lateinit var root: File; /** Files ending in this can't be written: the card is full. */ var full: String? = null; const val DIR = android.provider.DocumentsContract.Document.MIME_TYPE_DIR }
  private fun file(id: String) = File(root, id.substringAfter(':')); private fun id(f: File) = "card:" + f.relativeTo(root).path
  override fun onCreate() = true
  override fun query(uri: android.net.Uri, cols: Array<String>?, a: String?, b: Array<String>?, c: String?): android.database.Cursor {
    val out = android.database.MatrixCursor(cols!!); val f = file(android.provider.DocumentsContract.getDocumentId(uri))
    for (k in if (uri.lastPathSegment == "children") f.listFiles().orEmpty().toList() else listOf(f)) out.addRow(cols.map { col -> when (col) { "document_id" -> id(k); "_display_name" -> k.name; "mime_type" -> if (k.isDirectory) DIR else "application/octet-stream"
      "last_modified" -> k.lastModified(); "_size" -> k.length(); else -> null } })
    return out }
  override fun openFile(uri: android.net.Uri, mode: String) = if ('w' in mode && full?.let { file(android.provider.DocumentsContract.getDocumentId(uri)).name.endsWith(it) } == true) throw java.io.FileNotFoundException("full") else android.os.ParcelFileDescriptor.open(file(android.provider.DocumentsContract.getDocumentId(uri)), android.os.ParcelFileDescriptor.parseMode(mode))
  override fun call(method: String, arg: String?, x: android.os.Bundle?): android.os.Bundle { val uri = x!!.getParcelable<android.net.Uri>("uri")!!; val f = file(android.provider.DocumentsContract.getDocumentId(uri))
    if (method == "android:deleteDocument") { check(f.delete()) { "gone" }; return android.os.Bundle() }
    check(method == "android:createDocument") { method }
    val name = x.getString("_display_name")!!
    // A name that's taken gets a number, as Android does it; never the file that's there.
    val new = generateSequence(0) { it + 1 }.map { File(f, if (it == 0) name else name.substringBeforeLast('.') + " ($it)" + name.substringAfterLast('.', "").let { e -> if (e.isEmpty()) "" else ".$e" }) }.first { !it.exists() }; if (x.getString("mime_type") == DIR) new.mkdirs() else new.createNewFile()
    return android.os.Bundle().apply { putParcelable("uri", android.provider.DocumentsContract.buildDocumentUriUsingTree(uri, id(new))) } }
  override fun getType(uri: android.net.Uri) = "application/octet-stream"
  override fun insert(uri: android.net.Uri, v: android.content.ContentValues?) = null
  override fun delete(uri: android.net.Uri, a: String?, b: Array<String>?) = 0
  override fun update(uri: android.net.Uri, v: android.content.ContentValues?, a: String?, b: Array<String>?) = 0
}
