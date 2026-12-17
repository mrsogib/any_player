package com.example.unifiedplayer

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.MediaStore
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Finds all media files.
 *  1. MediaStore (fast, what the app always used).
 *  2. NEW: a direct file-system scan, only when needed:
 *       - for every folder the user ADDED / set to Show / Hide on the Folders page, and
 *       - for the whole storage when "Show .nomedia folders" is on (MediaStore never lists those files).
 * [all] holds EVERYTHING found; what is visible is decided later by [FolderRules.Snapshot].
 */
object Library {
    @Volatile var all: List<MediaFile> = emptyList()
        private set
    /** Folders that contain a .nomedia file, or sit below one (as found by the last scan). */
    @Volatile var noMedia: Set<String> = emptySet()
        private set
    /**
     * Folders read by the last folder-scan with the folder's "last changed" time. A folder whose time did not change
     * has the same files, so the next scan reuses them without listing the folder or touching its files.
     */
    @Volatile private var dirInfo: Map<String, Long> = emptyMap()
    @Volatile private var gen = 0
    private val ui = Handler(Looper.getMainLooper())

    private val VIDEO_EXT = setOf("mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "3gp", "3g2", "m4v",
        "mpg", "mpeg", "ts", "m2ts", "mts", "vob", "ogv", "divx", "asf", "rm", "rmvb")
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "oga", "opus", "wma", "amr", "mka")

    /** duration/width/height of files found by the folder scan, so the next scan does not read them again */
    private val metaCache = ConcurrentHashMap<String, LongArray>()

    /**
     * Scans on a worker thread. Call from the UI thread. [done] runs on the UI thread with `true` for the
     * complete result. A scan that was overtaken by a newer one is dropped, so old results can never
     * overwrite newer ones (race fix).
     *
     * SPEED (change): the last complete result is saved on disk ([saveCache]) and shown at once on the next start,
     * so added / .nomedia folders are there immediately instead of "empty until the first refresh" (before, the list
     * lived in memory only and every start rebuilt it from zero). The scan then runs in the background and
     * replaces it. The thread runs at background priority so scrolling stays smooth while it works.
     */
    fun refresh(ctx: Context, done: (finalResult: Boolean) -> Unit) {
        val app = ctx.applicationContext
        val my = ++gen
        val rules = FolderRules.rules()
        val added = FolderRules.added()
        val noMediaOn = Prefs.bool("show_nomedia", false)
        Thread {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                val blocked = HashMap<String, Boolean>()

                // 1. nothing on screen yet: show the saved list immediately
                var haveCached = false
                var prevFiles: List<MediaFile> = all
                var prevDirs: Map<String, Long> = dirInfo
                if (all.isEmpty()) {
                    val c = loadCache(app)
                    if (c != null) {
                        haveCached = true
                        prevFiles = c.files
                        prevDirs = c.dirs
                        ui.post { if (my == gen) { all = c.files; noMedia = c.nm; dirInfo = c.dirs; done(false) } }
                    }
                }

                // 2. MediaStore (one database read)
                val store = ArrayList<MediaFile>()
                queryStore(app, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, false, store)
                queryStore(app, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, store)

                val roots = scanRoots(rules, added)
                val needFs = roots.isNotEmpty() || noMediaOn
                // With a file-system scan pending, show the quick result first only when there is nothing on
                // screen yet (no saved list either); otherwise the user would see the added folders vanish and come back.
                if (!needFs || (all.isEmpty() && !haveCached)) {
                    val nm = publish(my, store, blocked, roots, added, rules, !needFs, done)
                    if (!needFs) {
                        if (my == gen) { dirInfo = emptyMap(); saveCache(app, store, nm, emptyMap()) }
                        return@Thread
                    }
                }

                // 3. folders read straight from the file system. INCREMENTAL: a folder whose "last changed" time is the
                // same as in the last scan is not listed again; its files come from the previous result. Only
                // changed folders are listed (one cheap check per folder instead of several per file).
                val known = HashSet<String>()
                for (f in store) known.add(f.path)
                val files = ArrayList<MediaFile>(store)
                val visited = HashSet<String>()
                val byFolder = HashMap<String, MutableList<MediaFile>>()
                for (f in prevFiles) if (f.fromFs) byFolder.getOrPut(f.folder) { ArrayList() }.add(f)
                val children = HashMap<String, MutableList<String>>()
                for (d in prevDirs.keys) {
                    val i = d.lastIndexOf('/')
                    if (i > 0) children.getOrPut(d.substring(0, i)) { ArrayList() }.add(d)
                }
                val inc = Inc(prevDirs, byFolder, children, HashMap())
                for (r in roots) walk(File(r), false, known, files, my, visited, blocked, 0, inc)
                if (noMediaOn) {
                    for (r in Util.storageRoots(app)) walk(File(r), true, known, files, my, visited, blocked, 0, null)
                }
                val nm = publish(my, files, blocked, roots, added, rules, true, done)
                if (my == gen) { dirInfo = inc.newDirs; saveCache(app, files, nm, inc.newDirs) }
            } catch (e: Exception) {
                // never crash because of one unreadable folder
            }
        }.start()
    }

    /** Returns the set of .nomedia folders it worked out (the caller saves it with the list). */
    private fun publish(my: Int, files: List<MediaFile>, blocked: HashMap<String, Boolean>, roots: Collection<String>,
                        added: Set<String>, rules: Map<String, String>, isFinal: Boolean,
                        done: (Boolean) -> Unit): HashSet<String> {
        // .nomedia is checked ONLY for what really needs it. Every check is a File.exists() call into the
        // phone's storage layer, which is slow; doing it for every MediaStore folder and all their parents
        // on every refresh was the main reason refresh took long. MediaStore already leaves .nomedia folders out.
        val nm = HashSet<String>()
        val seen = HashSet<String>()
        for (f in files) if (f.fromFs && seen.add(f.folder) && isBlocked(f.folder, blocked)) nm.add(f.folder)
        // folders of the Folders page list (tiny list), so it can show their .nomedia status
        for (p in roots) if (isBlocked(p, blocked)) nm.add(p)
        for (p in added) if (isBlocked(p, blocked)) nm.add(p)
        for (p in rules.keys) if (isBlocked(p, blocked)) nm.add(p)
        ui.post {
            if (my == gen) {
                all = files
                noMedia = nm
                done(isFinal)
            }
        }
        return nm
    }

    /** What the incremental folder scan needs from the previous scan. */
    private class Inc(val prevDirs: Map<String, Long>, val prevByFolder: Map<String, List<MediaFile>>,
                      val children: Map<String, List<String>>, val newDirs: HashMap<String, Long>)

    private class Cached(val files: List<MediaFile>, val nm: Set<String>, val dirs: Map<String, Long>)

    // ------------------------------------------------------------------ saved list (disk cache)

    private const val CACHE_MAGIC = 0x414E5003        // change the last digit if the file layout ever changes

    private fun cacheFile(c: Context) = File(c.filesDir, "library_cache.bin")

    /** Saves the complete result (MediaStore + folder scan) so the next start can show it instantly. */
    private fun saveCache(c: Context, files: List<MediaFile>, nm: Set<String>, dirs: Map<String, Long>) {
        try {
            val tmp = File(c.filesDir, "library_cache.tmp")
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { o ->
                o.writeInt(CACHE_MAGIC)
                o.writeInt(files.size)
                for (f in files) {
                    o.writeLong(f.id); o.writeUTF(f.path); o.writeUTF(f.name); o.writeUTF(f.uri)
                    o.writeLong(f.duration); o.writeLong(f.size); o.writeLong(f.dateAdded)
                    o.writeInt(f.width); o.writeInt(f.height); o.writeBoolean(f.audio)
                }
                o.writeInt(nm.size)
                for (p in nm) o.writeUTF(p)
                o.writeInt(dirs.size)
                for ((d, t) in dirs) { o.writeUTF(d); o.writeLong(t) }
            }
            tmp.renameTo(cacheFile(c))              // written fully first, so a crash never leaves a half file
        } catch (ignored: Exception) { }
    }

    /** Reads the saved list, or null when there is none / it is damaged. Also refills [metaCache]. */
    private fun loadCache(c: Context): Cached? {
        val file = cacheFile(c)
        if (!file.exists()) return null
        try {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { i ->
                if (i.readInt() != CACHE_MAGIC) return null
                val n = i.readInt()
                if (n < 0 || n > 2000000) return null
                val out = ArrayList<MediaFile>(n)
                for (k in 0 until n) {
                    val f = MediaFile()
                    f.id = i.readLong(); f.path = i.readUTF(); f.name = i.readUTF(); f.uri = i.readUTF()
                    f.duration = i.readLong(); f.size = i.readLong(); f.dateAdded = i.readLong()
                    f.width = i.readInt(); f.height = i.readInt(); f.audio = i.readBoolean()
                    val sl = f.path.lastIndexOf('/')
                    f.folder = if (sl > 0) f.path.substring(0, sl) else "/"
                    // remember the details of folder-scanned files, so the next scan does not read them again
                    if (f.fromFs) metaCache[metaKey(f)] = longArrayOf(f.duration, f.width.toLong(), f.height.toLong())
                    out.add(f)
                }
                val m = i.readInt()
                val nm = HashSet<String>()
                for (k in 0 until m) nm.add(i.readUTF())
                val dn = i.readInt()
                val dirs = HashMap<String, Long>()
                for (k in 0 until dn) { val d = i.readUTF(); dirs[d] = i.readLong() }
                return Cached(out, nm, dirs)
            }
        } catch (e: Exception) {
            try { file.delete() } catch (ignored: Exception) { }
            return null
        }
    }

    /** Folders to read straight from the file system: the added ones and the ones set to Show. */
    private fun scanRoots(rules: Map<String, String>, added: Set<String>): List<String> {
        val set = LinkedHashSet<String>()
        set.addAll(added)
        for ((p, s) in rules) if (s == FolderRules.SHOW) set.add(p)
        // drop folders that sit inside another root: walking the parent already covers them
        val sorted = set.sortedBy { it.length }
        val out = ArrayList<String>()
        for (p in sorted) if (out.none { p == it || p.startsWith("$it/") }) out.add(p)
        return out
    }

    // ------------------------------------------------------------------ .nomedia

    /** True when [dir] or any parent has a .nomedia file. Cached per scan. */
    private fun isBlocked(dir: String, cache: HashMap<String, Boolean>): Boolean {
        val c = cache[dir]
        if (c != null) return c
        var res = try { File(dir, ".nomedia").exists() } catch (e: Exception) { false }
        if (!res) {
            val i = dir.lastIndexOf('/')
            if (i > 0) res = isBlocked(dir.substring(0, i), cache)
        }
        cache[dir] = res
        return res
    }

    // ------------------------------------------------------------------ file-system walk

    /**
     * @param onlyBlocked true for the whole-storage walk: only files inside .nomedia folders are taken,
     * everything else is MediaStore's job. false for user-chosen folders: every media file is taken.
     */
    private fun walk(dir: File, onlyBlocked: Boolean, known: MutableSet<String>, out: MutableList<MediaFile>,
                     my: Int, visited: MutableSet<String>, blocked: HashMap<String, Boolean>, depth: Int, inc: Inc?) {
        if (my != gen || depth > 40) return              // a newer scan started: stop early
        val path = dir.absolutePath
        if (onlyBlocked && skipInGlobalWalk(path, dir.name)) return
        var mt = 0L
        if (inc != null) {
            // Incremental scan: same "last changed" time as last scan = same files, no listing, no per-file calls.
            // (A folder's time changes when a file or sub-folder is added, removed or renamed in it.)
            mt = dir.lastModified()
            val prev = inc.prevDirs[path]
            if (prev != null && mt != 0L && prev == mt) {
                inc.newDirs[path] = mt
                val pf = inc.prevByFolder[path]
                if (pf != null) for (f in pf) if (known.add(f.path)) out.add(f)
                val ch = inc.children[path]
                if (ch != null) for (c in ch) walk(File(c), false, known, out, my, visited, blocked, depth + 1, inc)
                return
            }
        }
        val canon = try { dir.canonicalPath } catch (e: Exception) { path }
        if (!visited.add((if (onlyBlocked) "b:" else "a:") + canon)) return    // symlink loops
        val list = (try { dir.listFiles() } catch (e: Exception) { null }) ?: return
        if (inc != null && mt != 0L) inc.newDirs[path] = mt     // time taken BEFORE listing, so a change during it is caught next scan
        // the .nomedia check (a slow storage call) is needed only for the whole-storage walk
        val blockedHere = onlyBlocked && isBlocked(path, blocked)
        for (f in list) {
            if (my != gen) return
            if (f.isDirectory) walk(f, onlyBlocked, known, out, my, visited, blocked, depth + 1, inc)
            else if (!onlyBlocked || blockedHere) addFile(f, known, out)
        }
    }

    /** App-private data and cache folders hold no user videos and are unreadable on new Android anyway. */
    private fun skipInGlobalWalk(path: String, name: String): Boolean =
        path.endsWith("/Android/data") || path.endsWith("/Android/obb")
                || name == ".thumbnails" || name == ".cache"

    private fun addFile(f: File, known: MutableSet<String>, out: MutableList<MediaFile>) {
        val name = f.name
        if (name.startsWith("._")) return                 // macOS leftovers
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val audio = when {
            ext in VIDEO_EXT -> false
            ext in AUDIO_EXT -> true
            else -> return
        }
        val path = f.absolutePath
        if (audio && isSystemAudio(path)) return
        if (!known.add(path)) return                      // already known (MediaStore or earlier walk)
        val len = f.length()
        if (len <= 0) return
        val m = MediaFile()
        m.id = 0                                          // 0 = not in MediaStore (see MediaFile.fromFs)
        m.path = path
        m.name = name
        m.folder = f.parentFile?.absolutePath ?: "/"
        m.size = len
        m.dateAdded = f.lastModified() / 1000
        m.audio = audio
        m.uri = Uri.fromFile(f).toString()
        readMeta(m)
        out.add(m)
    }

    /** Key of a folder-scanned file: changes when the file is replaced or edited. */
    private fun metaKey(m: MediaFile): String = m.path + "|" + m.size + "|" + m.dateAdded

    /** Duration / size of the picture. Read once per file (MediaMetadataRetriever is slow), then remembered, also on disk. */
    private fun readMeta(m: MediaFile) {
        val key = metaKey(m)
        var v = metaCache[key]
        if (v == null) {
            v = longArrayOf(0, 0, 0)
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(m.path)
                v[0] = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                if (!m.audio) {
                    v[1] = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toLongOrNull() ?: 0
                    v[2] = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toLongOrNull() ?: 0
                }
            } catch (ignored: Exception) {
            } finally {
                try { r.release() } catch (ignored: Exception) { }
            }
            metaCache[key] = v
        }
        m.duration = v[0]
        m.width = v[1].toInt()
        m.height = v[2].toInt()
    }

    private fun isSystemAudio(path: String): Boolean =
        path.contains("/Ringtones/") || path.contains("/Notifications/") || path.contains("/Alarms/")
                || path.contains("/Android/data/") || path.contains("/Android/media/")

    // ------------------------------------------------------------------ MediaStore

    @Suppress("DEPRECATION")
    private fun queryStore(c: Context, coll: Uri, audio: Boolean, out: MutableList<MediaFile>) {
        val proj = if (audio)
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED, MediaStore.Audio.Media.DURATION)
        else
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED, MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT)
        var cur: Cursor? = null
        try {
            cur = c.contentResolver.query(coll, proj, null, null, null) ?: return
            while (cur.moveToNext()) {
                val path = cur.getString(1) ?: continue
                if (audio && isSystemAudio(path)) continue
                val f = MediaFile()
                f.id = cur.getLong(0)
                f.path = path
                f.name = cur.getString(2) ?: Util.lastSeg(path)
                f.size = cur.getLong(3)
                f.dateAdded = cur.getLong(4)
                f.duration = cur.getLong(5)
                if (!audio) {
                    f.width = cur.getInt(6)
                    f.height = cur.getInt(7)
                }
                f.audio = audio
                f.folder = File(path).parentFile?.absolutePath ?: "/"
                f.uri = ContentUris.withAppendedId(coll, f.id).toString()
                out.add(f)
            }
        } catch (ignored: Exception) {
        } finally {
            cur?.close()
        }
    }
}
