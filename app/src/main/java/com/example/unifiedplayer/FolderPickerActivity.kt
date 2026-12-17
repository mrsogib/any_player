package com.example.unifiedplayer

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.io.File

/**
 * Visual folder browser (new requirement): the user "routes" through the phone's folders by tapping,
 * and explicitly adds the folder they are standing in with the bottom button.
 * Returns the chosen path in the result Intent under "path".
 *
 * Starts at the list of storage volumes (internal memory, SD card ...). Folders that contain a
 * .nomedia file are marked, because those are the ones the user usually wants to add.
 * Needs "All files access" (asked once by MainActivity); without it the folder can't be read and a
 * tap on the message opens the permission screen.
 */
class FolderPickerActivity : Activity() {
    private class Item(val path: String, val label: String, val noMedia: Boolean)
    private class Holder(val label: TextView, val sub: TextView)

    private var cur: String? = null              // null = the list of storage volumes
    private var unreadable = false
    private lateinit var roots: List<String>
    private val items = ArrayList<Item>()
    private lateinit var listView: ListView
    private lateinit var titleView: TextView
    private lateinit var pathView: TextView
    private lateinit var msgView: TextView
    private lateinit var addBtn: TextView
    private lateinit var adapter: DirAdapter

    private fun dp(v: Int) = Util.dp(this, v)

    override fun onCreate(b: Bundle?) {
        Prefs.init(this)
        Util.applyTheme(this)
        super.onCreate(b)
        roots = Util.storageRoots(this)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Util.attr(this, R.attr.apBg))

        // top bar: back + title + current path
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(8), 0, dp(16), 0)
        val back = ImageButton(this)
        back.setImageResource(R.drawable.ic_back)
        back.setColorFilter(Util.attr(this, R.attr.apText))
        back.background = Util.selectableBackground(this)
        back.setOnClickListener { up() }
        bar.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        val titles = LinearLayout(this)
        titles.orientation = LinearLayout.VERTICAL
        titleView = TextView(this)
        titleView.textSize = 20f
        titleView.setTypeface(null, android.graphics.Typeface.BOLD)
        titleView.setTextColor(Util.attr(this, R.attr.apText))
        titleView.isSingleLine = true
        titleView.ellipsize = TextUtils.TruncateAt.END
        pathView = TextView(this)
        pathView.textSize = 12f
        pathView.setTextColor(Util.attr(this, R.attr.apText2))
        pathView.isSingleLine = true
        pathView.ellipsize = TextUtils.TruncateAt.START
        titles.addView(titleView)
        titles.addView(pathView)
        val tlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        tlp.marginStart = dp(8)
        bar.addView(titles, tlp)
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)))

        // list of sub-folders. The ListView's own selector is switched off: its press highlight stays on
        // screen after the content changes. Each row has its own ripple instead (see Util.selectableBackground).
        adapter = DirAdapter()
        listView = ListView(this)
        listView.selector = ColorDrawable(0)
        listView.divider = ColorDrawable(Util.attr(this, R.attr.apDivider))
        listView.dividerHeight = dp(1)
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, pos, _ -> show(items[pos].path, null) }

        msgView = TextView(this)
        msgView.setTextColor(Util.attr(this, R.attr.apText2))
        msgView.textSize = 16f
        msgView.gravity = Gravity.CENTER
        msgView.setPadding(dp(24), dp(24), dp(24), dp(24))
        msgView.visibility = View.GONE
        msgView.setOnClickListener { if (unreadable && !Util.hasAllFiles()) Util.openAllFilesAccess(this) }

        val frame = FrameLayout(this)
        frame.addView(listView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(msgView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // bottom button: adds the folder the user is currently inside
        addBtn = TextView(this)
        addBtn.text = "Add this folder"
        addBtn.textSize = 16f
        addBtn.setTypeface(null, android.graphics.Typeface.BOLD)
        addBtn.setTextColor(0xFFFFFFFF.toInt())
        addBtn.gravity = Gravity.CENTER
        val bg = GradientDrawable()
        bg.setColor(Util.attr(this, R.attr.apAccent))
        bg.cornerRadius = dp(10).toFloat()
        addBtn.background = bg
        addBtn.foreground = Util.selectableBackground(this)
        addBtn.setOnClickListener {
            val c = cur
            if (c != null) {
                setResult(RESULT_OK, Intent().putExtra("path", c))
                finish()
            }
        }
        val blp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52))
        blp.setMargins(dp(16), dp(8), dp(16), dp(12))
        root.addView(addBtn, blp)

        setContentView(root)
        Util.applySystemBars(this) // dark / light system bar buttons follow the app theme
        show(null, null)
    }

    override fun onResume() {
        super.onResume()
        // back from the "All files access" screen: try reading the folder again
        if (unreadable && Util.hasAllFiles()) show(cur, null)
    }

    override fun onBackPressed() = up()

    /** One step up: folder -> parent, storage root -> list of volumes, list of volumes -> close. */
    private fun up() {
        val c = cur
        if (c == null) { finish(); return }
        if (roots.contains(c)) show(null, c) else show(File(c).parent, c)
    }

    /** Shows [path] (null = storage volumes). [focus] is the child we came from, so the list scrolls back to it. */
    private fun show(path: String?, focus: String?) {
        cur = path
        items.clear()
        unreadable = false
        msgView.visibility = View.GONE
        if (path == null) {
            for (r in roots) items.add(Item(r, Util.rootLabel(r), false))
            titleView.text = "Choose a folder"
            pathView.text = "Storage"
        } else {
            val dirs = try { File(path).listFiles() } catch (e: Exception) { null }
            if (dirs == null) {
                unreadable = true
                msgView.text = if (Util.hasAllFiles()) "This folder can't be read."
                else "This folder can't be read.\nTap here to allow \"All files access\"."
                msgView.visibility = View.VISIBLE
            } else {
                val sorted = dirs.filter { it.isDirectory }.sortedBy { it.name.lowercase() }
                for (d in sorted) items.add(Item(d.absolutePath, d.name, File(d, ".nomedia").exists()))
                if (items.isEmpty()) {
                    msgView.text = "No folders inside.\nYou can still add this one."
                    msgView.visibility = View.VISIBLE
                }
            }
            titleView.text = if (roots.contains(path)) Util.rootLabel(path) else Util.lastSeg(path)
            pathView.text = path
        }
        addBtn.alpha = if (path == null) 0.4f else 1f
        adapter.notifyDataSetChanged()
        val idx = if (focus == null) 0 else items.indexOfFirst { it.path == focus }
        listView.setSelection(Math.max(0, idx))
        // the tap that opened this folder must not leave a highlight on the new list
        Util.clearListPress(listView)
        listView.post { Util.clearListPress(listView) }
    }

    private inner class DirAdapter : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(i: Int): Any = items[i]
        override fun getItemId(i: Int): Long = i.toLong()

        override fun getView(i: Int, v: View?, parent: ViewGroup?): View {
            val row = v ?: makeRow()
            val h = row.tag as Holder
            val item = items[i]
            h.label.text = item.label
            h.sub.text = if (item.noMedia) ".nomedia folder" else ""
            h.sub.visibility = if (item.noMedia) View.VISIBLE else View.GONE
            // a recycled row may still be mid-ripple from an earlier tap
            Util.clearPress(row)
            return row
        }

        private fun makeRow(): View {
            val row = LinearLayout(this@FolderPickerActivity)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(16), dp(12), dp(16), dp(12))
            row.minimumHeight = dp(60)
            row.foreground = Util.selectableBackground(this@FolderPickerActivity)
            val icon = ImageView(this@FolderPickerActivity)
            icon.setImageResource(R.drawable.ic_folder)
            icon.setColorFilter(0xFF454C57.toInt())
            row.addView(icon, LinearLayout.LayoutParams(dp(36), dp(36)))
            val col = LinearLayout(this@FolderPickerActivity)
            col.orientation = LinearLayout.VERTICAL
            val label = TextView(this@FolderPickerActivity)
            label.textSize = 16f
            label.setTextColor(Util.attr(this@FolderPickerActivity, R.attr.apText))
            label.isSingleLine = true
            label.ellipsize = TextUtils.TruncateAt.END
            val sub = TextView(this@FolderPickerActivity)
            sub.textSize = 12f
            sub.setTextColor(Util.attr(this@FolderPickerActivity, R.attr.apAccent))
            col.addView(label)
            col.addView(sub)
            val clp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            clp.marginStart = dp(14)
            row.addView(col, clp)
            row.tag = Holder(label, sub)
            return row
        }
    }
}
