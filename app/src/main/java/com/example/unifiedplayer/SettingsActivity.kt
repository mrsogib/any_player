package com.example.unifiedplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

class SettingsActivity : Activity() {
    private lateinit var list: LinearLayout
    private var cat: String? = null

    override fun onCreate(b: Bundle?) {
        Prefs.init(this)
        Util.applyTheme(this)
        super.onCreate(b)
        cat = intent.getStringExtra("cat")

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Util.attr(this, R.attr.apBg))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(Util.dp(this, 8), 0, Util.dp(this, 16), 0)
        val back = ImageButton(this)
        back.setImageResource(R.drawable.ic_back)
        back.setColorFilter(Util.attr(this, R.attr.apText))
        back.setBackgroundResource(0)
        back.setOnClickListener { finish() }
        bar.addView(back, LinearLayout.LayoutParams(Util.dp(this, 48), Util.dp(this, 48)))
        val t = TextView(this)
        t.text = cat ?: "Settings"
        t.textSize = 22f
        t.setTypeface(null, Typeface.BOLD)
        t.setTextColor(Util.attr(this, R.attr.apText))
        t.setPadding(Util.dp(this, 8), 0, 0, 0)
        bar.addView(t)
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Util.dp(this, 64)))

        val sv = ScrollView(this)
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        sv.addView(list)
        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        Util.applySystemBars(this) // dark / light system bar buttons follow the app theme

        val c = cat
        if (c == null) buildTop() else buildCategory(c)
    }

    // ---------------------------------------------------------------- top

    private fun buildTop() {
        category("List", "Home view, sorting, thumbnails, folders")
        category("Player", "Resume, orientation, seek, fade")
        category("Gestures", "Brightness, volume, seek, zoom")
        category("Audio", "Volume boost, headphones")
        category("Subtitle", "Auto load, size, color, style")
        category("Background play", "Home, screen off, back")
        category("Appearance", "Theme")
    }

    private fun category(name: String, summary: String) {
        val r = row(name, summary).first
        r.setOnClickListener {
            val i = Intent(this, SettingsActivity::class.java)
            i.putExtra("cat", name)
            startActivity(i)
        }
        addRow(r)
    }

    // ----------------------------------------------------------- categories

    private fun buildCategory(c: String) {
        when (c) {
            "List" -> {
                // New: opens the Folders page (add / remove / show / hide folders)
                action("Manage folders", "Add, remove, show or hide folders") {
                    startActivity(Intent(this, FoldersActivity::class.java))
                }
                toggle("show_new", "Show new items badge", true)
                toggle("thumbs", "Show thumbnails", true)
                toggle("show_audio", "Show audio files", true)
                toggle("show_hidden", "Show hidden folders", false)
                // The ".nomedia" switch lives only here (one place is enough). A folder set to Show ignores it.
                toggle("show_nomedia", "Show .nomedia folders", false)
                // Optional online-link button in the top bar, off by default.
                toggle("show_link_btn", "Show online link button in top bar", false)
            }
            "Player" -> {
                choice("resume_mode", "Resume playback",
                    arrayOf("Smart (ask only after the app was closed)", "Always ask", "Always resume", "Always start from the beginning"),
                    arrayOf("smart", "ask", "resume", "start"), "smart")
                toggle("auto_next", "Play next automatically (when tapping a single file)", true)
                toggle("keep_on", "Keep screen on while playing", true)
                choice("orientation", "Screen orientation",
                    arrayOf("Auto (follow video)", "Auto-rotate", "Landscape", "Portrait"),
                    arrayOf("video", "sensor", "landscape", "portrait"), "video")
                choice("seek_mode", "Seek precision", arrayOf("Fast (keyframe)", "Exact"),
                    arrayOf("fast", "exact"), "fast")
                choice("fade_ms", "Fade on pause / play",
                    arrayOf("Off", "150 ms", "300 ms", "500 ms", "1 second"),
                    arrayOf("0", "150", "300", "500", "1000"), "300")
            }
            "Gestures" -> {
                toggle("g_brightness", "Left side swipe: brightness", true)
                toggle("g_volume", "Right side swipe: volume", true)
                toggle("g_seek", "Horizontal swipe: seek", true)
                toggle("g_zoom", "Pinch to zoom", true)
                choice("seek_swipe", "Horizontal swipe seek (time per full-screen swipe)",
                    arrayOf("30 seconds", "60 seconds", "90 seconds", "2 minutes", "3 minutes", "5 minutes"),
                    arrayOf("30", "60", "90", "120", "180", "300"), "90")
            }
            "Audio" -> {
                toggle("vol_boost", "Volume boost up to 200%", true)
                toggle("headset_pause", "Pause when headphones disconnect", true)
            }
            "Subtitle" -> {
                toggle("sub_auto", "Load subtitle files next to video", true)
                choice("sub_size", "Text size", arrayOf("50%", "75%", "100%", "125%", "150%", "200%"),
                    arrayOf("50", "75", "100", "125", "150", "200"), "100")
                choice("sub_color", "Text color", arrayOf("White", "Yellow", "Cyan", "Green"),
                    arrayOf("white", "yellow", "cyan", "green"), "white")
                choice("sub_bg", "Text style", arrayOf("Shadow", "Outline", "Box"),
                    arrayOf("shadow", "none", "box"), "shadow")
            }
            "Background play" -> {
                choice("on_home", "When Home is pressed",
                    arrayOf("Pause", "Keep playing audio", "Picture-in-picture"),
                    arrayOf("pause", "play", "pip"), "play")
                choice("on_screen_off", "When screen turns off", arrayOf("Pause", "Keep playing audio"),
                    arrayOf("pause", "play"), "play")
                choice("on_exit", "When Back is pressed", arrayOf("Stop playback", "Keep playing audio"),
                    arrayOf("stop", "background"), "stop")
            }
            else -> {
                choice("theme", "Theme", arrayOf("System default", "Black (AMOLED)", "Dark gray", "Light"),
                    arrayOf("system", "amoled", "dark", "light"), "system")
            }
        }
    }

    // ----------------------------------------------------------------- rows

    /** Adds a row to the list with a thin divider line above it (not above the first one). */
    private fun addRow(r: View) {
        if (list.childCount > 0) {
            val d = View(this)
            d.setBackgroundColor(Util.attr(this, R.attr.apDivider))
            list.addView(d, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Util.dp(this, 1)))
        }
        list.addView(r)
    }

    /** Returns the row and its summary TextView. */
    private fun row(title: String, summary: String?): Pair<LinearLayout, TextView> {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(Util.dp(this, 20), Util.dp(this, 14), Util.dp(this, 20), Util.dp(this, 14))
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        val t = TextView(this)
        t.text = title
        t.textSize = 17f
        t.setTextColor(Util.attr(this, R.attr.apText))
        texts.addView(t)
        val s = TextView(this)
        s.text = summary
        s.textSize = 13f
        s.setTextColor(Util.attr(this, R.attr.apText2))
        if (summary == null || summary.isEmpty()) s.visibility = View.GONE
        texts.addView(s)
        r.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return Pair(r, s)
    }

    private fun action(title: String, summary: String, run: () -> Unit) {
        val r = row(title, summary).first
        r.setOnClickListener { run() }
        addRow(r)
    }

    private fun toggle(key: String, title: String, def: Boolean) {
        val r = row(title, "").first
        val sw = Switch(this)
        sw.isChecked = Prefs.bool(key, def)
        sw.setOnCheckedChangeListener { _, checked -> Prefs.putBool(key, checked) }
        r.addView(sw)
        r.setOnClickListener { sw.isChecked = !sw.isChecked }
        addRow(r)
    }

    private fun choice(key: String, title: String, labels: Array<String>, values: Array<String>, def: String) {
        val cur = Prefs.str(key, def)
        var ck = 0
        for (i in values.indices) if (values[i] == cur) ck = i
        val (r, sum) = row(title, labels[ck])
        r.setOnClickListener {
            val c = Prefs.str(key, def)
            var sel = 0
            for (i in values.indices) if (values[i] == c) sel = i
            AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(labels, sel) { d, w ->
                    Prefs.putStr(key, values[w])
                    sum.text = labels[w]
                    d.dismiss()
                    if (key == "theme") recreate()
                    if (key == "on_home" && values[w] == "pip" && !Util.pipAllowed(this)) Util.askPip(this)
                }.show()
        }
        addRow(r)
    }
}
