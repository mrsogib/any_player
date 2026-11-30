package com.example.unifiedplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.os.Build;
import android.util.Rational;
import java.text.DecimalFormatSymbols;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.pm.ActivityInfo;
import android.database.Cursor;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.view.Gravity;
import java.text.DecimalFormat;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class PlayerActivity extends Activity {
    private static final int REQ_SUB = 11;
    // presets: fit, crop, stretch, 100 % (1 video pixel = 1 screen pixel; falls back to fit if larger than the screen)
    private static final int[] RESIZE = {
            AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            AspectRatioFrameLayout.RESIZE_MODE_FILL, AspectRatioFrameLayout.RESIZE_MODE_FIT};
    private static final String[] RESIZE_NAMES = {"Fit to screen", "Crop to screen", "Stretch to screen", "100%"};
    private static final int PRESET_100 = 3;
    private static final String[] ORIENT = {"video", "sensor", "landscape", "portrait"};
    private static final String[] ORIENT_NAMES = {"Auto (follow video)", "Auto-rotate", "Landscape", "Portrait"};

    private PlaybackService service;
    private boolean bound;
    private Player player;
    private PlayerView playerView;
    private View topBar, bottomBar, buffering;
    private ImageButton btnPlay, btnLock, btnUnlock;
    private TextView titleView, timeCur, timeTotal, osd, audioHint, speedChip, abView;
    private LinearLayout shortcutRow;
    private ImageButton bgBtn;
    private SeekBar seek;
    private final Handler h = new Handler(Looper.getMainLooper());

    private boolean locked, dragging, screenOff, pipActive, pipClosed, resumedNow;
    private long loopA = -1, loopB = -1;
    private int resizeIdx = 0;
    private float zoom = 1f;
    private float volLevel, bright = -1f, brightPos = -1f;
    private boolean multiTouch;
    private int maxVol;
    private AudioManager am;
    private String orient = "video";
    private int gMode = 0;           // 0 none, 1 seek, 2 brightness, 3 volume, -1 ignored
    private long gStart, gTarget;
    private float gLastRawY;
    private Runnable sleepRun;
    private boolean sleepAtEnd;

    private final Runnable hideRun = new Runnable() { @Override public void run() { hideControls(); } };
    private final Runnable hideOsd = new Runnable() { @Override public void run() { osd.setVisibility(View.GONE); } };
    private final Runnable hideUnlock = new Runnable() { @Override public void run() { btnUnlock.setVisibility(View.GONE); } };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { screenOff = true; }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {
            service = ((PlaybackService.LocalBinder) b).getService();
            service.backgroundMode = false;
            service.loadQueue();
            service.setVideoEnabled(true);
            attachPlayer();
            checkResume();
        }
        @Override public void onServiceDisconnected(ComponentName n) { service = null; }
    };

    // ------------------------------------------------------------------ life

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Prefs.init(this);
        setContentView(R.layout.activity_player);

        playerView = findViewById(R.id.player_view);
        topBar = findViewById(R.id.top_bar);
        bottomBar = findViewById(R.id.bottom_bar);
        buffering = findViewById(R.id.buffering);
        btnPlay = findViewById(R.id.btn_play);
        btnLock = findViewById(R.id.btn_lock);
        btnUnlock = findViewById(R.id.btn_unlock);
        titleView = findViewById(R.id.title);
        timeCur = findViewById(R.id.time_cur);
        timeTotal = findViewById(R.id.time_total);
        osd = findViewById(R.id.osd);
        audioHint = findViewById(R.id.audio_hint);
        seek = findViewById(R.id.seekbar);
        shortcutRow = findViewById(R.id.shortcut_row);

        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        maxVol = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        volLevel = am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / maxVol;
        orient = Prefs.str("orientation", "video");
        applyOrientation(null);
        if (Prefs.bool("keep_on", true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        setupButtons();
        setupGestures();
        buildShortcuts();
        findViewById(R.id.root_view).setOnApplyWindowInsetsListener((v, insets) -> {
            int l = insets.getSystemWindowInsetLeft(), t = insets.getSystemWindowInsetTop();
            int r = insets.getSystemWindowInsetRight(), bt = insets.getSystemWindowInsetBottom();
            if (Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null) {
                android.view.DisplayCutout dc = insets.getDisplayCutout();
                l = Math.max(l, dc.getSafeInsetLeft());
                t = Math.max(t, dc.getSafeInsetTop());
                r = Math.max(r, dc.getSafeInsetRight());
                bt = Math.max(bt, dc.getSafeInsetBottom());
            }
            topBar.setPadding(l + Util.dp(this, 8), t, r + Util.dp(this, 8), Util.dp(this, 24));
            bottomBar.setPadding(l + Util.dp(this, 16), Util.dp(this, 28), r + Util.dp(this, 16), bt + Util.dp(this, 8));
            return insets;
        });
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams wl = getWindow().getAttributes();
            wl.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(wl);
        }
        applySystemUi(true);
        registerReceiver(screenReceiver, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        handleIntent(getIntent());

        Intent si = new Intent(this, PlaybackService.class);
        startService(si);
        bound = bindService(si, conn, BIND_AUTO_CREATE);
        showControls();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
        if (service != null && !service.released) {
            service.backgroundMode = false;
            service.loadQueue();
            attachPlayer();
            checkResume();
        }
    }

    private void handleIntent(Intent in) {
        if (in == null || !Intent.ACTION_VIEW.equals(in.getAction()) || in.getData() == null) return;
        Uri u = in.getData();
        String path = "file".equals(u.getScheme()) ? u.getPath() : null;
        String name = null;
        if ("content".equals(u.getScheme())) {
            Cursor c = null;
            try {
                c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
                if (c != null && c.moveToFirst()) name = c.getString(0);
            } catch (Exception ignored) {
            } finally { if (c != null) c.close(); }
        }
        if (name == null) name = u.getLastPathSegment() != null ? u.getLastPathSegment() : u.toString();
        PlayQueue.setSingle(u.toString(), path, name);
    }

    @Override protected void onStart() {
        super.onStart();
        screenOff = false;
        if (service != null && !service.released) {
            service.setVideoEnabled(true);
            service.applyPrefs();
            attachPlayer();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumedNow = true;
        pipClosed = false;
    }

    @Override protected void onPause() {
        super.onPause();
        resumedNow = false;
    }

    @Override protected void onStop() {
        super.onStop();
        if (service != null && !service.released && player != null && !isFinishing()) {
            if (pipClosed && !screenOff) {
                // the picture-in-picture window was dismissed: stop playback
                pipClosed = false;
                player.pause();
                finish();
            } else {
                String home = Prefs.str("on_home", "play");
                boolean keep;
                if (service.backgroundMode || PlaybackService.bgAllowed) keep = true;
                else if (screenOff) keep = "play".equals(Prefs.str("on_screen_off", "play"));
                else keep = "play".equals(home) || "pip".equals(home);
                if (!keep) player.pause();
                else service.setVideoEnabled(false);
                service.saveNow();
            }
        }
        playerView.setPlayer(null);
    }

    // ------------------------------------------------ picture-in-picture (Home key only)

    @Override protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if ("pip".equals(Prefs.str("on_home", "play")) && player != null && service != null
                && !service.released && player.getPlayWhenReady() && player.getVideoSize().width > 0) {
            if (Util.pipAllowed(this)) enterPip();
            else Toast.makeText(this, "Allow picture-in-picture for Any Player in Settings", Toast.LENGTH_LONG).show();
        }
    }

    private void enterPip() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            VideoSize vs = player.getVideoSize();
            int w = vs.width > 0 ? vs.width : 16, hh = vs.height > 0 ? vs.height : 9;
            float ratio = w / (float) hh;
            if (ratio > 2.39f) { w = 239; hh = 100; }
            else if (ratio < 0.42f) { w = 42; hh = 100; }
            hideControls();
            enterPictureInPictureMode(new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(w, hh)).build());
        } catch (Exception e) {
            Toast.makeText(this, "Picture-in-picture failed", Toast.LENGTH_SHORT).show();
        }
    }

    @Override public void onPictureInPictureModeChanged(boolean inPip, android.content.res.Configuration cfg) {
        super.onPictureInPictureModeChanged(inPip, cfg);
        pipActive = inPip;
        if (inPip) {
            hideControls();
        } else {
            pipClosed = true;
            h.postDelayed(() -> { if (resumedNow) pipClosed = false; }, 500);
            showControls();
        }
    }

    @Override protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        try { unregisterReceiver(screenReceiver); } catch (Exception ignored) { }
        if (player != null) player.removeListener(listener);
        if (service != null && !service.released && isFinishing() && !service.backgroundMode) service.stopAll();
        if (bound) { try { unbindService(conn); } catch (Exception ignored) { } bound = false; }
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applySystemUi(topBar.getVisibility() == View.VISIBLE);
    }

    // The window always extends under the status/navigation bars (and the notch), so showing or
    // hiding the bars never moves or resizes the video frame.
    private void applySystemUi(boolean show) {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (show) c.show(WindowInsets.Type.systemBars());
                else c.hide(WindowInsets.Type.systemBars());
            }
        } else {
            int base = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            int flags = show ? base : base | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }

    @Override public void onBackPressed() {
        if (locked) { osd("Locked"); return; }
        if (("background".equals(Prefs.str("on_exit", "stop")) || PlaybackService.bgAllowed) && service != null
                && player != null && player.getPlayWhenReady()) {
            service.backgroundMode = true;
            Toast.makeText(this, "Playing in background", Toast.LENGTH_SHORT).show();
        }
        finish();
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            float step = 100f / maxVol;
            volLevel += keyCode == KeyEvent.KEYCODE_VOLUME_UP ? step : -step;
            applyVolume();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ------------------------------------------------------------- attach

    // Ask "resume or start over" only for the first file of a new play request.
    private void checkResume() {
        if (service == null || service.released || player == null) return;
        final long pr = service.consumePendingResume();
        if (pr <= 0) return;
        new AlertDialog.Builder(this).setTitle("Resume playback")
                .setMessage("Continue from " + Util.time(pr) + "?")
                .setCancelable(false)
                .setPositiveButton("Resume", (d, w) -> { player.seekTo(pr); player.play(); })
                .setNegativeButton("Start over", (d, w) -> { player.seekTo(0); player.play(); })
                .show();
    }

    private void attachPlayer() {
        if (service == null || service.released) return;
        player = service.control;
        playerView.setPlayer(player);
        player.removeListener(listener);
        player.addListener(listener);
        applySubtitleStyle();
        playerView.setResizeMode(RESIZE[resizeIdx]);
        applyZoom();
        updatePlayIcon();
        updateTitle();
        updateSpeedChip();
        buffering.setVisibility(player.getPlaybackState() == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
        h.removeCallbacks(ticker);
        h.post(ticker);
    }

    private final Player.Listener listener = new Player.Listener() {
        @Override public void onIsPlayingChanged(boolean p) { updatePlayIcon(); }
        @Override public void onPlaybackParametersChanged(PlaybackParameters pp) { updateSpeedChip(); }
        @Override public void onPlaybackStateChanged(int st) {
            buffering.setVisibility(st == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
            if (st == Player.STATE_ENDED && player != null && player.getRepeatMode() == Player.REPEAT_MODE_OFF) finish();
            updatePlayIcon();
        }
        @Override public void onMediaItemTransition(MediaItem item, int reason) {
            updateTitle();
            loopA = -1; loopB = -1;
            updateAbChip();
            if (sleepAtEnd && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && player != null) {
                player.pause();
                sleepAtEnd = false;
            }
        }
        @Override public void onVideoSizeChanged(VideoSize vs) {
            if ("video".equals(orient)) applyOrientation(vs);
            applyZoom();
        }
        @Override public void onTracksChanged(Tracks tracks) {
            boolean hasVideo = false;
            for (Tracks.Group g : tracks.getGroups()) {
                if (g.getType() == C.TRACK_TYPE_VIDEO && g.length > 0) hasVideo = true;
            }
            audioHint.setVisibility(hasVideo ? View.GONE : View.VISIBLE);
        }
        @Override public void onPlayerError(PlaybackException e) {
            String msg;
            int c = e.errorCode;
            if (c == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                    || c == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)
                msg = "Can't reach the server. Check your internet connection.";
            else if (c == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
                msg = "The server refused this link (it may need a login or may have expired).";
            else if (c == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
                    || c == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                    || c == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED
                    || c == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED)
                msg = "This link is not a playable video file (it may be a web page).";
            else if (c == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                    || c == PlaybackException.ERROR_CODE_DECODING_FAILED
                    || c == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                    || c == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES)
                msg = "This phone can't decode this video or audio format.";
            else msg = "Can't play: " + e.getErrorCodeName();
            Toast.makeText(PlayerActivity.this, msg, Toast.LENGTH_LONG).show();
        }
    };

    private void updateTitle() {
        if (player == null) return;
        MediaItem mi = player.getCurrentMediaItem();
        CharSequence t = mi != null && mi.mediaMetadata.title != null ? mi.mediaMetadata.title : "";
        titleView.setText(t);
        audioHint.setText(t);
    }

    private void updatePlayIcon() {
        btnPlay.setImageResource(service != null && service.wantsPlay() ? R.drawable.ic_pause : R.drawable.ic_play);
    }

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (player == null || service == null || service.released) return;
            long pos = player.getCurrentPosition();
            long dur = player.getDuration();
            if (dur < 0) dur = 0;
            if (!dragging) { seek.setMax((int) dur); seek.setProgress((int) pos); timeCur.setText(Util.time(pos)); }
            timeTotal.setText(Util.time(dur));
            if (loopA >= 0 && loopB > loopA && pos >= loopB) player.seekTo(loopA);
            h.postDelayed(this, 300);
        }
    };

    // ------------------------------------------------------------ controls

    private void showControls() {
        if (locked || pipActive) return;
        topBar.setVisibility(View.VISIBLE);
        bottomBar.setVisibility(View.VISIBLE);
        applySystemUi(true);
        h.removeCallbacks(hideRun);
        h.postDelayed(hideRun, 4000);
    }

    private void hideControls() {
        topBar.setVisibility(View.GONE);
        bottomBar.setVisibility(View.GONE);
        applySystemUi(false);
    }

    private void toggleControls() {
        if (topBar.getVisibility() == View.VISIBLE) hideControls(); else showControls();
    }

    private void setLocked(boolean l) {
        locked = l;
        if (l) {
            hideControls();
            btnUnlock.setVisibility(View.GONE);
            osd("Locked");
        } else {
            btnUnlock.setVisibility(View.GONE);
            showControls();
            osd("Unlocked");
        }
    }

    private void osd(String t) {
        osd.setText(t);
        osd.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideOsd);
        h.postDelayed(hideOsd, 900);
    }

    private void togglePlay() {
        if (service == null || player == null) return;
        if (service.wantsPlay()) player.pause();
        else {
            if (player.getPlaybackState() == Player.STATE_ENDED) player.seekTo(0);
            player.play();
        }
        updatePlayIcon();
    }

    private void setupButtons() {
        findViewById(R.id.btn_back).setOnClickListener(v -> onBackPressed());
        btnPlay.setOnClickListener(v -> { togglePlay(); showControls(); });
        findViewById(R.id.btn_prev).setOnClickListener(v -> {
            if (player == null) return;
            if (player.getCurrentPosition() > 3000 || !player.hasPreviousMediaItem()) player.seekTo(0);
            else player.seekToPreviousMediaItem();
            showControls();
        });
        findViewById(R.id.btn_next).setOnClickListener(v -> {
            if (player != null && player.hasNextMediaItem()) player.seekToNextMediaItem();
            showControls();
        });
        btnLock.setOnClickListener(v -> setLocked(true));
        btnUnlock.setOnClickListener(v -> setLocked(false));
        findViewById(R.id.btn_aspect).setOnClickListener(v -> {
            resizeIdx = (resizeIdx + 1) % RESIZE.length;
            playerView.setResizeMode(RESIZE[resizeIdx]);
            zoom = 1f; applyZoom();
            osd(resizeIdx == PRESET_100 && fitScale() <= 1f
                    ? "100% is larger than the screen: fit to screen" : RESIZE_NAMES[resizeIdx]);
            showControls();
        });
        findViewById(R.id.btn_rotate).setOnClickListener(v -> {
            boolean land = getResources().getConfiguration().orientation
                    == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            orient = land ? "portrait" : "landscape";
            applyOrientation(player != null ? player.getVideoSize() : null);
            osd(land ? "Portrait" : "Landscape");
            showControls();
        });
        playerView.addOnLayoutChangeListener((view, nl, nt, nr, nb, ol, ot, orr, ob) -> {
            if (resizeIdx == PRESET_100 && (nr - nl != orr - ol || nb - nt != ob - ot)) applyZoom();
        });
        findViewById(R.id.btn_audio).setOnClickListener(v -> trackDialog(C.TRACK_TYPE_AUDIO));
        findViewById(R.id.btn_sub).setOnClickListener(v -> trackDialog(C.TRACK_TYPE_TEXT));
        findViewById(R.id.btn_more).setOnClickListener(this::showMenu);

        // Timeline: put a finger anywhere on the slider and slide. The position moves relative to the
        // finger (no jump to where you touched). Slide the finger upward for finer, slower scrubbing.
        // A quick tap still jumps to the tapped point.
        final float density = getResources().getDisplayMetrics().density;
        final int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        final float[] st = new float[4];   // 0 position ms, 1 last raw x, 2 down raw x, 3 down raw y
        final boolean[] moved = new boolean[1];
        seek.setOnTouchListener((v, ev) -> {
            if (player == null) return true;
            long dur = Math.max(0, player.getDuration());
            int trackW = Math.max(1, seek.getWidth() - seek.getPaddingLeft() - seek.getPaddingRight());
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragging = true;
                    moved[0] = false;
                    st[0] = player.getCurrentPosition();
                    st[1] = ev.getRawX();
                    st[2] = ev.getRawX();
                    st[3] = ev.getRawY();
                    h.removeCallbacks(hideRun);
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = ev.getRawX() - st[1];
                    st[1] = ev.getRawX();
                    if (!moved[0] && Math.abs(ev.getRawX() - st[2]) > slop) moved[0] = true;
                    if (moved[0]) {
                        float up = Math.max(0f, st[3] - ev.getRawY());
                        float factor = 1f / (1f + up / (40f * density));
                        st[0] = Math.max(0f, Math.min((float) dur, st[0] + dx / trackW * dur * factor));
                        seek.setMax((int) dur);
                        seek.setProgress((int) st[0]);
                        timeCur.setText(Util.time((long) st[0]));
                        osd(Util.time((long) st[0]) + (factor < 0.95f
                                ? "\nfine scrub x" + String.format(Locale.US, "%.2f", factor) : ""));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    dragging = false;
                    if (!moved[0]) {
                        float f = (ev.getX() - seek.getPaddingLeft()) / trackW;
                        st[0] = Math.max(0f, Math.min(1f, f)) * dur;
                    }
                    player.seekTo((long) st[0]);
                    seek.setProgress((int) st[0]);
                    showControls();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    showControls();
                    return true;
            }
            return true;
        });
    }

    private void applyOrientation(VideoSize vs) {
        int req;
        if ("sensor".equals(orient)) req = ActivityInfo.SCREEN_ORIENTATION_SENSOR;
        else if ("landscape".equals(orient)) req = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        else if ("portrait".equals(orient)) req = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT;
        else if (vs != null && vs.width > 0 && vs.height > 0)
            req = vs.width >= vs.height ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT;
        else req = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        setRequestedOrientation(req);
    }

    // ------------------------------------------------------------- gestures

    private void setupGestures() {
        final GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (locked || player == null) return true;
                togglePlay();
                osd(service != null && service.wantsPlay() ? "Play" : "Pause");
                return true;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (locked) {
                    btnUnlock.setVisibility(View.VISIBLE);
                    h.removeCallbacks(hideUnlock);
                    h.postDelayed(hideUnlock, 2500);
                } else toggleControls();
                return true;
            }
            @Override public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (locked || player == null || e1 == null) return false;
                // absolute screen coordinates: the video frame moving must never change the values
                int w = Math.max(1, getResources().getDisplayMetrics().widthPixels);
                int hh = Math.max(1, getResources().getDisplayMetrics().heightPixels);
                float rdy = gLastRawY - e2.getRawY();
                gLastRawY = e2.getRawY();
                if (gMode == 0) {
                    if (Math.abs(e2.getRawX() - e1.getRawX()) > Math.abs(e2.getRawY() - e1.getRawY())) {
                        gMode = Prefs.bool("g_seek", true) ? 1 : -1;
                        gStart = player.getCurrentPosition();
                    } else {
                        float fx = e1.getRawX() / w;
                        if (fx >= 0.35f && fx <= 0.65f) gMode = -1;            // middle 30 %: no brightness/volume
                        else if (fx < 0.35f) gMode = Prefs.bool("g_brightness", true) ? 2 : -1;
                        else gMode = Prefs.bool("g_volume", true) ? 3 : -1;
                    }
                }
                if (gMode == 1) {
                    float dxTotal = e2.getRawX() - e1.getRawX();
                    long delta = (long) (dxTotal / w * Prefs.intStr("seek_swipe", 90) * 1000L);
                    long dur = Math.max(0, player.getDuration());
                    gTarget = Math.max(0, Math.min(gStart + delta, dur));
                    osd((delta >= 0 ? "+" : "-") + Util.time(Math.abs(delta)) + "\n" + Util.time(gTarget));
                } else if (gMode == 2) {
                    adjustBrightness(rdy / hh);
                } else if (gMode == 3) {
                    volLevel += rdy * 100f / (hh * 0.8f);
                    applyVolume();
                }
                return true;
            }
        });
        final ScaleGestureDetector sg = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                if (locked || !Prefs.bool("g_zoom", true)) return false;
                float[] bf = baseFrame();
                if (bf == null) return false;
                // smallest: the frame keeps at least a quarter of the screen width (or height, whichever
                // is reached first for a differently shaped video); largest: no limit (40x only stops a crash)
                float minZoom = Math.min(1f, Math.min((playerView.getWidth() / 4f) / bf[0],
                        (playerView.getHeight() / 4f) / bf[1]));
                zoom = Math.max(minZoom, Math.min(40f, zoom * d.getScaleFactor()));
                applyZoom();
                float abs = bf[2] * zoom;                       // screen pixels per video pixel
                osd("Zoom " + Math.round(abs * abs * 100f) + "%");   // percentage of the video's pixel AREA
                return true;
            }
        });
        playerView.setOnTouchListener((v, ev) -> {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { multiTouch = false; gLastRawY = ev.getRawY(); }
            if (!multiTouch && (ev.getPointerCount() > 1 || a == MotionEvent.ACTION_POINTER_DOWN)) {
                // a second finger touched: drop every one-finger gesture until all fingers are up
                multiTouch = true;
                gMode = -1;
                MotionEvent c = MotionEvent.obtain(ev);
                c.setAction(MotionEvent.ACTION_CANCEL);
                gd.onTouchEvent(c);
                c.recycle();
            }
            sg.onTouchEvent(ev);
            if (!multiTouch && !sg.isInProgress()) gd.onTouchEvent(ev);
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                if (gMode == 1 && !multiTouch && player != null) player.seekTo(gTarget);
                gMode = 0;
                multiTouch = false;
            }
            return true;
        });
    }

    // Displayed frame size at zoom 1 for the current preset: {width px, height px, linear screen-px per video-px}
    private float[] baseFrame() {
        if (player == null) return null;
        VideoSize vs = player.getVideoSize();
        if (vs.width <= 0 || vs.height <= 0) return null;
        float vw = vs.width * (vs.pixelWidthHeightRatio > 0 ? vs.pixelWidthHeightRatio : 1f), vh = vs.height;
        if (vs.unappliedRotationDegrees % 180 != 0) { float t = vw; vw = vh; vh = t; }
        float pw = playerView.getWidth(), ph = playerView.getHeight();
        if (pw <= 0 || ph <= 0) return null;
        float fit = Math.min(pw / vw, ph / vh);
        float sx, sy;
        if (resizeIdx == 1) sx = sy = Math.max(pw / vw, ph / vh);        // crop
        else if (resizeIdx == 2) { sx = pw / vw; sy = ph / vh; }         // stretch
        else if (resizeIdx == PRESET_100) sx = sy = fit > 1f ? 1f : fit; // 100 %
        else sx = sy = fit;                                              // fit
        return new float[]{vw * sx, vh * sy, (float) Math.sqrt(sx * sy)};
    }

    // scale that makes the video fill the view in "fit" mode (screen pixels per video pixel)
    private float fitScale() {
        if (player == null) return 0f;
        VideoSize vs = player.getVideoSize();
        if (vs.width <= 0 || vs.height <= 0) return 0f;
        float vw = vs.width * (vs.pixelWidthHeightRatio > 0 ? vs.pixelWidthHeightRatio : 1f), vh = vs.height;
        if (vs.unappliedRotationDegrees % 180 != 0) { float t = vw; vw = vh; vh = t; }
        float pw = playerView.getWidth(), ph = playerView.getHeight();
        if (pw <= 0 || ph <= 0) return 0f;
        return Math.min(pw / vw, ph / vh);
    }

    private void applyZoom() {
        View sv = playerView.getVideoSurfaceView();
        if (sv == null) return;
        float f = zoom;
        if (resizeIdx == PRESET_100) {
            float fit = fitScale();
            if (fit > 1f) f *= 1f / fit;      // shrink the fitted frame down to its real pixel size
        }
        sv.setScaleX(f);
        sv.setScaleY(f);
    }

    // Brightness: lowest 0.5 %, finer steps near the dark end (position squared).
    private void adjustBrightness(float delta) {
        if (brightPos < 0) {
            float b;
            WindowManager.LayoutParams lp0 = getWindow().getAttributes();
            if (lp0.screenBrightness >= 0) b = lp0.screenBrightness;
            else {
                try { b = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS) / 255f; }
                catch (Exception e) { b = 0.5f; }
            }
            brightPos = (float) Math.sqrt(Math.max(0f, (b - 0.005f) / 0.995f));
        }
        brightPos = Math.max(0f, Math.min(1f, brightPos + delta));
        bright = 0.005f + 0.995f * brightPos * brightPos;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = bright;
        getWindow().setAttributes(lp);
        float pct = bright * 100f;
        osd("Brightness " + (pct < 10f ? String.format(Locale.US, "%.1f", pct) : String.valueOf(Math.round(pct))) + "%");
    }

    private void applyVolume() {
        float max = Prefs.bool("vol_boost", true) ? 200f : 100f;
        volLevel = Math.max(0f, Math.min(max, volLevel));
        try {
            int sys = Math.round(Math.min(volLevel, 100f) / 100f * maxVol);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, sys, 0);
        } catch (Exception ignored) { }
        if (service != null && !service.released) service.setBoost(volLevel > 100f ? Math.round(volLevel - 100f) : 0);
        osd("Volume " + Math.round(volLevel) + "%");
    }

    // ---------------------------------------------------------------- menu

    private void showMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add(0, 6, 0, "Properties");
        pm.getMenu().add(0, 7, 1, "Edit shortcuts");
        pm.setOnMenuItemClickListener(item -> {
            runAction(item.getItemId());
            return true;
        });
        pm.show();
        h.removeCallbacks(hideRun);
    }

    private String repeatName() {
        if (player == null) return "Off";
        int m = player.getRepeatMode();
        return m == Player.REPEAT_MODE_ONE ? "One" : (m == Player.REPEAT_MODE_ALL ? "All" : "Off");
    }

    private void runAction(int id) {
        switch (id) {
            case 1: speedDialog(); break;
            case 2: sleepDialog(); break;
            case 3: cycleRepeat(); break;
            case 4: cycleAB(); break;
            case 5: goBackground(); break;
            case 6: propertiesDialog(); break;
            case 7: editShortcuts(); break;
            case 8: startActivity(new Intent(this, SettingsActivity.class)); break;
        }
    }

    // ------------------------------------------------------------ shortcuts

    private static final String[] SC_KEYS = {"timer", "ab", "speed", "repeat", "bg", "info", "settings"};
    private static final String[] SC_NAMES = {"Sleep timer", "A-B repeat", "Playback speed", "Repeat mode",
            "Play in background", "Properties", "Settings"};
    private static final int[] SC_ACTION = {2, 4, 1, 3, 5, 6, 8};
    private static final int[] SC_ICON = {R.drawable.ic_timer, 0, 0, R.drawable.ic_repeat,
            R.drawable.ic_headset, R.drawable.ic_info, R.drawable.ic_settings};

    private void buildShortcuts() {
        shortcutRow.removeAllViews();
        speedChip = null;
        abView = null;
        bgBtn = null;
        String saved = "," + Prefs.str("shortcuts", "timer,ab,speed") + ",";
        for (int i = 0; i < SC_KEYS.length; i++) {
            if (!saved.contains("," + SC_KEYS[i] + ",")) continue;
            final int action = SC_ACTION[i];
            View v;
            if (SC_KEYS[i].equals("speed")) {
                speedChip = new TextView(this);
                speedChip.setGravity(Gravity.CENTER);
                speedChip.setTextColor(Color.WHITE);
                speedChip.setTextSize(13);
                speedChip.setTypeface(null, android.graphics.Typeface.BOLD);
                speedChip.setBackgroundResource(R.drawable.chip_bg);
                v = speedChip;
            } else if (SC_KEYS[i].equals("ab")) {
                abView = new TextView(this);
                abView.setGravity(Gravity.CENTER);
                abView.setText("A-B");
                abView.setTextColor(Color.WHITE);
                abView.setTextSize(15);
                abView.setTypeface(null, android.graphics.Typeface.BOLD);
                v = abView;
            } else {
                ImageButton ib = new ImageButton(this);
                ib.setImageResource(SC_ICON[i]);
                ib.setColorFilter(Color.WHITE);
                ib.setBackgroundResource(0);
                if (SC_KEYS[i].equals("bg")) bgBtn = ib;
                v = ib;
            }
            v.setOnClickListener(x -> { runAction(action); showControls(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Util.dp(this, 48), Util.dp(this, 48));
            lp.setMarginEnd(Util.dp(this, 8));
            shortcutRow.addView(v, lp);
        }
        updateSpeedChip();
        updateAbChip();
        updateBgBtn();
    }

    private void updateSpeedChip() {
        if (speedChip == null) return;
        float sp = player != null ? player.getPlaybackParameters().speed : 1f;
        speedChip.setText(new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.US)).format(sp) + "X");
    }

    private void updateAbChip() {
        if (abView == null) return;
        abView.setTextColor(loopA >= 0 ? 0xFF81C784 : Color.WHITE);
        abView.setText(loopA < 0 ? "A-B" : (loopB < 0 ? "A-" : "A-B"));
    }

    private void editShortcuts() {
        final boolean[] checked = new boolean[SC_KEYS.length];
        String saved = "," + Prefs.str("shortcuts", "timer,ab,speed") + ",";
        for (int i = 0; i < SC_KEYS.length; i++) checked[i] = saved.contains("," + SC_KEYS[i] + ",");
        new AlertDialog.Builder(this).setTitle("Shortcuts on player screen")
                .setMultiChoiceItems(SC_NAMES, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("OK", (d, w) -> {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < SC_KEYS.length; i++) {
                        if (!checked[i]) continue;
                        if (sb.length() > 0) sb.append(",");
                        sb.append(SC_KEYS[i]);
                    }
                    Prefs.putStr("shortcuts", sb.toString().isEmpty() ? "none" : sb.toString());
                    buildShortcuts();
                }).setNegativeButton("Cancel", null).show();
    }

    // The button only allows background play for the rest of this app session; the player stays open.
    private void goBackground() {
        PlaybackService.bgAllowed = !PlaybackService.bgAllowed;
        osd(PlaybackService.bgAllowed ? "Background play allowed" : "Background play off");
        updateBgBtn();
    }

    private void updateBgBtn() {
        if (bgBtn != null) bgBtn.setColorFilter(PlaybackService.bgAllowed ? 0xFF81C784 : Color.WHITE);
    }

    private void cycleRepeat() {
        if (player == null) return;
        int m = player.getRepeatMode();
        int n = m == Player.REPEAT_MODE_OFF ? Player.REPEAT_MODE_ONE
                : (m == Player.REPEAT_MODE_ONE ? Player.REPEAT_MODE_ALL : Player.REPEAT_MODE_OFF);
        player.setRepeatMode(n);
        osd("Repeat: " + (n == Player.REPEAT_MODE_OFF ? "Off" : n == Player.REPEAT_MODE_ONE ? "One" : "All"));
    }

    private void cycleAB() {
        if (player == null) return;
        long pos = player.getCurrentPosition();
        if (loopA < 0) { loopA = pos; osd("A " + Util.time(pos)); }
        else if (loopB < 0) { loopB = pos; osd("B " + Util.time(pos)); }
        else { loopA = -1; loopB = -1; osd("A-B cleared"); }
        updateAbChip();
    }

    private TextView roundButton(String label) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(Color.WHITE);
        t.setTextSize(22);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setBackgroundResource(R.drawable.chip_bg);
        return t;
    }

    private void speedDialog() {
        if (player == null) return;
        final DecimalFormat fmt = new DecimalFormat("0.00", DecimalFormatSymbols.getInstance(Locale.US));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Util.dp(this, 16);
        box.setPadding(pad, pad, pad, 0);
        final TextView tv = new TextView(this);
        tv.setTextSize(24);
        tv.setTextColor(Color.WHITE);
        tv.setGravity(Gravity.CENTER);
        box.addView(tv);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final SpeedSlider slider = new SpeedSlider(this);
        TextView minus = roundButton("\u2212");
        TextView plus = roundButton("+");
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Util.dp(this, 40), Util.dp(this, 40));
        bp.topMargin = Util.dp(this, 4);
        row.addView(minus, bp);
        row.addView(slider, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(plus, new LinearLayout.LayoutParams(Util.dp(this, 40), Util.dp(this, 40)));
        ((LinearLayout.LayoutParams) plus.getLayoutParams()).topMargin = Util.dp(this, 4);
        box.addView(row);

        slider.setListener((sp, fromUser) -> {
            tv.setText(fmt.format(sp) + "x");
            if (fromUser && player != null) player.setPlaybackParameters(new PlaybackParameters(sp));
        });
        slider.setValue(player.getPlaybackParameters().speed, false);
        minus.setOnClickListener(v -> slider.setValue(slider.getValue() - 0.05f, true));
        plus.setOnClickListener(v -> slider.setValue(slider.getValue() + 0.05f, true));

        new AlertDialog.Builder(this).setTitle("Playback speed").setView(box)
                .setPositiveButton("OK", null)
                .setNeutralButton("Reset 1x", (d, w) -> player.setPlaybackParameters(new PlaybackParameters(1f)))
                .show();
    }

    private void sleepDialog() {
        final String[] labels = {"Off", "10 minutes", "15 minutes", "30 minutes", "45 minutes", "60 minutes", "End of this video"};
        final int[] mins = {0, 10, 15, 30, 45, 60, -1};
        new AlertDialog.Builder(this).setTitle("Sleep timer").setItems(labels, (d, w) -> {
            if (sleepRun != null) h.removeCallbacks(sleepRun);
            sleepAtEnd = false;
            if (mins[w] > 0) {
                sleepRun = () -> {
                    if (player != null) player.pause();
                    Toast.makeText(this, "Sleep timer: paused", Toast.LENGTH_SHORT).show();
                };
                h.postDelayed(sleepRun, mins[w] * 60000L);
                osd("Sleep in " + mins[w] + " min");
            } else if (mins[w] < 0) {
                sleepAtEnd = true;
                osd("Pause at end of video");
            } else osd("Sleep timer off");
        }).show();
    }

    private void propertiesDialog() {
        if (service == null || service.released || player == null) return;
        MediaItem mi = player.getCurrentMediaItem();
        StringBuilder sb = new StringBuilder();
        if (mi != null) sb.append("Name: ").append(mi.mediaMetadata.title).append("\n");
        if (mi != null && mi.mediaId != null) sb.append("Path: ").append(mi.mediaId).append("\n");
        sb.append("Duration: ").append(Util.time(Math.max(0, player.getDuration()))).append("\n");
        Format vf = service.exo.getVideoFormat();
        if (vf != null) {
            sb.append("Video: ").append(vf.width).append("x").append(vf.height);
            if (vf.frameRate > 0) sb.append(" @").append(Math.round(vf.frameRate)).append("fps");
            if (vf.sampleMimeType != null) sb.append("\n  ").append(vf.sampleMimeType);
            if (vf.codecs != null) sb.append(" (").append(vf.codecs).append(")");
            if (vf.bitrate > 0) sb.append("\n  ").append(vf.bitrate / 1000).append(" kb/s");
            sb.append("\n");
        }
        Format af = service.exo.getAudioFormat();
        if (af != null) {
            sb.append("Audio: ");
            if (af.sampleMimeType != null) sb.append(af.sampleMimeType);
            if (af.channelCount > 0) sb.append(", ").append(af.channelCount).append(" ch");
            if (af.sampleRate > 0) sb.append(", ").append(af.sampleRate).append(" Hz");
            sb.append("\n");
        }
        sb.append("Decoder: Hardware");
        new AlertDialog.Builder(this).setTitle("Properties").setMessage(sb.toString())
                .setPositiveButton("Close", null).show();
    }

    // -------------------------------------------------------------- tracks

    private static String trackLabel(Format f, int idx) {
        StringBuilder sb = new StringBuilder();
        if (f.label != null) sb.append(f.label);
        else if (f.language != null && !"und".equals(f.language))
            sb.append(new Locale(f.language).getDisplayLanguage());
        else sb.append("Track ").append(idx + 1);
        if (f.channelCount > 0) sb.append(" · ").append(f.channelCount).append(" ch");
        if (f.sampleMimeType != null) {
            String m = f.sampleMimeType;
            int s = m.indexOf('/');
            sb.append(" · ").append(s >= 0 ? m.substring(s + 1) : m);
        }
        return sb.toString();
    }

    private void trackDialog(final int type) {
        if (player == null) return;
        final List<Tracks.Group> groups = new ArrayList<>();
        final List<Integer> indexes = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        int checked = -1;
        boolean isText = type == C.TRACK_TYPE_TEXT;
        if (isText) {
            labels.add("Off");
            groups.add(null);
            indexes.add(-1);
            if (player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) checked = 0;
        }
        int n = 0;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != type) continue;
            for (int i = 0; i < g.length; i++) {
                groups.add(g);
                indexes.add(i);
                labels.add(trackLabel(g.getTrackFormat(i), n++));
                if (g.isTrackSelected(i) && checked < 0) checked = labels.size() - 1;
            }
        }
        if (isText) {
            if (checked < 0 && labels.size() > 1) checked = 0;
            labels.add("Open subtitle file...");
            groups.add(null);
            indexes.add(-2);
        } else if (labels.isEmpty()) {
            Toast.makeText(this, "No audio tracks", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle(isText ? "Subtitle" : "Audio track")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (d, which) -> {
                    int idx = indexes.get(which);
                    if (idx == -2) { d.dismiss(); pickSubtitle(); return; }
                    if (isText && idx == -1) {
                        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
                    } else {
                        Tracks.Group g = groups.get(which);
                        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                                .setTrackTypeDisabled(type, false)
                                .clearOverridesOfType(type)
                                .setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), idx))
                                .build());
                    }
                    d.dismiss();
                }).show();
    }

    private void pickSubtitle() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try { startActivityForResult(i, REQ_SUB); }
        catch (Exception e) { Toast.makeText(this, "No file picker found", Toast.LENGTH_SHORT).show(); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_SUB || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        String name = u.getLastPathSegment() != null ? u.getLastPathSegment() : "subtitle.srt";
        Cursor c = null;
        try {
            c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst() && c.getString(0) != null) name = c.getString(0);
        } catch (Exception ignored) {
        } finally { if (c != null) c.close(); }
        if (service != null) service.addSubtitle(u, name);
    }

    private void applySubtitleStyle() {
        SubtitleView sv = playerView.getSubtitleView();
        if (sv == null) return;
        int pct = Prefs.intStr("sub_size", 100);
        sv.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * pct / 100f);
        String col = Prefs.str("sub_color", "white");
        int fg = Color.WHITE;
        if ("yellow".equals(col)) fg = 0xFFFFEB3B;
        else if ("cyan".equals(col)) fg = 0xFF4DD0E1;
        else if ("green".equals(col)) fg = 0xFF81C784;
        String bg = Prefs.str("sub_bg", "shadow");
        int bgc = Color.TRANSPARENT;
        int edge = CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW;
        if ("box".equals(bg)) { bgc = 0x99000000; edge = CaptionStyleCompat.EDGE_TYPE_NONE; }
        else if ("none".equals(bg)) edge = CaptionStyleCompat.EDGE_TYPE_OUTLINE;
        sv.setStyle(new CaptionStyleCompat(fg, bgc, Color.TRANSPARENT, edge, Color.BLACK, null));
    }
}
