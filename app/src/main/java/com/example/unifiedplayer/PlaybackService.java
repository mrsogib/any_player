package com.example.unifiedplayer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.audiofx.LoudnessEnhancer;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.ui.PlayerNotificationManager;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Owns the player. The activity only attaches/detaches a surface, so leaving the
 * player screen never restarts or delays playback.
 */
public class PlaybackService extends Service {
    static final String CHANNEL = "any_player_playback";
    static final int NOTIF_ID = 42;

    public class LocalBinder extends Binder {
        PlaybackService getService() { return PlaybackService.this; }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler h = new Handler(Looper.getMainLooper());

    public static volatile String nowPlaying;
    public static volatile boolean bgAllowed;                    // set by the 'play in background' button, lasts for the app session
    public static final java.util.Set<String> sessionPlayed = new java.util.HashSet<>();
    public static volatile boolean alive;
    private int bindCount;

    public ExoPlayer exo;
    public Player control;            // wrapper: play/pause go through fade in/out
    public boolean backgroundMode;
    public boolean released;
    public long queueStamp = -1;

    private PlayerNotificationManager nm;
    private LoudnessEnhancer enhancer;
    private int boostPercent = 0;

    @Override public void onCreate() {
        super.onCreate();
        alive = true;
        Prefs.init(this);
        createChannel();
        buildPlayer();
        h.postDelayed(saver, 4000);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
    }

    private void buildPlayer() {
        DefaultRenderersFactory rf = new DefaultRenderersFactory(this).setEnableDecoderFallback(true);
        exo = new ExoPlayer.Builder(this, rf)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                .setHandleAudioBecomingNoisy(Prefs.bool("headset_pause", true))
                .build();
        exo.setWakeMode(C.WAKE_MODE_NETWORK);
        exo.setSeekParameters("exact".equals(Prefs.str("seek_mode", "fast"))
                ? SeekParameters.EXACT : SeekParameters.CLOSEST_SYNC);
        exo.addListener(new Player.Listener() {
            @Override public void onAudioSessionIdChanged(int audioSessionId) {
                releaseEnhancer();
                if (boostPercent > 0) setBoost(boostPercent);
            }
            @Override public void onMediaItemTransition(MediaItem item, int reason) {
                if (item != null) touchPlayed(item.mediaId);
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
                        && exo.getPlayWhenReady() && fadeMs() > 0) {
                    rampVol = 0f;
                    beginRamp(1f, null);
                }
            }
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED && exo.getRepeatMode() == Player.REPEAT_MODE_OFF) {
                    h.postDelayed(endCheck, 400);
                }
            }
            @Override public void onIsPlayingChanged(boolean playing) {
                if (playing) {
                    if (pendingFadeIn) { pendingFadeIn = false; beginRamp(1f, null); }
                    startTick();
                }
            }
            @Override public void onPositionDiscontinuity(Player.PositionInfo oldPos, Player.PositionInfo newPos, int reason) {
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && oldPos.mediaItem != null) {
                    String id = oldPos.mediaItem.mediaId;
                    Prefs.markDone(id, Prefs.getDur(id));
                }
            }
        });

        control = new ForwardingPlayer(exo) {
            @Override public void play() { fadePlay(); }
            @Override public void pause() { fadePause(); }
            @Override public void setPlayWhenReady(boolean playWhenReady) {
                if (playWhenReady) fadePlay(); else fadePause();
            }
        };

        nm = new PlayerNotificationManager.Builder(this, NOTIF_ID, CHANNEL)
                .setMediaDescriptionAdapter(new PlayerNotificationManager.MediaDescriptionAdapter() {
                    @Override public CharSequence getCurrentContentTitle(Player p) {
                        CharSequence t = p.getMediaMetadata().title;
                        return t != null ? t : "Any Player";
                    }
                    @Override public PendingIntent createCurrentContentIntent(Player p) {
                        Intent i = new Intent(PlaybackService.this, PlayerActivity.class);
                        i.putExtra("resume", true);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        return PendingIntent.getActivity(PlaybackService.this, 0, i,
                                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                    }
                    @Override public CharSequence getCurrentContentText(Player p) { return null; }
                    @Override public Bitmap getCurrentLargeIcon(Player p, PlayerNotificationManager.BitmapCallback cb) { return null; }
                })
                .setNotificationListener(new PlayerNotificationManager.NotificationListener() {
                    @Override public void onNotificationPosted(int id, Notification n, boolean ongoing) {
                        if (released) return;
                        if (ongoing) startForeground(id, n);
                        else stopForeground(false);
                    }
                    @Override public void onNotificationCancelled(int id, boolean dismissedByUser) {
                        if (released) return;
                        stopForeground(true);
                        if (dismissedByUser) stopAll();
                    }
                })
                .build();
        nm.setPlayer(control);
    }

    // ---------------------------------------------------------------- queue

    public void loadQueue() {
        if (released || queueStamp == PlayQueue.stamp) return;
        queueStamp = PlayQueue.stamp;
        List<MediaItem> items = new ArrayList<>();
        for (int i = 0; i < PlayQueue.uris.size(); i++) items.add(buildItem(i));
        if (items.isEmpty()) return;
        int start = Math.max(0, Math.min(PlayQueue.start, items.size() - 1));
        String id = items.get(start).mediaId;
        long p = Prefs.getPos(id), d = Prefs.getDur(id);
        boolean resumable = p > 3000 && (d <= 0 || p < d - 5000);
        // resume_mode: smart = ask only if this file was not played since the app was opened
        String mode = Prefs.str("resume_mode", "smart");
        long startPos = 0;
        pendingResume = 0;
        if (resumable) {
            if (mode.equals("resume")) startPos = p;
            else if (mode.equals("start")) startPos = 0;
            else if (mode.equals("smart") && sessionPlayed.contains(id)) startPos = p;
            else pendingResume = p;                       // ask
        }
        exo.setMediaItems(items, start, startPos);
        exo.prepare();
        touchPlayed(id);
        if (pendingResume > 0) {
            // the player screen asks "resume or start over" before playing
            exo.setPlayWhenReady(false);
            rampVol = 1f;
            exo.setVolume(1f);
        } else {
            fadePlay();
        }
    }

    public long consumePendingResume() {
        long r = pendingResume;
        pendingResume = 0;
        return r;
    }

    private MediaItem buildItem(int i) {
        String uri = PlayQueue.uris.get(i);
        String path = PlayQueue.paths.get(i);
        String title = PlayQueue.titles.get(i);
        MediaItem.Builder b = new MediaItem.Builder()
                .setUri(uri)
                .setMediaId(path != null ? path : uri)
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(title).build());
        if (path != null && Prefs.bool("sub_auto", true)) {
            List<MediaItem.SubtitleConfiguration> subs = findSubs(path);
            if (!subs.isEmpty()) b.setSubtitleConfigurations(subs);
        }
        return b.build();
    }

    private List<MediaItem.SubtitleConfiguration> findSubs(String path) {
        List<MediaItem.SubtitleConfiguration> out = new ArrayList<>();
        try {
            File f = new File(path);
            File dir = f.getParentFile();
            if (dir == null) return out;
            String base = Util.stripExt(f.getName()).toLowerCase(Locale.ROOT);
            File[] list = dir.listFiles();
            if (list == null) return out;
            for (File s : list) {
                String n = s.getName().toLowerCase(Locale.ROOT);
                String mime = mimeForSub(n);
                if (mime == null || !n.startsWith(base)) continue;
                String rest = Util.stripExt(n).substring(Math.min(base.length(), Util.stripExt(n).length()));
                String lang = rest.startsWith(".") && rest.length() > 1 ? rest.substring(1) : null;
                MediaItem.SubtitleConfiguration.Builder sb =
                        new MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(s))
                                .setMimeType(mime)
                                .setLabel(s.getName());
                if (lang != null) sb.setLanguage(lang);
                if (out.isEmpty()) sb.setSelectionFlags(C.SELECTION_FLAG_DEFAULT);
                out.add(sb.build());
            }
        } catch (Exception ignored) { }
        return out;
    }

    public static String mimeForSub(String lowerName) {
        if (lowerName.endsWith(".srt")) return MimeTypes.APPLICATION_SUBRIP;
        if (lowerName.endsWith(".vtt")) return MimeTypes.TEXT_VTT;
        if (lowerName.endsWith(".ass") || lowerName.endsWith(".ssa")) return MimeTypes.TEXT_SSA;
        return null;
    }

    public void addSubtitle(Uri uri, String name) {
        if (released) return;
        MediaItem cur = exo.getCurrentMediaItem();
        if (cur == null) return;
        String mime = mimeForSub(name.toLowerCase(Locale.ROOT));
        if (mime == null) mime = MimeTypes.APPLICATION_SUBRIP;
        List<MediaItem.SubtitleConfiguration> list = new ArrayList<>();
        if (cur.localConfiguration != null) list.addAll(cur.localConfiguration.subtitleConfigurations);
        list.add(new MediaItem.SubtitleConfiguration.Builder(uri)
                .setMimeType(mime).setLabel(name)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build());
        int idx = exo.getCurrentMediaItemIndex();
        long pos = exo.getCurrentPosition();
        boolean pw = exo.getPlayWhenReady();
        exo.replaceMediaItem(idx, cur.buildUpon().setSubtitleConfigurations(list).build());
        exo.seekTo(idx, pos);
        exo.setPlayWhenReady(pw);
    }

    // ---------------------------------------------------------------- fade
    // Volume = ramp (pause/play/file start) x end-of-file fade-out.

    public long pendingResume;
    private float rampVol = 1f, rampFrom, rampTo;
    private long rampStart;
    private int rampMs;
    private boolean ramping, pendingFadeIn, fadingOut;
    private Runnable rampDone;

    public boolean wantsPlay() { return !released && exo.getPlayWhenReady() && !fadingOut; }

    private int fadeMs() { return Prefs.intStr("fade_ms", 300); }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (released) return;
            int ms = fadeMs();
            if (ramping) {
                float t = rampMs <= 0 ? 1f : (SystemClock.uptimeMillis() - rampStart) / (float) rampMs;
                if (t >= 1f) {
                    rampVol = rampTo;
                    ramping = false;
                    Runnable r = rampDone;
                    rampDone = null;
                    if (r != null) r.run();
                } else {
                    rampVol = rampFrom + (rampTo - rampFrom) * t;
                }
            }
            float endF = 1f;
            if (ms > 0 && exo.isPlaying()) {
                long dur = exo.getDuration();
                if (dur > 4L * ms) {
                    long rem = dur - exo.getCurrentPosition();
                    if (rem >= 0 && rem < ms) endF = rem / (float) ms;
                }
            }
            exo.setVolume(Math.max(0f, Math.min(1f, rampVol * endF)));
            if (ramping || exo.isPlaying()) h.postDelayed(this, 30);
        }
    };

    private void startTick() {
        h.removeCallbacks(tick);
        h.post(tick);
    }

    private void beginRamp(float to, Runnable done) {
        rampFrom = rampVol;
        rampTo = to;
        rampStart = SystemClock.uptimeMillis();
        rampMs = fadeMs();
        ramping = true;
        rampDone = done;
        startTick();
    }

    private void cancelFade() {
        ramping = false;
        rampDone = null;
        pendingFadeIn = false;
        fadingOut = false;
        h.removeCallbacks(tick);
    }

    private void fadePlay() {
        if (released) return;
        fadingOut = false;
        rampDone = null;
        if (fadeMs() <= 0) {
            ramping = false;
            pendingFadeIn = false;
            rampVol = 1f;
            exo.setVolume(1f);
            exo.play();
            startTick();
            return;
        }
        ramping = false;
        if (!exo.getPlayWhenReady()) rampVol = 0f;
        exo.setVolume(rampVol);
        boolean wasPlaying = exo.isPlaying();
        pendingFadeIn = true;       // the ramp starts when audio really starts
        exo.play();
        if (wasPlaying && pendingFadeIn) {
            pendingFadeIn = false;
            beginRamp(1f, null);
        }
        startTick();
    }

    private void fadePause() {
        if (released) return;
        pendingFadeIn = false;
        if (fadeMs() <= 0 || !exo.isPlaying()) {
            ramping = false;
            fadingOut = false;
            rampDone = null;
            rampVol = 1f;
            exo.pause();
            exo.setVolume(1f);
            return;
        }
        fadingOut = true;
        beginRamp(0f, new Runnable() {
            @Override public void run() {
                exo.pause();
                rampVol = 1f;
                fadingOut = false;
            }
        });
    }

    // ---------------------------------------------------------------- misc

    public void setBoost(int percentOver100) {
        boostPercent = percentOver100;
        try {
            if (percentOver100 > 0) {
                if (enhancer == null) {
                    int id = exo.getAudioSessionId();
                    if (id == C.AUDIO_SESSION_ID_UNSET) return;
                    enhancer = new LoudnessEnhancer(id);
                    enhancer.setEnabled(true);
                }
                enhancer.setTargetGain(percentOver100 * 15);
            } else if (enhancer != null) {
                enhancer.setTargetGain(0);
            }
        } catch (Exception e) { releaseEnhancer(); }
    }

    private void releaseEnhancer() {
        try { if (enhancer != null) enhancer.release(); } catch (Exception ignored) { }
        enhancer = null;
    }

    public void applyPrefs() {
        if (released) return;
        exo.setSeekParameters("exact".equals(Prefs.str("seek_mode", "fast"))
                ? SeekParameters.EXACT : SeekParameters.CLOSEST_SYNC);
        exo.setHandleAudioBecomingNoisy(Prefs.bool("headset_pause", true));
    }

    public void setVideoEnabled(boolean on) {
        if (released) return;
        exo.setTrackSelectionParameters(exo.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !on).build());
    }

    private void touchPlayed(String id) {
        if (id == null) return;
        nowPlaying = id;
        sessionPlayed.add(id);
        Prefs.setPlayedAt(id, System.currentTimeMillis());
        if (id.startsWith("/")) Prefs.putStr("last_path", id);
    }

    public void saveNow() {
        if (released) return;
        MediaItem it = exo.getCurrentMediaItem();
        if (it == null) return;
        long pos = exo.getCurrentPosition(), dur = exo.getDuration();
        if (dur <= 0) return;
        if (pos > dur - 3000) { Prefs.markDone(it.mediaId, dur); return; }
        Prefs.savePos(it.mediaId, pos, dur);
    }

    private final Runnable saver = new Runnable() {
        @Override public void run() {
            if (released) return;
            saveNow();
            h.postDelayed(this, 4000);
        }
    };

    public void stopAll() {
        if (released) return;
        saveNow();
        released = true;
        alive = false;
        nowPlaying = null;
        cancelFade();
        h.removeCallbacksAndMessages(null);
        if (nm != null) nm.setPlayer(null);
        releaseEnhancer();
        exo.release();
        stopForeground(true);
        stopSelf();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) { return START_NOT_STICKY; }

    @Override public void onTaskRemoved(Intent rootIntent) {
        if (!released && !exo.getPlayWhenReady()) stopAll();
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy() {
        alive = false;
        nowPlaying = null;
        if (!released) {
            saveNow();
            released = true;
            h.removeCallbacksAndMessages(null);
            if (nm != null) nm.setPlayer(null);
            releaseEnhancer();
            exo.release();
        }
        super.onDestroy();
    }

    // when everything has played and no player screen is open, stop instead of leaving an empty player
    private final Runnable endCheck = new Runnable() {
        @Override public void run() {
            if (!released && bindCount <= 0 && exo.getPlaybackState() == Player.STATE_ENDED) stopAll();
        }
    };

    @Override public IBinder onBind(Intent intent) { bindCount++; return binder; }

    @Override public boolean onUnbind(Intent intent) {
        bindCount--;
        if (!released && bindCount <= 0 && exo.getPlaybackState() == Player.STATE_ENDED) stopAll();
        return false;
    }
}
