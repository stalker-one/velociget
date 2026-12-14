package io.encodal.idm;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;

/** IDM By Encodal hands every YouTube address to the separate YouTube Downloader app when it is installed. */
final class YtHandoff {
    static final String PKG = "io.encodal.youtube";

    private YtHandoff() { }

    static boolean isYoutube(String url) {
        if (url == null) return false;
        try {
            String h = Uri.parse(url).getHost();
            if (h == null) return false;
            h = h.toLowerCase(java.util.Locale.US);
            return h.equals("youtu.be") || h.equals("youtube.com") || h.endsWith(".youtube.com");
        } catch (Exception e) { return false; }
    }

    static boolean installed(Activity a) {
        try { a.getPackageManager().getPackageInfo(PKG, 0); return true; } catch (Exception e) { return false; }
    }

    /** True when the YouTube Downloader app took the link (or the YouTube home page when url is null). */
    static boolean open(Activity a, String url) {
        if (a.getResources().getBoolean(R.bool.is_youtube) || !installed(a)) return false;
        try {
            Intent i = new Intent(url == null ? Intent.ACTION_MAIN : Intent.ACTION_VIEW)
                    .setComponent(new ComponentName(PKG, "io.encodal.idm.YouTubeActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (url != null) i.setData(Uri.parse(url));
            a.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
