package io.encodal.idm;

import android.content.Context;

import java.io.File;

/** "Clear cache": temporary files (thumbnails, previews, update files, half-built downloads of finished or failed items). Files of running downloads stay. */
final class CacheClear {
    private CacheClear() { }

    private static boolean busy(Context c, String name) {
        for (Item it : Store.all(c)) {
            if (it.state == Item.DONE || it.state == Item.ERROR || it.state == Item.CANCELED) continue;
            String id = Integer.toString(it.id);
            if (name.equals("a" + id + ".bin") || name.equals("m" + id + ".bin") || name.startsWith("hls" + id)) return true;
        }
        return false;
    }

    private static long walk(Context c, File f, boolean top, boolean delete) {
        long n = 0;
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                if (top && busy(c, k.getName())) continue;
                n += walk(c, k, false, delete);
            }
        }
        if (f.isFile()) { n += f.length(); if (delete) f.delete(); }
        else if (!top && delete) f.delete();
        return n;
    }

    static long size(Context c) {
        long n = walk(c, c.getCacheDir(), true, false);
        File up = new File(c.getFilesDir(), "yt-dlp-update.zip");
        if (up.exists()) n += up.length();
        return n;
    }

    /** Returns the bytes freed. */
    static long clear(Context c) {
        long n = walk(c, c.getCacheDir(), true, true);
        File up = new File(c.getFilesDir(), "yt-dlp-update.zip");
        if (up.exists()) { n += up.length(); up.delete(); }
        return n;
    }

    static String fmt(long b) {
        if (b < 1024 * 1024) return (b / 1024) + " KB";
        return String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0);
    }
}
