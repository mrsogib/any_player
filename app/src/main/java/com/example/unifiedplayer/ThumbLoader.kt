package com.example.unifiedplayer

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.Executors

object ThumbLoader {
    private val EX = Executors.newFixedThreadPool(3)
    private val CACHE = LruCache<String, Bitmap>(200)
    private val UI = Handler(Looper.getMainLooper())

    /**
     * Loads the thumbnail of [f] into [iv]. The caller must set `iv.tag = f.thumbKey` first, so a late
     * result is never drawn into a recycled row that now shows another file.
     * Files known to MediaStore use its thumbnail; files only found by the folder scan (e.g. inside a
     * .nomedia folder) get one made straight from the file.
     */
    fun load(ctx: Context, f: MediaFile, iv: ImageView) {
        val key = f.thumbKey
        val cached = CACHE.get(key)
        if (cached != null) { iv.setImageBitmap(cached); return }
        iv.setImageDrawable(null)
        val cr = ctx.applicationContext.contentResolver
        val id = f.id
        val path = f.path
        val size = f.size
        val stamp = f.dateAdded
        val cacheDir = ctx.applicationContext.cacheDir
        EX.execute {
            var bmp: Bitmap? = null
            try {
                bmp = if (id > 0L) storeThumb(cr, id) else fileThumb(cacheDir, path, size, stamp)
            } catch (ignored: Exception) { }
            val fb = bmp ?: return@execute
            CACHE.put(key, fb)
            UI.post { if (iv.tag == key) iv.setImageBitmap(fb) }
        }
    }

    @Suppress("DEPRECATION")
    private fun storeThumb(cr: android.content.ContentResolver, id: Long): Bitmap? =
        if (Build.VERSION.SDK_INT >= 29) {
            cr.loadThumbnail(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id),
                Size(320, 180), null)
        } else {
            MediaStore.Video.Thumbnails.getThumbnail(cr, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
        }

    /**
     * Thumbnail for a file MediaStore does not know. Decoding a video frame is slow, so the picture is kept
     * as a small JPEG in the app's cache folder (one file per video; it is renewed when the video changes).
     * Android may clear that cache folder when space is low; the thumbnails are then simply made again.
     */
    @Suppress("DEPRECATION")
    private fun fileThumb(cacheDir: File, path: String, size: Long, stamp: Long): Bitmap? {
        val dir = File(cacheDir, "thumbs")
        val name = MessageDigest.getInstance("SHA-1").digest("$path|$size|$stamp".toByteArray())
            .joinToString("") { "%02x".format(it) } + ".jpg"
        val cf = File(dir, name)
        if (cf.exists()) {
            val b = BitmapFactory.decodeFile(cf.path)
            if (b != null) return b
        }
        val bmp = (if (Build.VERSION.SDK_INT >= 29) ThumbnailUtils.createVideoThumbnail(File(path), Size(320, 180), null)
        else ThumbnailUtils.createVideoThumbnail(path, MediaStore.Images.Thumbnails.MINI_KIND)) ?: return null
        try {
            dir.mkdirs()
            FileOutputStream(cf).use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        } catch (ignored: Exception) { }
        return bmp
    }
}
