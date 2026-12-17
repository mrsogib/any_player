package com.example.unifiedplayer

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.File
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
     */
    fun refresh(ctx: Context, done: (finalResult: Boolean) -> Unit) {
        val app = ctx.applicationContext
        val my = ++gen
        val rules = FolderRules.rules()
        val added = FolderRules.added()
        val noMediaOn = Prefs.bool("show_nomedia", false)
        Thread {
            try {
                val blocked = HashMap<String, Boolean>()
                val store = ArrayList<MediaFile>()
                queryStore(app, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, false, store)
                queryStore(app, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, store)

                val roots = scanRoots(rules, added)
                val needFs = roots.isNotEmpty() || noMediaOn
                // With a file-system scan pending, show the quick result first only when there is nothing on
                // screen yet; otherwise the user would see the added folders vanish and come back.
                if (!needFs || all.isEmpty()) publish(my, store, blocked, roots, added, rules, !needFs, done)
                if (!needFs) return@Thread

                val known = HashSet<String>()
                for (f in store) known.add(f.path)
                val files = ArrayList<MediaFile>(store)
                val visited = HashSet<String>()
                for (r in roots) walk(File(r), false, known, files, my, visited, blocked, 0)
                if (noMediaOn) {
                    for (r in Util.storageRoots(app)) walk(File(r), true, known, files, my, visited, blocked, 0)
                }
                publish(my, files, blocked, roots, added, rules, true, done)
            } catch (e: Exception) {
                // never crash because of one unreadable folder
            }
        }.start()
    }

    private fun publish(my: Int, files: List<MediaFile>, blocked: HashMap<String, Boolean>, roots: Collection<String>,
                        added: Set<String>, rules: Map<String, String>, isFinal: Boolean,
                        done: (Boolean) -> Unit) {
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
                     my: Int, visited: MutableSet<String>, blocked: HashMap<String, Boolean>, depth: Int) {
        if (my != gen || depth > 40) return              // a newer scan started: stop early
        val path = dir.absolutePath
        if (onlyBlocked && skipInGlobalWalk(path, dir.name)) return
        val canon = try { dir.canonicalPath } catch (e: Exception) { path }
        if (!visited.add((if (onlyBlocked) "b:" else "a:") + canon)) return    // symlink loops
        val list = (try { dir.listFiles() } catch (e: Exception) { null }) ?: return
        val blockedHere = isBlocked(path, blocked)
        for (f in list) {
            if (my != gen) return
            if (f.isDirectory) walk(f, onlyBlocked, known, out, my, visited, blocked, depth + 1)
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
        readMeta(f, m)
        out.add(m)
    }

    private fun readMeta(f: File, m: MediaFile) {
        val key = m.path + "|" + m.size + "|" + f.lastModified()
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
