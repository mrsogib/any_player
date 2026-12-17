package com.example.unifiedplayer

import android.app.Activity
import android.app.AlertDialog
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.view.WindowInsetsController
import android.widget.ListView
import android.widget.Toast
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

object Util {
    fun time(ms0: Long): String {
        val ms = if (ms0 < 0) 0 else ms0
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%02d:%02d", m, sec)
    }

    fun size(b: Long): String {
        if (b <= 0) return "0 B"
        val u = arrayOf("B", "KB", "MB", "GB", "TB")
        var g = (Math.log10(b.toDouble()) / Math.log10(1024.0)).toInt()
        if (g >= u.size) g = u.size - 1
        val fmt = DecimalFormat("#,##0.#", DecimalFormatSymbols.getInstance(Locale.US))
        return fmt.format(b / Math.pow(1024.0, g.toDouble())) + " " + u[g]
    }

    fun dp(c: Context, v: Int): Int = Math.round(v * c.resources.displayMetrics.density)

    fun lastSeg(path: String?): String {
        if (path == null) return ""
        val i = path.lastIndexOf('/')
        return if (i >= 0 && i < path.length - 1) path.substring(i + 1) else path
    }

    fun stripExt(name: String): String {
        val i = name.lastIndexOf('.')
        return if (i > 0) name.substring(0, i) else name
    }

    /** True when the device supports picture-in-picture and the user has not blocked it for this app. */
    fun pipAllowed(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        if (!c.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        return try {
            val ops = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = ops.checkOpNoThrow("android:picture_in_picture", Process.myUid(), c.packageName)
            mode == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            true
        }
    }

    fun askPip(a: Activity) {
        if (Build.VERSION.SDK_INT < 26
            || !a.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            Toast.makeText(a, "This phone does not support picture-in-picture", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(a).setTitle("Allow picture-in-picture")
            .setMessage("Picture-in-picture is turned off for Any Player. Turn it on in the next screen. "
                    + "Some phones call it \"Picture-in-picture\", \"Floating window\" or \"Display over other apps\".")
            .setPositiveButton("Open settings") { _, _ ->
                val pkg = Uri.parse("package:" + a.packageName)
                try {
                    a.startActivity(Intent("android.settings.PICTURE_IN_PICTURE_SETTINGS", pkg))
                } catch (e: Exception) {
                    try { a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }
                    catch (ignored: Exception) { }
                }
            }
            .setNegativeButton("Later", null).show()
    }

    fun attr(c: Context, attrId: Int): Int {
        val tv = TypedValue()
        c.theme.resolveAttribute(attrId, tv, true)
        return tv.data
    }

    /**
     * The theme actually used. The setting defaults to "system": follow the phone's light / dark mode
     * (dark = Black AMOLED, as before). The user can still pick one theme in Settings > Appearance.
     */
    fun effectiveTheme(c: Context): String {
        val t = Prefs.str("theme", "system")
        if (t != "system") return t
        val night = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        return if (night) "amoled" else "light"
    }

    fun applyTheme(a: Activity) {
        when (effectiveTheme(a)) {
            "light" -> a.setTheme(R.style.Theme_AnyPlayer_Light)
            "amoled" -> a.setTheme(R.style.Theme_AnyPlayer_Amoled)
            else -> a.setTheme(R.style.Theme_AnyPlayer_Dark)
        }
    }


    /**
     * FIX (system navigation bar buttons stayed white in the light theme).
     * Cause: the light theme only asked for dark STATUS bar icons (windowLightStatusBar). Nothing asked for dark
     * NAVIGATION bar icons, so the phone kept drawing white buttons on the white bar.
     * This must run AFTER setContentView (the window needs its decor view), so every themed screen calls it
     * right after setContentView. It tells the phone: light theme -> dark icons, dark / AMOLED -> white icons.
     *  - Android 11+ (API 30+): WindowInsetsController appearance flags.
     *  - Android 8.0-10 (API 26-29): the SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR view flag.
     *  - Android 7.x (API 24-25): dark nav icons do not exist there, so the light theme uses a dark bar
     *    (white icons stay readable) instead of a white bar with invisible white icons.
     */
    @Suppress("DEPRECATION")
    fun applySystemBars(a: Activity) {
        val light = effectiveTheme(a) == "light"
        val w = a.window
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            w.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
        } else if (Build.VERSION.SDK_INT >= 26) {
            val lightNav = 0x00000010 // View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR (API 26, named here as a constant)
            var f = w.decorView.systemUiVisibility
            f = if (light) f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or lightNav
                else f and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and lightNav.inv()
            w.decorView.systemUiVisibility = f
        } else if (light) {
            w.navigationBarColor = Color.BLACK
        }
    }

    // ------------------------------------------------------------------ storage / permission helpers

    /** True when the app may read every folder (All files access on Android 11+; the normal storage permission before). */
    fun hasAllFiles(): Boolean = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()

    fun openAllFilesAccess(a: Activity) {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            a.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:" + a.packageName)))
        } catch (e: Exception) {
            try { a.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            catch (ignored: Exception) { }
        }
    }

    /**
     * Roots of all storage volumes: internal memory first, then SD cards / USB drives.
     * Paths are always the real /storage/... form (never the /sdcard symlink) so they compare equal to
     * the paths MediaStore reports.
     */
    @Suppress("DEPRECATION")
    fun storageRoots(c: Context): List<String> {
        val out = LinkedHashSet<String>()
        out.add(Environment.getExternalStorageDirectory().absolutePath)
        try {
            for (f in c.getExternalFilesDirs(null)) {
                if (f == null) continue
                val p = f.absolutePath
                val i = p.indexOf("/Android/data")
                if (i > 0) out.add(p.substring(0, i))
            }
        } catch (ignored: Exception) { }
        return ArrayList(out)
    }

    /** Display name of a storage volume root. */
    fun rootLabel(root: String): String = when {
        root == "/storage/emulated/0" -> "Internal memory"
        root.startsWith("/storage/") -> lastSeg(root)
        else -> root
    }

    // ------------------------------------------------------------------ tap animation helpers

    /**
     * Press feedback (ripple) that belongs to ONE row view. Lists use this instead of the ListView's own
     * selector, because the ListView selector stays on screen after the list content changes (the bug
     * "tap colour stays visible inside the folder I just opened").
     */
    fun selectableBackground(c: Context): Drawable? {
        val a = c.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        val d = a.getDrawable(0)
        a.recycle()
        return d
    }

    /** Ends any running press / ripple on this view immediately. */
    fun clearPress(v: View) {
        v.isPressed = false
        v.jumpDrawablesToCurrentState()
    }

    /** Ends the press / ripple of every visible row. Call after the list content or the folder changed. */
    fun clearListPress(lv: ListView) {
        for (i in 0 until lv.childCount) clearPress(lv.getChildAt(i))
    }
}
