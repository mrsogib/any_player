package com.example.unifiedplayer

/** One playable file. Comes either from MediaStore or (new) from the file-system scan of user-chosen folders. */
class MediaFile {
    var id = 0L
    var path = ""
    var name = ""
    var folder = ""
    var uri = ""
    var duration = 0L
    var size = 0L
    var dateAdded = 0L
    var width = 0
    var height = 0
    var audio = false

    /** True when MediaStore does not know this file (found by the folder scan, e.g. inside a .nomedia folder). */
    val fromFs: Boolean get() = id <= 0L

    /** Key for the thumbnail cache / ImageView tag: MediaStore id when there is one, otherwise the path. */
    val thumbKey: String get() = if (id > 0L) "i$id" else "p$path"
}
