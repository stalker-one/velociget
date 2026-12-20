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

    /** Where a new file goes: YouTube Downloader puts videos / music / pictures into Movies / Music / Pictures when "save in Gallery" is on (Gallery apps do not list the Downloads folder). */
    static Object[] target(Context c, String mime, boolean gallery) {
        String m = mime == null ? "" : mime;
        String f = Prefs.folder(c);
        if (gallery && c.getResources().getBoolean(R.bool.is_youtube) && Build.VERSION.SDK_INT >= 29) {
            if (m.startsWith("video/")) return new Object[]{MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_MOVIES + "/" + f};
            if (m.startsWith("audio/")) return new Object[]{MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_MUSIC + "/" + f};
            if (m.startsWith("image/")) return new Object[]{MediaStore.Images.Media.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_PICTURES + "/" + f};
        }
        return new Object[]{MediaStore.Downloads.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_DOWNLOADS + "/" + f};
    }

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
