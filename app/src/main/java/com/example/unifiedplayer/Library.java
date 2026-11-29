package com.example.unifiedplayer;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class Library {
    public static List<MediaFile> scan(Context c) {
        List<MediaFile> out = new ArrayList<>();
        query(c, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, false, out);
        query(c, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, out);
        return out;
    }

    private static void query(Context c, Uri coll, boolean audio, List<MediaFile> out) {
        String[] proj = audio
                ? new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED, MediaStore.Audio.Media.DURATION}
                : new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED, MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT};
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(coll, proj, null, null, null);
            if (cur == null) return;
            while (cur.moveToNext()) {
                String path = cur.getString(1);
                if (path == null) continue;
                if (audio && (path.contains("/Ringtones/") || path.contains("/Notifications/")
                        || path.contains("/Alarms/") || path.contains("/Android/data/")
                        || path.contains("/Android/media/"))) continue;
                MediaFile f = new MediaFile();
                f.id = cur.getLong(0);
                f.path = path;
                f.name = cur.getString(2);
                if (f.name == null) f.name = Util.lastSeg(path);
                f.size = cur.getLong(3);
                f.dateAdded = cur.getLong(4);
                f.duration = cur.getLong(5);
                if (!audio) {
                    f.width = cur.getInt(6);
                    f.height = cur.getInt(7);
                }
                f.audio = audio;
                File parent = new File(path).getParentFile();
                f.folder = parent == null ? "/" : parent.getAbsolutePath();
                f.uri = ContentUris.withAppendedId(coll, f.id).toString();
                out.add(f);
            }
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
        }
    }
}
