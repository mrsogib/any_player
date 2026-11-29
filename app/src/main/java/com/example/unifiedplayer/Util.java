package com.example.unifiedplayer;

import android.app.Activity;
import android.content.Context;
import android.util.TypedValue;
import java.util.Locale;

public class Util {
    public static String time(long ms) {
        if (ms < 0) ms = 0;
        long s = ms / 1000;
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, sec);
        return String.format(Locale.US, "%02d:%02d", m, sec);
    }

    public static String size(long b) {
        if (b <= 0) return "0 B";
        String[] u = {"B", "KB", "MB", "GB", "TB"};
        int g = (int) (Math.log10(b) / Math.log10(1024));
        if (g >= u.length) g = u.length - 1;
        return new java.text.DecimalFormat("#,##0.#", java.text.DecimalFormatSymbols.getInstance(Locale.US)).format(b / Math.pow(1024, g)) + " " + u[g];
    }

    public static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static String lastSeg(String path) {
        if (path == null) return "";
        int i = path.lastIndexOf('/');
        return i >= 0 && i < path.length() - 1 ? path.substring(i + 1) : path;
    }

    public static String stripExt(String name) {
        int i = name.lastIndexOf('.');
        return i > 0 ? name.substring(0, i) : name;
    }

    public static int attr(Context c, int attrId) {
        TypedValue tv = new TypedValue();
        c.getTheme().resolveAttribute(attrId, tv, true);
        return tv.data;
    }

    public static void applyTheme(Activity a) {
        String t = Prefs.str("theme", "amoled");
        if ("light".equals(t)) a.setTheme(R.style.Theme_AnyPlayer_Light);
        else if ("amoled".equals(t)) a.setTheme(R.style.Theme_AnyPlayer_Amoled);
        else a.setTheme(R.style.Theme_AnyPlayer_Dark);
    }
}
