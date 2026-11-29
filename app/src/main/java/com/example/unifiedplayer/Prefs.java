package com.example.unifiedplayer;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.HashSet;
import java.util.Set;

public class Prefs {
    private static SharedPreferences sp;

    public static void init(Context c) {
        if (sp == null) sp = c.getApplicationContext().getSharedPreferences("any_player", Context.MODE_PRIVATE);
    }

    public static boolean bool(String k, boolean d) { return sp.getBoolean(k, d); }
    public static void putBool(String k, boolean v) { sp.edit().putBoolean(k, v).apply(); }
    public static String str(String k, String d) { return sp.getString(k, d); }
    public static void putStr(String k, String v) { sp.edit().putString(k, v).apply(); }

    public static int intStr(String k, int d) {
        try { return Integer.parseInt(sp.getString(k, String.valueOf(d))); } catch (Exception e) { return d; }
    }

    public static Set<String> set(String k) {
        Set<String> s = sp.getStringSet(k, null);
        return s == null ? new HashSet<String>() : new HashSet<String>(s);
    }
    public static void putSet(String k, Set<String> v) { sp.edit().putStringSet(k, v).apply(); }

    public static long getPos(String id) { return sp.getLong("pos_" + id, 0); }
    public static long getDur(String id) { return sp.getLong("dur_" + id, 0); }
    public static long getLong(String k, long d) { return sp.getLong(k, d); }
    public static long getDone(String id) { return sp.getLong("done_" + id, 0); }
    public static long getPlayedAt(String id) { return sp.getLong("at_" + id, 0); }
    public static void setPlayedAt(String id, long t) { sp.edit().putLong("at_" + id, t).apply(); }
    public static void markDone(String id, long dur) {
        sp.edit().putLong("pos_" + id, 0).putLong("dur_" + id, dur)
                .putLong("done_" + id, System.currentTimeMillis()).apply();
    }
    public static boolean played(String id) { return sp.contains("pos_" + id); }
    public static void savePos(String id, long pos, long dur) {
        sp.edit().putLong("pos_" + id, pos).putLong("dur_" + id, dur).apply();
    }
}
