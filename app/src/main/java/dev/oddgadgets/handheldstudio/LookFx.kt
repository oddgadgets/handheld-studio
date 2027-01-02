package dev.oddgadgets.handheldstudio

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Each look's own effects: what plays when the look's name is picked in Settings → Effects (the default). They follow
 * the look when it changes. Every one must be offered in its look (LookFxTest).
 */
internal class LookFx(
    val load: LoadEffect, val plug: PlugLook, val send: SendLook, val bundle: BundleLook, val combine: CombineLook,
    val save: SaveStyle, val delete: DeleteLook, val erase: EraseLook, val page: PageLook, val hit: LibraryHit,
    /** Back the way it went, so it fits the look by itself. */
    val revive: ReviveLook = ReviveLook.REWIND,
) {
    companion object {
        /** Original: hardly moves. Data comes in as bits and turns into tiles; deleted, the tiles go wrong; things stack and step; nothing turns or grows. */
        private val DMG = LookFx(LoadEffect.BITS, PlugLook.BLINK, SendLook.SHORT, BundleLook.HOP, CombineLook.STACK,
            SaveStyle.FOLDER, DeleteLook.CORRUPT, EraseLook.GLITCH, PageLook.SLIDE, LibraryHit.POOF)
        /** Color: the same tiles with more life: lines of colour, each with its own scroll, and merges coloured in as its start-up name is. Still no turning or scaling: it couldn't. */
        private val GBC = LookFx(LoadEffect.DISSOLVE, PlugLook.SPARKLES, SendLook.FULL, BundleLook.SCOOP, CombineLook.PAINT,
            SaveStyle.DROP, DeleteLook.TEAR, EraseLook.WIPE, PageLook.CURTAIN, LibraryHit.BOUNCE)
        /** Advance: sprites that turn and scale: photos shrink onto the phone's screen, and leave for good as a beam of light. */
        private val GBA = LookFx(LoadEffect.ZOOM, PlugLook.CIRCUIT, SendLook.FULL, BundleLook.GULP, CombineLook.SPIN,
            SaveStyle.PHONE, DeleteLook.ZOOM, EraseLook.WARP, PageLook.FADE, LibraryHit.WIGGLE)
        /** Super: always moving. A TV, the mosaic, a vacuum and a scoop for the photos; they bounce onto a pile and go in a puff of smoke, or a cartoon bang for good. */
        private val SGB = LookFx(LoadEffect.MOSAIC, PlugLook.PLUG, SendLook.VACUUM, BundleLook.SCOOP, CombineLook.PILE,
            SaveStyle.DISK, DeleteLook.POOF, EraseLook.EXPLODE, PageLook.MOSAIC, LibraryHit.WIGGLE)
        /** Player: shows off its cubes: they fly in and build the photo, crash and burst into a new one, and it breaks back into them. */
        private val GBP = LookFx(LoadEffect.FLY, PlugLook.RING, SendLook.BITS, BundleLook.SCOOP, CombineLook.BURST,
            SaveStyle.FOLDER, DeleteLook.SHRED, EraseLook.EXPLODE, PageLook.SLIDE, LibraryHit.WIGGLE)
        /** 3DS: playful but smooth: presents, prints flying up out of the screen into one, and tipping over. Prints are paper: for good is the shredder. */
        private val CTR = LookFx(LoadEffect.PRESENT, PlugLook.BUBBLE, SendLook.FULL, BundleLook.HOP, CombineLook.POP,
            SaveStyle.BOOK, DeleteLook.FALL, EraseLook.SHRED, PageLook.SLIDE, LibraryHit.BOUNCE)

        fun of(t: IntroStyle) = when (t) {
            IntroStyle.OFF, IntroStyle.DMG -> DMG; IntroStyle.GBC -> GBC; IntroStyle.GBA -> GBA
            IntroStyle.SGB -> SGB; IntroStyle.GBP -> GBP; IntroStyle.CTR -> CTR
        }
    }
}

/**
 * One effect's setting, stored under [key] by ordinal; nothing stored = the look's own ([own]). A pick that doesn't fit
 * the look you're in ([fits]) stays stored and gives way to the look's own until you're back in one it fits.
 */
internal class FxPick<T : Enum<T>>(private val prefs: SharedPreferences, private val key: String, private val all: List<T>,
                                   private val fits: (T) -> Boolean = { true }, private val own: () -> T) {
    private var stored by mutableStateOf(all.getOrNull(prefs.getInt(key, -1)))
    /** What you picked, if it plays here; null: the look's own. */
    val pick: T? get() = stored?.takeIf(fits)
    val now: T get() = pick ?: own()
    /** What the look you're in plays when nothing else is picked. */
    val lookOwn: T get() = own()
    val custom: Boolean get() = stored != null
    /** null: back to the look's own. */
    fun set(v: T?) { stored = v; prefs.edit().apply { if (v == null) remove(key) else putInt(key, v.ordinal) }.apply() }
    /** To its quickest: Off where it has one. */
    fun off() { all.firstOrNull { it.name == "OFF" }?.let { set(it) } }
}
