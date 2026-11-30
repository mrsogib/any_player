package com.example.unifiedplayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

public class SettingsActivity extends Activity {
    private LinearLayout list;
    private String cat;

    @Override protected void onCreate(Bundle b) {
        Prefs.init(this);
        Util.applyTheme(this);
        super.onCreate(b);
        cat = getIntent().getStringExtra("cat");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Util.attr(this, R.attr.apBg));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Util.dp(this, 8), 0, Util.dp(this, 16), 0);
        ImageButton back = new ImageButton(this);
        back.setImageResource(R.drawable.ic_back);
        back.setColorFilter(Util.attr(this, R.attr.apText));
        back.setBackgroundResource(0);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(Util.dp(this, 48), Util.dp(this, 48)));
        TextView t = new TextView(this);
        t.setText(cat == null ? "Settings" : cat);
        t.setTextSize(22);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setTextColor(Util.attr(this, R.attr.apText));
        t.setPadding(Util.dp(this, 8), 0, 0, 0);
        bar.addView(t);
        root.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Util.dp(this, 64)));

        ScrollView sv = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        if (cat == null) buildTop(); else buildCategory(cat);
    }

    // ---------------------------------------------------------------- top

    private void buildTop() {
        category("List", "Home view, sorting, thumbnails");
        category("Player", "Resume, orientation, seek, fade");
        category("Gestures", "Brightness, volume, seek, zoom");
        category("Audio", "Volume boost, headphones");
        category("Subtitle", "Auto load, size, color, style");
        category("Background play", "Home, screen off, back");
        category("Appearance", "Theme");
    }

    private void category(final String name, String summary) {
        LinearLayout r = row(name, summary, null);
        r.setOnClickListener(v -> {
            Intent i = new Intent(this, SettingsActivity.class);
            i.putExtra("cat", name);
            startActivity(i);
        });
        list.addView(r);
    }

    // ----------------------------------------------------------- categories

    private void buildCategory(String c) {
        switch (c) {
            case "List":
                toggle("show_new", "Show new items badge", true);
                toggle("thumbs", "Show thumbnails", true);
                toggle("show_audio", "Show audio files", true);
                toggle("show_hidden", "Show hidden folders", false);
                break;
            case "Player":
                choice("resume_mode", "Resume playback",
                        new String[]{"Smart (ask only after the app was closed)", "Always ask", "Always resume", "Always start from the beginning"},
                        new String[]{"smart", "ask", "resume", "start"}, "smart");
                toggle("auto_next", "Play next automatically (when tapping a single file)", true);
                toggle("keep_on", "Keep screen on while playing", true);
                choice("orientation", "Screen orientation",
                        new String[]{"Auto (follow video)", "Auto-rotate", "Landscape", "Portrait"},
                        new String[]{"video", "sensor", "landscape", "portrait"}, "video");
                choice("seek_mode", "Seek precision", new String[]{"Fast (keyframe)", "Exact"},
                        new String[]{"fast", "exact"}, "fast");
                choice("fade_ms", "Fade on pause / play",
                        new String[]{"Off", "150 ms", "300 ms", "500 ms", "1 second"},
                        new String[]{"0", "150", "300", "500", "1000"}, "300");
                break;
            case "Gestures":
                toggle("g_brightness", "Left side swipe: brightness", true);
                toggle("g_volume", "Right side swipe: volume", true);
                toggle("g_seek", "Horizontal swipe: seek", true);
                toggle("g_zoom", "Pinch to zoom", true);
                choice("seek_swipe", "Horizontal swipe seek (time per full-screen swipe)",
                        new String[]{"30 seconds", "60 seconds", "90 seconds", "2 minutes", "3 minutes", "5 minutes"},
                        new String[]{"30", "60", "90", "120", "180", "300"}, "90");
                break;
            case "Audio":
                toggle("vol_boost", "Volume boost up to 200%", true);
                toggle("headset_pause", "Pause when headphones disconnect", true);
                break;
            case "Subtitle":
                toggle("sub_auto", "Load subtitle files next to video", true);
                choice("sub_size", "Text size", new String[]{"50%", "75%", "100%", "125%", "150%", "200%"},
                        new String[]{"50", "75", "100", "125", "150", "200"}, "100");
                choice("sub_color", "Text color", new String[]{"White", "Yellow", "Cyan", "Green"},
                        new String[]{"white", "yellow", "cyan", "green"}, "white");
                choice("sub_bg", "Text style", new String[]{"Shadow", "Outline", "Box"},
                        new String[]{"shadow", "none", "box"}, "shadow");
                break;
            case "Background play":
                choice("on_home", "When Home is pressed",
                        new String[]{"Pause", "Keep playing audio", "Picture-in-picture"},
                        new String[]{"pause", "play", "pip"}, "play");
                choice("on_screen_off", "When screen turns off", new String[]{"Pause", "Keep playing audio"},
                        new String[]{"pause", "play"}, "play");
                choice("on_exit", "When Back is pressed", new String[]{"Stop playback", "Keep playing audio"},
                        new String[]{"stop", "background"}, "stop");
                break;
            default:
                choice("theme", "Theme", new String[]{"Black (AMOLED)", "Dark gray", "Light"},
                        new String[]{"amoled", "dark", "light"}, "amoled");
        }
    }

    // ----------------------------------------------------------------- rows

    private LinearLayout row(String title, String summary, TextView[] sumOut) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Util.dp(this, 20), Util.dp(this, 14), Util.dp(this, 20), Util.dp(this, 14));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(17);
        t.setTextColor(Util.attr(this, R.attr.apText));
        texts.addView(t);
        TextView s = new TextView(this);
        s.setText(summary);
        s.setTextSize(13);
        s.setTextColor(Util.attr(this, R.attr.apText2));
        if (summary == null || summary.isEmpty()) s.setVisibility(View.GONE);
        texts.addView(s);
        r.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (sumOut != null) sumOut[0] = s;
        return r;
    }

    private void toggle(final String key, String title, boolean def) {
        LinearLayout r = row(title, "", null);
        final Switch sw = new Switch(this);
        sw.setChecked(Prefs.bool(key, def));
        sw.setOnCheckedChangeListener((v, checked) -> Prefs.putBool(key, checked));
        r.addView(sw);
        r.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        list.addView(r);
    }

    private void choice(final String key, final String title, final String[] labels, final String[] values, final String def) {
        final TextView[] sum = new TextView[1];
        String cur = Prefs.str(key, def);
        int ck = 0;
        for (int i = 0; i < values.length; i++) if (values[i].equals(cur)) ck = i;
        LinearLayout r = row(title, labels[ck], sum);
        r.setOnClickListener(v -> {
            String c = Prefs.str(key, def);
            int sel = 0;
            for (int i = 0; i < values.length; i++) if (values[i].equals(c)) sel = i;
            new AlertDialog.Builder(this).setTitle(title)
                    .setSingleChoiceItems(labels, sel, (d, w) -> {
                        Prefs.putStr(key, values[w]);
                        sum[0].setText(labels[w]);
                        d.dismiss();
                        if (key.equals("theme")) recreate();
                        if (key.equals("on_home") && values[w].equals("pip") && !Util.pipAllowed(this)) Util.askPip(this);
                    }).show();
        });
        list.addView(r);
    }
}
