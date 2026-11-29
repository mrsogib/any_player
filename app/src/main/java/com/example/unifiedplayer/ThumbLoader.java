package com.example.unifiedplayer;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ThumbLoader {
    private static final ExecutorService EX = Executors.newFixedThreadPool(3);
    private static final LruCache<Long, Bitmap> CACHE = new LruCache<>(200);
    private static final Handler UI = new Handler(Looper.getMainLooper());

    public static void load(final Context ctx, final long id, final ImageView iv) {
        Bitmap cached = CACHE.get(id);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        iv.setImageDrawable(null);
        final ContentResolver cr = ctx.getApplicationContext().getContentResolver();
        EX.execute(new Runnable() {
            @Override public void run() {
                Bitmap bmp = null;
                try {
                    if (Build.VERSION.SDK_INT >= 29) {
                        bmp = cr.loadThumbnail(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id),
                                new Size(320, 180), null);
                    } else {
                        bmp = MediaStore.Video.Thumbnails.getThumbnail(cr, id, MediaStore.Video.Thumbnails.MINI_KIND, null);
                    }
                } catch (Exception ignored) { }
                final Bitmap fb = bmp;
                if (fb == null) return;
                CACHE.put(id, fb);
                UI.post(new Runnable() {
                    @Override public void run() {
                        Object t = iv.getTag();
                        if (t instanceof Long && ((Long) t).longValue() == id) iv.setImageBitmap(fb);
                    }
                });
            }
        });
    }
}
