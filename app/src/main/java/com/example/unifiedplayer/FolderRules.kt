package com.example.unifiedplayer

/**
 * Folder management. The Folders page is the user's own "consideration list": it only holds
 *   - folders the user ADDED with the visual folder browser, and
 *   - folders that have a Show / Hide rule (for example hidden with a long press in the main list).
 * It does NOT list every normal folder of the phone. It starts empty.
 *
 * What the list controls is ONLY Show / Hide:
 *   SHOW - always shown, even when the folder (or a parent) contains a .nomedia file.
 *   HIDE - never shown in the main lists (struck through on the Folders page). The old
 *          "Show hidden folders" setting still lets the user peek at them.
 *   no rule - normal behaviour: shown, except inside a .nomedia folder while the
 *          "Show .nomedia folders" switch is off.
 * Add and Remove only change the LIST, never what is shown:
 *   Add    - puts a folder in the list (no rule is set; press Show to make a .nomedia folder visible).
 *   Remove - takes the folder out of the list and clears its Show / Hide rule, so it behaves normally again.
 *            Files on the phone are never touched.
 * A rule covers the folder and everything below it; the MOST SPECIFIC rule wins.
 */
object FolderRules {
    const val SHOW = "show"
    const val HIDE = "hide"

    private const val K_RULES = "folder_rules"   // set of "state<TAB>path"
    private const val K_ADDED = "added_dirs"     // set of paths
    private const val SEP = '\t'

    /** Older versions kept hidden folders as a plain list; turn them into Hide rules once. */
    fun migrate() {
        val old = Prefs.set("hidden_folders")
        if (old.isEmpty()) return
        val m = rules()
        for (p in old) if (!m.containsKey(p)) m[p] = HIDE
        saveRules(m)
        Prefs.remove("hidden_folders")
    }

    fun rules(): HashMap<String, String> {
        val m = HashMap<String, String>()
        for (e in Prefs.set(K_RULES)) {
            val i = e.indexOf(SEP)
            // "removed" was a state of an earlier draft: ignore it, so those folders behave normally
            if (i > 0 && (e.substring(0, i) == SHOW || e.substring(0, i) == HIDE)) m[e.substring(i + 1)] = e.substring(0, i)
        }
        return m
    }

    private fun saveRules(m: Map<String, String>) {
        val out = HashSet<String>()
        for ((path, state) in m) out.add(state + SEP + path)
        Prefs.putSet(K_RULES, out)
    }

    fun added(): MutableSet<String> = Prefs.set(K_ADDED)

    /** Sets [state] on every path; null clears the rule. */
    fun setRule(paths: Collection<String>, state: String?) {
        val m = rules()
        for (p in paths) if (state == null) m.remove(p) else m[p] = state
        saveRules(m)
    }

    /** "Add": only puts the folder in the list. It does not make anything visible or hidden. */
    fun addExplicit(path: String) {
        val a = added()
        a.add(path)
        Prefs.putSet(K_ADDED, a)
    }

    /** "Remove": the folders leave the list and their Show / Hide rule is cleared (back to normal behaviour). */
    fun remove(paths: Collection<String>) {
        val a = added()
        a.removeAll(paths.toSet())
        Prefs.putSet(K_ADDED, a)
        setRule(paths, null)
    }

    fun snapshot(noMedia: Set<String>): Snapshot =
        Snapshot(rules(), Prefs.bool("show_nomedia", false), Prefs.bool("show_hidden", false), noMedia)

    /** A frozen view of all rules + toggles, used to decide quickly (and consistently) what is visible. */
    class Snapshot(
        val rules: Map<String, String>,
        val showNoMedia: Boolean,
        val showHidden: Boolean,
        private val noMedia: Set<String>
    ) {
        private val memo = HashMap<String, Boolean>()

        /** Most specific rule for [folder] (its own, else the nearest parent's) as (state, ownerPath), or null. */
        fun ruleFor(folder: String): Pair<String, String>? {
            var p: String = folder
            while (p.isNotEmpty()) {
                val s = rules[p]
                if (s != null) return Pair(s, p)
                val i = p.lastIndexOf('/')
                if (i <= 0) break
                p = p.substring(0, i)
            }
            return null
        }

        /** True when the folder, or a parent, holds a .nomedia file (as found by the last scan). */
        fun isNoMedia(folder: String): Boolean = noMedia.contains(folder)

        /** True when the folder's files are listed. */
        fun visible(folder: String): Boolean = memo.getOrPut(folder) { compute(folder) }

        private fun compute(folder: String): Boolean {
            val r = ruleFor(folder)?.first
            if (r == SHOW) return true                       // explicit Show beats .nomedia
            if (r == HIDE && !showHidden) return false
            return showNoMedia || !isNoMedia(folder)          // regular folder (or Hide peeked at)
        }
    }
}
