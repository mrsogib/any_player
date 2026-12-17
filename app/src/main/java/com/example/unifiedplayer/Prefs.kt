package com.example.unifiedplayer

import android.content.Context
import android.content.SharedPreferences

/** Tiny wrapper over SharedPreferences (no libraries). Call [init] once before using anything else. */
object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(c: Context) {
        if (!::sp.isInitialized) sp = c.applicationContext.getSharedPreferences("any_player", Context.MODE_PRIVATE)
    }

    fun bool(k: String, d: Boolean): Boolean = sp.getBoolean(k, d)
    fun putBool(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()

    /** String with a default. */
    fun str(k: String, d: String): String = sp.getString(k, d) ?: d
    /** String that may be missing (null when never saved). */
    fun strOrNull(k: String): String? = sp.getString(k, null)
    fun putStr(k: String, v: String) = sp.edit().putString(k, v).apply()

    fun intStr(k: String, d: Int): Int =
        try { Integer.parseInt(sp.getString(k, d.toString()) ?: d.toString()) } catch (e: Exception) { d }

    /** Returns a COPY: SharedPreferences' own set must never be modified. */
    fun set(k: String): MutableSet<String> = HashSet(sp.getStringSet(k, null) ?: emptySet<String>())
    fun putSet(k: String, v: Set<String>) = sp.edit().putStringSet(k, HashSet(v)).apply()
    fun remove(k: String) = sp.edit().remove(k).apply()

    fun getPos(id: String): Long = sp.getLong("pos_$id", 0)
    fun getDur(id: String): Long = sp.getLong("dur_$id", 0)
    fun getDone(id: String): Long = sp.getLong("done_$id", 0)
    fun getPlayedAt(id: String): Long = sp.getLong("at_$id", 0)
    fun setPlayedAt(id: String, t: Long) = sp.edit().putLong("at_$id", t).apply()
    fun markDone(id: String, dur: Long) {
        sp.edit().putLong("pos_$id", 0).putLong("dur_$id", dur)
            .putLong("done_$id", System.currentTimeMillis()).apply()
    }
    fun played(id: String): Boolean = sp.contains("pos_$id")
    fun savePos(id: String, pos: Long, dur: Long) {
        sp.edit().putLong("pos_$id", pos).putLong("dur_$id", dur).apply()
    }
}
