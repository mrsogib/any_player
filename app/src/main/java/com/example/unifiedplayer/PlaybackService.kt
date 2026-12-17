package com.example.unifiedplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.PlayerNotificationManager
import java.io.File
import java.util.Locale

/**
 * Owns the player. The activity only attaches/detaches a surface, so leaving the
 * player screen never restarts or delays playback.
 */
class PlaybackService : Service() {
    companion object {
        const val CHANNEL = "any_player_playback"
        const val NOTIF_ID = 42

        @Volatile var nowPlaying: String? = null
        /** set by the 'play in background' button, lasts for the app session */
        @Volatile var bgAllowed = false
        val sessionPlayed: MutableSet<String> = HashSet()
        @Volatile var alive = false

        fun mimeForSub(lowerName: String): String? {
            if (lowerName.endsWith(".srt")) return MimeTypes.APPLICATION_SUBRIP
            if (lowerName.endsWith(".vtt")) return MimeTypes.TEXT_VTT
            if (lowerName.endsWith(".ass") || lowerName.endsWith(".ssa")) return MimeTypes.TEXT_SSA
            return null
        }
    }

    inner class LocalBinder : Binder() {
        fun getService(): PlaybackService = this@PlaybackService
    }

    private val binder = LocalBinder()
    private val h = Handler(Looper.getMainLooper())
    private var bindCount = 0

    lateinit var exo: ExoPlayer
    /** wrapper: play/pause go through fade in/out */
    lateinit var control: Player
    var backgroundMode = false
    var released = false
    var queueStamp = -1L

    private var nm: PlayerNotificationManager? = null
    private var enhancer: LoudnessEnhancer? = null
    private var boostPercent = 0

    override fun onCreate() {
        super.onCreate()
        alive = true
        Prefs.init(this)
        createChannel()
        buildPlayer()
        h.postDelayed(saver, 4000)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildPlayer() {
        val rf = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        exo = ExoPlayer.Builder(this, rf)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(Prefs.bool("headset_pause", true))
            .build()
        exo.setWakeMode(C.WAKE_MODE_NETWORK)
        exo.setSeekParameters(if ("exact" == Prefs.str("seek_mode", "fast"))
            SeekParameters.EXACT else SeekParameters.CLOSEST_SYNC)
        exo.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                releaseEnhancer()
                if (boostPercent > 0) setBoost(boostPercent)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (mediaItem != null) touchPlayed(mediaItem.mediaId)
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
                    && exo.playWhenReady && fadeMs() > 0) {
                    rampVol = 0f
                    beginRamp(1f, null)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && exo.repeatMode == Player.REPEAT_MODE_OFF) {
                    h.postDelayed(endCheck, 400)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    if (pendingFadeIn) { pendingFadeIn = false; beginRamp(1f, null) }
                    startTick()
                }
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                val old = oldPosition.mediaItem
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && old != null) {
                    val id = old.mediaId
                    Prefs.markDone(id, Prefs.getDur(id))
                }
            }
        })

        control = object : ForwardingPlayer(exo) {
            override fun play() { fadePlay() }
            override fun pause() { fadePause() }
            override fun setPlayWhenReady(playWhenReady: Boolean) {
                if (playWhenReady) fadePlay() else fadePause()
            }
        }

        val manager = PlayerNotificationManager.Builder(this, NOTIF_ID, CHANNEL)
            .setMediaDescriptionAdapter(object : PlayerNotificationManager.MediaDescriptionAdapter {
                override fun getCurrentContentTitle(player: Player): CharSequence {
                    return player.mediaMetadata.title ?: "Any Player"
                }

                override fun createCurrentContentIntent(player: Player): PendingIntent? {
                    val i = Intent(this@PlaybackService, PlayerActivity::class.java)
                    i.putExtra("resume", true)
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    return PendingIntent.getActivity(this@PlaybackService, 0, i,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                }

                override fun getCurrentContentText(player: Player): CharSequence? = null

                override fun getCurrentLargeIcon(player: Player, callback: PlayerNotificationManager.BitmapCallback): Bitmap? = null
            })
            .setNotificationListener(object : PlayerNotificationManager.NotificationListener {
                override fun onNotificationPosted(notificationId: Int, notification: Notification, ongoing: Boolean) {
                    if (released) return
                    // ANDROID 12+ FIX: if the phone refuses to start a foreground service while the app is in the
                    // background (ForegroundServiceStartNotAllowedException), playback must continue, not crash.
                    if (ongoing) {
                        try { startForeground(notificationId, notification) }
                        catch (e: Exception) { /* keep playing without the foreground state */ }
                    }
                    else stopForeground(false)
                }

                override fun onNotificationCancelled(notificationId: Int, dismissedByUser: Boolean) {
                    if (released) return
                    stopForeground(true)
                    if (dismissedByUser) stopAll()
                }
            })
            .build()
        manager.setPlayer(control)
        nm = manager
    }

    // ---------------------------------------------------------------- queue

    fun loadQueue() {
        if (released || queueStamp == PlayQueue.stamp) return
        queueStamp = PlayQueue.stamp
        val items = ArrayList<MediaItem>()
        for (i in PlayQueue.uris.indices) items.add(buildItem(i))
        if (items.isEmpty()) return
        val start = Math.max(0, Math.min(PlayQueue.start, items.size - 1))
        val id = items[start].mediaId
        val p = Prefs.getPos(id)
        val d = Prefs.getDur(id)
        val resumable = p > 3000 && (d <= 0 || p < d - 5000)
        // resume_mode: smart = ask only if this file was not played since the app was opened
        val mode = Prefs.str("resume_mode", "smart")
        var startPos = 0L
        pendingResume = 0
        if (resumable) {
            if (mode == "resume") startPos = p
            else if (mode == "start") startPos = 0
            else if (mode == "smart" && sessionPlayed.contains(id)) startPos = p
            else pendingResume = p                       // ask
        }
        exo.setMediaItems(items, start, startPos)
        exo.prepare()
        touchPlayed(id)
        if (pendingResume > 0) {
            // the player screen asks "resume or start over" before playing
            exo.playWhenReady = false
            rampVol = 1f
            exo.volume = 1f
        } else {
            fadePlay()
        }
    }

    fun consumePendingResume(): Long {
        val r = pendingResume
        pendingResume = 0
        return r
    }

    private fun buildItem(i: Int): MediaItem {
        val uri = PlayQueue.uris[i]
        val path = PlayQueue.paths[i]
        val title = PlayQueue.titles[i]
        val b = MediaItem.Builder()
            .setUri(uri)
            .setMediaId(path ?: uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
        if (path != null && Prefs.bool("sub_auto", true)) {
            val subs = findSubs(path)
            if (subs.isNotEmpty()) b.setSubtitleConfigurations(subs)
        }
        return b.build()
    }

    private fun findSubs(path: String): List<MediaItem.SubtitleConfiguration> {
        val out = ArrayList<MediaItem.SubtitleConfiguration>()
        try {
            val f = File(path)
            val dir = f.parentFile ?: return out
            val base = Util.stripExt(f.name).lowercase(Locale.ROOT)
            val list = dir.listFiles() ?: return out
            for (s in list) {
                val n = s.name.lowercase(Locale.ROOT)
                val mime = mimeForSub(n)
                if (mime == null || !n.startsWith(base)) continue
                val noExt = Util.stripExt(n)
                val rest = noExt.substring(Math.min(base.length, noExt.length))
                val lang = if (rest.startsWith(".") && rest.length > 1) rest.substring(1) else null
                val sb = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(s))
                    .setMimeType(mime)
                    .setLabel(s.name)
                if (lang != null) sb.setLanguage(lang)
                if (out.isEmpty()) sb.setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                out.add(sb.build())
            }
        } catch (ignored: Exception) { }
        return out
    }

    fun addSubtitle(uri: Uri, name: String) {
        if (released) return
        val cur = exo.currentMediaItem ?: return
        val mime = mimeForSub(name.lowercase(Locale.ROOT)) ?: MimeTypes.APPLICATION_SUBRIP
        val list = ArrayList<MediaItem.SubtitleConfiguration>()
        val lc = cur.localConfiguration
        if (lc != null) list.addAll(lc.subtitleConfigurations)
        list.add(MediaItem.SubtitleConfiguration.Builder(uri)
            .setMimeType(mime).setLabel(name)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build())
        val idx = exo.currentMediaItemIndex
        val pos = exo.currentPosition
        val pw = exo.playWhenReady
        exo.replaceMediaItem(idx, cur.buildUpon().setSubtitleConfigurations(list).build())
        exo.seekTo(idx, pos)
        exo.playWhenReady = pw
    }

    // ---------------------------------------------------------------- fade
    // Volume = ramp (pause/play/file start) x end-of-file fade-out.

    var pendingResume = 0L
    private var rampVol = 1f
    private var rampFrom = 0f
    private var rampTo = 0f
    private var rampStart = 0L
    private var rampMs = 0
    private var ramping = false
    private var pendingFadeIn = false
    private var fadingOut = false
    private var rampDone: (() -> Unit)? = null

    fun wantsPlay(): Boolean = !released && exo.playWhenReady && !fadingOut

    private fun fadeMs(): Int = Prefs.intStr("fade_ms", 300)

    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (released) return
            val ms = fadeMs()
            if (ramping) {
                val t = if (rampMs <= 0) 1f else (SystemClock.uptimeMillis() - rampStart) / rampMs.toFloat()
                if (t >= 1f) {
                    rampVol = rampTo
                    ramping = false
                    val r = rampDone
                    rampDone = null
                    r?.invoke()
                } else {
                    rampVol = rampFrom + (rampTo - rampFrom) * t
                }
            }
            var endF = 1f
            if (ms > 0 && exo.isPlaying) {
                val dur = exo.duration
                if (dur > 4L * ms) {
                    val rem = dur - exo.currentPosition
                    if (rem >= 0 && rem < ms) endF = rem / ms.toFloat()
                }
            }
            exo.volume = Math.max(0f, Math.min(1f, rampVol * endF))
            if (ramping || exo.isPlaying) h.postDelayed(this, 30)
        }
    }

    private fun startTick() {
        h.removeCallbacks(tick)
        h.post(tick)
    }

    private fun beginRamp(to: Float, done: (() -> Unit)?) {
        rampFrom = rampVol
        rampTo = to
        rampStart = SystemClock.uptimeMillis()
        rampMs = fadeMs()
        ramping = true
        rampDone = done
        startTick()
    }

    private fun cancelFade() {
        ramping = false
        rampDone = null
        pendingFadeIn = false
        fadingOut = false
        h.removeCallbacks(tick)
    }

    private fun fadePlay() {
        if (released) return
        fadingOut = false
        rampDone = null
        if (fadeMs() <= 0) {
            ramping = false
            pendingFadeIn = false
            rampVol = 1f
            exo.volume = 1f
            exo.play()
            startTick()
            return
        }
        ramping = false
        if (!exo.playWhenReady) rampVol = 0f
        exo.volume = rampVol
        val wasPlaying = exo.isPlaying
        pendingFadeIn = true       // the ramp starts when audio really starts
        exo.play()
        if (wasPlaying && pendingFadeIn) {
            pendingFadeIn = false
            beginRamp(1f, null)
        }
        startTick()
    }

    private fun fadePause() {
        if (released) return
        pendingFadeIn = false
        if (fadeMs() <= 0 || !exo.isPlaying) {
            ramping = false
            fadingOut = false
            rampDone = null
            rampVol = 1f
            exo.pause()
            exo.volume = 1f
            return
        }
        fadingOut = true
        beginRamp(0f) {
            exo.pause()
            rampVol = 1f
            fadingOut = false
        }
    }

    // ---------------------------------------------------------------- misc

    fun setBoost(percentOver100: Int) {
        boostPercent = percentOver100
        try {
            if (percentOver100 > 0) {
                var e = enhancer
                if (e == null) {
                    val id = exo.audioSessionId
                    if (id == C.AUDIO_SESSION_ID_UNSET) return
                    e = LoudnessEnhancer(id)
                    e.setEnabled(true)
                    enhancer = e
                }
                e.setTargetGain(percentOver100 * 15)
            } else {
                enhancer?.setTargetGain(0)
            }
        } catch (ex: Exception) {
            releaseEnhancer()
        }
    }

    private fun releaseEnhancer() {
        try { enhancer?.release() } catch (ignored: Exception) { }
        enhancer = null
    }

    fun applyPrefs() {
        if (released) return
        exo.setSeekParameters(if ("exact" == Prefs.str("seek_mode", "fast"))
            SeekParameters.EXACT else SeekParameters.CLOSEST_SYNC)
        exo.setHandleAudioBecomingNoisy(Prefs.bool("headset_pause", true))
    }

    fun setVideoEnabled(on: Boolean) {
        if (released) return
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !on).build()
    }

    private fun touchPlayed(id: String?) {
        if (id == null) return
        nowPlaying = id
        sessionPlayed.add(id)
        Prefs.setPlayedAt(id, System.currentTimeMillis())
        if (id.startsWith("/")) Prefs.putStr("last_path", id)
    }

    fun saveNow() {
        if (released) return
        val mi = exo.currentMediaItem ?: return
        val pos = exo.currentPosition
        val dur = exo.duration
        if (dur <= 0) return
        if (pos > dur - 3000) { Prefs.markDone(mi.mediaId, dur); return }
        Prefs.savePos(mi.mediaId, pos, dur)
    }

    private val saver: Runnable = object : Runnable {
        override fun run() {
            if (released) return
            saveNow()
            h.postDelayed(this, 4000)
        }
    }

    fun stopAll() {
        if (released) return
        saveNow()
        released = true
        alive = false
        nowPlaying = null
        cancelFade()
        h.removeCallbacksAndMessages(null)
        nm?.setPlayer(null)
        releaseEnhancer()
        exo.release()
        stopForeground(true)
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!released && !exo.playWhenReady) stopAll()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        alive = false
        nowPlaying = null
        if (!released) {
            saveNow()
            released = true
            h.removeCallbacksAndMessages(null)
            nm?.setPlayer(null)
            releaseEnhancer()
            exo.release()
        }
        super.onDestroy()
    }

    // when everything has played and no player screen is open, stop instead of leaving an empty player
    private val endCheck: Runnable = object : Runnable {
        override fun run() {
            if (!released && bindCount <= 0 && exo.playbackState == Player.STATE_ENDED) stopAll()
        }
    }

    override fun onBind(intent: Intent?): IBinder? { bindCount++; return binder }

    override fun onUnbind(intent: Intent?): Boolean {
        bindCount--
        if (!released && bindCount <= 0 && exo.playbackState == Player.STATE_ENDED) stopAll()
        return false
    }
}
