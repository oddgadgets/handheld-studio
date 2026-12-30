package dev.oddgadgets.handheldstudio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The song LSDj works on as it was before, for when something's gone that shouldn't be: looked at every half minute while it runs. */
class LsdjPast {
    /** [at] in milliseconds; [song]: LSDj's working song. */
    class Moment(val at: Long, val song: ByteArray)
    /** The oldest first. */
    var moments by mutableStateOf(emptyList<Moment>()); private set
    @Synchronized fun clear() { moments = emptyList() }
    /** [save] as it is at [now]; kept when the song isn't the same as the last time. With a lot of them the closest together make room, never the first. */
    @Synchronized fun see(save: ByteArray, now: Long) {
        val last = moments.lastOrNull()?.song
        if (last != null && last.indices.none { last[it] != save[it] && it !in CLOCKS }) return
        var l = moments + Moment(now, save.copyOf(LsdjSave.SONG))
        if (l.size > MOST) l = l - l[(1 until l.size - 1).minBy { l[it + 1].at - l[it - 1].at }]
        moments = l
    }
    companion object { const val MOST = 40
        /** The minutes it counts by itself: worked and total. */ private val CLOCKS = setOf(0x3FB3, 0x3FB8) }
}
