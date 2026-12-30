package dev.oddgadgets.handheldstudio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/** What comes after the last song: nothing, the first one, or the same song every time. */
enum class Repeat { OFF, ALL, ONE }

/** The order songs play in: the list they were started from, or only the ones that belong with it, mixed up or not. Mixed up, it stays the same order until a song is picked by hand. */
class PlayOrder(private val all: List<Pair<String, Tune>>, private val shuffle: Boolean, private val album: Boolean, /** The one it began with, and what the mix is made from. */ private val first: String, private val seed: Long) {
    /** What plays with [now] in it. */
    fun around(now: String): List<Pair<String, Tune>> {
        val it = all.firstOrNull { it.first == now } ?: return emptyList(); val mine = albumOf(it)
        val l = if (album) all.filter { x -> albumOf(x) == mine } else all
        if (!shuffle) return l
        val (head, rest) = l.partition { x -> x.first == first }; return head + rest.shuffled(kotlin.random.Random(seed))
    }
    /** The one after [now] when that's over; null at the end. */
    fun after(now: String, repeat: Repeat): Pair<String, Tune>? { val l = around(now); val i = l.indexOfFirst { it.first == now }; if (i < 0) return null
        return if (repeat == Repeat.ONE) l[i] else l.getOrNull(i + 1) ?: if (repeat == Repeat.ALL) l[0] else null }
    /** [by] places further, round the ends. */
    fun skip(now: String, by: Int): Pair<String, Tune>? { val l = around(now); val i = l.indexOfFirst { it.first == now }; return if (i < 0) null else l[Math.floorMod(i + by, l.size)] }
    companion object {
        /** What [song] belongs with: the others in its file, of its game, or else those made with the same program in the same place. */
        fun albumOf(song: Pair<String, Tune>): String = song.first.let { key -> if ('#' in key) key.substringBeforeLast('#') else song.second.album?.let { "album:$it" } ?: "${key.substringBefore(':')}:${song.second.program}" }
    }
}

/** A playlist is played as it was put together: "Album only" is for the rest. */
internal val CamViewModel.playOrder get() = PlayOrder(playQueue, songShuffle, songAlbum && playingList == null, playFirst, playSeed)
fun CamViewModel.turnShuffle() { songShuffle = !songShuffle; playingSong?.let(::beginOrder); prefs.edit().putBoolean("songShuffle", songShuffle).apply(); sfx(Sfx.CLICK) }
fun CamViewModel.turnRepeat() { songRepeat = Repeat.entries[(songRepeat.ordinal + 1) % Repeat.entries.size]; prefs.edit().putString("songRepeat", songRepeat.name).apply(); sfx(Sfx.CLICK) }
fun CamViewModel.turnAlbum() { songAlbum = !songAlbum; prefs.edit().putBoolean("songAlbum", songAlbum).apply(); sfx(Sfx.CLICK) }
/** How often a song that starts over goes round before the next. */
fun CamViewModel.pickLoops(n: Int) { songLoops = n; prefs.edit().putInt("songLoops", n).apply(); sfx(Sfx.CLICK) }
/** Whether [key] ends by itself: not when it's the one to go on with, nor a song being made. */
internal fun CamViewModel.endsItself(key: String) = sleepSong || songRepeat != Repeat.ONE && playQueue.any { it.first == key } && playOrder.after(key, songRepeat)?.first != key

/** Stops the music after [minutes], quieter and quieter at the end; or, with [song], when this one is over; neither: goes on. */
fun CamViewModel.sleepAfter(minutes: Int = 0, song: Boolean = false) { sfx(Sfx.CLICK); sleepOff(); sleepSong = song; if (minutes <= 0) return
    val end = android.os.SystemClock.elapsedRealtime() + minutes * 60_000L; sleepLeft = minutes
    sleepJob = viewModelScope.launch { var idle = 0L
        while (true) { val now = android.os.SystemClock.elapsedRealtime(); val left = end - now; if (left <= 0) break
            sleepLeft = ((left + 59_999) / 60_000).toInt(); sleepGain = (left / 10_000f).coerceAtMost(1f)
            // Nothing plays any more: there's nothing left to stop.
            if (playingSong != null) idle = now else if (idle > 0 && now - idle > 20_000) { sleepOff(); return@launch }
            kotlinx.coroutines.delay(if (left < 11_000) 100 else 1000) }
        stopSong(); sleepOff() } }
private fun CamViewModel.sleepOff() { val j = sleepJob; sleepJob = null; sleepLeft = 0; sleepSong = false; sleepGain = 1f; j?.cancel() }
/** Stopped by hand: the timer goes too. */
fun CamViewModel.endSongs() { stopSong(); sleepOff() }
/** A new mix, from [key] on. */
internal fun CamViewModel.beginOrder(key: String) { playFirst = key; playSeed = System.nanoTime() }

/** Holds what's playing, or goes on with it. */
fun CamViewModel.pauseSong(on: Boolean = !songPaused) { if (playingSong == null || on == songPaused) return
    songPaused = on; songTrack?.let { t -> runCatching { if (on) t.pause() else t.play() } } }

/** Android's own controls (its notification, the lock screen, headphones) go along with the songs of a list; not with one being made. */
internal fun CamViewModel.followSongs() {
    SongService.remote = { k -> viewModelScope.launch { when (k) { SongService.PLAY -> pauseSong(false); SongService.PAUSE -> pauseSong(true); SongService.TOGGLE -> pauseSong(); SongService.NEXT -> skipSong(1); SongService.BEFORE -> skipSong(-1); SongService.STOP -> endSongs() } } }
    viewModelScope.launch { snapshotFlow { val key = playingSong; val t = playingTune
        if (key == null || t == null || playQueue.none { it.first == key }) null else SongService.Now(key, playingName, t.album ?: t.by ?: tr(t.program), t.seconds, !songPaused, canSkip) }.collect { now ->
        if (now == null) { // Between two songs there's nothing for a moment.
            kotlinx.coroutines.delay(300); if (playingSong == null || playQueue.none { it.first == playingSong }) SongService.stop(ctx)
        } else SongService.show(ctx, now, playedSecs) } }
}

/** Keeps songs going with the screen off or another app in front, and gives Android's media controls something to hold. The playing itself is [playSong]'s. */
class SongService : Service() {
    class Now(val key: String, val name: String, val album: String, val seconds: Double?, val plays: Boolean, val skips: Boolean) {
        override fun equals(other: Any?) = other is Now && key == other.key && name == other.name && plays == other.plays && skips == other.skips
        override fun hashCode() = key.hashCode()
    }
    private var session: MediaSession? = null; private var lock: PowerManager.WakeLock? = null; private var focus: AudioFocusRequest? = null
    /** Held by a call or another app, not by hand: it goes on after. */
    private var held = false
    private val audio get() = getSystemService(AudioManager::class.java)
    /** The headphones came out. */
    private val unplugged = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { remote?.invoke(PAUSE) } }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate()
        session = MediaSession(this, "songs").apply { setCallback(object : MediaSession.Callback() {
            override fun onPlay() { remote?.invoke(PLAY) }
            override fun onPause() { remote?.invoke(PAUSE) }
            override fun onSkipToNext() { remote?.invoke(NEXT) }
            override fun onSkipToPrevious() { remote?.invoke(BEFORE) }
            override fun onStop() { remote?.invoke(STOP) } }); isActive = true }
        lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Handheld Studio:songs").apply { setReferenceCounted(false) }
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unplugged, filter, RECEIVER_NOT_EXPORTED) else registerReceiver(unplugged, filter)
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { remote?.invoke(it) }
        val n = now
        // Android wants to see the notification first, then it can stop.
        try { val note = notification(n)
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, note) } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }
        running = this
        if (n == null) stopSelf() else follow(n)
        return START_NOT_STICKY
    }
    /** What the controls show, and whether we have the sound. */
    private fun follow(n: Now) { val s = session ?: return
        s.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, tr(n.name)).putString(MediaMetadata.METADATA_KEY_ARTIST, n.album).putString(MediaMetadata.METADATA_KEY_ALBUM, n.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, n.seconds?.let { (it * 1000).toLong() } ?: -1L).build())
        val can = PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP or if (n.skips) PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS else 0L
        s.setPlaybackState(PlaybackState.Builder().setActions(can).setState(if (n.plays) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, (at * 1000).toLong(), if (n.plays) 1f else 0f).build())
        if (n.plays) { held = false; lock?.acquire(30 * 60_000L); listen() } else lock?.let { if (it.isHeld) it.release() }
    }
    private fun listen() { if (focus != null) return
        val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { c -> when (c) {
                AudioManager.AUDIOFOCUS_LOSS -> { focus = null; held = false; remote?.invoke(PAUSE) }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (now?.plays == true) { remote?.invoke(PAUSE); held = true }
                AudioManager.AUDIOFOCUS_GAIN -> if (held) { held = false; remote?.invoke(PLAY) } } }.build()
        if (audio.requestAudioFocus(f) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = f }
    override fun onDestroy() { if (running === this) running = null
        runCatching { unregisterReceiver(unplugged) }; focus?.let { audio.abandonAudioFocusRequest(it) }; lock?.let { if (it.isHeld) it.release() }; session?.release(); session = null; super.onDestroy() }

    private fun notification(n: Now?): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, tr("Songs"), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        fun act(what: String, label: String, icon: Int) = Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), tr(label),
            PendingIntent.getService(this, 0, Intent(this, SongService::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE)).build()
        val b = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_cam).setContentTitle(tr(n?.name ?: APP_NAME)).setContentText(n?.album).setContentIntent(open).setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(n?.plays == true).setShowWhen(false)
        if (n == null) return b.build()
        if (n.skips) b.addAction(act(BEFORE, "Previous", android.R.drawable.ic_media_previous))
        b.addAction(act(TOGGLE, if (n.plays) "Pause" else "Play", if (n.plays) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play))
        if (n.skips) b.addAction(act(NEXT, "Next", android.R.drawable.ic_media_next))
        return b.setStyle(Notification.MediaStyle().setMediaSession(session?.sessionToken).setShowActionsInCompactView(*IntArray(if (n.skips) 3 else 1) { it })).build()
    }

    companion object {
        const val PLAY = "play"; const val PAUSE = "pause"; const val TOGGLE = "toggle"; const val NEXT = "next"; const val BEFORE = "before"; const val STOP = "stop"
        private const val CHANNEL = "songs"; private const val ID = 43
        /** Does what a button says. */
        @Volatile internal var remote: ((String) -> Unit)? = null
        private var now: Now? = null; private var at = 0.0; private var running: SongService? = null
        internal fun show(ctx: Context, n: Now, played: Double) { now = n; at = played; val s = running
            try { if (s == null) ctx.startForegroundService(Intent(ctx, SongService::class.java)) else { s.follow(n); s.getSystemService(NotificationManager::class.java).notify(ID, s.notification(n)) } } catch (_: Exception) {} }
        internal fun stop(ctx: Context) { if (now == null) return; now = null; if (running != null) ctx.stopService(Intent(ctx, SongService::class.java)) }
    }
}
