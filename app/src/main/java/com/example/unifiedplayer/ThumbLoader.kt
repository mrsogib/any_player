package com.example.unifiedplayer

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.io.File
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
        EX.execute {
            var bmp: Bitmap? = null
            try {
                bmp = if (id > 0L) storeThumb(cr, id) else fileThumb(path)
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

    @Suppress("DEPRECATION")
    private fun fileThumb(path: String): Bitmap? =
        if (Build.VERSION.SDK_INT >= 29) ThumbnailUtils.createVideoThumbnail(File(path), Size(320, 180), null)
        else ThumbnailUtils.createVideoThumbnail(path, MediaStore.Images.Thumbnails.MINI_KIND)
}
