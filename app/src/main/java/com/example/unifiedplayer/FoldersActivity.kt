package com.example.unifiedplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * "Folders" page (new requirement). Lists only the user's own folders (added with the folder browser, or given a
 * Show / Hide rule, e.g. by long-pressing a folder in the main list). It starts empty. Each row has:
 *   - a tick box on every row, to select folders at any time,
 *   - a strike-through on the name of every folder that is explicitly NOT allowed to show (Hide),
 *   - four buttons at the bottom: Add, Remove, Show, Hide.
 * Add opens the visual [FolderPickerActivity]; Remove / Show / Hide act on the ticked rows.
 * See [FolderRules] for what each state means.
 */
class FoldersActivity : Activity() {
    private class Entry(val path: String) {
        var count = 0
        var added = false
        var state: String? = null          // effective rule: own or inherited from a parent folder
        var ownRule = false                // true when the rule is on this very folder
        var noMedia = false
    }

    private class Holder(val cb: CheckBox, val title: TextView, val path: TextView, val status: TextView)

    private val REQ_ADD = 21
    private val entries = ArrayList<Entry>()
    private val checked = HashSet<String>()
    private var showNoMediaNow = false
    private var roots: List<String> = emptyList()      // storage volume roots, shown as "Internal memory" etc.
    private lateinit var listView: ListView
    private lateinit var adapter: EntryAdapter
    private lateinit var titleView: TextView
    private lateinit var selectAll: CheckBox
    private lateinit var emptyView: TextView
    private lateinit var btnAdd: TextView
    private lateinit var btnRemove: TextView
    private lateinit var btnShow: TextView
    private lateinit var btnHide: TextView

    private fun dp(v: Int) = Util.dp(this, v)

    override fun onCreate(b: Bundle?) {
        Prefs.init(this)
        FolderRules.migrate()
        Util.applyTheme(this)
        super.onCreate(b)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Util.attr(this, R.attr.apBg))

        // ---- top bar
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(8), 0, dp(16), 0)
        val back = ImageButton(this)
        back.setImageResource(R.drawable.ic_back)
        back.setColorFilter(Util.attr(this, R.attr.apText))
        back.background = Util.selectableBackground(this)
        back.setOnClickListener { finish() }
        bar.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        titleView = TextView(this)
        titleView.text = "Folders"
        titleView.textSize = 22f
        titleView.setTypeface(null, android.graphics.Typeface.BOLD)
        titleView.setTextColor(Util.attr(this, R.attr.apText))
        titleView.setPadding(dp(8), 0, 0, 0)
        bar.addView(titleView)
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)))

        // ---- select all
        selectAll = CheckBox(this)
        selectAll.text = "Select all"
        selectAll.textSize = 15f
        selectAll.setTextColor(Util.attr(this, R.attr.apText2))
        selectAll.setPadding(dp(12), dp(4), dp(20), dp(4))
        selectAll.setOnClickListener {
            val on = selectAll.isChecked
            checked.clear()
            if (on) for (e in entries) checked.add(e.path)
            adapter.notifyDataSetChanged()
            updateButtons()
        }
        root.addView(selectAll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))

        // ---- list. The ListView selector is off (it keeps its highlight after content changes);
        //      every row has its own ripple.
        adapter = EntryAdapter()
        listView = ListView(this)
        listView.selector = ColorDrawable(0)
        listView.divider = ColorDrawable(Util.attr(this, R.attr.apDivider))
        listView.dividerHeight = dp(1)
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, pos, _ ->
            val p = entries[pos].path
            if (!checked.remove(p)) checked.add(p)
            adapter.notifyDataSetChanged()
            updateButtons()
        }
        emptyView = TextView(this)
        emptyView.text = "Your list is empty.\nTap Add to pick a folder from storage.\nFolders you hide with a long press show up here too."
        emptyView.gravity = Gravity.CENTER
        emptyView.textSize = 16f
        emptyView.setTextColor(Util.attr(this, R.attr.apText2))
        emptyView.visibility = View.GONE
        val frame = FrameLayout(this)
        frame.addView(listView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(emptyView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ---- bottom menu: Add, Remove, Show, Hide (in this order, 4 buttons in total)
        val line = View(this)
        line.setBackgroundColor(Util.attr(this, R.attr.apDivider))
        root.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
        val menu = LinearLayout(this)
        menu.orientation = LinearLayout.HORIZONTAL
        menu.setBackgroundColor(Util.attr(this, R.attr.apSurface))
        btnAdd = menuButton("Add", Util.attr(this, R.attr.apAccent))
        btnRemove = menuButton("Remove", 0xFFE57373.toInt())
        btnShow = menuButton("Show", Util.attr(this, R.attr.apText))
        btnHide = menuButton("Hide", Util.attr(this, R.attr.apText))
        for (t in arrayOf(btnAdd, btnRemove, btnShow, btnHide)) {
            menu.addView(t, LinearLayout.LayoutParams(0, dp(56), 1f))
        }
        root.addView(menu, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        btnAdd.setOnClickListener {
            startActivityForResult(Intent(this, FolderPickerActivity::class.java), REQ_ADD)
        }
        btnRemove.setOnClickListener { if (checked.isNotEmpty()) confirmRemove() }
        btnShow.setOnClickListener { applyRule(FolderRules.SHOW) }
        btnHide.setOnClickListener { applyRule(FolderRules.HIDE) }

        setContentView(root)
        Util.applySystemBars(this) // dark / light system bar buttons follow the app theme
        reload()
        // The saved list is already fresh (every change on this page rescans). Scan here only if nothing was loaded yet.
        if (Library.all.isEmpty()) rescan()
    }

    private fun menuButton(label: String, color: Int): TextView {
        val t = TextView(this)
        t.text = label
        t.textSize = 15f
        t.setTypeface(null, android.graphics.Typeface.BOLD)
        t.setTextColor(color)
        t.gravity = Gravity.CENTER
        t.foreground = Util.selectableBackground(this)
        return t
    }

    // ------------------------------------------------------------------ actions

    private fun applyRule(state: String) {
        if (checked.isEmpty()) return
        FolderRules.setRule(ArrayList(checked), state)
        checked.clear()
        afterChange()
    }

    private fun confirmRemove() {
        AlertDialog.Builder(this).setTitle("Remove " + checked.size + (if (checked.size == 1) " folder?" else " folders?"))
            .setMessage("They leave this list and go back to normal behaviour (their Show / Hide setting is cleared). "
                    + "Your files are NOT deleted.")
            .setPositiveButton("Remove") { _, _ ->
                FolderRules.remove(ArrayList(checked))
                checked.clear()
                afterChange()
            }
            .setNegativeButton("Cancel", null).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != REQ_ADD || res != RESULT_OK) return
        val path = data?.getStringExtra("path") ?: return
        FolderRules.addExplicit(path)
        Toast.makeText(this, "Added " + Util.lastSeg(path) + ". Tick it and press Show to list its videos.", Toast.LENGTH_LONG).show()
        afterChange()
    }

    /** Show the new state right away, then rescan (added / shown folders are read from the file system). */
    private fun afterChange() {
        reload()
        rescan()
    }

    private fun rescan() {
        Library.refresh(this) {
            if (!isFinishing && !isDestroyed) reload()
        }
    }

    // ------------------------------------------------------------------ data

    private fun reload() {
        roots = Util.storageRoots(this)
        val snap = FolderRules.snapshot(Library.noMedia)
        showNoMediaNow = snap.showNoMedia
        val counts = HashMap<String, Int>()
        for (f in Library.all) counts[f.folder] = (counts[f.folder] ?: 0) + 1
        val addedSet = FolderRules.added()
        val paths = LinkedHashSet<String>()
        // only the user's own list: added folders + folders with a Show / Hide rule
        paths.addAll(addedSet)
        paths.addAll(snap.rules.keys)
        entries.clear()
        for (p in paths) {
            val eff = snap.ruleFor(p)
            val e = Entry(p)
            e.count = counts[p] ?: 0
            e.added = addedSet.contains(p)
            e.state = eff?.first
            e.ownRule = eff != null && eff.second == p
            e.noMedia = snap.isNoMedia(p)
            entries.add(e)
        }
        entries.sortWith(compareBy<Entry>({ Util.lastSeg(it.path).lowercase() }, { it.path }))
        val present = HashSet<String>()
        for (e in entries) present.add(e.path)
        checked.retainAll(present)
        titleView.text = if (entries.isEmpty()) "Folders" else "Folders (" + entries.size + ")"
        emptyView.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
        updateButtons()
        Util.clearListPress(listView)
    }

    private fun updateButtons() {
        val any = checked.isNotEmpty()
        for (t in arrayOf(btnRemove, btnShow, btnHide)) {
            t.alpha = if (any) 1f else 0.35f
            t.isEnabled = any
        }
        selectAll.isChecked = entries.isNotEmpty() && checked.size == entries.size
    }

    // ------------------------------------------------------------------ adapter

    private inner class EntryAdapter : BaseAdapter() {
        override fun getCount() = entries.size
        override fun getItem(i: Int): Any = entries[i]
        override fun getItemId(i: Int): Long = i.toLong()

        override fun getView(i: Int, v: View?, parent: ViewGroup?): View {
            val row = v ?: makeRow()
            val h = row.tag as Holder
            val e = entries[i]

            h.title.text = if (roots.contains(e.path)) Util.rootLabel(e.path) else Util.lastSeg(e.path)
            h.path.text = e.path

            // Strike-through (cut line) = this folder is explicitly not allowed to show.
            val hidden = e.state == FolderRules.HIDE
            h.title.paintFlags = if (hidden) h.title.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            else h.title.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            h.title.setTextColor(Util.attr(this@FoldersActivity, if (hidden) R.attr.apText2 else R.attr.apText))

            val parts = ArrayList<String>()
            parts.add(if (e.count == 1) "1 file" else e.count.toString() + " files")
            if (e.added) parts.add("added")
            when (e.state) {
                FolderRules.SHOW -> parts.add(if (e.ownRule) "always shown" else "shown (parent)")
                FolderRules.HIDE -> parts.add(if (e.ownRule) "hidden" else "hidden (parent)")
            }
            if (e.noMedia) {
                parts.add(if (e.state != null) ".nomedia"
                else if (showNoMediaNow) ".nomedia (shown by Settings switch)" else ".nomedia (not shown)")
            } else if (e.state == null) parts.add("normal")
            h.status.text = TextUtils.join(" · ", parts)

            h.cb.isChecked = checked.contains(e.path)
            Util.clearPress(row)       // a recycled row may still be mid-ripple from an earlier tap
            return row
        }

        private fun makeRow(): View {
            val a = this@FoldersActivity
            val row = LinearLayout(a)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(8), dp(8), dp(16), dp(8))
            row.minimumHeight = dp(68)
            row.foreground = Util.selectableBackground(a)
            // tick box: the row click toggles it, so it must not take clicks itself
            val cb = CheckBox(a)
            cb.isClickable = false
            cb.isFocusable = false
            row.addView(cb, LinearLayout.LayoutParams(dp(48), dp(48)))
            val icon = ImageView(a)
            icon.setImageResource(R.drawable.ic_folder)
            icon.setColorFilter(0xFF454C57.toInt())
            row.addView(icon, LinearLayout.LayoutParams(dp(32), dp(32)))
            val col = LinearLayout(a)
            col.orientation = LinearLayout.VERTICAL
            val title = TextView(a)
            title.textSize = 16f
            title.isSingleLine = true
            title.ellipsize = TextUtils.TruncateAt.END
            val path = TextView(a)
            path.textSize = 11f
            path.setTextColor(Util.attr(a, R.attr.apText2))
            path.isSingleLine = true
            path.ellipsize = TextUtils.TruncateAt.START
            val status = TextView(a)
            status.textSize = 12f
            status.setTextColor(Util.attr(a, R.attr.apAccent))
            status.isSingleLine = true
            status.ellipsize = TextUtils.TruncateAt.END
            col.addView(title)
            col.addView(path)
            col.addView(status)
            val clp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            clp.marginStart = dp(12)
            row.addView(col, clp)
            row.tag = Holder(cb, title, path, status)
            return row
        }
    }
}
