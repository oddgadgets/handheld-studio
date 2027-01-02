package dev.oddgadgets.handheldstudio

import kotlinx.coroutines.flow.first
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext

const val EXPLODE_MS = 650L
/** The plain look: a deleted photo fading out, or dimming. */
const val FADE_MS = 250L
const val REVIVE_MS = 1300L
/** How long a photo that went to the library waits for the Library page to be opened, to arrive there. */
const val ARRIVAL_WAIT_MS = 8000L
/** How long one photo's load-in effect takes. */
const val LOAD_FX_MS = 650L
/** How long a load-in effect plays: Fly in takes longer than the rest. */
fun loadFxMs(e: LoadEffect) = when { e.flies -> FlyIn.MS; e == LoadEffect.PRESENT -> 1000L; else -> LOAD_FX_MS }
/** The app's full name (top bar, docs). On the home screen it's just "Handheld Studio". */
const val APP_NAME = "Handheld Studio"

/** How photos appear while the camera is read. */
/** How a photo appears while it's read. Stored by position, so new ones go at the end. */
enum class LoadEffect(val label: String) {
    PIXELS("Pixels"), ROWS("Rows drop"), SHUFFLE("Shuffle"), OFF("Pop"),
    PRINTER("Printer"), MOSAIC("Mosaic"), DISSOLVE("Dissolve"), FADE("Fade"), SCANLINE("Scanline"),
    /** A plain fade, always used outside GB mode (not offered as a choice). */
    SMOOTH("Fade in"),
    SPIRAL("Spiral"), BLINDS("Blinds"),
    /** Not effects themselves: a different effect for each photo, or one picked at random for each read. */
    RANDOM_PHOTO("Random per photo"), RANDOM_READ("Random per read"),
    /** The photo's pieces fly up out of the port at the bottom edge and arc into place. */
    FLY("Fly in"),
    /** They come through the cable in a package that's shaken out over their spots ([ParcelOverlay]). */
    PARCEL("Package"),
    /** Ones and zeros run up out of the port like along a circuit board and turn into the picture ([FlyIn]). */
    BITS("Data bits"),
    /** 3DS only: each photo comes wrapped up as a present that pops open ([drawPresent]). */
    PRESENT("Presents"),
    /** Advance and Super, which could turn and scale a picture: it comes up from far away, turning ([zoomIn]). */
    ZOOM("Zoom");
    /** In pieces out of the port, drawn by [FlyInOverlay] until they land. */
    val flies get() = this == FLY || this == BITS
    val random get() = this == RANDOM_PHOTO || this == RANDOM_READ
    /**
     * Right for the look's era. The Game Boy looks: every one (they're all its 8 × 8 tiles and four-step fades). The
     * Player, a GameCube on a TV: blocks, scanlines and plain moves, no pixel tricks. The 3DS draws smooth: plain moves
     * and a real fade only.
     */
    fun fits(player: Boolean, ctr: Boolean, turns: Boolean = true) = when { this == ZOOM -> turns && !player && !ctr; ctr -> this in CTR_FIT; player -> this in PLAYER_FIT; else -> this != SMOOTH && this != PRESENT }
    companion object {
        private val CTR_FIT = setOf(PRESENT, PARCEL, FLY, SMOOTH, OFF, BLINDS, SHUFFLE, RANDOM_PHOTO, RANDOM_READ)
        private val PLAYER_FIT = setOf(PARCEL, FLY, ROWS, SHUFFLE, SCANLINE, FADE, OFF, BLINDS, RANDOM_PHOTO, RANDOM_READ)
        /** What Settings offers in a look: [choices] that fit it (the 3DS gets the smooth fade in place of the stepped one). */
        fun choicesFor(player: Boolean, ctr: Boolean, turns: Boolean = true) = (choices + SMOOTH).filter { it.fits(player, ctr, turns) }
        /** The effects random modes pick from in a look. */
        fun playableFor(player: Boolean, ctr: Boolean, turns: Boolean = true) = entries.filter { !it.random && it.fits(player, ctr, turns) }

        /** What Settings offers. */
        val choices get() = listOf(PARCEL, BITS) + entries.filter { it != SMOOTH && it != PARCEL && it != BITS }
        /** The effects random modes pick from. */
        val playable get() = entries.filter { it != SMOOTH && !it.random }
    }
}
/** The picture part of a photo slot (the thumbnail and info block after it aren't compared). */
internal const val PICTURE_BYTES = 0xE00

/** The filter shots in order (Camera page, Color shot by shot / filters). */
val SHOT_NAMES = listOf("Red filter", "Green filter", "Blue filter", "No filter")

class CamViewModel(app: Application) : AndroidViewModel(app) {
    /** The 3DS music's mixer (one, so sounds can cue it). First, so it's there before anything can play a sound. */
    private val ctrMusic = CtrMusic.Mixer()
    internal val ctx get() = getApplication<Application>()
    internal val prefs = app.getSharedPreferences("settings", 0)
    /** What only this phone was given (folder permissions, the Wi-Fi login): never in a backup, Android's or ours. */
    internal val phone = app.getSharedPreferences("phone", 0)
    init { val e = phone.edit(); val o = prefs.edit()
        for (k in listOf("stereoTree", "lsdjTree", "wifiLogin")) prefs.getString(k, null)?.let { if (!phone.contains(k)) e.putString(k, it); o.remove(k) }
        e.apply(); o.apply() }
    internal val usb = UsbAccess(app)

    // ----- state -----
    var save by mutableStateOf<CameraSave?>(null); internal set
    /**
     * The album's places on the page (slots) as they were before something was deleted or recovered here: what's left
     * stays where it is, and a photo put back is back in its place. Until the page is left or something else is read.
     */
    private var held by mutableStateOf<List<Int>>(emptyList())
    internal fun hold() { if (held.isEmpty()) held = cartPhotos.map { it.slot } }
    fun letGo() { held = emptyList() }
    private fun shows(p: CameraSave.Photo) = !p.deleted || (showDeleted && !partial && !p.empty)
    /** The Cartridge page's grid: a slot and its photo, null where one was just deleted. */
    val cartPlaces: List<Pair<Int, CameraSave.Photo?>> by androidx.compose.runtime.derivedStateOf {
        val all = save?.photos.orEmpty(); val showing = all.filter(::shows)
        if (held.isEmpty() || showing.isEmpty()) showing.map { it.slot to it }
        else held.map { s -> s to showing.firstOrNull { it.slot == s } } + showing.filter { it.slot !in held }.map { it.slot to it }
    }
    /** Its photos, in that order. */
    val cartPhotos: List<CameraSave.Photo> by androidx.compose.runtime.derivedStateOf { cartPlaces.mapNotNull { it.second } }
    /** Something heavy came down on the page, there (root coordinates): the photos jump. */
    var thump by mutableStateOf<androidx.compose.ui.geometry.Offset?>(null)
    var saveSource by mutableStateOf(""); internal set
    var busy by mutableStateOf<String?>(null); internal set
    var progress by mutableStateOf<Float?>(null); internal set
    /** Also what a restore did, told after the app started again ([restoreAll]). */
    var message by mutableStateOf(prefs.getString("restored", null)?.also { prefs.edit().remove("restored").apply() })
    /** A backup of everything in Handheld Studio ([AppBackup]) that was opened: asked about first. */
    internal var restoreAsk by mutableStateOf<Pair<Uri, AppBackup.About>?>(null)
    /** Starts the app again: what it keeps is read once, at its start. */
    internal var restart: () -> Unit = {
        ctx.startActivity(android.content.Intent.makeRestartActivityTask(android.content.ComponentName(ctx, MainActivity::class.java))); Runtime.getRuntime().exit(0) }
    var readerLabel by mutableStateOf<String?>(null); internal set
    var readerPresent by mutableStateOf(false); internal set

    // Remembered by name, so adding palettes never changes which one is picked. Before 0.2.0 it was a list
    // position, with the custom palette right after the six built-in ones.
    internal var paletteName by mutableStateOf(Palettes.now(prefs.getString("paletteName", null)) ?: prefs.getInt("palette", Palettes.DEFAULT_INDEX).let {
        if (it == 6) Palettes.defaultCustom.name else Palettes.builtIn.getOrElse(it) { Palettes.builtIn[Palettes.DEFAULT_INDEX] }.name
    })
    val paletteIndex: Int get() = palette.name.let { n -> palettes.indexOfFirst { it.name == n } }.coerceAtLeast(0)
    /** The palette from before one of the border's game was picked: it comes back when the border goes. */
    internal var paletteBefore: String? = Palettes.now(prefs.getString("paletteBefore", null))
    var customPalette by mutableStateOf(loadCustom()); private set
    var scale by mutableStateOf(prefs.getInt("scale", 4)); private set
    var frame by mutableStateOf(runCatching { FrameMode.valueOf(prefs.getString("frame", "NONE")!!.replace("CART", "CUSTOM")) }.getOrDefault(FrameMode.NONE)); private set
    var showDeleted by mutableStateOf(prefs.getBoolean("showDeleted", false)); internal set
    /** How long the library's bin keeps photos ([Library.BIN_HOURS]). */
    var binHours by mutableStateOf(prefs.getInt("binHours", 24).also { Library.binHours = it }); private set
    fun pickBinHours(h: Int) {
        binHours = h; Library.binHours = h; prefs.edit().putInt("binHours", h).apply()
        viewModelScope.launch { library = withContext(Dispatchers.IO) { Library.load(ctx) } }
    }
    // ----- frames kept on this phone: your own pictures and Super Game Boy borders (KeptFrames) -----
    var kept by mutableStateOf(KeptFrames.load(app)); internal set
    val myFrames get() = kept.filter { !it.around }
    val borders get() = kept.filter { it.around }
    /** The picked one of [myFrames], and the picked border around the picture (0 = none). */
    var myFrame by mutableStateOf(prefs.getLong("myFrame", 0L).let { id -> if (kept.any { it.id == id && !it.around }) id else kept.firstOrNull { !it.around }?.id ?: 0L }); internal set
    var around by mutableStateOf(prefs.getLong("around", 0L)); internal set
    internal val keptPictures = java.util.concurrent.ConcurrentHashMap<Pair<KeptFrame, List<Int>?>, Bitmap>()
    internal val myPick get() = myFrames.firstOrNull { it.id == myFrame }
    /** The border picked last, for switching it back on. */
    internal var aroundBefore = prefs.getLong("around", 0L)
    /** The frame picked last, for switching it back on. */
    internal var frameBefore: FrameMode? = null
    internal val pickedBorder get() = borders.firstOrNull { it.id == around }
    /**
     * What the frame and the border are coloured with: null = the usual way (Game Boy frames follow the photo, your own
     * pictures and Super Game Boy borders keep their colours), [FOLLOW] = the photo's palette, else a palette by name.
     */
    var frameInk by mutableStateOf(Palettes.now(prefs.getString("frameInk", null)) ?: FOLLOW.takeIf { prefs.getBoolean("frameMatch", false) }); internal set
    var aroundInk by mutableStateOf(Palettes.now(prefs.getString("aroundInk", null))); internal set
    /** How big a photo is with what's picked around it ([framed]), in Game Boy pixels. */
    val framedSize: Pair<Int, Int> get() = (pickedBorder ?: myPick.takeIf { frame == FrameMode.CUSTOM })?.let { keptPicture(it) }?.let { it.width to it.height }
        ?: if (pickedBorder == null && frame == FrameMode.NONE) GbPicture.W to GbPicture.H else 160 to 144
    /** Game Boy Player borders: the picture stretched over the whole screen (off: unstretched, black around it). */
    var playerStretch by mutableStateOf(prefs.getBoolean("playerStretch", false)); internal set
    internal var goneFrames: List<KeptFrame>? = null
    /** Another game is in the reader, and it has a Super Game Boy border: asks whether to get it. */
    /** A game in the reader that isn't a camera, and what it has: a Super Game Boy border, a save (bytes). */
    class GameOffer(val title: String, val border: Boolean, val saveSize: Int, /** A Game Boy Advance cartridge: only nanoloop two can be read. */ val advance: Boolean = false, /** A flash cart: its SD card can be looked at. */ val card: Boolean = false)
    /** The window with what's on an SD card ([CardWindow]); the save opened from a flash cart; a song opened from a card, and one that can go back there. */
    internal var cardView by mutableStateOf<CardView?>(null)
    internal var cartHome by mutableStateOf<CardHome?>(null); internal var homeNewer by mutableStateOf(false)
    /** An LSDj song being made out of others ([startMix]): which window is up, what's in it, and how far listening to one ([mixNow]) is. */
    var mixAt by mutableStateOf<MixStep?>(null); internal set
    internal var mixNow by mutableStateOf("")
    var mix by mutableStateOf<SongMix?>(null); internal set
    var mixing by mutableStateOf<Float?>(null); internal set
    internal var mixJob: kotlinx.coroutines.Job? = null; internal var mixFresh: Pair<ByteArray, ByteArray>? = null
    internal var songHome: CardHome? = null; internal var songBack by mutableStateOf<Pair<LsdjSave.SongFile, CardHome>?>(null)
    /** Copies of LSDj on a card can be made, named and deleted. */
    var lsdjTool by mutableStateOf(prefs.getBoolean("lsdjTool", false)); internal set
    var gameOffer by mutableStateOf<GameOffer?>(null)
    /** The borders and frames kept from one or more games, and how many of them are new. */
    internal class Kept(val all: List<KeptFrame>, val new: List<KeptFrame>)
    /** Everything that decides how a saved picture looks, for screens that redraw it when any of it changes. */
    val lookKey: List<Any?> get() = listOf(playerStretch, palette, scale, frame, myFrames.firstOrNull { it.id == myFrame }, lcd, frameInk, aroundInk, pickedBorder, palettes, turns, shape)

    var lcd by mutableStateOf(LcdSpec.decode(prefs.getString("lcd", null))); internal set
    /** FlashGBX's own photo frame (res/pc_frame.png, GPL-3.0). */
    val flashgbxFrame: Bitmap? = runCatching { app.assets.open("flashgbx_frame.png").use { BitmapFactory.decodeStream(it) } }.getOrNull()

    /** Palettes the user saved, by name ("My palette 1", …), kept one per line as name<TAB>colors. */
    var savedPalettes by mutableStateOf(loadSaved()); internal set
    /** Everything Super Game Boy (border picker, Super intro and colors) stays out of sight until there's a border. */
    val superOpen: Boolean get() = IntroStyle.SGB in unlocked
    /** The Player intro and theme: once there's a Game Boy Player border. */
    val playerOpen: Boolean get() = IntroStyle.GBP in unlocked
    val gameInks: List<List<Int>> get() = borders.firstOrNull { it.id == around }?.palettes.orEmpty()
    /** The colours of the picked border's game, there while the border is. */
    val gamePalettes: List<Palette> get() = pickedBorder.game
    internal val KeptFrame?.game get() = this?.palettes.orEmpty().let { l -> l.mapIndexed { i, c -> Palette(if (l.size == 1) "Game" else "Game ${i + 1}", c) } }
    internal val String.isGame get() = this == "Game" || startsWith("Game ") && removePrefix("Game ").toIntOrNull() != null
    /** The order they're shown in: the picked border's own game first, it's there because of what was just picked. */
    val paletteOrder: List<Int> get() { val game = gamePalettes.map { it.name }; return palettes.let { l -> l.indices.sortedBy { l[it].name !in game } } }
    val palettes: List<Palette> get() = Palettes.builtIn + savedPalettes + gamePalettes + customPalette
    val palette: Palette get() = paletteWith(pickedBorder)
    /** What effects draw their things in ([FxColors]). Photos themselves stay in [palette]. */
    fun fxShades(thing: FxThing = FxThing.POST): List<androidx.compose.ui.graphics.Color> = FxColors.of(if (gbMode) theme else IntroStyle.DMG, palette, FxLook.night, thing)

    var autoRead by mutableStateOf(prefs.getBoolean("autoRead", true)); internal set
    /** QuickDump instead of a plain read when a reader is plugged in (opt-in). */
    var autoDump by mutableStateOf(prefs.getBoolean("autoDump", false)); internal set
    internal var everChecked = false

    /** Whether a camera cartridge is in the reader: null until it's known (or no reader). */
    var cartIn by mutableStateOf<Boolean?>(null); internal set
    /** The title of the cartridge that's in when it isn't a camera (LSDj, a game), so the card can say what it found. */
    var cartGame by mutableStateOf<String?>(null); internal set
    /** Counts the reader being plugged in, for the plug-in effect. */
    var plugCount by mutableIntStateOf(0); internal set
    /** Counts it being pulled out: the plug-in effect's ending ([PlugLight]). */
    var unplugCount by mutableIntStateOf(0); internal set
    internal val plugFx = FxPick(prefs, "plugLook", PlugLook.entries) { lookFx.plug }
    val plugLook: PlugLook get() = plugFx.now
    // ----- LSDj songs (SongsPage.kt) -----
    /** The LSDj save shown on the Songs page: from the cartridge, or an opened backup ([songsUri]). */
    var lsdj by mutableStateOf<LsdjSave?>(null); internal set
    var songsUri by mutableStateOf<Uri?>(null); internal set
    internal var lsdjNext: Boolean? = null
    /** The Songs page is hidden until the owner opens their LSDj game file (owner's wish), and stays from then on. */
    var songsUnlocked by mutableStateOf(prefs.getBoolean("songsUnlocked", false) || lsdjRomFile.exists()); internal set
    /** Settings → Songs: off hides the page; nothing is lost. */
    var songsOn by mutableStateOf(prefs.getBoolean("songsOn", true)); internal set
    init { MenuPages.songs = songsUnlocked && songsOn }
    // ----- kept songs: song files in the app's own files, played, shared or put back from there -----
    class KeptSong(val file: java.io.File, val song: Tune) {
        /** What Play goes through, and what each is known by while it plays: one, or all a file has. */
        val queue: List<Pair<String, Tune>> by lazy { val all = song.all; all.mapIndexed { i, t -> (if (all.size > 1) "kept:${file.name}#${(t as? GbsSong)?.let { it.number - 1 } ?: i}" else "kept:${file.name}") to t } }
        /** The one to begin with. */
        val first get() = queue.firstOrNull { it.second.name == song.name } ?: queue[0]
        /** [queue] from [first] on and round to the one before it: a game's file can begin with its last songs, and that's not all there is. */
        val round get() = queue.indexOf(first).let { queue.drop(it) + queue.take(it) }
        fun playing(key: String?) = key != null && (key == "kept:${file.name}" || key.startsWith("kept:${file.name}#"))
    }
    var keptSongs by mutableStateOf<List<KeptSong>>(emptyList()); internal set
    /** The playlists ([SongList]). Up here: the kept songs are read while the rest is still being made. */
    var songLists by mutableStateOf<List<SongList>>(emptyList()); internal set
    internal val listsLock = kotlinx.coroutines.sync.Mutex()
    internal val keptDir get() = java.io.File(ctx.filesDir, "songs").apply { mkdirs() }
    // At the start, not only on Songs: an animation's song is one of them.
    init { loadKept() }
    /** What there is to pick for an animation's video: the kept ones, those in the save that's open, then Mario Paint's own. */
    val videoSongs: List<Tune> by androidx.compose.runtime.derivedStateOf {
        (keptSongs.flatMap { it.song.all } + lsdj?.let { s -> s.songs.mapNotNull { o -> runCatching { s.file(o.slot) }.getOrNull() } }.orEmpty() + paintSound?.songs.orEmpty()).distinctBy { it.key } }

    // ----- LSDj itself (the owner's own ROM in MiniGb): the editor, 1:1 because it is the real thing -----
    var lsdjMachine by mutableStateOf<LsdjMachine?>(null); internal set
    /** The song it was opened on alone (kept in Handheld Studio afterwards), or null for the open save (written back to it). */
    var machineSong by mutableStateOf<LsdjSave.SongFile?>(null); internal set
    internal var machineStart: ByteArray? = null

    internal var machineRom: ByteArray? = null
    // The LSDj screen's look: the theme picks where it starts, a pick of your own stays.
    internal var lsdjLcdPick by mutableStateOf(prefs.getString("lsdjLcd", null)?.let(LcdSpec::decode))
    val lsdjLcd: LcdSpec get() = lsdjLcdPick ?: LcdSpec().let { l -> if (!gbMode) l else when (theme) {
        IntroStyle.DMG -> l.copy(enabled = true); IntroStyle.CTR -> l
        // It played on a TV.
        IntroStyle.GBP -> l.copy(enabled = true, crt = true)
        else -> ConsoleScreens.forTheme(theme, l) ?: l } }
    /** -1 = the theme's: on Super and Player the border picked on the Frames page, or the first of theirs. */
    /** The row of [LsdjShortcut]s over the buttons. */
    var lsdjShortcuts by mutableStateOf(prefs.getBoolean("lsdjShortcuts", false)); internal set
    /** LSDj's picture as big as the screen, not in whole steps. */
    var lsdjWhole by mutableStateOf(prefs.getBoolean("lsdjWhole", false)); private set
    /** How LSDj's song was before, since it was opened. */
    internal val lsdjPast = LsdjPast()
    /** Which key of a controller or keyboard is which button. 0.7.1 could only swap A and B (`lsdjSwap`). */
    var padMap by mutableStateOf(prefs.getString("padMap", null)?.let(PadMap::of) ?: if (prefs.getBoolean("lsdjSwap", false)) PadMap().with(android.view.KeyEvent.KEYCODE_BUTTON_B, Pad.A) else PadMap()); private set
    fun pickPadMap(m: PadMap) { padMap = m; prefs.edit().putString("padMap", m.text()).apply() }
    /** Recording LSDj keeps each channel by itself too. */
    var lsdjApart by mutableStateOf(prefs.getBoolean("lsdjApart", false)); private set
    fun toggleLsdjApart() { lsdjApart = !lsdjApart; prefs.edit().putBoolean("lsdjApart", lsdjApart).apply() }
    /** The channels' waves under LSDj's picture ([ScopeRow]). */
    var lsdjScope by mutableStateOf(prefs.getBoolean("lsdjScope", false)); private set
    fun toggleLsdjScope() { lsdjScope = !lsdjScope; prefs.edit().putBoolean("lsdjScope", lsdjScope).apply() }
    fun toggleLsdjWhole() { lsdjWhole = !lsdjWhole; prefs.edit().putBoolean("lsdjWhole", lsdjWhole).apply() }
    internal var lsdjBorderPick by mutableStateOf(prefs.getLong("lsdjBorder", -1L))
    val lsdjBorder: KeptFrame? get() = if (lsdjBorderPick >= 0) borders.firstOrNull { it.id == lsdjBorderPick }
        else if (gbMode && (theme == IntroStyle.SGB || theme == IntroStyle.GBP)) (theme == IntroStyle.GBP).let { tv -> pickedBorder?.takeIf { it.player == tv } ?: borders.firstOrNull { it.player == tv } ?: pickedBorder ?: borders.firstOrNull() } else null
    /** LSDj as on a Game Boy Color: from the consoles that had colour. */
    internal var lsdjColorPick by mutableStateOf(if (prefs.contains("lsdjColor")) prefs.getBoolean("lsdjColor", false) else null)
    val lsdjColor: Boolean get() = lsdjColorPick ?: (gbMode && theme in listOf(IntroStyle.GBC, IntroStyle.GBA, IntroStyle.GBP, IntroStyle.CTR))
    /** Work in LSDj while Handheld Studio is in the background: Android may close the app there, and it would be gone. */
    internal val parked get() = java.io.File(ctx.filesDir, "lsdj-open.sav")
    init { viewModelScope.launch {
        val b = withContext(Dispatchers.IO) { parked.takeIf { it.exists() }?.readBytes() } ?: return@launch
        try { withContext(Dispatchers.IO) { Storage.saveDownload(ctx, b, "LSDj-${Storage.stamp()}.sav", "LSDj"); parked.delete() }; message = "LSDj was closed. Your work is in Download/Handheld Studio/LSDj." }
        catch (e: Exception) { message = why(e) }
    } }

    // ----- LSDj saves on an SD card (EZ-Flash Junior, EverDrive): found by themselves once the card's folder is allowed -----
    /** LSDj saves found on the allowed folder: where (folder/name) and the file. */
    /**
     * What LSDj leaves on a flash cart's card: a whole save (128 KB, `.sav` or EverDrive's `.srm`), a save of only the
     * song being worked on (32 KB: carts or copies of LSDj with less save memory), or a song file (`.lsdsng`, `.lsdprj`).
     */
    enum class CardKind { SAVE, WORKING, SONG }
    data class CardFile(val path: String, val uri: Uri, val kind: CardKind, /** What it was made with. */ val program: String = LsdjSave.PROGRAM)
    var cardSaves by mutableStateOf<List<CardFile>>(emptyList()); internal set
    /** The SD card: one for everything (3D photos, games, LSDj), picked on the Cartridge page or the Songs page. */
    val cardTree: Uri? get() = stereoTree

    /** 3D photos: a 3DS's SD card (or any folder) picked once, searched for `.MPO` files; the 3D page shows them. */
    // Songs had its own card until 0.3.26 ("lsdjTree"): that one is the card now if none was picked here.
    var stereoTree by mutableStateOf((phone.getString("stereoTree", null) ?: phone.getString("lsdjTree", null))?.let(Uri::parse)); internal set
    /**
     * The SD card works like the cartridge: opened on the Cartridge page ([sdOpen]), its photos ([cardStereo]) are
     * kept into 3D photos, Handheld Studio's own ([ownStereo]: the library), and put back onto a card from there.
     */
    var cardStereo by mutableStateOf<List<StereoFile>>(emptyList()); internal set
    /** Game files on the card (a flash cart's, or an emulator's): offered for their frames and borders, read only when asked. */
    var cardGames by mutableStateOf<List<Uri>>(emptyList()); internal set
    var ownStereoFiles by mutableStateOf<List<StereoFile>>(emptyList()); internal set
    val stereoFiles: List<StereoFile> get() = ownStereoFiles + cardStereo
    /** The 3D photos tab as shown: the bin's only with Show deleted photos, as in the Library. */
    val stereoShown: List<CameraSave.Photo> get() = stereoPhotos.filter { !it.deleted || showDeletedOn }
    /** The SD card is open on the Cartridge page. */
    var sdOpen by mutableStateOf(false)
    /** Each 3D photo's fingerprint ([Stereo.fingerprint]) by where it is: copies are found though the 3DS rewrote them. */
    internal var stereoPrints by mutableStateOf<Map<String, Long>>(emptyMap())
    internal val printOf = java.util.concurrent.ConcurrentHashMap<String, Long>()
    var stereoOpen by mutableStateOf<StereoFile?>(null)
    internal var stereoFound by mutableStateOf(prefs.getBoolean("stereoOpen", false))
    /** Settings → 3D: off hides 3D photos and the 3D camera; nothing is lost. */
    var stereoOn by mutableStateOf(prefs.getBoolean("stereoOn", true)); internal set
    init { MenuPages.stereo = stereoFound && stereoOn }
    /**
     * A card reader or SD card put in or taken out (MainActivity watches the phone's storage, as it does USB): the card
     * picked before opens by itself and its photos come in with the load-in, as a cartridge is read when plugged in
     * (**Read when plugged in**). Taken out, the open card is looked at again, so it shows as out.
     */
    internal var cardWatch: kotlinx.coroutines.Job? = null
    // ----- A 3D photo just taken: looked at first (owner), like the other cameras' -----
    internal val freshDir get() = java.io.File(ctx.cacheDir, "shot3d")
    /** The one just taken, open and not kept yet. */
    var stereoFresh by mutableStateOf<StereoFile?>(null); internal set
    // ----- The frames between a taken 3D photo's eyes, kept beside it in Handheld Studio (the .MPO stays one a 3DS knows) -----
    internal val betweenDir get() = java.io.File(ctx.filesDir, "stereo-between").apply { mkdirs() }
    /** The wiggle goes through the frames in between, when there are any. */
    var smoothWiggle by mutableStateOf(prefs.getBoolean("smoothWiggle", false)); internal set
    /** A 3D video's still point is followed as it moves ([stereoTrack]); off = one depth all through. */
    var stereoFollow by mutableStateOf(prefs.getBoolean("stereoFollow", true)); internal set
    /** The last video's depth, with what it was measured for. */
    internal var trackKept: Pair<Any, StereoVideo.Track>? = null
    // ----- 3D photos as photos: the Library's grid, tiles, bin, Undo and viewer take them as they are -----
    /** Own 3D photos in the bin: where each is (uri) → when it went in; gone for good after [binHours], as in the Library. */
    var stereoBin by mutableStateOf<Map<String, Long>>(emptyMap()); internal set
    internal val stereoBinFile get() = java.io.File(stereoDir, ".bin.txt")
    /** The 3D photos tab: Handheld Studio's own, numbered by their place (the bin included, as the Library's). */
    val stereoPhotos: List<CameraSave.Photo> get() = ownStereoFiles.mapIndexed { i, f -> stereoPhoto(f, CameraSave.STEREO_BASE + i) }
    /** The SD card's photos, on the Cartridge page. */
    val cardPhotos: List<CameraSave.Photo> get() {
        // The card's bin among them (marked deleted, with "Show deleted photos" on), in the card's own order.
        val binned = if (showDeletedOn && binHours != 0) cardBin.filter { b -> cardStereo.none { it.name.equals(b.f.name, true) } } else emptyList()
        val at = binned.associate { it.f.uri.toString() to it.at }
        // Newest first, as the card is read; the list as it is when nothing's binned.
        return (if (binned.isEmpty()) cardStereo else (cardStereo + binned.map { it.f }).sortedByDescending { it.date })
            .distinctBy { it.uri }.mapIndexed { i, f -> stereoPhoto(f, CameraSave.CARD3D_BASE + i, at[f.uri.toString()]) }
    }
    // ----- The SD card's bin: a deleted card photo's files (the 3DS's flat .JPG beside it too) are kept in Handheld Studio for the
    // bin's time (Settings → Library bin, the same for everything), shown marked deleted with Recover, as the cartridge's
    // and the Library's are (owner); Recover writes them back onto the card. With the bin on Instant only Undo, right after. -----
    class CardBinned(val dir: java.io.File, val f: StereoFile, val at: Long)
    internal val cardBinDir get() = java.io.File(ctx.filesDir, "card-bin").apply { mkdirs() }
    var cardBin by mutableStateOf(readCardBin()); internal set
    init { runCatching { purgeCardBin() } }
    /** The card's binned photos (the last delete's, for Undo). */
    internal var cardUndo: List<java.io.File>? = null

    /** Turns the 3D photos' moving tiles on or off (on by default: the owner found the depth reads better that way). */
    var stereoWiggle by mutableStateOf(prefs.getBoolean("stereoWiggle", true)); internal set
    /** 3D video tiles play a few moments of the video (on by default). */
    var stereoPlay by mutableStateOf(prefs.getBoolean("stereoPlay", true)); internal set
    /** Cross-eyed exports can get a dot over each half, to line the eyes up on (off by default, owner: optional). */
    var crossDots by mutableStateOf(prefs.getBoolean("crossDots", false)); internal set
    /** The 3D viewer shows its still point as a small cross (on by default; it draws the eye, so it can be turned off). */
    var stereoPoint by mutableStateOf(prefs.getBoolean("stereoPoint", false)); internal set
    /** How long each eye shows when they take turns (viewer, tiles, GIFs): the speed slider. */
    val wiggleMs get() = Wiggle.ms
    init { Wiggle.ms = prefs.getInt("wiggleMs", 140) }
    /** The coloured glasses exports are made for (Red / cyan unless another pair was picked). */
    var glasses by mutableStateOf(Stereo.Glasses.entries.getOrElse(prefs.getInt("glasses", 0)) { Stereo.Glasses.RED_CYAN }); internal set
    /** The 3D viewer's **Export as** pick, kept (null = Wiggle GIF). */
    var stereoExportAs by mutableStateOf(prefs.getString("stereoExportAs", null)?.let { n -> Stereo.Layout.entries.firstOrNull { it.name == n } }); internal set
    // ----- Each 3D photo's depth (the point that stays still), kept in Handheld Studio: by name and size, so a kept copy has it too -----
    internal val depthFile get() = java.io.File(ctx.filesDir, "stereo-depth.txt")
    internal var depths by mutableStateOf(StereoBin.read(depthFile))
    /** The depth saved before the last change, per photo, for Undo (null inside = there was none). */
    internal var depthBefore by mutableStateOf<Map<String, Long?>>(emptyMap())
    /** A stored depth: x and y (×10000) below this, the video's picture above it. */
    internal val DEPTH_FRAME = 10_000_000_000L
    /** How many of the card's photos are read, newest first (0 = all): a full card can hold thousands. */
    var cardLimit by mutableStateOf(prefs.getInt("cardLimit", 100)); internal set
    // ----- 3D photos kept in Handheld Studio -----
    /** Photos opened one by one, copied here: where they came from may only be ours to read this once. */
    internal val stereoDir get() = java.io.File(ctx.filesDir, "stereo").apply { mkdirs() }
    /** A made file waiting for the share sheet (the screen opens it, then clears it). */
    var shareFile by mutableStateOf<Pair<Uri, String>?>(null)
    /**
     * A 3D photo's file, held once read (a few at a time; a 3DS photo is 1–2 MB): like a cartridge read, an open photo
     * keeps working when the SD card comes out. Null when it can't be read.
     */
    internal val stereoHeld = object : android.util.LruCache<String, ByteArray>(32 * 1024 * 1024) { override fun sizeOf(key: String, value: ByteArray) = value.size }
    // ----- The SD card read like the cartridge: once, every photo, with the same busy line and progress bar; kept here,
    // so its photos can still be looked at, kept, saved and shared once it's out -----
    internal val cardDir get() = java.io.File(ctx.cacheDir, "card").apply { mkdirs() }
    /** The card's photos are shown from the last read: the card isn't there now. */
    var cardOut by mutableStateOf(false); internal set
    /** Reads the photos not read yet; they come onto the grid one by one as they're in, each with the cartridge's landing pop. */
    /**
     * The card's photos coming in (keys: their uri), with when; drawn by the shelf through [LiveThumb] with the load-in effect, as a
     * cartridge read's and an opened backup's are (owner: one system). Cleared once they've all landed.
     */
    val cardLanding = androidx.compose.runtime.mutableStateMapOf<String, Long>()
    /** One card read at a time: the auto-open, a tap on SD card and a second "card in" from the phone can all start one
     *  (two at once each added the card's photos: the same photo twice crashed the grid, owner's phone 0.4.10). */
    internal val cardReading = kotlinx.coroutines.sync.Mutex()
    // ----- playing songs -----
    /** The row playing ("slot:3", "working", "card:<uri>"), or null. */
    var playingSong by mutableStateOf<String?>(null); internal set
    /** Set when Play needs the user's LSDj game file: the Songs page opens the picker. */
    var lsdjRomWanted by mutableStateOf(false)
    internal var playJob: kotlinx.coroutines.Job? = null
    internal var pendingPlay: (() -> Unit)? = null
    /** The pictures of its instruments, out of the same file; ours until then. */
    internal val paintInstruments: List<androidx.compose.ui.graphics.ImageBitmap> by androidx.compose.runtime.derivedStateOf { SongIcons.of(paintSheets) }
    /** Mario Paint's instruments and the songs in it, once its game file was opened: kept in the app's files only. */
    var paintSound by mutableStateOf<PaintSound?>(null); internal set
    /** Our instruments also when the game's are there (Settings → Songs), for songs that don't say themselves. */
    var ownBand by mutableStateOf(prefs.getBoolean("ownBand", false)); internal set
    /** Picked in the player: for every song it plays, also those that say themselves; not in the editor. */
    internal var bandNow by mutableStateOf<Boolean?>(null)
    internal fun heardBand(s: PaintSong?): Band = paintSound.takeIf { !(bandNow ?: onOurs(s)) } ?: OwnSounds
    fun hearOn(own: Boolean) { bandNow = own; ownBand = own; prefs.edit().putBoolean("ownBand", own).apply(); sfx(Sfx.CLICK) }
    /** How songs sound ([SongSound]), heard at once. */
    var songSound by mutableStateOf(SongSound.of(prefs.getString("songSound", null))); private set
    fun sound(s: SongSound) { songSound = s; prefs.edit().putString("songSound", s.text()).apply(); sfx(Sfx.CLICK) }
    fun pickBand(own: Boolean) { bandNow = null; if (own == ownBand) return; stopSong(); ownBand = own; prefs.edit().putBoolean("ownBand", own).apply(); hearNote(0, 8) }
    /** Whether [s] plays on ours; only on the game's once its file was opened. */
    internal fun onOurs(s: PaintSong?) = paintSound == null || (s?.ours ?: ownBand)
    internal fun band(s: PaintSong?): Band = paintSound.takeIf { !onOurs(s) } ?: OwnSounds
    internal val paintSoundFile get() = java.io.File(ctx.filesDir, PaintSound.FILE)
    init { viewModelScope.launch { paintSound = withContext(Dispatchers.IO) { paintSoundFile.takeIf { it.exists() }?.readBytes()?.let(PaintSound::kept) } } }
    /** The user's own LSDj, kept in the app's files only (never shipped). */
    internal val lsdjRomFile get() = java.io.File(ctx.filesDir, "lsdj.gb")
    /** LSDj game files found on the SD card. */
    var cardRoms by mutableStateOf<List<Uri>>(emptyList()); internal set
    /** The card has LSDj on it: its game file or its saves and songs. */
    val cardHasLsdj: Boolean get() = cardRoms.isNotEmpty() || cardSaves.isNotEmpty()
    /** Game Boy Camera saves on the card with photos in them: what each is called, newest first when a Pocket named them. */
    var cardCams by mutableStateOf<List<Pair<String, Uri>>>(emptyList()); internal set
    /** Mario Paint on the card: its game files, and saves with something in them. */
    var cardPaint by mutableStateOf<CardPaint?>(null); internal set
    class CardPaint(val games: List<Uri>, val saves: List<Uri>)
    /** The Mario Paint save opened or written last, and the saves there are to save into. */
    internal var paintOpened by mutableStateOf<Uri?>(null)
    internal val paintSaves get() = (listOfNotNull(paintOpened) + cardPaint?.saves.orEmpty()).distinct()

    /** The game file read last and the card's files it was picked from, so each Play doesn't read them all again. */
    // The sample kits in it ([openKits]): all of them while the window is open, the one opened, which songs play each, what's going on and came of it, and what to go back to.
    var kits by mutableStateOf<List<LsdjKits.Kit>?>(null); internal set
    var kitOpen by mutableStateOf<Int?>(null)
    var kitSongs by mutableStateOf<Map<Int, List<String>>>(emptyMap()); internal set
    var kitsBusy by mutableStateOf<String?>(null); internal set
    var kitsSay by mutableStateOf<String?>(null)
    var kitsBefore by mutableStateOf<List<Pair<ByteArray, String>>>(emptyList()); internal set
    var kitsChanged by mutableStateOf(prefs.getString("lsdjKits", "") != ""); internal set
    internal var kitsAfter = false; internal var kitsJob: kotlinx.coroutines.Job? = null; internal var sampleTrack: android.media.AudioTrack? = null
    /** A sample being recorded with the phone's microphone ([recordSample]). */
    var micOn by mutableStateOf(false); internal set
    internal var micJob: kotlinx.coroutines.Job? = null
    internal var romHeld: Pair<List<Uri>, ByteArray>? = null

    /** The kept LSDj's title ("LSDj-v9.4.2"), or null when there's none. */
    var lsdjRomName by mutableStateOf<String?>(null); internal set
    init { viewModelScope.launch(Dispatchers.IO) { lsdjRomFile.takeIf { it.exists() }?.readBytes()?.takeIf(LsdjPlayer::isLsdjRom)?.let { lsdjRomName = romTitle(it) } } }
    // What plays next: the page's list in order (saved songs, then the working one).
    internal var playQueue by mutableStateOf<List<Pair<String, Tune>>>(emptyList())
    /** What plays, or played last. */
    var playingTune by mutableStateOf<Tune?>(null); internal set
    var playingName by mutableStateOf(""); internal set
    /** Seconds of the song played so far. */
    var playedSecs by mutableStateOf(0.0); internal set
    /** On hold: it's still the one that plays. */
    var songPaused by mutableStateOf(false); internal set
    // How the list goes ([PlayOrder]): mixed up, over again, and only what belongs together.
    var songShuffle by mutableStateOf(prefs.getBoolean("songShuffle", false)); internal set
    var songRepeat by mutableStateOf(Repeat.entries.firstOrNull { it.name == prefs.getString("songRepeat", null) } ?: Repeat.OFF); internal set
    var songAlbum by mutableStateOf(prefs.getBoolean("songAlbum", false)); internal set
    var songLoops by androidx.compose.runtime.mutableIntStateOf(prefs.getInt("songLoops", 2)); internal set
    /** The playlist that plays ([SongList.name]). */
    var playingList by mutableStateOf<String?>(null); internal set
    // The sleep timer ([sleepAfter]): minutes to go, or only this song.
    var sleepLeft by androidx.compose.runtime.mutableIntStateOf(0); internal set
    var sleepSong by mutableStateOf(false); internal set
    @Volatile internal var sleepGain = 1f; internal var sleepJob: kotlinx.coroutines.Job? = null
    /** The channels drawn while they play ([ScopeRow]). */
    val songScope = SongScope()
    /** Channels turned off in the player, for the song [mutedSong] only. */
    val songMute = ChannelMute(); internal var mutedSong = ""
    var scopeOn by mutableStateOf(prefs.getBoolean("scopeOn", false)); private set
    fun turnScope() { scopeOn = !scopeOn; if (!scopeOn) songMute.set(0); prefs.edit().putBoolean("scopeOn", scopeOn).apply(); sfx(Sfx.CLICK) }
    internal var playFirst by mutableStateOf(""); internal var playSeed by mutableStateOf(0L)
    val canSkip get() = playingSong?.let { playOrder.around(it).size > 1 } == true

    @Volatile internal var songTrack: android.media.AudioTrack? = null
    /** One song at a time: the next one waits until the one before has put everything away. */
    internal val onePlays = kotlinx.coroutines.sync.Mutex()

    /** How far making an audio file is (0..1), or null when none is being made. */
    var audioProgress by mutableStateOf<Float?>(null); internal set
    internal var audioJob: kotlinx.coroutines.Job? = null

    // ----- recording what plays -----
    /** Recording what's heard (songs, skips, hum) while it plays. */
    var recording by mutableStateOf(false); internal set
    var recordedSecs by mutableStateOf(0.0); internal set
    /** Whether anything makes sound to record: a song of the Songs page, or LSDj itself, open and played by hand. */
    /** The take being played back ([playTake]) and where it is, in seconds. */
    var takePlaying by mutableStateOf(false); internal set
    var takeAt by mutableStateOf(0.0); internal set
    internal var takeJob: kotlinx.coroutines.Job? = null; @Volatile internal var takeSeek = -1
    val soundGoing get() = playingSong != null || lsdjMachine != null || songEdit != null
    /** The Mario Paint song being made or changed ([SongEditor]). */
    var songEdit by mutableStateOf<SongEdit?>(null); internal set
    internal var noteJob: kotlinx.coroutines.Job? = null
    /** The song as it was when the app went to the background: Android may close it there. It's among the kept ones then. */
    internal val parkedSong get() = java.io.File(ctx.filesDir, "song-open.${PaintSong.ENDING}")
    init { viewModelScope.launch {
        val s = withContext(Dispatchers.IO) { parkedSong.takeIf { it.exists() }?.readBytes()?.let(PaintSong::read) } ?: return@launch
        try { putSongs(listOf(s)); withContext(Dispatchers.IO) { parkedSong.delete() }; message = "Kept ${s.name}." } catch (e: Exception) { message = why(e) }
    } }
    internal val takeFile get() = java.io.File(ctx.noBackupFilesDir, "take.pcm")
    @Volatile internal var taking: SongAudio.Take? = null
    /** A finished recording waiting to be shared or saved; one the app was closed on is offered again. */
    var take by mutableStateOf(takeFile.takeIf { it.length() > 4 * 44100 }?.let { SongAudio.Take(it, going = false) }); internal set

    /** The Game Boy's own hum under songs played (off by default), heard at once. */
    var songHum by mutableStateOf(prefs.getBoolean("songHum", false)); internal set
    // ----- settings -----
    fun selectPalette(i: Int) {
        if (palettes[i].name.isGame && !paletteName.isGame) { paletteBefore = paletteName; prefs.edit().putString("paletteBefore", paletteName).apply() }
        paletteName = palettes[i].name; prefs.edit().putString("paletteName", paletteName).apply()
    }
    /** Picked on a page: the new colours run down the screen. */
    fun washPalette(i: Int) {
        if (palettes[i].name == palette.name) { selectPalette(i); return }
        pageTurn?.swap(); pageSwap?.swap()
        if (extrasOn) pageTurn = PageTurn(PageLook.WIPE, forward = true, down = true) { selectPalette(i) } else selectPalette(i)
    }
    /** In and out of the settings' own pages. */
    fun openSettings(name: String?) {
        // The Player has no page turn to hear: leaving a Settings page sounds like closing it.
        if (name == null && settingsPage != null && playerLook) sfx(Sfx.CLOSE)
        if (name != settingsPage) turnPage(forward = name != null, menu = false) { settingsPage = name } }
    fun setCustomColor(slot: Int, rgb: Int) {
        // Editing starts from the colours on screen, so changing one colour of a built-in palette keeps the other three.
        val base = if (palette.name == customPalette.name) customPalette.colors else palette.colors
        customPalette = customPalette.copy(colors = base.toMutableList().also { it[slot] = rgb })
        prefs.edit().putString("custom", customPalette.colors.joinToString(",")).apply()
        selectPalette(palettes.size - 1)
    }
    fun updateScale(s: Int) { scale = s.coerceIn(1, 10); prefs.edit().putInt("scale", scale).apply() }
    /** The shape saved and shared pictures come in ([ExportShape]); prints and the viewer stay as the picture is. */
    var shape by mutableStateOf(ExportShape.entries.getOrElse(prefs.getInt("shape", 0)) { ExportShape.AS_IS }); private set
    fun pickShape(s: ExportShape) { shape = s; prefs.edit().putInt("shape", s.ordinal).apply() }
    fun updateFrame(f: FrameMode) { if (f == FrameMode.CUSTOM && around != 0L && tall(myPick)) pickAround(0L); frame = f; prefs.edit().putString("frame", f.name).apply() }
    /**
     * GB mode: the Game Boy colours, the chiptune sounds and the start-up intro, all in one switch. Off, Handheld Studio
     * looks like a plain app and opens with just the system splash. (It used to be two switches: either one on
     * turns it on.)
     */
    var gbMode by mutableStateOf(prefs.getBoolean("gbMode", prefs.getBoolean("gbTheme", false) || prefs.getBoolean("sounds", false))); private set
    val gbTheme get() = gbMode
    /** GB mode is being switched with the block transition (ModeSwitchOverlay calls [toggleGbMode] halfway). */
    var modeSwitching by mutableStateOf(false)
    fun switchGbMode() { if (!modeSwitching) modeSwitching = true }
    /** The switch wave's ticks and landing: heard whenever GB sounds are on, going in or out of GB mode. */
    fun switchTick(level: Float) { if (gbSounds) fx.charge(0.15f + 0.8f * level) }
    fun switchLanded() {
        if (gbSounds) fx.play(Sfx.LAND); if (haptics) buzz.play(Sfx.LAND)
    }
    /** Sounds in GB mode (on by default); off keeps the look and the intro but mutes taps, loading and the chimes. */
    var gbSounds by mutableStateOf(prefs.getBoolean("gbSounds", true)); private set
    fun toggleGbSounds() { gbSounds = !gbSounds; prefs.edit().putBoolean("gbSounds", gbSounds).apply(); if (sounds) fx.play(Sfx.SAVED) }
    val sounds get() = gbMode && gbSounds && audible()
    /** Play GB sounds even with the phone on silent or vibrate (off: they follow the phone). */
    var soundsInSilent by mutableStateOf(prefs.getBoolean("soundsInSilent", false)); private set
    fun toggleSoundsInSilent() { soundsInSilent = !soundsInSilent; prefs.edit().putBoolean("soundsInSilent", soundsInSilent).apply() }
    private val audio by lazy { ctx.getSystemService(android.media.AudioManager::class.java) }
    private val power by lazy { ctx.getSystemService(android.os.PowerManager::class.java) }
    private val keyguard by lazy { ctx.getSystemService(android.app.KeyguardManager::class.java) }
    /** Never with the screen off or locked; on silent or vibrate only if [soundsInSilent]. */
    private fun audible(): Boolean {
        if (power?.isInteractive == false || keyguard?.isKeyguardLocked == true) return false
        return soundsInSilent || audio?.ringerMode == android.media.AudioManager.RINGER_MODE_NORMAL
    }
    /** GB mode's screen grid over the whole app (on by default). */
    var gbGrid by mutableStateOf(prefs.getBoolean("gbGrid", true)); private set
    /** The Player look's CRT (its own setting: the Game Boy looks' grid stays as it is). */
    var tvScreen by mutableStateOf(TvScreen.entries.getOrNull(prefs.getInt("tvScreen", TvScreen.PHOSPHOR.ordinal)) ?: TvScreen.PHOSPHOR); private set
    fun pickTvScreen(s: TvScreen) { tvScreen = s; prefs.edit().putInt("tvScreen", s.ordinal).apply(); sfx(Sfx.CLICK) }
    /** The app's language ([Language]); the phone's unless another is picked. */
    var language by mutableStateOf(Language.entries.firstOrNull { it.code == prefs.getString("language", "") } ?: Language.PHONE); private set
    fun pickLanguage(l: Language) { language = l; prefs.edit().putString("language", l.code).apply(); Words.load(ctx, l.code); sfx(Sfx.CLICK) }
    fun toggleGbGrid() { gbGrid = !gbGrid; prefs.edit().putBoolean("gbGrid", gbGrid).apply(); sfx(Sfx.CLICK) }
    internal val fx = SoundFx().also { it.gbChannels = prefs.getBoolean("gbChannels", false) }
    /** One sound per Game Boy channel, a new one cutting off the last (see [SoundFx.gbChannels]). */
    var gbChannels by mutableStateOf(prefs.getBoolean("gbChannels", false)); private set
    fun toggleGbChannels() { gbChannels = !gbChannels; fx.gbChannels = gbChannels; prefs.edit().putBoolean("gbChannels", gbChannels).apply() }
    /** Switches the look (the home-screen icon follows once things are quiet). */
    fun toggleGbMode() { gbMode = !gbMode; prefs.edit().putBoolean("gbMode", gbMode).apply() }
    /** Which Settings page is open (by name), kept here so switching GB mode doesn't send you back to the list. */
    var settingsPage by mutableStateOf<String?>(null)
    /** The menu button and the menu on the right (default) or the left, the same in both looks. */
    var menuRight by mutableStateOf(prefs.getBoolean("menuRight", true)); private set
    fun toggleMenuSide() { menuRight = !menuRight; prefs.edit().putBoolean("menuRight", menuRight).apply(); sfx(Sfx.CLICK) }
    /** Pixel looks: everything but titles in the phone's own letters, lower case and all (easier to read than capitals). */
    var plainLetters by mutableStateOf(prefs.getBoolean("plainLetters", false)); private set
    fun togglePlainLetters() { plainLetters = !plainLetters; prefs.edit().putBoolean("plainLetters", plainLetters).apply(); sfx(Sfx.CLICK) }
    /** Whether the Retro mode intro plays (the theme's console's); plain mode has its own splash, [plainIntro]. */
    var introWanted by mutableStateOf(prefs.getBoolean("introOn", prefs.getString("intro", null) != IntroStyle.OFF.name)); private set
    fun toggleIntro() { introWanted = !introWanted; prefs.edit().putBoolean("introOn", introWanted).apply(); sfx(Sfx.CLICK) }
    /** The intro that plays: the theme's console, or Off. */
    val introStyle get() = if (introWanted) theme else IntroStyle.OFF
    var introText by mutableStateOf(prefs.getString("introText", null) ?: "Handheld"); private set
    /** When the showing intro started (uptime ms), or null: set at a cold start, or when played from Settings. */
    var introStartedAt by mutableStateOf<Long?>(null)
    /** The menu over the page is open, or on its way: the clock and battery are on it then. */
    var menuOpen by mutableStateOf(false)
    /** Intro in the picked palette's colours instead of the console's own. */
    var introPalette by mutableStateOf(prefs.getBoolean("introPalette", false)); private set
    fun toggleIntroPalette() { introPalette = !introPalette; prefs.edit().putBoolean("introPalette", introPalette).apply() }
    fun playIntro() { introStartedAt = android.os.SystemClock.uptimeMillis() }
    /** Plays instead of the picked intro, once (a new one unlocked). */
    var introOnce by mutableStateOf<IntroStyle?>(null)
    /**
     * The consoles unlocked by what was loaded: reading a camera (Game Boy), a Color or Advance game's file, a Super
     * Game Boy border, a Player disc. Each brings its intro and theme; nothing unlocked = no Retro mode switch yet.
     */
    var unlocked by mutableStateOf(loadUnlocked()); private set
    private fun loadUnlocked(): Set<IntroStyle> {
        prefs.getStringSet("unlocked", null)?.let { s -> return s.mapNotNull { n -> IntroStyle.entries.firstOrNull { it.name == n } }.toSet() }
        // From before unlocking: what GB mode had, and the borders already kept.
        val had = (if (gbMode) setOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA) else emptySet()) +
            (if (kept.any { it.around && !it.player && !it.own }) setOf(IntroStyle.SGB) else emptySet()) +
            (if (kept.any { it.player && !it.own }) setOf(IntroStyle.GBP) else emptySet())
        prefs.edit().putStringSet("unlocked", had.map { it.name }.toSet()).apply()
        return had
    }
    /** Whether Settings shows the Retro mode switch. */
    val retroShown get() = gbMode || unlocked.isNotEmpty()
    /**
     * The console the app looks like: its colours on the bar, menu and picked bar (Retro mode) or as the accents (plain),
     * and its intro. Game Boy = the palette.
     */
    var theme by mutableStateOf(IntroStyle.entries.firstOrNull { it.name == prefs.getString("theme", null) }
        ?: (if (prefs.getBoolean("superColors", false)) IntroStyle.entries.firstOrNull { it != IntroStyle.OFF && it.name == prefs.getString("intro", null) } else null)
        ?: IntroStyle.DMG); private set
    /** The 3DS theme light or dark: as the phone, or picked. */
    var ctrDark by mutableStateOf(CtrDark.entries.firstOrNull { it.name == prefs.getString("ctrDark", null) } ?: CtrDark.AUTO); private set
    fun pickCtrDark(d: CtrDark) { ctrDark = d; prefs.edit().putString("ctrDark", d.name).apply(); sfx(Sfx.CLICK) }
    // ----- menu music (Player theme) -----
    /** The Player theme's menu music (off by default). */
    var menuMusic by mutableStateOf(prefs.getBoolean("menuMusic", true)); private set
    fun toggleMenuMusic() { menuMusic = !menuMusic; prefs.edit().putBoolean("menuMusic", menuMusic).apply(); sfx(Sfx.CLICK) }
    /** When LSDj last did something (a song playing, recording, making audio, the Songs page opened). */
    @Volatile private var lsdjAt = 0L
    fun lsdjTouched() { lsdjAt = android.os.SystemClock.uptimeMillis() }
    /** The page on screen (for the 3DS music's mix). */
    var shownPage by mutableStateOf(Page.ALBUM)
    /** The pages come through to get to it, for Back; kept here so a new look's screen has them too. */
    var pageTrail: List<Page> = emptyList()
    /** The 3D camera: counting down (1) or sliding (2), else 0 (for the 3DS music). */
    var stereoShot by mutableIntStateOf(0)
    /** When the app began building itself up after the 3DS intro ([LocalBuild]), and the ms since (-1 = not building). */
    var buildAt by mutableStateOf<Long?>(null)
    var buildT by androidx.compose.runtime.mutableLongStateOf(-1L)
    /** The dock's tiles: the menu and a tile a page. */
    private val buildTiles get() = 1 + MenuPages.shown.size
    /** Makes the build-up's sound while the intro still plays. */
    fun readyBuild() { val n = buildTiles; if (sounds) viewModelScope.launch(Dispatchers.Default) { fx.readyBuild(n) } }
    /** Nothing of the app yet, only its empty page: while the intro goes. */
    fun holdBuild() { buildPageOnly = false; buildT = 0L; buildAt = null }
    /** A page change: the page's parts bounce in, the dock stays as it is. */
    var buildPageOnly by mutableStateOf(false); private set
    /** A page of the 3DS look on its way out: what comes after it, and how far it is (MainActivity runs it). */
    var pageLeaving by mutableStateOf<(() -> Unit)?>(null); internal set
    val pageOut = androidx.compose.runtime.mutableFloatStateOf(0f)
    /** It's gone: the next page, its parts bouncing in as in the build-up (without its sounds or the dock). */
    fun pageLeft() { val next = pageLeaving ?: return; pageLeaving = null; buildPageOnly = true; next(); pageOut.floatValue = 0f
        buildT = BuildTimes.PAGE.toLong(); buildAt = android.os.SystemClock.uptimeMillis() - BuildTimes.PAGE.toLong() }
    /** The app builds itself up from now, drawn and heard on one clock. */
    fun startBuild() { buildPageOnly = false; val at = android.os.SystemClock.uptimeMillis(); buildT = 0L; buildAt = at; val n = buildTiles
        if (sounds) viewModelScope.launch(Dispatchers.Default) { fx.playBuild(n) { android.os.SystemClock.uptimeMillis() - at } }
        if (haptics) buzz.build(n) }
    /** How many finished pictures are shown full size ([ShowingPicture]): the 3DS music then plays every part. */
    var showingPicture by mutableIntStateOf(0)
    /** The print view is open: one step further than a picture shown, the whole band. */
    var showingPrint by mutableIntStateOf(0)
    /** What the 3DS music plays now: a tune and the parts in it (see [CtrMusic]). */
    private fun ctrMix(): Pair<CtrMusic.Tune, Set<CtrMusic.Part>> {
        // A finished picture shown, or a colour picture coming together: the whole band, so it feels done.
        val tune = if (shownPage == Page.CAMERA) CtrMusic.Tune.CAMERA else CtrMusic.Tune.HOME
        // Gallery → a picture opened → its print view: each step brings more of the band (owner), so the print view
        // has the drums on top of what the open picture plays.
        if ((showingPrint > 0 || combining != null) && stereoShot == 0) return tune to CtrMusic.Part.entries.toSet()
        if (showingPicture > 0 && stereoShot == 0) return tune to (CtrMusic.Part.entries.toSet() - CtrMusic.Part.DRUMS)
        // Long jobs get the busy tune; a shot being stored on the Camera page doesn't (it would jump to a full sound).
        if (busy != null || (saving != null && shownPage != Page.CAMERA)) return CtrMusic.Tune.BUSY to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.LEAD, CtrMusic.Part.BEAT)
        val drums = if (stereoShot == 2) setOf(CtrMusic.Part.BEAT, CtrMusic.Part.DRUMS) else emptySet()
        if (shownPage == Page.CAMERA) {
            // Shooting R, G and B: just the drums the whole way, the finished picture brings the rest (owner). The 3D
            // countdown bass and melody, its slide the drums.
            val built = when {
                stereoShot > 0 -> setOf(CtrMusic.Part.BASS, CtrMusic.Part.LEAD)
                liveColorMode -> setOf(CtrMusic.Part.DRUMS)
                else -> emptySet()
            } + (if (liveRunning || phoneOn || camera3d) setOf(CtrMusic.Part.BEAT) else emptySet())  // the camera running: the beat starts
            return CtrMusic.Tune.CAMERA to (setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP) + built + drums)
        }
        // Settings has a quiet tune of its own, as on the console (owner).
        if (shownPage == Page.SETTINGS) return CtrMusic.Tune.CALM to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP, CtrMusic.Part.LEAD)
        return CtrMusic.Tune.HOME to (when (shownPage) {
            Page.FRAMES -> setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.ARP)
            Page.STEREO -> setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.ARP)
            Page.LIBRARY, Page.PAINT -> setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.LEAD, CtrMusic.Part.ARP)
            else -> setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.LEAD)
        } + drums)
    }
    private val musicTheme get() = theme == IntroStyle.GBP || theme == IntroStyle.CTR
    /** The theme has music of its own, and it's on. */
    val themeMusic get() = menuMusic && musicTheme
    internal val musicWanted get() = musicNow() != Music.NONE
    /** What plays under the app: a theme's own music, or while drawing one of Mario Paint's tunes ([PAINT] and up). */
    internal object Music { const val NONE = -1; const val PLAYER = 0; const val CTR = 1; const val PAINT = 2 }
    internal fun musicNow(): Int = if (!sounds || !CartService.onScreen || lsdjMachine != null || android.os.SystemClock.uptimeMillis() - lsdjAt <= MUSIC_BACK_MS) Music.NONE
        else if (drawing != null && paintTune == 0) Music.NONE
        else if (drawing != null && paintTune <= PaintTunes.COUNT && paintMusic != null) Music.PAINT + paintTune - 1
        else if (!themeMusic) Music.NONE else if (theme == IntroStyle.CTR) Music.CTR else Music.PLAYER
    /** Mario Paint's own music for drawing ([PaintTunes]), once its game file was opened; which tune plays, 0 = none at all, [THEME_TUNE] = the theme's own. */
    var paintMusic by mutableStateOf<ByteArray?>(null); internal set
    var paintTune by mutableIntStateOf(prefs.getInt("paintTune", 1).coerceIn(0, THEME_TUNE)); private set
    fun pickPaintTune(n: Int) { paintTune = n; prefs.edit().putInt("paintTune", n).apply(); sfx(Sfx.CLICK) }
    internal val paintMusicFile get() = java.io.File(ctx.filesDir, PaintTunes.FILE)
    init { viewModelScope.launch { paintMusic = withContext(Dispatchers.IO) { paintMusicFile.takeIf { it.exists() }?.readBytes()?.let(PaintTunes::kept) } } }
    init {
        // One loop: renders the music the first time it's wanted, fades out quickly when it isn't, back in slowly.
        viewModelScope.launch(Dispatchers.Default) {
            var pcm: ShortArray? = null; var track: android.media.AudioTrack? = null; var pos = 0; var gain = 0.0
            val ctr = ctrMusic; val mixed = ShortArray(MenuMusic.RATE / 10 * 2); var plays = Music.NONE
            var chip: SnesSound? = null; var sampler: Resampler? = null; val raw = ShortArray(PaintSound.RATE / 10 * 2)
            val chunk = MenuMusic.RATE / 10 * 2; val buf = ShortArray(chunk)
            try {
                while (isActive) {
                    // Making a song is quiet too: its notes are heard one by one.
                    if (playingSong != null || songEdit != null || takePlaying || recording || micOn || kitOpen != null || audioProgress != null) lsdjTouched()
                    val want = musicNow()
                    if (gain <= 0.0) { if (want == Music.NONE) ctr.reset(); if (want != plays) { chip = null; sampler = null }; plays = want }
                    if (plays == Music.NONE) { if (track?.playState == android.media.AudioTrack.PLAYSTATE_PLAYING) track.pause(); kotlinx.coroutines.delay(250); continue }
                    // One goes out before the next comes in. The 3DS theme's is mixed as it goes, Mario Paint's played by its own program.
                    val wantNow = want == plays; val paint = plays >= Music.PAINT; val whole = plays == Music.PLAYER; val n = plays - Music.PAINT
                    val ram = if (paint) paintMusic else null
                    val p = if (paint) { val c = chip ?: PaintTunes.play(ram ?: ByteArray(0x10000), n).also { chip = it }; c.fill(raw); (sampler ?: Resampler(640).also { sampler = it }).next(raw) }
                        else if (!whole) mixed.also { ctrMix().let { (t, parts) -> ctr.fill(it, t, parts) } } else pcm ?: MenuMusic.render().also { pcm = it }
                    val t = track ?: pcmTrack(MenuMusic.RATE, stereo = true, bytes = chunk * 2 * 3, game = true).also { track = it }
                    if (t.playState != android.media.AudioTrack.PLAYSTATE_PLAYING) t.play()
                    // Out at once, or it lies over the start of a song; in over 8 s; quiet under the app (0.7 at most).
                    val step = if (paint) if (wantNow) 0.1 / 0.4 else -0.1 / 0.4 else if (wantNow) 0.1 / (if (!whole) 3 else 8) else -0.1 / 0.4
                    val loud = if (paint) PaintTunes.LOUD[n] else 1.0
                    for (i in 0 until chunk / 2) {
                        gain = (gain + step / (chunk / 2)).coerceIn(0.0, 1.0)
                        val g = 0.7 * gain * gain * loud
                        val at = if (!whole) 2 * i else pos
                        for (k in 0..1) buf[2 * i + k] = (p[at + k] * g).toInt().coerceIn(-32768, 32767).toShort()
                        if (whole) pos = (pos + 2) % p.size
                    }
                    t.write(buf, 0, chunk)
                }
            } finally { track?.release() }
        }
    }

    fun pickTheme(t: IntroStyle) { theme = t; fx.era = t; prefs.edit().putString("theme", t.name).apply(); sfx(Sfx.CLICK) }
    // The sounds are in the theme's console's voice (SoundFx.era), however the theme changed.
    init { viewModelScope.launch { androidx.compose.runtime.snapshotFlow { theme }.collect { fx.era = it } } }
    /** The Settings row pointed out after an unlock ("retro", "theme"), or null. */
    var spotlight by mutableStateOf<String?>(null)
    private val unlocking = kotlinx.coroutines.sync.Mutex()
    /**
     * [g] unlocked: the very first turns Retro mode on. Each one plays its intro, becomes the theme (and so the intro), and
     * Settings opens on Look with the row pointed out, so it's clear where to change it back. One at a time.
     */
    fun unlock(g: IntroStyle) = viewModelScope.launch(Dispatchers.Main) {
        if (g in unlocked || g == IntroStyle.OFF) return@launch
        val first = unlocked.isEmpty()
        unlocked = unlocked + g; prefs.edit().putStringSet("unlocked", unlocked.map { it.name }.toSet()).apply()
        unlocking.withLock {
            while (busy != null || live != null || cartBusy || saving != null || modeSwitching) kotlinx.coroutines.delay(100)
            if (first && !gbMode) { switchGbMode(); kotlinx.coroutines.delay(100); while (modeSwitching) kotlinx.coroutines.delay(50) }
            theme = g; prefs.edit().putString("theme", g.name).apply()
            if (gbMode) {
                introOnce = g; playIntro(); kotlinx.coroutines.delay(50)
                while (introStartedAt != null) kotlinx.coroutines.delay(100)
                introOnce = null
            }
            // Home → Settings → Look, each turn seen.
            wantPage = Page.SETTINGS
            suspend fun settle() { for (n in 0 until 30) { kotlinx.coroutines.delay(50); if (wantPage == null && pageTurn == null && pageSwap == null) break } }
            settle(); kotlinx.coroutines.delay(250)
            if (settingsPage != "LOOK") { openSettings("LOOK"); settle() }
            kotlinx.coroutines.delay(300)
            spotlight = if (first) "retro" else "theme"
            if (theme == IntroStyle.CTR && menuMusic) ctrMusic.cue(CtrMusic.Cue.FANFARE)
            message = if (first) "Retro mode is on. Switch it off here." else "New: ${g.label} intro and theme."
            kotlinx.coroutines.delay(3200); spotlight = null
        }
    }
    /** The short plain splash when GB mode is off (on by default). */
    var plainIntro by mutableStateOf(prefs.getBoolean("plainIntro", true)); private set
    fun togglePlainIntro() { plainIntro = !plainIntro; prefs.edit().putBoolean("plainIntro", plainIntro).apply() }
    /** Whether an intro plays at a cold start. */
    val introOn get() = if (gbMode) introStyle != IntroStyle.OFF else plainIntro
    /** How high up it plays: the middle of the phone, or up where a Game Boy's screen is. */
    var introPlace by mutableStateOf(IntroPlace.entries.getOrNull(prefs.getInt("introPlace", 0)) ?: IntroPlace.MIDDLE); private set
    fun pickIntroPlace(p: IntroPlace) { introPlace = p; prefs.edit().putInt("introPlace", p.ordinal).apply(); playIntro() }
    var introSub by mutableStateOf(prefs.getString("introSub", null) ?: "oddgadgets"); private set
    fun updateIntroSub(t: String) { introSub = t.take(24); prefs.edit().putString("introSub", introSub).apply() }
    fun updateIntroText(t: String) { introText = t.take(16); prefs.edit().putString("introText", introText).apply() }
    var haptics by mutableStateOf(prefs.getBoolean("haptics", false)); private set
    internal val buzz by lazy { Haptics(ctx) }
    /** The effects of the look on screen ([LookFx]): what plays where nothing else is picked. */
    internal val lookFx: LookFx get() = LookFx.of(introOnce ?: theme)
    internal val loadFx = FxPick(prefs, "loadEffect", LoadEffect.entries, { it.fits(playerLook, ctrLook, turnsLook) }) { lookFx.load }
    /** The playful effects are part of GB mode; outside it photos simply fade in. */
    val loadEffect: LoadEffect get() = if (!gbMode) LoadEffect.SMOOTH else loadFx.now
    /** Changes with every read, so "Random per read" picks a new effect each time and "per photo" a new mix. */
    var readSeed by mutableStateOf(System.nanoTime()); internal set
    /** The effect photo [index] plays in with. */
    fun effectFor(index: Int): LoadEffect {
        val all = LoadEffect.playableFor(playerLook, ctrLook, turnsLook)
        val e = playing
        return when (e) {
            LoadEffect.RANDOM_READ -> all[java.util.Random(readSeed).nextInt(all.size)]
            LoadEffect.RANDOM_PHOTO -> (all - LoadEffect.PARCEL).let { it[java.util.Random(readSeed * 31 + index * 7919L).nextInt(it.size)] }
            else -> e
        }
    }
    /** The effect of what's loading now: a backup being opened can have its own ([backupEffect]). */
    internal var loadingBackup: LoadEffect? = null
    /** Where an opened backup's photos come out of (the button that opened it, in root pixels); null = the port. */
    var openFrom: androidx.compose.ui.geometry.Offset? = null
    /** Where they come out of now: the button while a backup plays in. */
    val loadFrom get() = openFrom?.takeIf { loadingBackup != null }
    private val playing get() = loadingBackup ?: loadEffect
    /** This read comes in a package. */
    val parcelRead get() = gbMode && playing != LoadEffect.RANDOM_PHOTO && effectFor(0) == LoadEffect.PARCEL
    /** The last photos finish their entrance before the album takes over. */
    internal suspend fun settleIn() {
        kotlinx.coroutines.delay(if (parcelRead) 200 else loadFxWait + 150)
        if (parcelRead) kotlinx.coroutines.withTimeoutOrNull(9000) { while (Parcel.busy) kotlinx.coroutines.delay(50) }
    }
    /** How long the album waits for the photos' entrances before it takes over (the longest effect that can play). */
    internal val loadFxWait get() = if (!gbMode) LOAD_FX_MS else if (playing.random) FlyIn.MS else loadFxMs(playing)

    /** Opening a backup (GB mode): -1 the same effect as reads, -2 none (all at once), else a [LoadEffect] ordinal. */
    var backupEffect by mutableIntStateOf(prefs.getInt("backupEffect", -1)); private set
    /** [backupEffect] in this look: one that doesn't fit it is "Same". */
    val backupEffectNow: Int get() = backupEffect.takeIf { n -> n < 0 || LoadEffect.entries.getOrNull(n)?.fits(playerLook, ctrLook, turnsLook) == true } ?: -1
    fun pickBackupEffect(n: Int) { backupEffect = n; prefs.edit().putInt("backupEffect", n).apply(); sfx(Sfx.POP) }
    fun pickLoadEffect(e: LoadEffect?) { loadFx.set(e); sfx(Sfx.POP) }
    /** Every effect with a pick of its own, and all of them back to the look's ([LookFx]). */
    private val fxPicks get() = listOf(loadFx, plugFx, sendFx, bundleFx, combineFx, saveFx, deleteFx, eraseFx, reviveFx, pageFx, hitFx)
    val fxPicked: Boolean get() = fxPicks.any { it.custom }
    /** Counts them being put back, so the lists in Settings open at their start again. */
    var fxCleared by mutableIntStateOf(0); private set
    fun clearFxPicks() { fxPicks.forEach { it.set(null) }; fxCleared++; sfx(Sfx.POP) }
    /** Everything at its quickest in one tap: no effect plays, so messages come at once (for many jobs in a row). */
    fun allFxOff() {
        fxPicks.forEach { it.off() }; moveTruck = false; extraFx = false
        prefs.edit().putBoolean("moveTruck", false).putBoolean("extraFx", false).apply(); fxCleared++; sfx(Sfx.CLICK)
    }

    /** While reading: the album filling up as photos come off the cart (by album index). */
    class LiveRead(val count: Int) {
        val photos = androidx.compose.runtime.mutableStateMapOf<Int, CameraSave.Photo>()
        /** When each came in: a tile that only comes on screen later is as far along as if it had been there all the time. */
        val at = HashMap<Int, Long>()
        fun add(p: CameraSave.Photo) { at[p.index] = android.os.SystemClock.uptimeMillis(); photos[p.index] = p }
    }
    var live by mutableStateOf<LiveRead?>(null)
    /** Reading, but its album isn't in yet: how many photos there are isn't known. */
    var finding by mutableStateOf(false)

    private var lastLoadSound = 0L
    /** A read nobody tapped for (plugged in, app opened): photos come in silently, one chime when it's all done. */
    internal var quietLoad = false
    /** Sounds of the load-in effects. Ticks and thunks are spaced out so several photos at once don't turn to noise. */
    fun loadSound(s: Sfx?, level: Float = 0f) {
        if (quietLoad) return
        val now = android.os.SystemClock.uptimeMillis()
        if (s != Sfx.POP) { if (now - lastLoadSound < 40) return; lastLoadSound = now }
        if (s == null) { if (sounds) fx.charge(0.15f + 0.7f * level); if (haptics) buzz.charge(0.1f + 0.3f * level) } else sfx(s)
    }

    var fastReads by mutableStateOf(prefs.getBoolean("fastReads", true).also { GbxCart.fastReads = it }); private set
    fun toggleFastReads() { fastReads = !fastReads; GbxCart.fastReads = fastReads; GbxCart.fastReadsFailed = false; prefs.edit().putBoolean("fastReads", fastReads).apply() }
    fun toggleHaptics() { haptics = !haptics; prefs.edit().putBoolean("haptics", haptics).apply(); if (haptics) buzz.play(Sfx.SAVED) }
    /** Plays the sound and the matching buzz, each if switched on. */
    private var lastSfx: Sfx? = null; private var lastSfxAt = 0L
    /** One sound per window: OPEN / CLOSE asked twice within a moment (a Cancel and its window closing) play once. */
    fun sfx(s: Sfx) {
        val now = android.os.SystemClock.uptimeMillis()
        if ((s == Sfx.OPEN || s == Sfx.CLOSE) && s == lastSfx && now - lastSfxAt < 90) return
        lastSfx = s; lastSfxAt = now
        heard?.invoke(s)
        if (sounds) fx.play(s); if (haptics) buzz.play(s)
        // The 3DS music answers on the beat: photos coming in climb a scale, things done get a fill, unlocks a fanfare.
        if (theme == IntroStyle.CTR && menuMusic) when (s) {
            Sfx.POP -> ctrMusic.cue(CtrMusic.Cue.NOTE)
            Sfx.SAVED, Sfx.PRINT -> ctrMusic.cue(CtrMusic.Cue.FILL)
            Sfx.HEAVENLY -> ctrMusic.cue(CtrMusic.Cue.FANFARE)
            Sfx.DELETED, Sfx.EXPLODE -> ctrMusic.cue(CtrMusic.Cue.DROP)
            Sfx.SHUTTER -> ctrMusic.cue(CtrMusic.Cue.SNAP)
            else -> {}
        }
    }
    /** A mosaic or a fade, heard step by step as it's drawn, in the theme's own voice. */
    fun turnSound(turn: PageTurn) { if (sounds) fx.turn(turn.look == PageLook.MOSAIC, turn.steps, turn.look.ms.toInt()); if (haptics) buzz.swell(turn.look.ms.toLong()) }
    init { UiSfx.play = { sfx(it) }; UiSfx.tick = { sendTick(it) } }
    /** Every sound asked for, sounds on or not (tools/Frames.kt listens). */
    @androidx.annotation.VisibleForTesting var heard: ((Sfx) -> Unit)? = null
    // ----- sending photos between the cartridge and the library -----

    internal val bundleFx = FxPick(prefs, "bundleLook", BundleLook.entries) { lookFx.bundle }
    val bundleLook: BundleLook get() = bundleFx.now
    /** A photo grows out of its tile when it's opened, and goes back into it (GB mode). */
    var growPhotos by mutableStateOf(prefs.getBoolean("growPhotos", true)); internal set
    /** Move all to the library goes by truck ([TruckOverlay]); off, like any other send. */
    var moveTruck by mutableStateOf(prefs.getBoolean("moveTruck", true)); internal set
    /** LSDj plugged in with Read when plugged in on: its songs are kept in Handheld Studio by themselves. */
    var keepSongsIn by mutableStateOf(prefs.getBoolean("keepSongsIn", false)); private set
    fun toggleKeepSongsIn() { keepSongsIn = !keepSongsIn; prefs.edit().putBoolean("keepSongsIn", keepSongsIn).apply(); sfx(Sfx.CLICK) }
    /** The truck plays (in the Player look it's built out of glass blocks). */
    val truckOn: Boolean get() = moveTruck
    /** What the truck does with the Library sign as it drives off. */
    var truckSign by mutableStateOf(TruckSign.entries.getOrNull(prefs.getInt("truckSign", 0)) ?: TruckSign.BUMP); internal set
    internal val sendFx = FxPick(prefs, "sendLook", SendLook.entries, { it in SendLook.shownIn(playerLook) }) { lookFx.send }
    val sendLookNow: SendLook get() = sendFx.now
    internal val combineFx = FxPick(prefs, "combineLook", CombineLook.entries, { it in CombineLook.shownIn(playerLook, ctrLook) }) { lookFx.combine }
    val combineLookNow: CombineLook get() = combineFx.now
    var combining by mutableStateOf<Combining?>(null)
    /** The Library page (its photos or Mario Paint) is showing: new pictures land on their own spot there instead of on the menu. */
    var onLibraryPage = false; internal set
    /** Saves ([save] sets [library]); a combine still showing its result then lands it on the new entry's spot. */
    internal suspend fun landing(c: Combining?, done: String = "It's in the library.", save: suspend () -> Unit) {
        val had = library.mapTo(HashSet()) { it.id }
        try {
            save()
            val new = library.firstOrNull { it.id !in had }?.id
            if (c != null && new != null) { c.landOn = new; kotlinx.coroutines.withTimeoutOrNull(1500) { c.landed.await() }; arrivals.remove(new) }
            sfx(Sfx.SAVED); message = done
        } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
        finally { if (c != null && combining === c) combining = null }
    }
    /** Saving to the phone plays a folder taking it in (GB mode, Look & sound → Saving). */
    internal val saveFx = run {
        // It was an on/off switch once ("saveLook"): off stays off.
        if (!prefs.getBoolean("saveLook", true)) prefs.edit().apply { if (!prefs.contains("saveStyle")) putInt("saveStyle", SaveStyle.OFF.ordinal) }.remove("saveLook").apply()
        FxPick(prefs, "saveStyle", SaveStyle.entries, { it in SaveStyle.shownIn(playerLook) }) { lookFx.save }
    }
    val saveStyleNow: SaveStyle get() = saveFx.now
    val saveLook: Boolean get() = saveStyleNow != SaveStyle.OFF
    var saving by mutableStateOf<Saving?>(null)
    /** Settings → Effects → Printing ([PrintOverlay]). */
    var printLook by mutableStateOf(prefs.getBoolean("printLook", true)); internal set
    var printing by mutableStateOf<Printing?>(null); internal set
    /** Settings → Effects → Switching pages ([PageTurnOverlay]). */
    internal val pageFx = run {
        // Until 0.4.36 every theme change stored its own page turn here; that was never a pick.
        if (!prefs.getBoolean("pagePicks", false)) prefs.edit().putBoolean("pagePicks", true).apply {
            if (theme == IntroStyle.GBP || theme == IntroStyle.CTR || prefs.getInt("pageLook", -1) == LookFx.of(theme).page.ordinal) remove("pageLook") }.apply()
        FxPick(prefs, "pageLook", PageLook.entries) { lookFx.page }
    }
    val pageLook: PageLook get() = pageFx.now
    var pageTurn by mutableStateOf<PageTurn?>(null)
    /** Picked in the menu: the menu itself slides the pages (GbNav). */
    var pageSwap by mutableStateOf<PageTurn?>(null)
    // The home-screen icon follows the look (plain, or Retro mode's theme). The one place it's switched: once things are
    // quiet (switching it makes the system busy for a moment), after the mode wave, an intro, an unlock or a page turn.
    init {
        viewModelScope.launch {
            androidx.compose.runtime.snapshotFlow { gbMode to theme }.drop(1).collectLatest { (retro, t) ->
                do kotlinx.coroutines.delay(800) while (modeSwitching || introStartedAt != null || unlocking.isLocked || pageTurn != null || pageSwap != null)
                // Some launchers end the app's task when the icon switches: it then opens where it was, without its intro.
                prefs.edit().putString("iconPage", shownPage.name + "|" + (settingsPage ?: "") + "|" + System.currentTimeMillis()).commit()
                kotlinx.coroutines.withContext(Dispatchers.IO) { LauncherIcon.apply(ctx, retro, t) }
            }
        }
    }
    /** The page the app was on when the icon switched, if it's being opened again right after ([iconPage]); read once. */
    internal fun cameBack(): Boolean {
        val k = prefs.getString("iconPage", null) ?: return false; prefs.edit().remove("iconPage").apply()
        val (page, sub, at) = k.split("|").takeIf { it.size == 3 } ?: return false
        if (System.currentTimeMillis() - (at.toLongOrNull() ?: 0) > 15_000) return false
        val p = Page.entries.firstOrNull { it.name == page } ?: return false
        wantPage = p; if (p == Page.SETTINGS && sub.isNotEmpty()) settingsPage = sub
        return true
    }
    /** Where the bar at the bottom starts (Super, 3DS), root pixels: a page turn stays above it. */
    var dockTop: Float? = null
    /** The menu closes at once, under the picture of the old page. */
    var menuShut = false
    /** The screen grid's cell in pixels, for what's drawn over the whole app. */
    var gridCell = 4
    /** Pictures just taken, flying to the menu ([ShotOverlay]; Settings → Effects → Taking a picture). */
    val shots = androidx.compose.runtime.mutableStateListOf<Shot>()
    var shotLook by mutableStateOf(prefs.getBoolean("shotLook", true)); internal set
    /** Where the viewfinder and the MENU button (its middle) are, in root coordinates; null while they aren't there. */
    var finder: androidx.compose.ui.geometry.Rect? = null
    var menuButton: androidx.compose.ui.geometry.Offset? = null
    /** Counts things landing on the dock (Super and Player), on [landPage]'s button or, for pictures, Library's. */
    var dockHit by androidx.compose.runtime.mutableIntStateOf(0); internal set
    var dockHitPage by mutableStateOf(Page.LIBRARY); internal set
    /** Counts pictures landing in the MENU button: each one knocks it. */
    var menuHit by androidx.compose.runtime.mutableIntStateOf(0); internal set
    /** What's being drawn on ([DrawDialog]), and where its picture is on the screen. */
    var drawing by mutableStateOf<Draw.Job?>(null)
    /** The picked frame was drawn or made here, so it can be changed. */
    val framePickedOwn: Boolean get() = frame == FrameMode.CUSTOM && myPick?.let { it.own && it.shades } == true
    var drawAt: androidx.compose.ui.geometry.Rect? = null
    /** The camera's own face parts, once read off a cartridge or ROM file ([CartStamps]). */
    internal var cameraStamps by mutableStateOf<List<Draw.Stamp>>(emptyList())
    /** The camera's symbols (hearts, stars, faces, arrows…), from the same cartridge or ROM. */
    internal var cameraSymbols by mutableStateOf<List<Draw.Stamp>>(emptyList())
    /** Its picture stamps ([CartPics]). */
    internal var cameraPics by mutableStateOf<List<Draw.Stamp>>(emptyList())
    /** Draw's stamps, by kind. */
    val stamps: List<Pair<String, List<Draw.Stamp>>> get() = listOf("Faces" to cameraStamps, "Pictures" to cameraPics, "Symbols" to cameraSymbols, "Photo!" to photoIcons, MarioPaint.NAME to paintStamps, "Yours" to myStamps, "Handheld Studio" to Draw.OWN).filter { it.second.isNotEmpty() }
    /** Stamps cut out of your own drawings, the newest first. */
    var myStamps by mutableStateOf<List<Draw.Stamp>>(emptyList()); private set
    private val myStampsFile get() = java.io.File(ctx.filesDir, MyStamps.FILE)
    fun keepStamps(l: List<Draw.Stamp>) { myStamps = l.take(MyStamps.MOST); val b = MyStamps.encode(myStamps); viewModelScope.launch(Dispatchers.IO) { synchronized(MyStamps) { myStampsFile.writeSafely(b) } } }
    /** Colours mixed for drawing, the last one first. */
    var mixed by mutableStateOf(prefs.getString("mixedColors", "").orEmpty().split(' ').mapNotNull { it.toLongOrNull(16)?.toInt() }); private set
    fun keepColor(c: Int) { mixed = (listOf(c) + mixed.filter { it != c }).take(8); prefs.edit().putString("mixedColors", mixed.joinToString(" ") { "%08X".format(it) }).apply() }
    init { viewModelScope.launch { withContext(Dispatchers.IO) { myStampsFile.takeIf { it.exists() }?.readBytes()?.let(MyStamps::decode) }?.let { myStamps = it } } }
    /** Photo!'s little icons, from its main font ([VwfFont.icons]). */
    private val photoIcons: List<Draw.Stamp> by androidx.compose.runtime.derivedStateOf { photoFonts.firstOrNull()?.let(VwfFont::icons).orEmpty() }
    /** Mario Paint's stamps and letters ([MarioPaint.sheets]), once its game file was opened. */
    internal var paintSheets by mutableStateOf<ByteArray?>(null)
    /** A picture on its way into a Mario Paint save. */
    var painting by mutableStateOf<Painting?>(null); internal set
    /** Whether the owner has Mario Paint: its game file or a save of it was opened once. */
    val hasPaint get() = paintSheets != null || paintSaveSeen
    internal var paintSaveSeen by mutableStateOf(prefs.getBoolean("paintSaveSeen", false))
    private val paintStamps: List<Draw.Stamp> by androidx.compose.runtime.derivedStateOf { paintSheets?.let(MarioPaint::stamps).orEmpty() }
    /** Mario Paint's colours and patterns for Draw's Fill. */
    val paintFills: List<Draw.Stamp> by androidx.compose.runtime.derivedStateOf { paintSheets?.let(MarioPaint::fills).orEmpty() }
    init { viewModelScope.launch { withContext(Dispatchers.IO) { paintSheets = CartFont.load(ctx, MarioPaint.FILE); cameraStamps = CartStamps.load(ctx); cameraPics = CartPics.load(ctx); cameraSymbols = CartSymbols.load(ctx) } } }
    /** Retro mode in the Player theme: not pixels but the console's own menus ([PlayerLook]). */
    val playerLook: Boolean get() = gbMode && (introOnce ?: theme) == IntroStyle.GBP
    /** The 3DS theme: light and rounded, with a dock. */
    val ctrLook: Boolean get() = gbMode && (introOnce ?: theme) == IntroStyle.CTR
    /** Its console could turn and scale a picture. */
    val turnsLook: Boolean get() = gbMode && (introOnce ?: theme).turns
    /** The camera's own lettering ([CartFont]), once read off a cartridge or ROM file; Retro mode uses it with [cameraFont] on. */
    var cameraFontData by mutableStateOf<ByteArray?>(null); internal set
    /** Which of the camera's fonts Retro mode writes in ("Camera", "Handwritten", "Italic"), or null for the theme's own. */
    var cameraFont by mutableStateOf(prefs.getString("cameraFontName", null) ?: "Camera".takeIf { prefs.getBoolean("cameraFont", false) }); internal set
    /** The GameCube's own font ([CubeFont]) for the Player look, once read out of an IPL.bin; null: the phone's. */
    var cubeFont by mutableStateOf(runCatching { CubeFont.ready(ctx) }.getOrNull()); internal set
    init { if (cubeFont == null) viewModelScope.launch { val f = withContext(Dispatchers.IO) { runCatching { CubeFont.make(ctx) }.getOrNull() }; if (f != null) cubeFont = f } }
    /** The camera's fonts read so far, by name. */
    val gameFonts: List<Pair<String, ConsoleFonts.GameFont>> get() = (listOfNotNull(cameraFontData?.let { "Camera" to it }) + CartFont.MORE.mapNotNull { (n, _) -> cameraMoreFonts[n]?.let { n to it } }).map { (n, d) -> n to CartFont.font(d) } +
        listOfNotNull(paintSheets?.let { MarioPaint.NAME to MarioPaint.font(it) })
    /** The picked one's glyph data, if it's been read. */
    val gameFontPicked: ConsoleFonts.GameFont? get() = cameraFont?.let { n -> gameFonts.firstOrNull { it.first == n }?.second }
    init { viewModelScope.launch { cameraFontData = withContext(Dispatchers.IO) { CartFont.load(ctx) } } }
    /** Its other fonts ([CartFont.MORE]: handwritten, italic) by name, for Draw's Text. */
    var cameraMoreFonts by mutableStateOf<Map<String, ByteArray>>(emptyMap()); internal set
    init { viewModelScope.launch { cameraMoreFonts = withContext(Dispatchers.IO) { CartFont.MORE.indices.mapNotNull { k -> CartFont.load(ctx, CartFont.moreFile(k))?.let { CartFont.MORE[k].first to it } }.toMap() } } }
    /** Its small letters and its kanji ([CartFont.findSmall], [CartFont.findKanji]), for Draw's Text too. */
    internal var cameraSmall by mutableStateOf<ByteArray?>(null); internal var cameraKanji by mutableStateOf<ByteArray?>(null)
    init { viewModelScope.launch { val (a, b) = withContext(Dispatchers.IO) { CartFont.load(ctx, CartFont.SMALL_FILE) to CartFont.load(ctx, CartFont.KANJI_FILE) }; cameraSmall = a; cameraKanji = b } }
    /** Every font read so far besides Handheld Studio's, by name, in the order Draw shows them ([LetterFonts]). */
    val letterFonts: List<Pair<String, Map<Int, PxGlyph>>> by androidx.compose.runtime.derivedStateOf {
        (listOfNotNull(cameraFontData?.let { d -> CartFont.glyphs(d)?.let { "Camera" to it } }) +
            cameraMoreFonts.mapNotNull { (n, d) -> CartFont.glyphs(d)?.let { n to it } } +
            listOfNotNull(cameraSmall?.let(CartFont::smallGlyphs)?.let { "Small" to it },
                cameraKanji?.let { d -> CartFont.kanjiGlyphs(d, cameraFontData?.let(CartFont::glyphs))?.let { (if (CartFont.hasKana(d)) "Japanese" else "Kanji") to it } }) +
            photoFonts.mapIndexedNotNull { k, d -> VwfFont.glyphs(d)?.let { (if (k == 0) "Photo!" else "Photo! ${k + 1}") to it } } +
            listOfNotNull(paintSheets?.let(MarioPaint::letters)?.let { MarioPaint.NAME to it }))
    }
    /** Photo!'s own fonts ([VwfFont]), read along with its frames; Draw's Text offers them. */
    var photoFonts by mutableStateOf<List<ByteArray>>(emptyList()); internal set
    init { viewModelScope.launch { photoFonts = withContext(Dispatchers.IO) { generateSequence(0) { it + 1 }.map { CartFont.load(ctx, VwfFont.file(it)) }.takeWhile { it != null }.filterNotNull().toList() } } }
    // A console theme brings its own screen look for photos (ConsoleScreens.forTheme); it can be changed after.
    init { viewModelScope.launch { androidx.compose.runtime.snapshotFlow { theme }.drop(1).collect { t -> ConsoleScreens.forTheme(t, lcd)?.let { lcd = it; prefs.edit().putString("lcd", it.encode()).apply() } } } }
    /** Each camera edition's own pictures ([CartAlbum]) and Mario Paint's colouring book, by name; Library → Game pictures… keeps them ([albumOpen]). */
    var cameraAlbum by mutableStateOf<Map<String, List<ByteArray>>>(emptyMap()); internal set
    init { viewModelScope.launch { cameraAlbum = withContext(Dispatchers.IO) {
        ctx.filesDir.listFiles { f -> f.name.startsWith("album_") }.orEmpty().associate { f -> (prefs.getString("albumName:${f.name}", null) ?: "Camera").let { it to CartAlbum.load(f, it) } }.filterValues { it.isNotEmpty() } } } }
    var albumOpen by mutableStateOf(false)
    /** The empty pages in them, for Draw's Paper. */
    val pages: List<ByteArray> by androidx.compose.runtime.derivedStateOf { CartAlbum.pages(cameraAlbum.values.flatten().distinctBy { it.contentHashCode() }) }
    /** Where the picture being added is on the screen, while its window is open. */
    var convertAt: androidx.compose.ui.geometry.Rect? = null
    /** Where the colour shots' slots are on the viewfinder (root coordinates). */
    val slotSpots = HashMap<Int, androidx.compose.ui.geometry.Rect>()
    /** The smaller effects together (Settings → Effects → The rest): see MoreFx.kt. */
    var extraFx by mutableStateOf(prefs.getBoolean("extraFx", true)); internal set
    val extrasOn get() = gbMode && extraFx
    var extra by mutableStateOf<Extra?>(null); internal set
    internal var extrasShown = 0
    /** The cartridge's frames on their way out of the port ([FramesOutOverlay]). */
    var framesOut by mutableStateOf<FramesOut?>(null); internal set
    /** Their tiles, on the Frames page or in an open photo's row, by frame. */
    val frameSpots = HashMap<Long, androidx.compose.ui.layout.LayoutCoordinates>()
    /** A photo's window is over the page: they come out there. */
    var photoOpen by mutableStateOf(false)
    /** What that window shows and where, for what flies off it. */
    var shown: (() -> Shown?)? = null
    var keeping by mutableStateOf<Keeping?>(null); internal set
    /** They're about to come: their tiles stay empty. */
    var framesDue by mutableStateOf<Set<Long>>(emptySet()); internal set

    /**
     * An effect is playing that a message or Undo offer mustn't land on: they wait for this (CamApp). The one list of
     * them: a new effect goes here.
     */
    val fxPlaying: Boolean get() = sending != null || exploding.isNotEmpty() || saving != null || combining != null || framesOut != null ||
        framesDue.isNotEmpty() || printing != null || splitting != null || reviving.isNotEmpty() || wiping != null || extra != null ||
        keeping != null || shots.isNotEmpty() || arrivalPlaying.isNotEmpty() || pageTurn != null || pageSwap != null || live != null
    /** The Frames page is on screen. */
    var onFramesPage = false
    /** The photos to try a look on: the cartridge's, else the library's, else the made-up one. */
    val tryPhotos: List<CameraSave.Photo> get() = save?.let { s -> s.photos.filter { !it.deleted && !it.empty } + listOfNotNull(s.gameFace, s.lastSeen) }?.ifEmpty { null }
        ?: libraryPhotos.filter { !it.deleted && !it.paint }.take(60).ifEmpty { listOf(effectPhoto) }
    /** The one on the Frames page now. */
    val tryPhoto: CameraSave.Photo get() = tryPhotos.let { it[previewPhoto.mod(it.size)] }
    /** So many fly at most; the rest is just there. */
    internal val FRAMES_FLY get() = 24
    /** Settings → Photos & library → Find color sets: points out photos that look like the filter shots of one picture ([ColorSets]). */
    var findSets by mutableStateOf(prefs.getBoolean("findSets", true)); internal set
    /** The mode Merge… opens on when it isn't an edit (HDR for a found bracket). */
    var mergeStart by mutableStateOf<Merge.Mode?>(null)
    /**
     * Overwritten photos (Settings → Cartridge): photos the last read had (deleted ones too) whose pictures are gone
     * from this read of the same camera, because the Game Boy took new photos over them. Shown at the end of the
     * Cartridge page with a "!", for [lostReads] reads (-1: until Handheld Studio closes; 0: off), so they can still be kept
     * or put back. Only in memory.
     */
    var lostReads by mutableIntStateOf(prefs.getInt("lostReads", 1)); internal set
    internal var lostLeft by mutableStateOf<List<Pair<CameraSave.Photo, Int>>>(emptyList())
    /** Not the ones that are back on the cartridge (Put back, or recovered some other way). */
    val lost: List<CameraSave.Photo> get() = lostLeft.map { it.first }.filter { it.pixels.contentHashCode() !in cartHashes }
    // ----- previews in Settings: every effect plays on one of your own photos -----

    /** The photo last opened in the viewer, for the previews. */
    var lastViewed: CameraSave.Photo? = null
    /** What the previews play on: the photo opened last, else one from the cartridge or the library, else a made-up one. */
    val effectPhoto: CameraSave.Photo get() {
        val p = lastViewed?.takeIf { !it.empty }
            ?: save?.photos?.firstOrNull { !it.deleted && !it.empty }
            ?: libraryPhotos.firstOrNull { !it.deleted && it.width == GbPicture.W && it.height == GbPicture.H }
            ?: samplePhoto
        return CameraSave.Photo(CameraSave.PREVIEW, -1, p.width, p.height, p.pixels, deleted = false, empty = false, label = p.title, color = p.color)
    }
    /** Rings and a checker in the four shades, for when there are no photos yet. */
    private val samplePhoto by lazy {
        val w = GbPicture.W; val h = GbPicture.H
        CameraSave.Photo(CameraSave.PREVIEW, -1, w, h, ByteArray(w * h) { i ->
            val x = i % w - w / 2; val y = i / w - h / 2
            val r = kotlin.math.sqrt((x * x + y * y).toDouble()).toInt()
            (if (r < 44) (r / 11) % 4 else ((i % w / 16 + i / w / 16) % 2) * 3).toByte()
        }, deleted = false, empty = false, label = "Sample")
    }
    fun previewSend() = viewModelScope.launch { playSend(listOf(effectPhoto), move = false) }
    /** Only the landing: the menu opens and is hit (with sending off there's nothing else to show). */
    fun previewLanding() = viewModelScope.launch {
        if (sendLookNow != SendLook.OFF) { playSend(listOf(effectPhoto), move = false); return@launch }
        landPage = Page.LIBRARY; askPeek(); kotlinx.coroutines.delay(400); sfx(Sfx.LAND); landOnLibrary()
    }
    /** Into the cable and through, after a hop or two (or shoves). */
    fun previewCart() = viewModelScope.launch {
        val through = kotlinx.coroutines.CompletableDeferred<Boolean>()
        launch { kotlinx.coroutines.delay(3600); through.complete(true) }
        playSend(listOf(effectPhoto), move = false, toCart = true, result = through)
    }
    /** A photo growing out of [from] and going back. */
    fun previewGrow(from: androidx.compose.ui.geometry.Offset) = viewModelScope.launch { playExtra(Extra.Kind.GROW, listOf(effectPhoto), from) }
    private var previewed = 0
    /** Several at once: an envelope, a package and a mailer in turn. */
    fun previewBundle() = viewModelScope.launch { val p = effectPhoto; playSend(List(4) { p }, move = false, count = listOf(4, 14, 24)[previewed++ % 3]) }
    fun previewPrint() = viewModelScope.launch { playPrint(listOf(effectPhoto)) }
    fun previewSave() = viewModelScope.launch { playSave(SaveFx.Kind.PHOTO, listOf(effectPhoto)) }
    fun previewCombine() = viewModelScope.launch {
        val p = effectPhoto
        // Nudged apart a little, so the colours show.
        val px = (0 until 3).map { k -> ColorCombine.shift(p.pixels, p.width, p.height, (k - 1) * 4, 0) }
        val shots = px.mapIndexed { k, it -> CameraSave.Photo(CameraSave.PREVIEW - k, -1, p.width, p.height, it, false, false, label = p.title) }
        playCombine(shots, listOf(0, 1, 2), CameraSave.Photo(CameraSave.PREVIEW, -1, p.width, p.height, p.pixels, false, false, label = p.title,
            color = ColorCombine.Layers(p.width, p.height, px + null)), CombineMix.LIGHT)
            // Only its own: another preview may be playing by now.
            ?.let { if (combining === it) combining = null }
    }

    /** Photos picked for Merge… (double exposure, HDR, panorama, animation); the dialog shows while set. */
    var merging by mutableStateOf<List<CameraSave.Photo>?>(null)
    /** Counts pop-ups that did something with the picked photos: the pages let go of them then. */
    var pickDone by androidx.compose.runtime.mutableIntStateOf(0)
    /** Merge… reopened on a kept merge or animation (its library id): Keep replaces it. */
    var mergeEditing by mutableStateOf<Long?>(null)
    /** Opens Merge… on what a kept merge or animation is made of, to change it. */
    fun editMerge(p: CameraSave.Photo) {
        val item = libraryItem(p) ?: return
        val parts = item.parts ?: return
        sfx(Sfx.OPEN); mergeEditing = item.id
        merging = parts.mapIndexed { i, part -> CameraSave.Photo(80 + i, -1, part.width, part.height, part.pixels, deleted = false, empty = false, label = "Photo ${i + 1}", color = part.color) }
    }
    /** The merge being edited, as it's kept. */
    val mergeItem: Library.Item? get() = library.firstOrNull { it.id == mergeEditing }
    /** A name someone gave it (not just the kind of merge it is). */
    private fun given(item: Library.Item?) = item?.from?.takeIf { n -> Merge.Mode.entries.none { it.label == n } }
    /** Photos that can go into a merge: the library's, then the cartridge's (each picture once; animations can't). */
    fun mergeChoices(): List<CameraSave.Photo> = (libraryPhotos.filter { !it.deleted && it.frameMs == 0 } + bulkPhotos().filter { !it.deleted })
        .distinctBy { p -> listOf(p.width, p.pixels.contentHashCode(), p.color != null, p.color?.over.contentHashCode()) }
    /** After keeping an edited merge: the old entry goes. */
    private fun dropEdited(): Long? = mergeEditing.also { mergeEditing = null; pickDone++ }

    /** A merged picture into the library, the photos flying together first. */
    fun keepMerged(px: ByteArray, w: Int, h: Int, label: String, from: List<CameraSave.Photo>, color: ColorCombine.Layers? = null,
                   mix: CombineMix = CombineMix.AVERAGE, at: List<Pair<Int, Int>>? = null,
                   /** What flies in, when not [from] itself (a montage's pieces). */ shots: List<CameraSave.Photo>? = null) = viewModelScope.launch {
        val p = CameraSave.Photo(96, -1, w, h, px, deleted = false, empty = false, label = label, color = color)
        val old = dropEdited()
        val shown = if (old == null) (shots ?: from).let { playCombine(it, it.map { 0 }, p, mix, at = at) } else null
        landing(shown) {
            library = withContext(Dispatchers.IO) {
                // An edit keeps its place (id and date) in the library, and the name if it was given one.
                val was = library.firstOrNull { it.id == old }
                Library.addMerged(ctx, px, w, h, given(was) ?: label, from, color = color, id = old, savedAt = was?.savedAt ?: System.currentTimeMillis()); Library.load(ctx)
            }
        }
    }

    /** The photos as an animation in the library (it plays in the grid and the viewer; Split into photos undoes it). */
    fun keepAnimation(photos: List<CameraSave.Photo>, delayMs: Int) = viewModelScope.launch {
        val first = photos.firstOrNull() ?: return@launch
        val old = dropEdited()
        val shown = if (old == null) playCombine(photos, photos.map { 0 }, first, CombineMix.FLIP, delayMs) else null
        landing(shown) {
            library = withContext(Dispatchers.IO) {
                val was = library.firstOrNull { it.id == old }
                Library.addAnimation(ctx, photos, delayMs, id = old, savedAt = was?.savedAt ?: System.currentTimeMillis(), name = given(was) ?: "Animation", song = was?.song); Library.load(ctx)
            }
        }
    }
    /** Where a grid tile is right now (its middle, root coordinates), if it's on screen. */
    var tileAt: (Int) -> androidx.compose.ui.geometry.Offset? = { null }
    /** How many pictures at most fly together or apart. */
    internal val MANY = 8
    /** A combined picture coming apart ([SplitOverlay]). */
    var splitting by mutableStateOf<Splitting?>(null); private set
    fun splitDone(s: Splitting) { s.ids.forEach { arrivals.remove(it); arrivalPlaying.remove(it) }; if (splitting === s) splitting = null }
    /**
     * [item] has been split: shows [now], its photos (each with its colour channel, or -1) flying out of its tile onto
     * their own when the Library page is open, also the ones that were there already. They're simply there otherwise.
     */
    internal fun splitInto(item: Library.Item, all: List<Pair<Library.Item, Int>>, now: List<Library.Item>) {
        // A few fly (a long animation has dozens); the rest are just there.
        val each = all.distinctBy { it.first.id }; val new = each.take(MANY)
        val at = library.indexOfFirst { it.id == item.id }
        val from = tileAt(CameraSave.LIBRARY_BASE + at)
        val s = if (gbMode && combineLookNow != CombineLook.OFF && onLibraryPage && from != null && new.isNotEmpty())
            Splitting(new.map { (it, _) -> it.photo(0) }, if (new.all { it.second >= 0 }) new.map { it.second } else emptyList(), new.map { it.first.id }, item.photo(0), from) else null
        splitting?.let { splitDone(it) }
        if (s != null) { arrivalPlaying += s.ids; splitting = s }
        library = now
        each.drop(if (s == null) 0 else MANY).forEach { arrivals.remove(it.first.id) }
    }
    /** An animation or merge back into its photos: those not already in the library are added, it goes. */
    fun splitParts(id: Long) = viewModelScope.launch {
        val item = library.firstOrNull { it.id == id } ?: return@launch
        val parts = item.parts ?: return@launch
        try {
            val new = ArrayList<Pair<Library.Item, Int>>()
            val now = withContext(Dispatchers.IO) {
                var n = 0
                parts.forEachIndexed { i, part ->
                    library.firstOrNull { it.binnedAt == null && it.parts == null && (it.color == null) == (part.color == null) && it.color?.over.contentEquals(part.color?.over) && it.width == part.width && it.pixels.contentEquals(part.pixels) }
                        ?.let { new += it to -1; return@forEachIndexed }
                    val now = System.currentTimeMillis() + n++
                    if (part.color != null) { new += Library.addColor(ctx, part.color, id = now * 100 + 80 + i % 10, savedAt = now) to -1; return@forEachIndexed }
                    new += Library.add(ctx, CameraSave.Photo(80 + i % 10, -1, part.width, part.height, part.pixels, deleted = false, empty = false,
                        label = if (item.frameMs > 0) "Frame ${i + 1}" else "Photo ${i + 1}"), now) to -1
                }
                Library.remove(ctx, id); Library.load(ctx)
            }
            splitInto(item, new, now)
            sfx(Sfx.SAVED); message = "Split into photos."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = why(e) }
    }

    /** What moves is saved and shared as an MP4 instead of a GIF (animations, time-lapses, 3D wiggles). */
    var clips by mutableStateOf(prefs.getBoolean("clips", false)); private set
    fun pickClips(on: Boolean) { clips = on; prefs.edit().putBoolean("clips", on).apply(); sfx(Sfx.CLICK) }
    /** The photos as an animation at the export size, in the palette: a GIF or an MP4 ([clips]) in the share folder, with its kind. Null: it's said why. */
    suspend fun animationFile(photos: List<CameraSave.Photo>, delayMs: Int, song: Tune? = null, /** Once its game file is there. */ again: () -> Unit = {}): Pair<java.io.File, String>? {
        val tooBig = "Too big for this phone. Pick a smaller size."
        // Exactly as Save draws each frame: palette, size, border and screen look. One at a time: they're big.
        val turn = turnOf(photos[0])
        fun size() = photos.distinctBy { it.width to it.height }.map { p -> exportBitmap(p, turn).let { it.width to it.height } }.let { s -> s.minOf { it.first } to s.minOf { it.second } }
        if (!clips) return forShare(tooBig) { val (w, h) = size()
            Storage.shareBytes(ctx, "Handheld-Studio-animation.gif", Merge.gif(photos.size, w, h, delayMs) { i -> IntArray(w * h).also { exportBitmap(photos[i], turn).getPixels(it, 0, w, 0, 0, w, h) } }) to "image/gif" }
        val player = song?.let { tunePlayer(it, again) ?: return null }
        return clip(tooBig, "Handheld-Studio-animation.mp4") { out, p -> val (w, h) = size(); val sound = player?.let { songSound(it) { at -> p(at * 0.3f) } }; val from = if (sound == null) 0f else 0.3f
            Clip.loop(out, w, h, photos.size, delayMs, { p(from + it * (1 - from)) }, sound) { exportBitmap(photos[it], turn) } }
    }
    /** An MP4 in the share folder, through the busy bar: they take a while. */
    internal suspend fun clip(tooBig: String, name: String, make: (java.io.File, (Float) -> Unit) -> Unit): Pair<java.io.File, String>? {
        if (busy != null) { sfx(Sfx.ERROR); message = "Busy: $busy"; return null }
        var made: Pair<java.io.File, String>? = null
        job("Making the video…") { made = forShare(tooBig) { java.io.File(Storage.shareDir(ctx), name).also { make(it) { p -> progress = p } } to "video/mp4" } }
        return made
    }
    fun saveAnimation(photos: List<CameraSave.Photo>, delayMs: Int, song: Tune? = null): kotlinx.coroutines.Job = viewModelScope.launch {
        val (file, mime) = animationFile(photos, delayMs, song) { saveAnimation(photos, delayMs, song) } ?: return@launch
        saveFile(if (mime.startsWith("video/")) "Saved the animation to Movies/Handheld Studio." else "Saved the animation to Pictures/Handheld Studio.", SaveFx.Kind.PHOTO, photos) {
            Storage.saveImage(ctx, file.readBytes(), "Handheld-Studio-animation-${Storage.stamp()}.${file.extension}", mime) }
    }
    /** Hands an animation to the share sheet. */
    fun shareAnimation(photos: List<CameraSave.Photo>, delayMs: Int, song: Tune? = null): kotlinx.coroutines.Job = viewModelScope.launch {
        animationFile(photos, delayMs, song) { shareAnimation(photos, delayMs, song) }?.let { (f, mime) -> shareFile = Storage.uriOf(ctx, f) to mime } }

    /** The two shots meeting: a thump. */
    fun sendBonkSoft() { if (sounds) fx.play(Sfx.STAMP); if (haptics) buzz.hit() }
    /** Into the cartridge it hops on the cable to get through (else it shoves). */
    var sendHop by mutableStateOf(prefs.getBoolean("sendHop", true)); private set
    /** Pop out goes over from top to bottom instead of straight at you. */
    var popSwing by mutableStateOf(prefs.getBoolean("popSwing", false)); private set
    fun togglePopSwing() { popSwing = !popSwing; prefs.edit().putBoolean("popSwing", popSwing).apply() }
    fun toggleSendHop() { sendHop = !sendHop; prefs.edit().putBoolean("sendHop", sendHop).apply() }
    /** Photos on their way right now ([SendOverlay] plays it). */
    var sending by mutableStateOf<Sending?>(null); internal set
    /** Plays the send over the grid and waits for it (at most a few seconds). Only in GB mode, with the send on. */
    suspend fun playSend(photos: List<CameraSave.Photo>, move: Boolean, toCart: Boolean = false,
                         result: kotlinx.coroutines.Deferred<Boolean>? = null, count: Int = photos.size, toFile: Boolean = false, truck: Boolean = false,
                         /** Everything has left: their places can go, before the tiles would show again. */ left: () -> Unit = {}) {
        if (!gbMode || (sendLookNow == SendLook.OFF && !truck) || photos.isEmpty()) { withContext(Dispatchers.Main) { left() }; return }
        // From an open photo: off its picture, with the window staying open.
        if (!toCart && !toFile && photoOpen) shown?.invoke()?.let { playKeep(it); withContext(Dispatchers.Main) { left() }; return }
        // On the Library page they arrive right there ([ArrivalOverlay]).
        if (!toCart && !toFile && onLibraryPage) { withContext(Dispatchers.Main) { left() }; return }
        stillPage()
        val s = Sending(photos, move, sendLookNow == SendLook.FULL, toCart, towardRight(), sendHop, result, truck = truck, bits = sendLookNow == SendLook.BITS, vacuum = sendLookNow == SendLook.VACUUM, count = count, scoop = bundleLook == BundleLook.SCOOP, upright = bundleLook == BundleLook.HOP, toFile = toFile)
        withContext(Dispatchers.Main) {
            sending?.done?.complete(Unit)
            if (toCart) menuPeek = false
            landPage = if (toFile) Page.ALBUM else Page.LIBRARY
            sending = s
            kotlinx.coroutines.withTimeoutOrNull(if (result != null) 300_000 else if (truck) 12_000 else 6000) { s.done.await() }
            left()
            // To the library: the menu peeked open to catch it; it hits the Library item, then the menu slides shut.
            // Another one started meanwhile (the previews in Settings): that one lands.
            if (sending === s) { sending = null; if (!toCart) landOnLibrary() }
        }
    }
    /** One is still landing (another preview picked meanwhile), or the menu is still closing: the page comes to rest first. */
    internal suspend fun stillPage() = withContext(Dispatchers.Main) {
        if (sending != null || combining != null) { sending?.done?.complete(Unit); combining?.done?.complete(Unit); menuPeek = false }
        kotlinx.coroutines.withTimeoutOrNull(700) { while (kotlin.math.abs(pageShift) >= 1f) kotlinx.coroutines.delay(16) }
    }
    /** GB mode: the menu slides open so a photo can fly onto its Library item ([SendOverlay], [CombineOverlay] open it). */
    var menuPeek by mutableStateOf(false)
    /** Look & sound → Open the menu: whether things going to the library open the menu to land on it (else out the side). */
    var peekMenu by mutableStateOf(prefs.getBoolean("peekMenu", true)); private set
    fun togglePeekMenu() { peekMenu = !peekMenu; prefs.edit().putBoolean("peekMenu", peekMenu).apply() }
    /** Counts landings on the menu's Library item: each one knocks it (away from the page) and puffs blocks. */
    var libraryHit by androidx.compose.runtime.mutableIntStateOf(0)
    internal val hitFx = FxPick(prefs, "hitLook", LibraryHit.entries) { lookFx.hit }
    val hitLook: LibraryHit get() = hitFx.now
    fun pickHitLook(l: LibraryHit?) = hitFx.set(l)
    /** A piece landing where it was sent (Bits): the dock button, or the menu's Library row while it peeks, knocks once. */
    fun knockLanding(toCart: Boolean) {
        if (docked) knockDock(if (toCart) Page.ALBUM else landPage)
        else if (!toCart && menuPeek && hitLook != LibraryHit.OFF) libraryHit++
    }
    internal suspend fun landOnLibrary() {
        // Super and Player: it lands on the dock's button, which always bumps.
        if (docked) { dockHitPage = landPage; dockHit++; if (haptics) buzz.hit(); return }
        if (!menuPeek) return
        if (hitLook != LibraryHit.OFF) { libraryHit++; if (haptics) buzz.hit() }
        peekUntil = android.os.SystemClock.uptimeMillis() + 520
        peekJob?.join()
    }
    private var peekUntil = 0L; private var peekJob: kotlinx.coroutines.Job? = null
    /** Whether something is still on its way to the menu's item. */
    private val coming get() = sending?.toCart == false || combining != null || framesOut?.home == false
    /** Opens the menu for a landing, if that's on. */
    fun askPeek() {
        // Super and Player: things land on the menu along the bottom, which is always there.
        if (!peekMenu || docked) return
        menuPeek = true
        // The one place that closes it again, whatever was tapped meanwhile: once nothing is coming any more.
        peekUntil = android.os.SystemClock.uptimeMillis() + 700
        if (peekJob?.isActive != true) peekJob = viewModelScope.launch(Dispatchers.Main) {
            while (menuPeek && (coming || android.os.SystemClock.uptimeMillis() < peekUntil)) kotlinx.coroutines.delay(16)
            menuPeek = false
        }
    }
    /** How far the page is slid aside by the menu (px, + = right), so the flying photos can stay put on screen. */
    var pageShift by androidx.compose.runtime.mutableFloatStateOf(0f)
    /** The menu item things land on: Library, or Cartridge when photos go into an opened backup (no reader, so no port). */
    var landPage by mutableStateOf(Page.LIBRARY); internal set
    /** The menu items' icons, while the menu is there. */
    val menuIcons = HashMap<Page, androidx.compose.ui.layout.LayoutCoordinates>()
    val libraryIcon get() = menuIcons[landPage]
    /** Where that icon is right now (its middle, root coordinates) while the menu is open to catch something, for photos flying into it. */
    fun libraryAt(): androidx.compose.ui.geometry.Offset? = (if (docked) dockIcons[landPage] else libraryIcon?.takeIf { menuPeek })?.takeIf { it.isAttached }
        ?.let { it.localToRoot(androidx.compose.ui.geometry.Offset(it.size.width / 2f, it.size.height / 2f)) }
    /** The bottom menu's buttons (Super and Player themes), for things landing on them. */
    val dockIcons = HashMap<Page, androidx.compose.ui.layout.LayoutCoordinates>()
    /** Whether this theme has its menu along the bottom ([dockFor]). */
    val docked get() = dockFor(introOnce ?: theme, gbMode)
    fun sendTick(level: Float) { if (sounds) fx.charge(level); if (haptics) buzz.charge(level) }
    fun sendSwell(ms: Long) { if (haptics) buzz.swell(ms) }
    fun sendLaunch() { if (sounds) fx.play(Sfx.SWISH); if (haptics) buzz.hit() }
    /** The plug-in effect's sound and buzz. */
    fun plugChime(l: PlugLook) { when (l) {
        PlugLook.RING -> { if (sounds) fx.play(Sfx.DETECTED); if (haptics) buzz.hit() }
        PlugLook.BLINK -> { if (sounds) fx.play(Sfx.POP); if (haptics) buzz.swell(300) }
        // These three have a moment they are about: the buzz swells up to it, the sound lands on it.
        PlugLook.CIRCUIT -> { if (haptics) buzz.swell(CIRCUIT_MEETS.toLong() - 60); plugMoment(CIRCUIT_MEETS, Sfx.DETECTED) }
        PlugLook.PLUG -> { if (sounds) fx.play(Sfx.SWISH); plugMoment(PLUG_SLAMS, Sfx.STAMP) }
        PlugLook.BUBBLE -> { if (sounds) fx.play(Sfx.POP); plugMoment(BUBBLE_CLICKS, Sfx.DETECTED) }
        else -> { if (sounds) fx.play(Sfx.HEAVENLY); if (haptics) buzz.swell(700) }
    } }
    private fun plugMoment(ms: Float, s: Sfx) { viewModelScope.launch { kotlinx.coroutines.delay(ms.toLong()); if (sounds) fx.play(s); if (haptics) buzz.hit() } }
    /** Bonked off the port: a slam and a hard double buzz. */
    fun sendBonk() { if (sounds) { fx.play(Sfx.STAMP); fx.play(Sfx.ERROR) }; if (haptics) { buzz.hit(); viewModelScope.launch { kotlinx.coroutines.delay(90); buzz.hit() } } }
    fun sendHit() { if (sounds) fx.play(Sfx.LAND); if (haptics) buzz.hit() }

    /** The Advance intro's ladder, climbing for [ms] while the letters fly in. */
    fun introLadder(ms: Long) { if (sounds) fx.ladder(ms); if (haptics) buzz.swell(ms) }
    /** Tapped away: its sound and buzz go with it. Watched to the end, the chime rings out over the app. */
    fun introSkipped() { fx.hushIntro(); buzz.stop() }
    /** The menu's page hitting its stop: a thunk and a firm knock. */
    fun navHit() { if (sounds) fx.play(Sfx.LAND); if (haptics) buzz.hit() }
    init { followSongs() }
    override fun onCleared() { SongService.remote = null; SongService.stop(ctx)
        stream.stop(); liveJob?.cancel(); lightOff(); fx.release() }

    // ----- Live View: the camera cart takes pictures through the reader, no Game Boy needed -----
    /** The newest picture from Live View, 128 × 112 pixels 0..3, or null when it isn't running. */
    var liveFrame by mutableStateOf<ByteArray?>(null); internal set
    var liveRunning by mutableStateOf(false); internal set
    /** The Camera page is on screen: the volume keys work as the shutter (MainActivity). */
    var cameraPageOpen = false
    var liveStarting by mutableStateOf(false); internal set
    var liveFps by mutableStateOf(0f); internal set
    /** Counts up with every picture taken, so the viewfinder can flash. */
    var liveShots by mutableStateOf(0); internal set
    var liveBrightness by mutableStateOf(prefs.getInt("liveBrightness", GbPicture.DEFAULT_BRIGHTNESS)); internal set
    var liveContrast by mutableStateOf(prefs.getInt("liveContrast", GbPicture.DEFAULT_CONTRAST)); internal set
    var liveSharpen by mutableStateOf(prefs.getBoolean("liveSharpen", true)); internal set
    /** The camera cart's exposure ([LiveCapture]): the one in use, and whether it stays there instead of following the light. */
    var liveExposure by mutableStateOf(prefs.getInt("liveExposure", 0x1000)); internal set
    /** By hand with colour filters: each shot's own, as a filter takes away its own share of the light (0 = [liveExposure]). */
    internal var shotExposures by mutableStateOf(prefs.getString("shotExposures", null).orEmpty().split(':').let { l -> List(4) { l.getOrNull(it)?.toIntOrNull() ?: 0 } })
    var exposureHeld by mutableStateOf(prefs.getBoolean("exposureHeld", false)); internal set
    internal var liveJob: kotlinx.coroutines.Job? = null
    /** HDR on the camera cart ([snapLive]): how many shots at different exposures make one picture, 0 = off. */
    var hdrShots by mutableStateOf(prefs.getInt("hdrShots", 0)); internal set
    /** The shots being taken now: [startLive]'s loop takes them and hands them over (null: it stopped before that). */
    internal class HdrTake(val exposures: List<Int>) { val shots = kotlinx.coroutines.CompletableDeferred<List<ByteArray>?>() }
    internal var hdrTake by mutableStateOf<HdrTake?>(null)
    /** Time-lapse ([snapLive]): seconds between its pictures, 0 = off; how many it has while it runs, null when it doesn't. */
    var lapseEvery by mutableStateOf(prefs.getInt("lapseEvery", 0)); internal set
    var lapseCount by mutableStateOf<Int?>(null); internal set

    // ----- the phone's own camera, with the Game Boy Camera's limits (same viewfinder, levels and Take picture) -----
    /** Which camera the Camera page looks through: the cartridge (Live View) or the phone's own. */
    var phoneSource by mutableStateOf(prefs.getBoolean("phoneSource", false) && prefs.getBoolean("phoneCamera", false)); internal set
    /**
     * The phone camera is offered at all (Settings, off by default: the point is the Game Boy Camera). Off, the
     * Camera page only shows the camera cart.
     */
    /** Phone features: the phone's camera on the Camera page and pictures from the phone into the library. */
    var phoneCamera by mutableStateOf(prefs.getBoolean("phoneCamera", false)); internal set
    /** The Camera page's 3D ([StereoShootPanel]): there from the start, in every look, until Show 3D is off. A real 3DS brings its theme, not this. */
    val has3d: Boolean get() = stereoOn
    var camera3d by mutableStateOf(false); internal set
    /** A 3-2-1 before the 3D camera starts shooting (on unless turned off). */
    var stereoCountdown by mutableStateOf(prefs.getBoolean("stereoCountdown", true)); internal set
    /** The phone camera is wanted (the Camera page binds it while this is on). */
    var phoneOn by mutableStateOf(false); internal set
    var phoneFront by mutableStateOf(prefs.getBoolean("phoneFront", false)); internal set
    /** Phone camera without the phone's own clean-up (noise reduction, sharpening, its tone curve): closer to the bare sensor. */
    var phoneRaw by mutableStateOf(prefs.getBoolean("phoneRaw", false)); internal set
    internal var phoneCam: androidx.camera.core.Camera? = null
    internal var phoneLast = 0L

    /**
     * Color on the Camera page. Phone camera: each colour channel goes through the camera's dithering on its own (64
     * colours, one shot). Camera cart (its sensor only sees grey): three shots through red, green and blue filters,
     * then Combine colors.
     */
    var liveColorMode by mutableStateOf(prefs.getBoolean("liveColor", false)); internal set
    /** The phone camera's colour picture while Color is on: each channel as its own camera photo. */
    var liveColor by mutableStateOf<ColorCombine.Layers?>(null); internal set
    /** The cart's filter shots so far (red, green, blue). */
    var rgbShots by mutableStateOf<List<ByteArray>>(emptyList()); internal set
    /** Shot by shot / filters: a fourth shot without a filter for the brightness (Combine colors uses it). */
    var brightShot by mutableStateOf(prefs.getBoolean("brightShot", false)); internal set
    val shotsNeeded get() = if (brightShot) 4 else 3
    /** A Take picture still being stored: more taps wait, so quick taps can't mix up the filter shots. */
    internal var snapping = false
    /** The viewfinder streamed to the local network (see [StreamServer]); off by default, off when Handheld Studio closes. */
    var streamUrl by mutableStateOf<String?>(null); internal set
    internal val stream = StreamServer(
        frame = {
            val px = liveFrame
            val color = liveColor?.takeIf { liveColorMode && phoneSource }
            when {
                color != null -> Bitmap.createScaledBitmap(Bitmap.createBitmap(color.argb(), GbPicture.W, GbPicture.H, Bitmap.Config.ARGB_8888), GbPicture.W * 4, GbPicture.H * 4, false)
                px != null -> Bitmap.createScaledBitmap(PhotoRenderer.render(CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, px, deleted = false, empty = false), palette), GbPicture.W * 4, GbPicture.H * 4, false)
                else -> null
            }
        },
        version = { System.identityHashCode(liveFrame).toLong() * 31 + System.identityHashCode(liveColor) + palette.hashCode() },
    )
    /** Photos for the Combine colors dialog to open with (taken from the Camera page). */
    var combineRequest by mutableStateOf<List<CameraSave.Photo>?>(null)
    /**
     * Phone camera speed (Camera page): [GbSpeed.GAME_BOY] waits between frames as long as the real camera would
     * take to expose and read out the same scene (see [GbSpeed]), so it slows down in the dark like the real one.
     */
    var phoneSpeed by mutableStateOf(GbSpeed.entries.getOrNull(prefs.getInt("phoneSpeed", 0)) ?: GbSpeed.GAME_BOY); internal set
    /** The phone camera's own exposure (ns) and ISO for the last frame, from the capture results. */
    @Volatile var phoneExposure: Pair<Long, Int>? = null
    @Volatile internal var nextPhoneFrame = 0L

    /** Colour on the Camera page: off, all three at once (phone), shot by shot through simulated or real filters. */
    var colorStyle by mutableStateOf(ColorStyle.entries.getOrNull(prefs.getInt("colorStyle", -1))
        ?: if (prefs.getBoolean("liveColor", false)) ColorStyle.ONCE else ColorStyle.OFF); internal set
    /** Which shot of three is next, for the guided colour styles. */
    val guided get() = liveColorMode && (!phoneSource || colorStyle == ColorStyle.STEPS || colorStyle == ColorStyle.FILTERS)

    /** The front camera has no flash: its light is the screen, white at full brightness while a shot is taken. */
    val screenLight: Boolean get() = phoneSource && phoneFront
    var screenFlash by mutableStateOf(false); internal set
    // ----- your own pictures, and library photos back onto the camera -----

    /** A phone picture being turned into a camera photo (shrunk to at most 1024 px), with where it's cropped. */
    var converting by mutableStateOf<Bitmap?>(null); internal set
    /** The rest of it when it moves (a GIF), and how long each stays. */
    internal var convertMore: List<Bitmap> = emptyList(); internal var convertMs = 0
    var convertZoom by mutableStateOf(1f)
    var convertX by mutableStateOf(0.5f)
    var convertY by mutableStateOf(0.5f)
    var convertBrightness by mutableIntStateOf(GbPicture.DEFAULT_BRIGHTNESS)
    var convertContrast by mutableIntStateOf(GbPicture.DEFAULT_CONTRAST)
    /** Add a picture… in colour: three filter layers (each dithered like a camera shot) instead of one grey photo. */
    var convertColor by mutableStateOf(false)
    /** Whether photos can go from the open backup onto the cartridge in the reader ([copyTo] with no file). */
    val canCopyToCart get() = fileCart != null && readerPresent
    /** The phone's flashlight, to light up what the camera looks at. */
    var light by mutableStateOf(false); internal set
    private val torch: Boolean by lazy { lightId() != null }
    /** Whether there's a light to turn on: the phone camera's own flash while it runs, otherwise the torch. */
    val hasLight: Boolean get() = if (screenLight) true else if (phoneSource) phoneCam?.cameraInfo?.hasFlashUnit() ?: (torch && !phoneFront) else torch
    // ----- pictures printed to a printer emulator (a microcontroller on the link cable), over USB or from a log -----
    /** Listening to a printer adapter right now. */
    var printerListening by mutableStateOf(false); internal set
    /** Pictures received since listening started. */
    var printerReceived by mutableIntStateOf(0); internal set
    var printerLast by mutableStateOf<CameraSave.Photo?>(null); internal set
    internal var printerJob: kotlinx.coroutines.Job? = null

    /**
     * Photo!'s extra rolls (see [CameraCart.readRolls]) into the library: every photo in them that isn't there
     * already, named after its roll. Nothing on the cart changes.
     */
    // ----- the camera's own frames (read from its ROM, kept on this phone only) -----
    // ----- library: photos kept on the phone -----

    private var libraryState by mutableStateOf<List<Library.Item>>(emptyList())
    private var libraryLoaded = false
    /** Every change goes through here, so entries that are new (by id) get an arrival ([arrivals]). */
    var library: List<Library.Item>
        get() = libraryState
        internal set(v) {
            if (libraryLoaded && gbMode && sendLookNow != SendLook.OFF) {
                val old = libraryState.mapTo(HashSet()) { it.id }
                val now = System.currentTimeMillis()
                val fresh = v.filter { it.id !in old }.map { it.id }
                fresh.forEach { arrivals[it] = now }
                // Not seen in time (the Library page wasn't opened): just there.
                if (fresh.isNotEmpty()) viewModelScope.launch {
                    // Counted from when they've been sent off.
                    kotlinx.coroutines.delay(500); while (sending != null || combining != null || keeping != null) kotlinx.coroutines.delay(200)
                    kotlinx.coroutines.delay(ARRIVAL_WAIT_MS)
                    if (!stayWrapped) fresh.forEach { if (it !in arrivalPlaying && arrivals[it] == now) arrivals.remove(it) }
                }
            }
            // A new picture of Mario Paint's brings its tab back, as a 3D photo does 3D's.
            if (libraryLoaded && !paintOn && v.any { it.paint }) { val old = libraryState.mapTo(HashSet()) { it.id }; if (v.any { it.paint && it.id !in old }) turnPaint(true) }
            // What comes in while the Library is open is shown on its own tab.
            if (libraryLoaded && onLibraryPage) { val old = libraryState.mapTo(HashSet()) { it.id }; val new = v.filter { it.id !in old }
                if (new.isNotEmpty() && new.none { tabOf(it) == shownPage }) wantPage = tabOf(new[0]) }
            libraryState = v
        }
    /** The Library's tab a kept picture is on. */
    internal fun tabOf(i: Library.Item) = if (i.paint) Page.PAINT else Page.LIBRARY
    internal fun tabOf(p: CameraSave.Photo) = if (p.stereo?.flat == false) Page.STEREO else if (p.paint) Page.PAINT else Page.LIBRARY
    /** When [p] came in. */
    internal fun cameIn(p: CameraSave.Photo): Long = p.stereo?.date ?: libraryItem(p)?.savedAt ?: 0L
    /** A tab's photos, newest first: Photos has the flat photo files (a DSi's) among its own, 3D only what's in 3D (owner). */
    fun photosOf(tab: Page): List<CameraSave.Photo> {
        if (tab == Page.STEREO) return stereoShown.filter { it.stereo?.flat == false }
        val own = libraryPhotos.filter { tabOf(it) == tab }; val files = if (tab == Page.LIBRARY) stereoShown.filter { it.stereo?.flat == true } else emptyList()
        return if (files.isEmpty()) own else (own + files).sortedByDescending(::cameIn)
    }
    /** How many of a tab's are in the bin. */
    fun binnedOf(tab: Page): Int = (if (tab == Page.STEREO) 0 else library.count { it.binnedAt != null && tabOf(it) == tab }) +
        (if (stereoBin.isEmpty() || tab == Page.PAINT) 0 else stereoPhotos.count { it.deleted && tabOf(it) == tab })
    /** There's something of Mario Paint's to show; and Settings → Photos & library: its tab is shown. */
    val paintFound by androidx.compose.runtime.derivedStateOf { MarioPaint.NAME in cameraAlbum || library.any { it.paint } }
    var paintOn by mutableStateOf(prefs.getBoolean("paintOn", true)); private set
    fun turnPaint(on: Boolean) { if (paintOn == on) return; paintOn = on; prefs.edit().putBoolean("paintOn", on).apply() }
    /** The Library's tabs that have something: Photos always. */
    val libraryTabs: List<Page> by androidx.compose.runtime.derivedStateOf {
        listOfNotNull(Page.LIBRARY, Page.STEREO.takeIf { MenuPages.stereo }, Page.PAINT.takeIf { paintFound && paintOn })
    }
    /** Photos has photo files too, so they're read at the start; the library doesn't wait for them. */
    init { viewModelScope.launch { runCatching { loadOwnStereo() } } }
    init { viewModelScope.launch { library = withContext(Dispatchers.IO) { Library.load(ctx) }; libraryLoaded = true } }
    init { moveCartFrames(); moveMadeBorders(); viewModelScope.launch(Dispatchers.IO) { KeptFrames.tidy(ctx) } }
    /**
     * The other side of a trip to the library: entries that just came in (id → when). If the Library page is open
     * (or opened within [ARRIVAL_WAIT_MS]), each one arrives there ([ArrivalOverlay]); its tile stays hidden until then.
     */
    val arrivals = androidx.compose.runtime.mutableStateMapOf<Long, Long>()
    /** Settings → Effects: what was sent stays wrapped until the Library page is opened, however long that takes. */
    var stayWrapped by mutableStateOf(prefs.getBoolean("stayWrapped", false)); internal set
    /** Arrivals [ArrivalOverlay] is playing now (the timeout leaves them be). */
    val arrivalPlaying = androidx.compose.runtime.mutableStateListOf<Long>()
    /** Grid indices of the library tiles waiting for their arrival. */
    val arrivingIdx: Set<Int> by androidx.compose.runtime.derivedStateOf {
        if (arrivals.isEmpty()) emptySet() else library.mapIndexedNotNull { i, it -> if (it.id in arrivals) CameraSave.LIBRARY_BASE + i else null }.toSet()
    }
    /** The library as photos for the grid and the viewer. */
    val libraryPhotos: List<CameraSave.Photo> by androidx.compose.runtime.derivedStateOf {
        // Numbered by place in the whole library (bin included), so [libraryItem] finds them; the bin only shows
        // with "Show deleted photos", like deleted photos on the cartridge.
        library.mapIndexed { i, it -> it.photo(i) }.filter { !it.deleted || showDeleted }
    }
    // ----- Photos off a 3DS over Wi-Fi ([ConsoleShare]): its login stays on this phone, never in a backup -----
    internal var wifiLogin by mutableStateOf(ConsoleShare.Login.decode(phone.getString("wifiLogin", null)))
    var wifiAuto by mutableStateOf(prefs.getBoolean("wifiAuto", true)); internal set
    /** Its window; whether photos are coming in; how the last time went. */
    var wifiOpen by mutableStateOf(false)
    var wifiOn by mutableStateOf(false); internal set
    internal var wifiSays by mutableStateOf<String?>(null)
    /** When the network was last searched, and who to ask instead of all of it (tests). */
    internal var wifiLooked = 0L; internal var wifiHosts: List<String>? = null
    internal var wifiRefused by mutableStateOf(false)
    /** This visit is done: nothing more until the console was gone and is back. */
    internal var wifiDone = false
    internal var wifiJob: kotlinx.coroutines.Job? = null
    internal var wifiWatch: kotlinx.coroutines.Job? = null

    // ----- Favorites and tags on photos of the Library and its 3D photos, and which of them the page shows -----
    var favorites by mutableStateOf(prefs.getStringSet("favorites", null).orEmpty().toSet()); internal set
    /** Each tag's photos, by the same keys as [favorites]. */
    var tags by mutableStateOf(prefs.getStringSet("tags", null).orEmpty().groupBy({ it.substringBefore('\n') }, { it.substringAfter('\n') }).mapValues { it.value.toSet() }); internal set
    /** Only these are shown: [FAVORITES], a tag, or null for all. */
    var only by mutableStateOf<String?>(null)
    /** Typed in the Library's search: photos whose name, comment or tags have it. Not kept. */
    var search by mutableStateOf("")
    /** The photos whose tags are being picked. */
    var tagging by mutableStateOf<List<CameraSave.Photo>?>(null)
    /** Photos taken with the Game Boy on its side: quarter turns clockwise, by their pixels, so a kept copy has them too. */
    var turns by mutableStateOf(prefs.getStringSet("turns", null).orEmpty().mapNotNull { t -> t.substringBefore(':').toIntOrNull()?.let { it to (t.substringAfter(':').toIntOrNull() ?: 0) } }.toMap()); internal set
    /** Whether the cartridge's album can be edited now (delete, recover…). */
    val canEditCart get() = (readerPresent || fileCart != null) && busy == null && !partial
    /** Goes up when a confirmed action on a selection is done, so the page's selection clears. */
    var selectionDone by mutableIntStateOf(0)
    /** Pictures in the library (not the bin) and on the cartridge (album), for the tiles' "also there" marks. */
    val libraryHashes: Set<Int> by androidx.compose.runtime.derivedStateOf { library.filter { it.binnedAt == null }.map { it.pixels.contentHashCode() }.toSet() }
    val cartHashes: Set<Int> by androidx.compose.runtime.derivedStateOf { save?.photos?.filter { !it.deleted && !it.empty }?.map { it.pixels.contentHashCode() }?.toSet() ?: emptySet() }
    /** What the last Undo would take back out of the bin: the Library's own by id, photo files by where they are. */
    internal var ownUndo: Pair<List<Long>, List<String>>? = null

    /** 1 while the deleted photos turn up, -1 while they turn away again ([turnsUp]), otherwise 0. */
    var deletedTurn by mutableIntStateOf(0); internal set
    internal var turning: kotlinx.coroutines.Job? = null
    /** What the box says: already off while they turn away. */
    val showDeletedOn get() = showDeleted && deletedTurn >= 0
    // ----- cartridge operations -----

    /** One cartridge job at a time. Separate from [busy], which other work (preparing shares) also sets. */
    internal var cartBusy = false
    /** The album is shown and usable while the rest of the save (deleted photos, empty slots) still loads. */
    var partial by mutableStateOf(false); internal set

    /** Runs a cart job (one at a time); [onDone] hears whether it worked. False if another job is still running. */
    /**
     * An opened backup being edited: cartridge jobs (delete, recover, put on…) run on it instead of the cartridge,
     * through the same code ([FileCart]); [saveBackup] writes it back. Reading the cartridge closes it.
     */
    internal var fileCart: FileCart? = null
    internal var backupUri: Uri? = null
    var backupChanged by mutableStateOf(false); internal set
    val backupOpen get() = fileCart != null
    internal var opOnFile = false
    internal val sourceLabel get() = if (opOnFile) "Backup, edited" else "Read from cartridge"
    /** What messages call where the photos are: "the backup" while one is open, else "the cartridge". */
    internal val cartName get() = if (fileCart != null) "the backup" else "the cartridge"

    /** Backs the save up first, then frees all 30 album slots (photos are gone from the camera's view). */
    /** Photos bursting into pixels on the grid right now (by index); the grid clears them once the animation ends. */
    var exploding by mutableStateOf<Set<Int>>(emptySet())
    /** True while [exploding] is a soft delete: the photos get stamped and drop away instead of blowing up. */
    var stamping by mutableStateOf(false)

    /** How photos go when they're deleted, and how they come back. */
    internal val deleteFx = FxPick(prefs, "deleteLook", DeleteLook.entries, { it in DeleteLook.shownIn(!playerLook && !ctrLook, turnsLook) }) { lookFx.delete }
    val deleteLook: DeleteLook get() = deleteFx.now
    /** Photos marked as deleted show it by what has gone wrong in them, instead of an X. */
    val garbles get() = gbMode && deleteLook == DeleteLook.CORRUPT
    internal val reviveFx = FxPick(prefs, "reviveLook", ReviveLook.entries) { lookFx.revive }
    val reviveLook: ReviveLook get() = reviveFx.now
    /** What [exploding] looks like right now. */
    var outLook by mutableStateOf(DeleteLook.STAMP); internal set

    /** After a delete: the album as it was, to put back with Undo, and the message offering it. */
    internal var undoAlbum: ByteArray? = null
    internal var undoSlots: Set<Int> = emptySet()
    private var offered by mutableStateOf<String?>(null)
    var undoOffer: String? get() = offered; set(v) { offered = v; if (v != null) goneFrames = null }

    /** Settings → Effects → Erasing everything. */
    internal val eraseFx = FxPick(prefs, "eraseLook", EraseLook.entries, { it in EraseLook.shownIn(!playerLook && !ctrLook, turnsLook) }) { lookFx.erase }
    val eraseLook: EraseLook get() = eraseFx.now
    var wiping by mutableStateOf<Wiping?>(null); internal set
    /** A recovered photo's index while its heavenly return plays on the grid. */
    var reviving by mutableStateOf<Set<Int>>(emptySet())
    // ----- files -----

    /** The page the screen should turn to. */
    var wantPage by mutableStateOf<Page?>(null)
    /** Asked from another page: the Library opens the phone's picture picker (Add a picture…) once it's there. */
    var askPicture by mutableStateOf(false)
    /** Pictures and videos to make 3D, with the layout each looks like (null = not told): the question (null = none). */
    internal var importAsk by mutableStateOf<List<Triple<Uri, String, StereoImport.Split?>>?>(null)
    /** Photos waiting for Save in the preview (each shown as it will be saved), before [saveAll]. */
    var saveAsk by mutableStateOf<List<CameraSave.Photo>?>(null)
    // ------------------------------------------------------------------ printing

    var printers by mutableStateOf(prefs.getString("printers", "")!!.lines().mapNotNull { SavedPrinter.decode(it) }); internal set
    val found = mutableStateListOf<FoundPrinter>()
    internal var discoverJob: kotlinx.coroutines.Job? = null

    /** Looking for printers on the Wi-Fi right now (20 s each time). */
    var discovering by mutableStateOf(false); internal set
    companion object {
        /** [frameInk], [aroundInk]: in the photo's palette. */
        const val FOLLOW = "photo"
        /** The greys a cartridge's frame is kept in ([PhotoRenderer.recolor]). */
        internal val PRINT_FRAME = Palette("Frame", listOf(0xFFFFFF, 0xAAAAAA, 0x555555, 0x000000))
        val PRINT_GRAYS = Palette("Print", listOf(0xFFFFFF, 0xAAAAAA, 0x555555, 0x000000), "Print")
    }

    /**
     * The picture that gets printed: the plain 1× photo with its frame (no screen effect, that is for screens),
     * always in evenly spaced grays whatever palette is shown, so each of the four shades gets its own dot pattern.
     */
    internal val SMOOTH_PRINT_SCALE = 5 // 800 dots wide: more than any label, so every printer dot gets its own sample

    var printDarkness by mutableStateOf(prefs.getInt("printDarkness", PrintJobs.DARKNESS_DEFAULT)); internal set
    /** Which photo the look preview shows; wraps around the album. */
    var previewPhoto by mutableStateOf(0)

    var printSmooth by mutableStateOf(prefs.getBoolean("printSmooth", false)); internal set
    var printFill by mutableStateOf(prefs.getBoolean("printFill", false)); internal set
    var printGrid by mutableStateOf(prefs.getBoolean("printGrid", false)); internal set
    var printScaleTick by mutableIntStateOf(0); internal set
    /** What [readStrip] found on a photo of printer [of]'s strip: the strip put straight, and the best between its rows. */
    class StripSeen(val of: String, val scales: List<Double>, val picture: ImageBitmap, val best: StripPhoto.Best)
    var stripSeen by mutableStateOf<StripSeen?>(null); internal set
    var readingStrip by mutableStateOf(false); internal set
}

/** How long after LSDj last did something the menu music comes back. */
private const val MUSIC_BACK_MS = 30_000L
/** Drawing to the theme's own music ([CamViewModel.paintTune]). */
internal const val THEME_TUNE = PaintTunes.COUNT + 1

/** Game files whose frames and borders Handheld Studio can read (Super Game Boy borders, Photo!'s frames, the Super Game Boy's own). */
internal val GAME_FILES = setOf("gb", "gbc", "sgb", "sfc", "smc")
