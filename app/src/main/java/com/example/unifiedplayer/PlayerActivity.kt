package com.example.unifiedplayer

import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

class PlayerActivity : Activity() {
    companion object {
        private const val REQ_SUB = 11
        // presets: fit, crop, stretch, 100 % (1 video pixel = 1 screen pixel; falls back to fit if larger than the screen)
        private val RESIZE = intArrayOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            AspectRatioFrameLayout.RESIZE_MODE_FILL, AspectRatioFrameLayout.RESIZE_MODE_FIT)
        private val RESIZE_NAMES = arrayOf("Fit to screen", "Crop to screen", "Stretch to screen", "100%")
        private const val PRESET_100 = 3

        private val SC_KEYS = arrayOf("timer", "ab", "speed", "repeat", "bg", "info", "settings")
        private val SC_NAMES = arrayOf("Sleep timer", "A-B repeat", "Playback speed", "Repeat mode",
            "Play in background", "Properties", "Settings")
        private val SC_ACTION = intArrayOf(2, 4, 1, 3, 5, 6, 8)
        private val SC_ICON = intArrayOf(R.drawable.ic_timer, 0, 0, R.drawable.ic_repeat,
            R.drawable.ic_headset, R.drawable.ic_info, R.drawable.ic_settings)

        private fun trackLabel(f: Format, idx: Int): String {
            val sb = StringBuilder()
            val label = f.label
            val lang = f.language
            if (label != null) sb.append(label)
            else if (lang != null && lang != "und") sb.append(Locale(lang).displayLanguage)
            else sb.append("Track ").append(idx + 1)
            if (f.channelCount > 0) sb.append(" · ").append(f.channelCount).append(" ch")
            val m = f.sampleMimeType
            if (m != null) {
                val s = m.indexOf('/')
                sb.append(" · ").append(if (s >= 0) m.substring(s + 1) else m)
            }
            return sb.toString()
        }
    }

    private var service: PlaybackService? = null
    private var bound = false
    private var player: Player? = null
    private lateinit var playerView: PlayerView
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private lateinit var buffering: View
    private lateinit var btnPlay: ImageButton
    private lateinit var btnLock: ImageButton
    private lateinit var btnUnlock: ImageButton
    private lateinit var titleView: TextView
    private lateinit var timeCur: TextView
    private lateinit var timeTotal: TextView
    private lateinit var osd: TextView
    private lateinit var audioHint: TextView
    private var speedChip: TextView? = null
    private var abView: TextView? = null
    private lateinit var shortcutRow: LinearLayout
    private var bgBtn: ImageButton? = null
    private lateinit var seek: SeekBar
    private val h = Handler(Looper.getMainLooper())

    private var locked = false
    private var dragging = false
    private var screenOff = false
    private var pipActive = false
    private var pipClosed = false
    private var resumedNow = false
    private var loopA = -1L
    private var loopB = -1L
    private var resizeIdx = 0
    private var zoom = 1f
    private var volLevel = 0f
    private var bright = -1f
    private var brightPos = -1f
    private var multiTouch = false
    private var maxVol = 1
    private lateinit var am: AudioManager
    private var orient = "video"
    private var gMode = 0           // 0 none, 1 seek, 2 brightness, 3 volume, -1 ignored
    private var gStart = 0L
    private var gTarget = 0L
    private var gLastRawY = 0f
    private var sleepRun: Runnable? = null
    private var sleepAtEnd = false

    private val hideRun = Runnable { hideControls() }
    private val hideOsd = Runnable { osd.visibility = View.GONE }
    private val hideUnlock = Runnable { btnUnlock.visibility = View.GONE }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { screenOff = true }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            val s = (b as PlaybackService.LocalBinder).getService()
            service = s
            s.backgroundMode = false
            s.loadQueue()
            s.setVideoEnabled(true)
            attachPlayer()
            checkResume()
        }
        override fun onServiceDisconnected(n: ComponentName?) { service = null }
    }

    // ------------------------------------------------------------------ life

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Prefs.init(this)
        setContentView(R.layout.activity_player)

        playerView = findViewById(R.id.player_view)
        topBar = findViewById(R.id.top_bar)
        bottomBar = findViewById(R.id.bottom_bar)
        buffering = findViewById(R.id.buffering)
        btnPlay = findViewById(R.id.btn_play)
        btnLock = findViewById(R.id.btn_lock)
        btnUnlock = findViewById(R.id.btn_unlock)
        titleView = findViewById(R.id.title)
        timeCur = findViewById(R.id.time_cur)
        timeTotal = findViewById(R.id.time_total)
        osd = findViewById(R.id.osd)
        audioHint = findViewById(R.id.audio_hint)
        seek = findViewById(R.id.seekbar)
        shortcutRow = findViewById(R.id.shortcut_row)

        am = getSystemService(AUDIO_SERVICE) as AudioManager
        maxVol = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        volLevel = am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / maxVol
        orient = Prefs.str("orientation", "video")
        applyOrientation(null)
        if (Prefs.bool("keep_on", true)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setupButtons()
        setupGestures()
        buildShortcuts()
        findViewById<View>(R.id.root_view).setOnApplyWindowInsetsListener { _, insets ->
            var l = insets.systemWindowInsetLeft
            var t = insets.systemWindowInsetTop
            var r = insets.systemWindowInsetRight
            var bt = insets.systemWindowInsetBottom
            if (Build.VERSION.SDK_INT >= 28) {
                val dc = insets.displayCutout
                if (dc != null) {
                    l = Math.max(l, dc.safeInsetLeft)
                    t = Math.max(t, dc.safeInsetTop)
                    r = Math.max(r, dc.safeInsetRight)
                    bt = Math.max(bt, dc.safeInsetBottom)
                }
            }
            topBar.setPadding(l + Util.dp(this, 8), t, r + Util.dp(this, 8), Util.dp(this, 24))
            bottomBar.setPadding(l + Util.dp(this, 16), Util.dp(this, 28), r + Util.dp(this, 16), bt + Util.dp(this, 8))
            insets
        }
        if (Build.VERSION.SDK_INT >= 28) {
            val wl = window.attributes
            wl.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = wl
        }
        applySystemUi(true)
        registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        handleIntent(intent)

        val si = Intent(this, PlaybackService::class.java)
        startService(si)
        bound = bindService(si, conn, BIND_AUTO_CREATE)
        showControls()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
        val s = service
        if (s != null && !s.released) {
            s.backgroundMode = false
            s.loadQueue()
            attachPlayer()
            checkResume()
        }
    }

    private fun handleIntent(`in`: Intent?) {
        if (`in` == null || Intent.ACTION_VIEW != `in`.action || `in`.data == null) return
        val u = `in`.data ?: return
        val path = if ("file" == u.scheme) u.path else null
        var name: String? = null
        if ("content" == u.scheme) {
            var c: android.database.Cursor? = null
            try {
                c = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                if (c != null && c.moveToFirst()) name = c.getString(0)
            } catch (ignored: Exception) {
            } finally { c?.close() }
        }
        if (name == null) name = u.lastPathSegment ?: u.toString()
        PlayQueue.setSingle(u.toString(), path, name)
    }

    override fun onStart() {
        super.onStart()
        screenOff = false
        val s = service
        if (s != null && !s.released) {
            s.setVideoEnabled(true)
            s.applyPrefs()
            attachPlayer()
        }
    }

    override fun onResume() {
        super.onResume()
        resumedNow = true
        pipClosed = false
    }

    override fun onPause() {
        super.onPause()
        resumedNow = false
    }

    override fun onStop() {
        super.onStop()
        val s = service
        val p = player
        if (s != null && !s.released && p != null && !isFinishing) {
            if (pipClosed && !screenOff) {
                // the picture-in-picture window was dismissed: stop playback
                pipClosed = false
                p.pause()
                finish()
            } else {
                val home = Prefs.str("on_home", "play")
                val keep: Boolean = if (s.backgroundMode || PlaybackService.bgAllowed) true
                else if (screenOff) "play" == Prefs.str("on_screen_off", "play")
                else "play" == home || "pip" == home
                if (!keep) p.pause()
                else s.setVideoEnabled(false)
                s.saveNow()
            }
        }
        playerView.player = null
    }

    // ------------------------------------------------ picture-in-picture (Home key only)

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val p = player
        val s = service
        if ("pip" == Prefs.str("on_home", "play") && p != null && s != null
            && !s.released && p.playWhenReady && p.videoSize.width > 0) {
            if (Util.pipAllowed(this)) enterPip()
            else Toast.makeText(this, "Allow picture-in-picture for Any Player in Settings", Toast.LENGTH_LONG).show()
        }
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT < 26) return
        val p = player ?: return
        try {
            val vs = p.videoSize
            var w = if (vs.width > 0) vs.width else 16
            var hh = if (vs.height > 0) vs.height else 9
            val ratio = w / hh.toFloat()
            if (ratio > 2.39f) { w = 239; hh = 100 }
            else if (ratio < 0.42f) { w = 42; hh = 100 }
            hideControls()
            enterPictureInPictureMode(PictureInPictureParams.Builder()
                .setAspectRatio(Rational(w, hh)).build())
        } catch (e: Exception) {
            Toast.makeText(this, "Picture-in-picture failed", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pipActive = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            hideControls()
        } else {
            pipClosed = true
            h.postDelayed({ if (resumedNow) pipClosed = false }, 500)
            showControls()
        }
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        try { unregisterReceiver(screenReceiver) } catch (ignored: Exception) { }
        player?.removeListener(listener)
        val s = service
        if (s != null && !s.released && isFinishing && !s.backgroundMode) s.stopAll()
        if (bound) { try { unbindService(conn) } catch (ignored: Exception) { } ; bound = false }
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySystemUi(topBar.visibility == View.VISIBLE)
    }

    // The window always extends under the status/navigation bars (and the notch), so showing or
    // hiding the bars never moves or resizes the video frame.
    private fun applySystemUi(show: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val c = window.insetsController
            if (c != null) {
                c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (show) c.show(WindowInsets.Type.systemBars())
                else c.hide(WindowInsets.Type.systemBars())
            }
        } else {
            val base = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            val flags = if (show) base else base or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = flags
        }
    }

    override fun onBackPressed() {
        if (locked) { osd("Locked"); return }
        val s = service
        val p = player
        if (("background" == Prefs.str("on_exit", "stop") || PlaybackService.bgAllowed) && s != null
            && p != null && p.playWhenReady) {
            s.backgroundMode = true
            Toast.makeText(this, "Playing in background", Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val step = 100f / maxVol
            volLevel += if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) step else -step
            applyVolume()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    // ------------------------------------------------------------- attach

    // Ask "resume or start over" only for the first file of a new play request.
    private fun checkResume() {
        val s = service
        val p = player
        if (s == null || s.released || p == null) return
        val pr = s.consumePendingResume()
        if (pr <= 0) return
        AlertDialog.Builder(this).setTitle("Resume playback")
            .setMessage("Continue from " + Util.time(pr) + "?")
            .setCancelable(false)
            .setPositiveButton("Resume") { _, _ -> p.seekTo(pr); p.play() }
            .setNegativeButton("Start over") { _, _ -> p.seekTo(0); p.play() }
            .show()
    }

    private fun attachPlayer() {
        val s = service
        if (s == null || s.released) return
        val p = s.control
        player = p
        playerView.player = p
        p.removeListener(listener)
        p.addListener(listener)
        applySubtitleStyle()
        playerView.resizeMode = RESIZE[resizeIdx]
        applyZoom()
        updatePlayIcon()
        updateTitle()
        updateSpeedChip()
        buffering.visibility = if (p.playbackState == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
        h.removeCallbacks(ticker)
        h.post(ticker)
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) { updatePlayIcon() }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) { updateSpeedChip() }

        override fun onPlaybackStateChanged(playbackState: Int) {
            buffering.visibility = if (playbackState == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
            val p = player
            if (playbackState == Player.STATE_ENDED && p != null && p.repeatMode == Player.REPEAT_MODE_OFF) finish()
            updatePlayIcon()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            updateTitle()
            loopA = -1; loopB = -1
            updateAbChip()
            val p = player
            if (sleepAtEnd && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && p != null) {
                p.pause()
                sleepAtEnd = false
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if ("video" == orient) applyOrientation(videoSize)
            applyZoom()
        }

        override fun onTracksChanged(tracks: Tracks) {
            var hasVideo = false
            for (g in tracks.groups) {
                if (g.type == C.TRACK_TYPE_VIDEO && g.length > 0) hasVideo = true
            }
            audioHint.visibility = if (hasVideo) View.GONE else View.VISIBLE
        }

        override fun onPlayerError(error: PlaybackException) {
            val c = error.errorCode
            val msg: String = if (c == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || c == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)
                "Can't reach the server. Check your internet connection."
            else if (c == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
                "The server refused this link (it may need a login or may have expired)."
            else if (c == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
                || c == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                || c == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED
                || c == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED)
                "This link is not a playable video file (it may be a web page)."
            else if (c == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || c == PlaybackException.ERROR_CODE_DECODING_FAILED
                || c == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                || c == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES)
                "This phone can't decode this video or audio format."
            else "Can't play: " + error.errorCodeName
            Toast.makeText(this@PlayerActivity, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun updateTitle() {
        val p = player ?: return
        val mi = p.currentMediaItem
        val t: CharSequence = mi?.mediaMetadata?.title ?: ""
        titleView.text = t
        audioHint.text = t
    }

    private fun updatePlayIcon() {
        val s = service
        btnPlay.setImageResource(if (s != null && s.wantsPlay()) R.drawable.ic_pause else R.drawable.ic_play)
    }

    private val ticker: Runnable = object : Runnable {
        override fun run() {
            val p = player
            val s = service
            if (p == null || s == null || s.released) return
            val pos = p.currentPosition
            var dur = p.duration
            if (dur < 0) dur = 0
            if (!dragging) {
                seek.max = dur.toInt()
                seek.progress = pos.toInt()
                timeCur.text = Util.time(pos)
            }
            timeTotal.text = Util.time(dur)
            if (loopA >= 0 && loopB > loopA && pos >= loopB) p.seekTo(loopA)
            h.postDelayed(this, 300)
        }
    }

    // ------------------------------------------------------------ controls

    private fun showControls() {
        if (locked || pipActive) return
        topBar.visibility = View.VISIBLE
        bottomBar.visibility = View.VISIBLE
        applySystemUi(true)
        h.removeCallbacks(hideRun)
        h.postDelayed(hideRun, 4000)
    }

    private fun hideControls() {
        topBar.visibility = View.GONE
        bottomBar.visibility = View.GONE
        applySystemUi(false)
    }

    private fun toggleControls() {
        if (topBar.visibility == View.VISIBLE) hideControls() else showControls()
    }

    private fun setLocked(l: Boolean) {
        locked = l
        if (l) {
            hideControls()
            btnUnlock.visibility = View.GONE
            osd("Locked")
        } else {
            btnUnlock.visibility = View.GONE
            showControls()
            osd("Unlocked")
        }
    }

    private fun osd(t: String) {
        osd.text = t
        osd.visibility = View.VISIBLE
        h.removeCallbacks(hideOsd)
        h.postDelayed(hideOsd, 900)
    }

    private fun togglePlay() {
        val s = service
        val p = player
        if (s == null || p == null) return
        if (s.wantsPlay()) p.pause()
        else {
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
            p.play()
        }
        updatePlayIcon()
    }

    private fun setupButtons() {
        findViewById<View>(R.id.btn_back).setOnClickListener { onBackPressed() }
        btnPlay.setOnClickListener { togglePlay(); showControls() }
        findViewById<View>(R.id.btn_prev).setOnClickListener {
            val p = player
            if (p != null) {
                if (p.currentPosition > 3000 || !p.hasPreviousMediaItem()) p.seekTo(0)
                else p.seekToPreviousMediaItem()
                showControls()
            }
        }
        findViewById<View>(R.id.btn_next).setOnClickListener {
            val p = player
            if (p != null && p.hasNextMediaItem()) p.seekToNextMediaItem()
            showControls()
        }
        btnLock.setOnClickListener { setLocked(true) }
        btnUnlock.setOnClickListener { setLocked(false) }
        findViewById<View>(R.id.btn_aspect).setOnClickListener {
            resizeIdx = (resizeIdx + 1) % RESIZE.size
            playerView.resizeMode = RESIZE[resizeIdx]
            zoom = 1f
            applyZoom()
            osd(if (resizeIdx == PRESET_100 && fitScale() <= 1f)
                "100% is larger than the screen: fit to screen" else RESIZE_NAMES[resizeIdx])
            showControls()
        }
        findViewById<View>(R.id.btn_rotate).setOnClickListener {
            val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            orient = if (land) "portrait" else "landscape"
            applyOrientation(player?.videoSize)
            osd(if (land) "Portrait" else "Landscape")
            showControls()
        }
        playerView.addOnLayoutChangeListener { _, nl, nt, nr, nb, ol, ot, orr, ob ->
            if (resizeIdx == PRESET_100 && (nr - nl != orr - ol || nb - nt != ob - ot)) applyZoom()
        }
        findViewById<View>(R.id.btn_audio).setOnClickListener { trackDialog(C.TRACK_TYPE_AUDIO) }
        findViewById<View>(R.id.btn_sub).setOnClickListener { trackDialog(C.TRACK_TYPE_TEXT) }
        findViewById<View>(R.id.btn_more).setOnClickListener { v -> showMenu(v) }

        // Timeline: put a finger anywhere on the slider and slide. The position moves relative to the
        // finger (no jump to where you touched). Slide the finger upward for finer, slower scrubbing.
        // A quick tap still jumps to the tapped point.
        val density = resources.displayMetrics.density
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        val st = FloatArray(4)          // 0 position ms, 1 last raw x, 2 down raw x, 3 down raw y
        val moved = BooleanArray(1)
        seek.setOnTouchListener { v, ev ->
            val p = player ?: return@setOnTouchListener true
            val dur = Math.max(0L, p.duration)
            val trackW = Math.max(1, seek.width - seek.paddingLeft - seek.paddingRight)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    moved[0] = false
                    st[0] = p.currentPosition.toFloat()
                    st[1] = ev.rawX
                    st[2] = ev.rawX
                    st[3] = ev.rawY
                    h.removeCallbacks(hideRun)
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - st[1]
                    st[1] = ev.rawX
                    if (!moved[0] && Math.abs(ev.rawX - st[2]) > slop) moved[0] = true
                    if (moved[0]) {
                        val up = Math.max(0f, st[3] - ev.rawY)
                        val factor = 1f / (1f + up / (40f * density))
                        st[0] = Math.max(0f, Math.min(dur.toFloat(), st[0] + dx / trackW * dur * factor))
                        seek.max = dur.toInt()
                        seek.progress = st[0].toInt()
                        timeCur.text = Util.time(st[0].toLong())
                        osd(Util.time(st[0].toLong()) + (if (factor < 0.95f)
                            "\nfine scrub x" + String.format(Locale.US, "%.2f", factor) else ""))
                    }
                }
                MotionEvent.ACTION_UP -> {
                    dragging = false
                    if (!moved[0]) {
                        val f = (ev.x - seek.paddingLeft) / trackW
                        st[0] = Math.max(0f, Math.min(1f, f)) * dur
                    }
                    p.seekTo(st[0].toLong())
                    seek.progress = st[0].toInt()
                    showControls()
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    showControls()
                }
            }
            true
        }
    }

    private fun applyOrientation(vs: VideoSize?) {
        val req = if ("sensor" == orient) ActivityInfo.SCREEN_ORIENTATION_SENSOR
        else if ("landscape" == orient) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else if ("portrait" == orient) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        else if (vs != null && vs.width > 0 && vs.height > 0)
            (if (vs.width >= vs.height) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT)
        else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        requestedOrientation = req
    }

    // ------------------------------------------------------------- gestures

    private fun setupGestures() {
        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (locked || player == null) return true
                togglePlay()
                val s = service
                osd(if (s != null && s.wantsPlay()) "Play" else "Pause")
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (locked) {
                    btnUnlock.visibility = View.VISIBLE
                    h.removeCallbacks(hideUnlock)
                    h.postDelayed(hideUnlock, 2500)
                } else toggleControls()
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                val p = player
                if (locked || p == null || e1 == null) return false
                // absolute screen coordinates: the video frame moving must never change the values
                val w = Math.max(1, resources.displayMetrics.widthPixels)
                val hh = Math.max(1, resources.displayMetrics.heightPixels)
                val rdy = gLastRawY - e2.rawY
                gLastRawY = e2.rawY
                if (gMode == 0) {
                    if (Math.abs(e2.rawX - e1.rawX) > Math.abs(e2.rawY - e1.rawY)) {
                        gMode = if (Prefs.bool("g_seek", true)) 1 else -1
                        gStart = p.currentPosition
                    } else {
                        val fx = e1.rawX / w
                        gMode = if (fx >= 0.35f && fx <= 0.65f) -1            // middle 30 %: no brightness/volume
                        else if (fx < 0.35f) (if (Prefs.bool("g_brightness", true)) 2 else -1)
                        else (if (Prefs.bool("g_volume", true)) 3 else -1)
                    }
                }
                if (gMode == 1) {
                    val dxTotal = e2.rawX - e1.rawX
                    val delta = (dxTotal / w * Prefs.intStr("seek_swipe", 90) * 1000L).toLong()
                    val dur = Math.max(0L, p.duration)
                    gTarget = Math.max(0L, Math.min(gStart + delta, dur))
                    osd((if (delta >= 0) "+" else "-") + Util.time(Math.abs(delta)) + "\n" + Util.time(gTarget))
                } else if (gMode == 2) {
                    adjustBrightness(rdy / hh)
                } else if (gMode == 3) {
                    volLevel += rdy * 100f / (hh * 0.8f)
                    applyVolume()
                }
                return true
            }
        })
        val sg = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (locked || !Prefs.bool("g_zoom", true)) return false
                val bf = baseFrame() ?: return false
                // smallest: the frame keeps at least a quarter of the screen width (or height, whichever
                // is reached first for a differently shaped video); largest: no limit (40x only stops a crash)
                val minZoom = Math.min(1f, Math.min((playerView.width / 4f) / bf[0],
                    (playerView.height / 4f) / bf[1]))
                zoom = Math.max(minZoom, Math.min(40f, zoom * detector.scaleFactor))
                applyZoom()
                val abs = bf[2] * zoom                       // screen pixels per video pixel
                osd("Zoom " + Math.round(abs * abs * 100f) + "%")   // percentage of the video's pixel AREA
                return true
            }
        })
        playerView.setOnTouchListener { _, ev ->
            val a = ev.actionMasked
            if (a == MotionEvent.ACTION_DOWN) { multiTouch = false; gLastRawY = ev.rawY }
            if (!multiTouch && (ev.pointerCount > 1 || a == MotionEvent.ACTION_POINTER_DOWN)) {
                // a second finger touched: drop every one-finger gesture until all fingers are up
                multiTouch = true
                gMode = -1
                val c = MotionEvent.obtain(ev)
                c.action = MotionEvent.ACTION_CANCEL
                gd.onTouchEvent(c)
                c.recycle()
            }
            sg.onTouchEvent(ev)
            if (!multiTouch && !sg.isInProgress) gd.onTouchEvent(ev)
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                val p = player
                if (gMode == 1 && !multiTouch && p != null) p.seekTo(gTarget)
                gMode = 0
                multiTouch = false
            }
            true
        }
    }

    // Displayed frame size at zoom 1 for the current preset: {width px, height px, linear screen-px per video-px}
    private fun baseFrame(): FloatArray? {
        val p = player ?: return null
        val vs = p.videoSize
        if (vs.width <= 0 || vs.height <= 0) return null
        var vw = vs.width * (if (vs.pixelWidthHeightRatio > 0) vs.pixelWidthHeightRatio else 1f)
        var vh = vs.height.toFloat()
        if (vs.unappliedRotationDegrees % 180 != 0) { val t = vw; vw = vh; vh = t }
        val pw = playerView.width.toFloat()
        val ph = playerView.height.toFloat()
        if (pw <= 0 || ph <= 0) return null
        val fit = Math.min(pw / vw, ph / vh)
        val sx: Float
        val sy: Float
        if (resizeIdx == 1) { sx = Math.max(pw / vw, ph / vh); sy = sx }        // crop
        else if (resizeIdx == 2) { sx = pw / vw; sy = ph / vh }                // stretch
        else if (resizeIdx == PRESET_100) { sx = if (fit > 1f) 1f else fit; sy = sx }   // 100 %
        else { sx = fit; sy = fit }                                            // fit
        return floatArrayOf(vw * sx, vh * sy, Math.sqrt((sx * sy).toDouble()).toFloat())
    }

    // scale that makes the video fill the view in "fit" mode (screen pixels per video pixel)
    private fun fitScale(): Float {
        val p = player ?: return 0f
        val vs = p.videoSize
        if (vs.width <= 0 || vs.height <= 0) return 0f
        var vw = vs.width * (if (vs.pixelWidthHeightRatio > 0) vs.pixelWidthHeightRatio else 1f)
        var vh = vs.height.toFloat()
        if (vs.unappliedRotationDegrees % 180 != 0) { val t = vw; vw = vh; vh = t }
        val pw = playerView.width.toFloat()
        val ph = playerView.height.toFloat()
        if (pw <= 0 || ph <= 0) return 0f
        return Math.min(pw / vw, ph / vh)
    }

    private fun applyZoom() {
        val sv = playerView.videoSurfaceView ?: return
        var f = zoom
        if (resizeIdx == PRESET_100) {
            val fit = fitScale()
            if (fit > 1f) f *= 1f / fit      // shrink the fitted frame down to its real pixel size
        }
        sv.scaleX = f
        sv.scaleY = f
    }

    // Brightness: lowest 0.5 %, finer steps near the dark end (position squared).
    private fun adjustBrightness(delta: Float) {
        if (brightPos < 0) {
            var b: Float
            val lp0 = window.attributes
            if (lp0.screenBrightness >= 0) b = lp0.screenBrightness
            else {
                b = try { Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }
                catch (e: Exception) { 0.5f }
            }
            brightPos = Math.sqrt(Math.max(0f, (b - 0.005f) / 0.995f).toDouble()).toFloat()
        }
        brightPos = Math.max(0f, Math.min(1f, brightPos + delta))
        bright = 0.005f + 0.995f * brightPos * brightPos
        val lp = window.attributes
        lp.screenBrightness = bright
        window.attributes = lp
        val pct = bright * 100f
        osd("Brightness " + (if (pct < 10f) String.format(Locale.US, "%.1f", pct) else Math.round(pct).toString()) + "%")
    }

    private fun applyVolume() {
        val max = if (Prefs.bool("vol_boost", true)) 200f else 100f
        volLevel = Math.max(0f, Math.min(max, volLevel))
        try {
            val sys = Math.round(Math.min(volLevel, 100f) / 100f * maxVol)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, sys, 0)
        } catch (ignored: Exception) { }
        val s = service
        if (s != null && !s.released) s.setBoost(if (volLevel > 100f) Math.round(volLevel - 100f) else 0)
        osd("Volume " + Math.round(volLevel) + "%")
    }

    // ---------------------------------------------------------------- menu

    private fun showMenu(anchor: View) {
        val pm = PopupMenu(this, anchor)
        pm.menu.add(0, 6, 0, "Properties")
        pm.menu.add(0, 7, 1, "Edit shortcuts")
        pm.setOnMenuItemClickListener { item ->
            runAction(item.itemId)
            true
        }
        pm.show()
        h.removeCallbacks(hideRun)
    }

    private fun runAction(id: Int) {
        when (id) {
            1 -> speedDialog()
            2 -> sleepDialog()
            3 -> cycleRepeat()
            4 -> cycleAB()
            5 -> goBackground()
            6 -> propertiesDialog()
            7 -> editShortcuts()
            8 -> startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    // ------------------------------------------------------------ shortcuts

    private fun buildShortcuts() {
        shortcutRow.removeAllViews()
        speedChip = null
        abView = null
        bgBtn = null
        val saved = "," + Prefs.str("shortcuts", "timer,ab,speed") + ","
        for (i in SC_KEYS.indices) {
            if (!saved.contains("," + SC_KEYS[i] + ",")) continue
            val action = SC_ACTION[i]
            val v: View
            if (SC_KEYS[i] == "speed") {
                val chip = TextView(this)
                chip.gravity = Gravity.CENTER
                chip.setTextColor(Color.WHITE)
                chip.textSize = 13f
                chip.setTypeface(null, Typeface.BOLD)
                chip.setBackgroundResource(R.drawable.chip_bg)
                speedChip = chip
                v = chip
            } else if (SC_KEYS[i] == "ab") {
                val ab = TextView(this)
                ab.gravity = Gravity.CENTER
                ab.text = "A-B"
                ab.setTextColor(Color.WHITE)
                ab.textSize = 15f
                ab.setTypeface(null, Typeface.BOLD)
                abView = ab
                v = ab
            } else {
                val ib = ImageButton(this)
                ib.setImageResource(SC_ICON[i])
                ib.setColorFilter(Color.WHITE)
                ib.setBackgroundResource(0)
                if (SC_KEYS[i] == "bg") bgBtn = ib
                v = ib
            }
            v.setOnClickListener { runAction(action); showControls() }
            val lp = LinearLayout.LayoutParams(Util.dp(this, 48), Util.dp(this, 48))
            lp.marginEnd = Util.dp(this, 8)
            shortcutRow.addView(v, lp)
        }
        updateSpeedChip()
        updateAbChip()
        updateBgBtn()
    }

    private fun updateSpeedChip() {
        val chip = speedChip ?: return
        val sp = player?.playbackParameters?.speed ?: 1f
        chip.text = DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.US)).format(sp.toDouble()) + "X"
    }

    private fun updateAbChip() {
        val ab = abView ?: return
        ab.setTextColor(if (loopA >= 0) 0xFF81C784.toInt() else Color.WHITE)
        ab.text = if (loopA < 0) "A-B" else (if (loopB < 0) "A-" else "A-B")
    }

    private fun editShortcuts() {
        val checked = BooleanArray(SC_KEYS.size)
        val saved = "," + Prefs.str("shortcuts", "timer,ab,speed") + ","
        for (i in SC_KEYS.indices) checked[i] = saved.contains("," + SC_KEYS[i] + ",")
        AlertDialog.Builder(this).setTitle("Shortcuts on player screen")
            .setMultiChoiceItems(SC_NAMES, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("OK") { _, _ ->
                val sb = StringBuilder()
                for (i in SC_KEYS.indices) {
                    if (!checked[i]) continue
                    if (sb.isNotEmpty()) sb.append(",")
                    sb.append(SC_KEYS[i])
                }
                Prefs.putStr("shortcuts", if (sb.isEmpty()) "none" else sb.toString())
                buildShortcuts()
            }.setNegativeButton("Cancel", null).show()
    }

    // The button only allows background play for the rest of this app session; the player stays open.
    private fun goBackground() {
        PlaybackService.bgAllowed = !PlaybackService.bgAllowed
        osd(if (PlaybackService.bgAllowed) "Background play allowed" else "Background play off")
        updateBgBtn()
    }

    private fun updateBgBtn() {
        bgBtn?.setColorFilter(if (PlaybackService.bgAllowed) 0xFF81C784.toInt() else Color.WHITE)
    }

    private fun cycleRepeat() {
        val p = player ?: return
        val n = when (p.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
            Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
        p.repeatMode = n
        osd("Repeat: " + (if (n == Player.REPEAT_MODE_OFF) "Off" else if (n == Player.REPEAT_MODE_ONE) "One" else "All"))
    }

    private fun cycleAB() {
        val p = player ?: return
        val pos = p.currentPosition
        if (loopA < 0) { loopA = pos; osd("A " + Util.time(pos)) }
        else if (loopB < 0) { loopB = pos; osd("B " + Util.time(pos)) }
        else { loopA = -1; loopB = -1; osd("A-B cleared") }
        updateAbChip()
    }

    private fun roundButton(label: String): TextView {
        val t = TextView(this)
        t.text = label
        t.setTextColor(Color.WHITE)
        t.textSize = 22f
        t.setTypeface(null, Typeface.BOLD)
        t.gravity = Gravity.CENTER
        t.setBackgroundResource(R.drawable.chip_bg)
        return t
    }

    private fun speedDialog() {
        val p = player ?: return
        val fmt = DecimalFormat("0.00", DecimalFormatSymbols.getInstance(Locale.US))
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val pad = Util.dp(this, 16)
        box.setPadding(pad, pad, pad, 0)
        val tv = TextView(this)
        tv.textSize = 24f
        tv.setTextColor(Color.WHITE)
        tv.gravity = Gravity.CENTER
        box.addView(tv)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val slider = SpeedSlider(this)
        val minus = roundButton("\u2212")
        val plus = roundButton("+")
        val bp = LinearLayout.LayoutParams(Util.dp(this, 40), Util.dp(this, 40))
        bp.topMargin = Util.dp(this, 4)
        row.addView(minus, bp)
        row.addView(slider, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val pp = LinearLayout.LayoutParams(Util.dp(this, 40), Util.dp(this, 40))
        pp.topMargin = Util.dp(this, 4)
        row.addView(plus, pp)
        box.addView(row)

        slider.setListener { sp, fromUser ->
            tv.text = fmt.format(sp.toDouble()) + "x"
            if (fromUser) player?.playbackParameters = PlaybackParameters(sp)
        }
        slider.setValue(p.playbackParameters.speed, false)
        minus.setOnClickListener { slider.setValue(slider.getValue() - 0.05f, true) }
        plus.setOnClickListener { slider.setValue(slider.getValue() + 0.05f, true) }

        AlertDialog.Builder(this).setTitle("Playback speed").setView(box)
            .setPositiveButton("OK", null)
            .setNeutralButton("Reset 1x") { _, _ -> p.playbackParameters = PlaybackParameters(1f) }
            .show()
    }

    private fun sleepDialog() {
        val labels = arrayOf("Off", "10 minutes", "15 minutes", "30 minutes", "45 minutes", "60 minutes", "End of this video")
        val mins = intArrayOf(0, 10, 15, 30, 45, 60, -1)
        AlertDialog.Builder(this).setTitle("Sleep timer").setItems(labels) { _, w ->
            sleepRun?.let { h.removeCallbacks(it) }
            sleepAtEnd = false
            if (mins[w] > 0) {
                val run = Runnable {
                    player?.pause()
                    Toast.makeText(this, "Sleep timer: paused", Toast.LENGTH_SHORT).show()
                }
                sleepRun = run
                h.postDelayed(run, mins[w] * 60000L)
                osd("Sleep in " + mins[w] + " min")
            } else if (mins[w] < 0) {
                sleepAtEnd = true
                osd("Pause at end of video")
            } else osd("Sleep timer off")
        }.show()
    }

    private fun propertiesDialog() {
        val s = service
        val p = player
        if (s == null || s.released || p == null) return
        val mi = p.currentMediaItem
        val sb = StringBuilder()
        if (mi != null) sb.append("Name: ").append(mi.mediaMetadata.title).append("\n")
        if (mi != null) sb.append("Path: ").append(mi.mediaId).append("\n")
        sb.append("Duration: ").append(Util.time(Math.max(0L, p.duration))).append("\n")
        val vf = s.exo.videoFormat
        if (vf != null) {
            sb.append("Video: ").append(vf.width).append("x").append(vf.height)
            if (vf.frameRate > 0) sb.append(" @").append(Math.round(vf.frameRate)).append("fps")
            val vm = vf.sampleMimeType
            if (vm != null) sb.append("\n  ").append(vm)
            val vc = vf.codecs
            if (vc != null) sb.append(" (").append(vc).append(")")
            if (vf.bitrate > 0) sb.append("\n  ").append(vf.bitrate / 1000).append(" kb/s")
            sb.append("\n")
        }
        val af = s.exo.audioFormat
        if (af != null) {
            sb.append("Audio: ")
            val am0 = af.sampleMimeType
            if (am0 != null) sb.append(am0)
            if (af.channelCount > 0) sb.append(", ").append(af.channelCount).append(" ch")
            if (af.sampleRate > 0) sb.append(", ").append(af.sampleRate).append(" Hz")
            sb.append("\n")
        }
        sb.append("Decoder: Hardware")
        AlertDialog.Builder(this).setTitle("Properties").setMessage(sb.toString())
            .setPositiveButton("Close", null).show()
    }

    // -------------------------------------------------------------- tracks

    private fun trackDialog(type: Int) {
        val p = player ?: return
        val groups = ArrayList<Tracks.Group?>()
        val indexes = ArrayList<Int>()
        val labels = ArrayList<String>()
        var checked = -1
        val isText = type == C.TRACK_TYPE_TEXT
        if (isText) {
            labels.add("Off")
            groups.add(null)
            indexes.add(-1)
            if (p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) checked = 0
        }
        var n = 0
        for (g in p.currentTracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                groups.add(g)
                indexes.add(i)
                labels.add(trackLabel(g.getTrackFormat(i), n++))
                if (g.isTrackSelected(i) && checked < 0) checked = labels.size - 1
            }
        }
        if (isText) {
            if (checked < 0 && labels.size > 1) checked = 0
            labels.add("Open subtitle file...")
            groups.add(null)
            indexes.add(-2)
        } else if (labels.isEmpty()) {
            Toast.makeText(this, "No audio tracks", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this).setTitle(if (isText) "Subtitle" else "Audio track")
            .setSingleChoiceItems(labels.toTypedArray(), checked) { d, which ->
                val idx = indexes[which]
                if (idx == -2) { d.dismiss(); pickSubtitle(); return@setSingleChoiceItems }
                if (isText && idx == -1) {
                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                } else {
                    val g = groups[which]
                    if (g != null) {
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(type, false)
                            .clearOverridesOfType(type)
                            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, idx))
                            .build()
                    }
                }
                d.dismiss()
            }.show()
    }

    private fun pickSubtitle() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        try { startActivityForResult(i, REQ_SUB) }
        catch (e: Exception) { Toast.makeText(this, "No file picker found", Toast.LENGTH_SHORT).show() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != REQ_SUB || res != RESULT_OK || data == null) return
        val u: Uri = data.data ?: return
        var name: String = u.lastPathSegment ?: "subtitle.srt"
        var c: android.database.Cursor? = null
        try {
            c = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (c != null && c.moveToFirst() && c.getString(0) != null) name = c.getString(0)
        } catch (ignored: Exception) {
        } finally { c?.close() }
        service?.addSubtitle(u, name)
    }

    private fun applySubtitleStyle() {
        val sv: SubtitleView = playerView.subtitleView ?: return
        val pct = Prefs.intStr("sub_size", 100)
        sv.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * pct / 100f)
        val col = Prefs.str("sub_color", "white")
        var fg = Color.WHITE
        if ("yellow" == col) fg = 0xFFFFEB3B.toInt()
        else if ("cyan" == col) fg = 0xFF4DD0E1.toInt()
        else if ("green" == col) fg = 0xFF81C784.toInt()
        val bg = Prefs.str("sub_bg", "shadow")
        var bgc = Color.TRANSPARENT
        var edge = CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
        if ("box" == bg) { bgc = 0x99000000.toInt(); edge = CaptionStyleCompat.EDGE_TYPE_NONE }
        else if ("none" == bg) edge = CaptionStyleCompat.EDGE_TYPE_OUTLINE
        sv.setStyle(CaptionStyleCompat(fg, bgc, Color.TRANSPARENT, edge, Color.BLACK, null))
    }
}
