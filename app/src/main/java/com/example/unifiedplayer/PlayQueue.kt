package com.example.unifiedplayer

/** The list handed from the UI to the playback service. [stamp] changes whenever a new queue is set. */
object PlayQueue {
    val uris = ArrayList<String>()
    /** null entry = online link (no local path). */
    val paths = ArrayList<String?>()
    val titles = ArrayList<String>()
    @JvmField var start = 0
    @JvmField var stamp = 0L

    fun set(u: List<String>, p: List<String?>, t: List<String>, s: Int) {
        uris.clear(); paths.clear(); titles.clear()
        uris.addAll(u); paths.addAll(p); titles.addAll(t)
        start = s
        stamp++
    }

    fun setSingle(uri: String, path: String?, title: String) {
        uris.clear(); paths.clear(); titles.clear()
        uris.add(uri); paths.add(path); titles.add(title)
        start = 0
        stamp++
    }
}
