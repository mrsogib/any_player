package com.example.unifiedplayer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private class Row {
        var header = false
        var folder = false
        var title = ""
        var path = ""
        var file: MediaFile? = null
        var count = 0
        var newCount = 0
        var directFiles = 0
        var subFolders = 0
        var total = 0L
        var newest = 0L
    }

    private lateinit var listView: ListView
    private lateinit var titleView: TextView
    private lateinit var emptyView: TextView
    private lateinit var crumbView: TextView
    private lateinit var crumbBar: View
    private lateinit var fab: View
    private lateinit var pull: PullRefreshLayout
    private lateinit var btnUp: ImageButton
    private lateinit var btnPlaySel: ImageButton
    private lateinit var btnMore: ImageButton
    private lateinit var btnSearch: ImageButton
    private lateinit var btnView: ImageButton
    private lateinit var btnLink: ImageButton
    private lateinit var btnSettings: ImageButton
    private val rows = ArrayList<Row>()
    private lateinit var adapter: RowAdapter
    private val nav = ArrayDeque<String>()
    private var query = ""
    private var selecting = false
    private val selected = HashSet<String>()
    private var loaded = false
    private lateinit var themeAtCreate: String
    private var lastAllFiles = false
    private var scannedNoMedia = false      // value of the .nomedia switch the last scan used

    // Scroll position of every folder level we left, so going back shows the same place again, and
    // opening a folder always starts at its top (before, the old scroll offset leaked into the new folder).
    private val scrollMem = HashMap<String, IntArray>()

    override fun onCreate(b: Bundle?) {
        Prefs.init(this)
        FolderRules.migrate()
        themeAtCreate = Util.effectiveTheme(this)
        Util.applyTheme(this)
        super.onCreate(b)
        setContentView(R.layout.activity_main)
        Util.applySystemBars(this) // dark / light system bar buttons follow the app theme
        listView = findViewById(R.id.list)
        titleView = findViewById(R.id.title)
        emptyView = findViewById(R.id.empty)
        crumbBar = findViewById(R.id.crumb_bar)
        crumbView = findViewById(R.id.crumb)
        fab = findViewById(R.id.fab)
        btnUp = findViewById(R.id.btn_up)
        btnPlaySel = findViewById(R.id.btn_play_sel)
        btnMore = findViewById(R.id.btn_more)
        btnSearch = findViewById(R.id.btn_search)
        btnView = findViewById(R.id.btn_view)
        btnLink = findViewById(R.id.btn_link)
        btnSettings = findViewById(R.id.btn_settings)
        adapter = RowAdapter()
        listView.adapter = adapter
        // TAP ANIMATION FIX: the ListView's own selector is switched off. It kept its press highlight on
        // screen after the list content changed (opening a folder), so the same colour stayed visible
        // inside the new folder. Every row has its own ripple now (row_item.xml, foreground), which
        // belongs to the row and ends with the touch.
        listView.selector = ColorDrawable(0)

        btnUp.setOnClickListener { onBackPressed() }
        btnSearch.setOnClickListener { searchDialog() }
        btnView.setOnClickListener { v -> viewMenu(v) }
        btnLink.setOnClickListener { linkDialog() }
        btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        btnPlaySel.setOnClickListener { playSelected() }
        btnMore.setOnClickListener { v -> selectionMenu(v) }
        fab.setOnClickListener { resumeLast() }
        pull = findViewById(R.id.pull)
        pull.setOnRefreshListener { refresh() }
        listView.divider = ColorDrawable(Util.attr(this, R.attr.apDivider))
        listView.dividerHeight = Util.dp(this, 1)

        listView.setOnItemClickListener { _, _, pos, _ ->
            if (pos < 0 || pos >= rows.size) return@setOnItemClickListener
            val r = rows[pos]
            if (r.header) return@setOnItemClickListener
            if (selecting) {
                val file = r.file ?: return@setOnItemClickListener      // folders can't be selected
                val key = file.path
                if (!selected.remove(key)) selected.add(key)
                if (selected.isEmpty()) selecting = false
                refreshBar()
                adapter.notifyDataSetChanged()
                return@setOnItemClickListener
            }
            val file = r.file
            if (r.folder) openFolder(r.path)
            else if (file != null) playFrom(file)
        }
        listView.setOnItemLongClickListener { _, _, pos, _ ->
            if (pos < 0 || pos >= rows.size) return@setOnItemLongClickListener true
            val r = rows[pos]
            if (r.header) return@setOnItemLongClickListener true
            val file = r.file
            if (r.folder) folderMenu(r)
            else if (file != null) {
                selecting = true
                selected.add(file.path)
                refreshBar()
                adapter.notifyDataSetChanged()
            }
            true
        }

        restoreNav()
        askPermissions()
    }

    // remember the folder the user was in, so coming back from the player shows it again
    private fun saveNav() {
        val chain = ArrayList(nav)
        chain.reverse()
        Prefs.putStr("nav_stack", TextUtils.join("\n", chain))
        Prefs.putStr("nav_time", System.currentTimeMillis().toString())
    }

    private fun restoreNav() {
        val saved = Prefs.str("nav_stack", "")
        var t = 0L
        try { t = Prefs.str("nav_time", "0").toLong() } catch (ignored: Exception) { }
        if (saved.isEmpty() || System.currentTimeMillis() - t > 30 * 60 * 1000L) return
        for (p in saved.split("\n")) if (p.isNotEmpty()) nav.push(p)
    }

    override fun onResume() {
        super.onResume()
        if (themeAtCreate != Util.effectiveTheme(this)) { recreate(); return }
        if (!loaded) return
        // "All files access" was just granted (or taken away) in the system screen: files in other
        // folders appear / disappear, so scan again.
        if (Util.hasAllFiles() != lastAllFiles) { refresh(); return }
        // the ".nomedia" switch (Settings > List) changed: the whole-storage scan must run or stop
        if (Prefs.bool("show_nomedia", false) != scannedNoMedia) { refresh(); return }
        // Folders page may have changed rules or the .nomedia switch: Library.all is already fresh.
        validateNav()
        rebuild()
    }

    // ------------------------------------------------------------ permissions

    private fun hasMediaPerm(): Boolean {
        val p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
        else Manifest.permission.READ_EXTERNAL_STORAGE
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    }

    private fun askPermissions() {
        if (!hasMediaPerm()) {
            if (Build.VERSION.SDK_INT >= 33) {
                Prefs.putBool("asked_notif", true)
                requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS), 1)
            } else {
                requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 1)
            }
        } else {
            refresh()
            // ANDROID 13+ FIX: the notification permission was only asked together with the media permission,
            // so anyone who had already granted media access never got it (no playback notification).
            if (needNotifPerm()) {
                Prefs.putBool("asked_notif", true)
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
                return
            }
            askAllFiles()
        }
    }

    private fun needNotifPerm(): Boolean = Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            && !Prefs.bool("asked_notif", false)

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (code == 2) { askAllFiles(); return }   // notification answer only: nothing to rescan
        refresh()
        askAllFiles()
    }

    private fun askAllFiles() {
        if (Build.VERSION.SDK_INT >= 30 && !Util.hasAllFiles() && !Prefs.bool("asked_all_files", false)) {
            Prefs.putBool("asked_all_files", true)
            AlertDialog.Builder(this).setTitle("All files access")
                .setMessage("Allow this so subtitle files next to videos load, Rename works, and you can add " +
                        "any folder (including .nomedia folders) on the Folders page.")
                .setPositiveButton("Allow") { _, _ -> Util.openAllFilesAccess(this) }
                .setNegativeButton("Not now", null).show()
        }
    }

    private fun refresh() {
        lastAllFiles = Util.hasAllFiles()
        scannedNoMedia = Prefs.bool("show_nomedia", false)
        // Library drops results of scans that a newer scan has overtaken (pull-to-refresh + permission
        // result + rename could finish out of order and show old data before).
        Library.refresh(this) { complete ->
            loaded = true
            if (complete) validateNav()
            rebuild()
            pull.setRefreshing(false)
        }
    }

    /** If the folder we are inside no longer has anything visible (hidden, removed, deleted), go back to the top. */
    private fun validateNav() {
        val cur: String = nav.peek() ?: return
        val prefix = "$cur/"
        for (f in visible()) if (f.folder == cur || f.folder.startsWith(prefix)) return
        nav.clear()
    }

    // ----------------------------------------------------------------- data

    /**
     * Files the user is allowed to see. The Folders page rules decide per folder: Show beats .nomedia,
     * Hide / Remove hide it, and the "Show .nomedia folders" switch decides for folders without a rule.
     */
    private fun visible(): List<MediaFile> {
        val showAudio = Prefs.bool("show_audio", true)
        val snap = FolderRules.snapshot(Library.noMedia)
        val out = ArrayList<MediaFile>()
        for (f in Library.all) {
            if (f.audio && !showAudio) continue
            if (!snap.visible(f.folder)) continue
            out.add(f)
        }
        return out
    }

    private fun rootOf(path: String): String {
        if (path.startsWith("/storage/emulated/0")) return "/storage/emulated/0"
        if (path.startsWith("/storage/")) {
            val i = path.indexOf('/', 9)
            return if (i < 0) path else path.substring(0, i)
        }
        val i = path.indexOf('/', 1)
        return if (i < 0) path else path.substring(0, i)
    }

    private fun labelOf(path: String): String =
        if (rootOf(path) == path) Util.rootLabel(path) else Util.lastSeg(path)

    private fun fileComparator(): Comparator<MediaFile> {
        val by = Prefs.str("sort_by", "name")
        val asc = Prefs.bool("sort_asc", true)
        return Comparator { a, b ->
            val c = when (by) {
                "date" -> a.dateAdded.compareTo(b.dateAdded)
                "size" -> a.size.compareTo(b.size)
                "length" -> a.duration.compareTo(b.duration)
                else -> a.name.compareTo(b.name, ignoreCase = true)
            }
            if (asc) c else -Integer.signum(c)
        }
    }

    private fun sortFolders(list: MutableList<Row>) {
        val by = Prefs.str("sort_by", "name")
        val asc = Prefs.bool("sort_asc", true)
        list.sortWith(Comparator { a, b ->
            val c = when (by) {
                "date" -> a.newest.compareTo(b.newest)
                "size" -> a.total.compareTo(b.total)
                "length" -> a.count.compareTo(b.count)
                else -> a.title.compareTo(b.title, ignoreCase = true)
            }
            if (asc) c else -Integer.signum(c)
        })
    }

    private fun isNew(f: MediaFile): Boolean = Prefs.bool("show_new", true) && !Prefs.played(f.path)

    private fun folderRow(path: String, title: String, inside: List<MediaFile>): Row {
        val r = Row()
        r.folder = true
        r.path = path
        r.title = title
        val prefix = "$path/"
        val subs = HashSet<String>()
        for (f in inside) {
            r.count++
            r.total += f.size
            if (f.dateAdded > r.newest) r.newest = f.dateAdded
            if (isNew(f)) r.newCount++
            if (f.folder == path) r.directFiles++
            else if (f.folder.startsWith(prefix)) {
                val rest = f.folder.substring(prefix.length)
                val i = rest.indexOf('/')
                subs.add(if (i < 0) rest else rest.substring(0, i))
            }
        }
        r.subFolders = subs.size
        return r
    }

    private fun fileRow(f: MediaFile): Row {
        val r = Row()
        r.file = f
        r.title = Util.stripExt(f.name)
        return r
    }

    private fun headerRow(t: String): Row {
        val r = Row()
        r.header = true
        r.title = t
        return r
    }

    private fun levelRows(folders: MutableList<Row>, files: MutableList<Row>, src: List<MediaFile>, cur: String) {
        val prefix = "$cur/"
        val subs = LinkedHashMap<String, MutableList<MediaFile>>()
        val here = ArrayList<MediaFile>()
        for (f in src) {
            if (f.folder == cur) here.add(f)
            else if (f.folder.startsWith(prefix)) {
                val rest = f.folder.substring(prefix.length)
                val i = rest.indexOf('/')
                val key = prefix + (if (i < 0) rest else rest.substring(0, i))
                subs.getOrPut(key) { ArrayList() }.add(f)
            }
        }
        for ((key, list) in subs) folders.add(folderRow(key, Util.lastSeg(key), list))
        here.sortWith(fileComparator())
        for (f in here) files.add(fileRow(f))
    }

    // folders the user added to the home screen (long-press a folder)
    private fun pinnedRows(src: List<MediaFile>): List<Row> {
        val out = ArrayList<Row>()
        for (p in Prefs.set("home_folders")) {
            val prefix = "$p/"
            val inside = ArrayList<MediaFile>()
            for (f in src) if (f.folder == p || f.folder.startsWith(prefix)) inside.add(f)
            if (inside.isNotEmpty()) out.add(folderRow(p, Util.lastSeg(p), inside))
        }
        sortFolders(out)
        return out
    }

    private fun underPinned(cur: String): Boolean {
        for (p in Prefs.set("home_folders")) if (cur == p || cur.startsWith("$p/")) return true
        return false
    }

    private fun rebuild() {
        rows.clear()
        val src = visible()
        val mode = Prefs.str("home_mode", "tree")
        val cur: String? = nav.peek()
        val q = query.lowercase()

        if (q.isNotEmpty()) {
            val hits = ArrayList<MediaFile>()
            for (f in src) if (f.name.lowercase().contains(q)) hits.add(f)
            hits.sortWith(fileComparator())
            for (f in hits) rows.add(fileRow(f))
        } else if (cur == null) {
            val folders = ArrayList<Row>()
            if (mode == "flat") {
                val map = LinkedHashMap<String, MutableList<MediaFile>>()
                for (f in src) map.getOrPut(f.folder) { ArrayList() }.add(f)
                for ((key, list) in map) folders.add(folderRow(key, Util.lastSeg(key), list))
            } else {
                val map = LinkedHashMap<String, MutableList<MediaFile>>()
                for (f in src) map.getOrPut(rootOf(f.folder)) { ArrayList() }.add(f)
                for ((key, list) in map) folders.add(folderRow(key, Util.rootLabel(key), list))
            }
            sortFolders(folders)
            val pins = pinnedRows(src)
            if (pins.isNotEmpty()) {
                rows.add(headerRow("Home folders"))
                rows.addAll(pins)
                rows.add(headerRow(if (mode == "flat") "All folders" else "Storage"))
            }
            rows.addAll(folders)
        } else if (mode == "flat" && !underPinned(cur)) {
            val here = ArrayList<MediaFile>()
            for (f in src) if (f.folder == cur) here.add(f)
            here.sortWith(fileComparator())
            for (f in here) rows.add(fileRow(f))
        } else {
            val folders = ArrayList<Row>()
            val files = ArrayList<Row>()
            levelRows(folders, files, src, cur)
            sortFolders(folders)
            if (folders.isNotEmpty()) { rows.add(headerRow("Folders")); rows.addAll(folders) }
            if (files.isNotEmpty()) {
                if (folders.isNotEmpty()) rows.add(headerRow("Videos"))
                rows.addAll(files)
            }
        }

        saveNav()
        refreshBar()
        if (rows.isEmpty()) {
            emptyView.visibility = View.VISIBLE
            emptyView.text = if (!hasMediaPerm()) "Allow media access to see your videos" else "Nothing here"
        } else emptyView.visibility = View.GONE
        adapter.notifyDataSetChanged()
        // Whatever press / ripple was running on the old list must not survive on the new content.
        Util.clearListPress(listView)
        listView.post { Util.clearListPress(listView) }
    }

    /** Hides a view AND ends its press animation, so a half-played ripple can't reappear when it is shown again. */
    private fun setVis(v: View, vis: Int) {
        if (vis != View.VISIBLE) Util.clearPress(v)
        v.visibility = vis
    }

    private fun refreshBar() {
        val cur: String? = nav.peek()
        if (selecting) {
            titleView.text = selected.size.toString() + " selected"
            setVis(btnUp, View.VISIBLE)
            setVis(btnPlaySel, View.VISIBLE)
            setVis(btnMore, View.VISIBLE)
            setVis(btnSearch, View.GONE)
            setVis(btnView, View.GONE)
            setVis(btnLink, View.GONE)
            setVis(btnSettings, View.GONE)
            setVis(crumbBar, View.GONE)
            setVis(fab, View.GONE)
            return
        }
        titleView.text = if (query.isNotEmpty()) "Search: $query" else if (cur == null) "Media" else labelOf(cur)
        setVis(btnUp, if (cur != null || query.isNotEmpty()) View.VISIBLE else View.GONE)
        setVis(btnPlaySel, View.GONE)
        setVis(btnMore, View.GONE)
        setVis(btnSearch, View.VISIBLE)
        setVis(btnView, View.VISIBLE)
        // the online-link button is optional and off by default (Settings > List)
        setVis(btnLink, if (Prefs.bool("show_link_btn", false)) View.VISIBLE else View.GONE)
        setVis(btnSettings, View.VISIBLE)
        setVis(fab, View.VISIBLE)
        if (query.isEmpty()) {
            val chain = ArrayList(nav)
            chain.reverse()
            val sb = StringBuilder("Media")
            for (p in chain) sb.append(" > ").append(labelOf(p))
            crumbView.text = sb.toString()
            setVis(crumbBar, View.VISIBLE)
        } else setVis(crumbBar, View.GONE)
    }

    // ------------------------------------------------------- navigation + scroll memory

    private fun navKey(): String = nav.peek() ?: ""

    private fun openFolder(path: String) {
        val first = listView.firstVisiblePosition
        val top = listView.getChildAt(0)?.top ?: 0
        scrollMem[navKey()] = intArrayOf(first, top)
        nav.push(path)
        rebuild()
        listView.setSelectionFromTop(0, 0)
    }

    private fun goUp() {
        nav.pop()
        rebuild()
        val s = scrollMem.remove(navKey())
        if (s != null) listView.setSelectionFromTop(s[0], s[1]) else listView.setSelectionFromTop(0, 0)
    }

    override fun onBackPressed() {
        if (selecting) { selecting = false; selected.clear(); refreshBar(); adapter.notifyDataSetChanged() }
        else if (query.isNotEmpty()) { query = ""; rebuild(); listView.setSelectionFromTop(0, 0) }
        else if (!nav.isEmpty()) goUp()
        else super.onBackPressed()
    }

    // ----------------------------------------------------------------- play

    private fun playFrom(f: MediaFile) {
        if (PlaybackService.alive && f.path == PlaybackService.nowPlaying) {
            val i = Intent(this, PlayerActivity::class.java)
            i.putExtra("resume", true)
            startActivity(i)
            return
        }
        if (!Prefs.bool("auto_next", true)) {
            // "play next automatically" off: a single tap plays only this file, then returns to the list
            startPlayer(listOf(f), 0)
            return
        }
        val files = ArrayList<MediaFile>()
        var start = 0
        for (r in rows) {
            val rf = r.file
            if (r.folder || r.header || rf == null) continue
            if (rf === f) start = files.size
            files.add(rf)
        }
        startPlayer(files, start)
    }

    private fun playSelected() {
        val files = selectedFiles()
        selecting = false
        selected.clear()
        refreshBar()
        adapter.notifyDataSetChanged()
        if (files.isNotEmpty()) startPlayer(files, 0)
    }

    private fun startPlayer(files: List<MediaFile>, start: Int) {
        val u = ArrayList<String>()
        val p = ArrayList<String?>()
        val t = ArrayList<String>()
        for (f in files) { u.add(f.uri); p.add(f.path); t.add(Util.stripExt(f.name)) }
        PlayQueue.set(u, p, t, start)
        Prefs.putStr("last_path", files[start].path)
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    private fun resumeLast() {
        val lp = Prefs.strOrNull("last_path")
        var target: MediaFile? = null
        if (lp != null) for (f in Library.all) if (f.path == lp) { target = f; break }
        if (target == null) {
            Toast.makeText(this, "Nothing played yet", Toast.LENGTH_SHORT).show()
            return
        }
        val same = ArrayList<MediaFile>()
        for (f in Library.all) if (f.folder == target.folder) same.add(f)
        same.sortWith(fileComparator())
        startPlayer(same, Math.max(0, same.indexOf(target)))
    }

    // ---------------------------------------------------------------- menus

    private fun showMenuPopup(anchor: View, labels: Array<String>, ids: IntArray, dividerBefore: BooleanArray,
                              cb: (Int) -> Unit) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable()
        bg.setColor(Util.attr(this, R.attr.apSurface))
        bg.cornerRadius = Util.dp(this, 8).toFloat()
        bg.setStroke(Util.dp(this, 1), Util.attr(this, R.attr.apDivider))
        box.background = bg
        // no minimum width: the popup is only as wide as its longest label (labels are short on purpose)
        // WIDTH FIX: the popup used to measure itself and came out far wider than its text (about 280dp for
        // 100dp of text). The width is now worked out from the longest label (same text size as the rows),
        // plus the row padding (10dp each side) and 4dp spare, so it is exactly as wide as needed.
        val paint = android.text.TextPaint()
        paint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 14f,
            resources.displayMetrics)
        var widest = 0f
        for (l in labels) widest = Math.max(widest, paint.measureText(l))
        val popupWidth = Math.round(widest) + Util.dp(this, 24)
        val pw = PopupWindow(box, popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pw.setBackgroundDrawable(ColorDrawable(0))
        pw.elevation = Util.dp(this, 10).toFloat()
        for (i in labels.indices) {
            if (dividerBefore[i]) {
                val dv = View(this)
                dv.setBackgroundColor(Util.attr(this, R.attr.apDivider))
                box.addView(dv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Util.dp(this, 1)))
            }
            val tv = TextView(this)
            tv.text = labels[i]
            tv.textSize = 14f
            tv.setTextColor(Util.attr(this, R.attr.apText))
            tv.setPadding(Util.dp(this, 10), Util.dp(this, 8), Util.dp(this, 10), Util.dp(this, 8))
            tv.foreground = Util.selectableBackground(this)
            val id = ids[i]
            tv.setOnClickListener { pw.dismiss(); cb(id) }
            box.addView(tv)
        }
        pw.showAsDropDown(anchor, 0, 0, Gravity.END)
    }

    private fun viewMenu(anchor: View) {
        val mode = Prefs.str("home_mode", "tree")
        val by = Prefs.str("sort_by", "name")
        val flat = mode == "flat"
        val labels = arrayOf(
            (if (flat) "" else "✓ ") + "Tree view",
            (if (flat) "✓ " else "") + "Folder view",
            (if (by == "name") "✓ " else "") + "Sort: title",
            (if (by == "date") "✓ " else "") + "Sort: date",
            (if (by == "length") "✓ " else "") + "Sort: length",
            (if (by == "size") "✓ " else "") + "Sort: size",
            if (Prefs.bool("sort_asc", true)) "Ascending" else "Descending",
            "Manage folders")
        val ids = intArrayOf(1, 2, 11, 12, 13, 14, 15, 20)
        val div = booleanArrayOf(false, false, true, false, false, false, false, true)
        showMenuPopup(anchor, labels, ids, div) { id ->
            when (id) {
                1 -> { Prefs.putStr("home_mode", "tree"); nav.clear() }
                2 -> { Prefs.putStr("home_mode", "flat"); nav.clear() }
                11 -> Prefs.putStr("sort_by", "name")
                12 -> Prefs.putStr("sort_by", "date")
                13 -> Prefs.putStr("sort_by", "length")
                14 -> Prefs.putStr("sort_by", "size")
                15 -> Prefs.putBool("sort_asc", !Prefs.bool("sort_asc", true))
            }
            if (id == 20) startActivity(Intent(this, FoldersActivity::class.java))   // new: Folders page
            else rebuild()
        }
    }

    private fun selectionMenu(v: View) {
        val pm = PopupMenu(this, v)
        pm.menu.add(0, 10, 0, "Select all")
        pm.menu.add(0, 11, 1, "Share")
        if (selected.size == 1) {
            pm.menu.add(0, 12, 2, "Rename")
            pm.menu.add(0, 13, 3, "Properties")
        }
        pm.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                10 -> {
                    for (r in rows) { val rf = r.file; if (!r.folder && !r.header && rf != null) selected.add(rf.path) }
                    refreshBar(); adapter.notifyDataSetChanged()
                }
                11 -> shareSelected()
                12 -> renameSelected()
                13 -> propertiesSelected()
            }
            true
        }
        pm.show()
    }

    private fun searchDialog() {
        val et = EditText(this)
        et.hint = "Search by name"
        et.setText(query)
        et.isSingleLine = true
        AlertDialog.Builder(this).setTitle("Search").setView(et)
            .setPositiveButton("Search") { _, _ ->
                query = et.text.toString().trim()
                rebuild()
                listView.setSelectionFromTop(0, 0)
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ------------------------------------------------------- online link

    private fun linkDialog() {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val pad = Util.dp(this, 20)
        box.setPadding(pad, Util.dp(this, 8), pad, 0)
        val et = EditText(this)
        et.hint = "Paste a video link"
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        et.isSingleLine = true
        box.addView(et)
        val recent = Prefs.str("recent_urls", "")
        for (u in recent.split("\n")) {
            if (u.isEmpty()) continue
            val tv = TextView(this)
            tv.text = u
            tv.isSingleLine = true
            tv.ellipsize = TextUtils.TruncateAt.MIDDLE
            tv.setTextColor(Util.attr(this, R.attr.apText2))
            tv.setPadding(0, Util.dp(this, 10), 0, Util.dp(this, 10))
            tv.setOnClickListener { et.setText(u) }
            box.addView(tv)
        }
        val dlg = AlertDialog.Builder(this).setTitle("Play online link").setView(box)
            .setPositiveButton("Play", null).setNeutralButton("Paste", null)
            .setNegativeButton("Cancel", null).create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
            val cd = cm?.primaryClip
            if (cd != null && cd.itemCount > 0) et.setText(cd.getItemAt(0).coerceToText(this).toString().trim())
        }
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val raw = et.text.toString().trim()
            if (raw.isEmpty()) return@setOnClickListener
            val link = if (raw.contains("://")) raw else "https://$raw"
            if (isPageLink(link)) {
                AlertDialog.Builder(this).setTitle("This is a web page link")
                    .setMessage("YouTube, Facebook and similar sites do not give a playable video file at this address, "
                            + "so Any Player cannot open them. Use a direct video link (usually ending in .mp4, .mkv, .m3u8 or .mpd).")
                    .setPositiveButton("Try anyway") { _, _ -> dlg.dismiss(); playLink(link) }
                    .setNegativeButton("Cancel", null).show()
                return@setOnClickListener
            }
            dlg.dismiss()
            playLink(link)
        }
    }

    private fun isPageLink(link: String): Boolean {
        val host = Uri.parse(link).host?.lowercase(Locale.US) ?: return false
        val sites = arrayOf("youtube.com", "youtu.be", "facebook.com", "fb.watch", "fb.com", "instagram.com",
            "tiktok.com", "twitter.com", "x.com", "vimeo.com", "dailymotion.com", "twitch.tv")
        for (s in sites) if (host == s || host.endsWith(".$s")) return true
        return false
    }

    private fun playLink(link: String) {
        saveRecent(link)
        val uri = Uri.parse(link)
        val name = uri.lastPathSegment ?: link
        PlayQueue.setSingle(link, null, name)
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    private fun saveRecent(link: String) {
        val list = ArrayList<String>()
        list.add(link)
        for (u in Prefs.str("recent_urls", "").split("\n")) {
            if (u.isNotEmpty() && u != link && list.size < 8) list.add(u)
        }
        Prefs.putStr("recent_urls", TextUtils.join("\n", list))
    }

    // ----------------------------------------------------------- folders

    private fun folderMenu(r: Row) {
        val pinned = Prefs.set("home_folders").contains(r.path)
        val items = arrayOf("Hide folder", if (pinned) "Remove from home screen" else "Add to home screen")
        AlertDialog.Builder(this).setTitle(r.title).setItems(items) { _, w ->
            if (w == 0) {
                // long-press "Hide folder" is now the same as Hide on the Folders page (a Hide rule)
                FolderRules.setRule(listOf(r.path), FolderRules.HIDE)
                Toast.makeText(this, "Hidden. Show it again: view menu > Manage folders", Toast.LENGTH_LONG).show()
            } else {
                val s = Prefs.set("home_folders")
                if (pinned) s.remove(r.path) else s.add(r.path)
                Prefs.putSet("home_folders", s)
                Toast.makeText(this, if (pinned) "Removed from home screen" else "Added to home screen",
                    Toast.LENGTH_SHORT).show()
            }
            validateNav()
            rebuild()
        }.show()
    }

    // ---------------------------------------------------------- file actions

    private fun selectedFiles(): List<MediaFile> {
        val out = ArrayList<MediaFile>()
        for (r in rows) {
            val rf = r.file
            if (!r.folder && !r.header && rf != null && selected.contains(rf.path)) out.add(rf)
        }
        return out
    }

    private fun shareSelected() {
        val all = selectedFiles()
        // Files found only by the folder scan have no content:// address, and sharing a file:// address
        // crashes on Android 7+. They are skipped.
        val files = all.filter { !it.fromFs }
        if (files.size < all.size) {
            Toast.makeText(this, "Files that are not in the media library can't be shared", Toast.LENGTH_LONG).show()
        }
        if (files.isEmpty()) return
        val i: Intent
        if (files.size == 1) {
            i = Intent(Intent.ACTION_SEND)
            i.putExtra(Intent.EXTRA_STREAM, Uri.parse(files[0].uri))
        } else {
            i = Intent(Intent.ACTION_SEND_MULTIPLE)
            val uris = ArrayList<Uri>()
            for (f in files) uris.add(Uri.parse(f.uri))
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        i.type = "video/*"
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(i, "Share"))
    }

    private fun renameSelected() {
        val files = selectedFiles()
        if (files.size != 1) return
        val f = files[0]
        val et = EditText(this)
        et.setText(Util.stripExt(f.name))
        AlertDialog.Builder(this).setTitle("Rename").setView(et)
            .setPositiveButton("OK") { _, _ ->
                val nn = et.text.toString().trim()
                if (nn.isEmpty()) return@setPositiveButton
                val ext = if (f.name.contains(".")) f.name.substring(f.name.lastIndexOf('.')) else ""
                val from = File(f.path)
                val to = File(from.parentFile, nn + ext)
                if (to.exists()) { Toast.makeText(this, "Name already exists", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                if (from.renameTo(to)) {
                    MediaScannerConnection.scanFile(this, arrayOf(from.absolutePath, to.absolutePath), null) { _, _ ->
                        runOnUiThread { refresh() }
                    }
                    selecting = false
                    selected.clear()
                    refreshBar()
                } else Toast.makeText(this, (if (Build.VERSION.SDK_INT >= 30) "Rename failed (allow All files access)" else "Rename failed (allow storage access)"), Toast.LENGTH_LONG).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun propertiesSelected() {
        val files = selectedFiles()
        if (files.size != 1) return
        val f = files[0]
        val sb = StringBuilder()
        sb.append("Name: ").append(f.name).append("\nPath: ").append(f.path)
            .append("\nSize: ").append(Util.size(f.size))
            .append("\nDuration: ").append(Util.time(f.duration))
        if (!f.audio && f.width > 0) sb.append("\nResolution: ").append(f.width).append("x").append(f.height)
        AlertDialog.Builder(this).setTitle("Properties").setMessage(sb.toString())
            .setPositiveButton("Close", null).show()
    }

    // -------------------------------------------------------------- adapter

    private inner class RowAdapter : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int): Any = rows[i]
        override fun getItemId(i: Int): Long = i.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(i: Int) = if (rows[i].header) 1 else 0
        override fun isEnabled(i: Int) = !rows[i].header

        override fun getView(i: Int, v0: View?, parent: ViewGroup?): View {
            val a = this@MainActivity
            val r = rows[i]
            if (r.header) {
                val tv = if (v0 is TextView) v0 else TextView(a).also {
                    it.textSize = 15f
                    it.setTextColor(Util.attr(a, R.attr.apText))
                    it.setPadding(Util.dp(a, 16), Util.dp(a, 14), Util.dp(a, 16), Util.dp(a, 6))
                }
                tv.text = r.title
                return tv
            }
            val v = v0 ?: LayoutInflater.from(a).inflate(R.layout.row_item, parent, false)
            val box = v.findViewById<View>(R.id.thumb_box)
            val thumb = v.findViewById<ImageView>(R.id.thumb)
            val dur = v.findViewById<TextView>(R.id.dur)
            val prog = v.findViewById<ProgressBar>(R.id.prog)
            val badge = v.findViewById<TextView>(R.id.count_badge)
            val title = v.findViewById<TextView>(R.id.title)
            val newTag = v.findViewById<TextView>(R.id.new_tag)
            val sub = v.findViewById<TextView>(R.id.sub)
            val pill = v.findViewById<TextView>(R.id.pill)
            val played = v.findViewById<TextView>(R.id.played)

            // a recycled row may still be mid-ripple from a tap on its previous content
            Util.clearPress(v)

            title.text = r.title
            val lp = box.layoutParams
            if (r.folder) {
                lp.width = Util.dp(a, 84)
                box.layoutParams = lp
                thumb.tag = ""
                thumb.setBackgroundColor(0)
                thumb.setPadding(Util.dp(a, 6), Util.dp(a, 6), Util.dp(a, 6), Util.dp(a, 6))
                thumb.scaleType = ImageView.ScaleType.FIT_CENTER
                thumb.setImageResource(R.drawable.ic_folder)
                thumb.setColorFilter(0xFF454C57.toInt())
                dur.visibility = View.GONE
                prog.visibility = View.GONE
                newTag.visibility = View.GONE
                played.visibility = View.GONE
                title.setTypeface(null, Typeface.NORMAL)
                title.setTextColor(Util.attr(a, R.attr.apText))
                if (r.newCount > 0) {
                    badge.visibility = View.VISIBLE
                    badge.text = if (r.newCount > 99) "99+" else r.newCount.toString()
                } else badge.visibility = View.GONE
                val parts = ArrayList<String>()
                if (r.directFiles > 0) parts.add(r.directFiles.toString() + (if (r.directFiles == 1) " media file" else " media files"))
                if (r.subFolders > 0) parts.add(r.subFolders.toString() + (if (r.subFolders == 1) " folder" else " folders"))
                sub.text = TextUtils.join(", ", parts)
                pill.visibility = View.VISIBLE
                pill.text = Util.size(r.total)
                v.setBackgroundColor(0)
            } else {
                val f = r.file!!
                lp.width = Util.dp(a, 128)
                box.layoutParams = lp
                badge.visibility = View.GONE
                thumb.tag = f.thumbKey
                thumb.setPadding(0, 0, 0, 0)
                thumb.setBackgroundColor(Util.attr(a, R.attr.apSurface))
                if (f.audio) {
                    thumb.scaleType = ImageView.ScaleType.CENTER_INSIDE
                    thumb.setImageResource(R.drawable.ic_audio)
                    thumb.setColorFilter(Util.attr(a, R.attr.apText2))
                } else {
                    thumb.clearColorFilter()
                    thumb.scaleType = ImageView.ScaleType.CENTER_CROP
                    if (Prefs.bool("thumbs", true)) ThumbLoader.load(a, f, thumb)
                    else thumb.setImageDrawable(null)
                }
                dur.visibility = View.VISIBLE
                dur.text = Util.time(f.duration)
                val pos = Prefs.getPos(f.path)
                if (pos > 0 && f.duration > 0) {
                    prog.visibility = View.VISIBLE
                    prog.max = 1000
                    prog.progress = Math.min(1000L, pos * 1000 / f.duration).toInt()
                } else prog.visibility = View.GONE
                newTag.visibility = if (isNew(f)) View.VISIBLE else View.GONE
                val isLast = f.path == Prefs.strOrNull("last_path")
                val doneAt = Prefs.getDone(f.path)
                val done = doneAt > 0 && System.currentTimeMillis() - doneAt < 12L * 3600 * 1000
                title.setTypeface(null, if (isLast) Typeface.ITALIC else Typeface.NORMAL)
                title.setTextColor(if (done) Util.attr(a, R.attr.apText2)
                else if (isLast) 0xFF4F8DF7.toInt() else Util.attr(a, R.attr.apText))
                val at = Prefs.getPlayedAt(f.path)
                if (at > 0) {
                    played.visibility = View.VISIBLE
                    played.text = "Played " + SimpleDateFormat("d MMM yyyy, h:mm a", Locale.US).format(Date(at))
                } else played.visibility = View.GONE
                sub.text = if (!f.audio && f.width > 0) f.width.toString() + "x" + f.height else (if (f.audio) "Audio" else "")
                pill.visibility = View.VISIBLE
                pill.text = Util.size(f.size)
                v.setBackgroundColor(if (selected.contains(f.path)) 0x334CAF50 else 0)
            }
            return v
        }
    }
}
