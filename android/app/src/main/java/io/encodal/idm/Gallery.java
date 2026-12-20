package io.encodal.idm;

import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;

/** "Show downloads in the phone's gallery": when it is off a .nomedia marker keeps the download folder out of Gallery and other media apps. */
final class Gallery {
    private Gallery() { }

    static final String KEY = "show_in_gallery";

    static boolean on(Context c) { return Prefs.getBool(c, KEY, true); }

    /** Makes the download folder match the setting (runs in the background; safe to call often). */
    static void apply(final Context ctx) {
        final Context c = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                String rel = Environment.DIRECTORY_DOWNLOADS + "/" + Prefs.folder(c) + "/";
                boolean show = on(c);
                if (Build.VERSION.SDK_INT >= 29) {
                    Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                    long id = -1;
                    try (Cursor q = c.getContentResolver().query(coll, new String[]{MediaStore.Downloads._ID},
                            MediaStore.Downloads.DISPLAY_NAME + "=? AND " + MediaStore.Downloads.RELATIVE_PATH + "=?", new String[]{".nomedia", rel}, null)) {
                        if (q != null && q.moveToFirst()) id = q.getLong(0);
                    }
                    if (show && id >= 0) {
                        c.getContentResolver().delete(ContentUris.withAppendedId(coll, id), null, null);
                        scanFolder(c, rel);
                    } else if (!show && id < 0) {
                        ContentValues v = new ContentValues();
                        v.put(MediaStore.Downloads.DISPLAY_NAME, ".nomedia");
                        v.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
                        v.put(MediaStore.Downloads.RELATIVE_PATH, rel);
                        c.getContentResolver().insert(coll, v);
                    }
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), Prefs.folder(c));
                    File nm = new File(dir, ".nomedia");
                    if (show && nm.exists()) { nm.delete(); scanFolder(c, rel); }
                    else if (!show) { dir.mkdirs(); nm.createNewFile(); }
                }
            } catch (Throwable ignored) { }
        }, "gallery-apply").start();
    }

    private static void scanFolder(Context c, String rel) {
        try {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), rel.substring(Environment.DIRECTORY_DOWNLOADS.length() + 1));
            File[] fs = dir.listFiles();
            if (fs == null) return;
            String[] paths = new String[fs.length];
            for (int i = 0; i < fs.length; i++) paths[i] = fs[i].getPath();
            MediaScannerConnection.scanFile(c, paths, null, null);
        } catch (Throwable ignored) { }
    }
}
