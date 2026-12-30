package io.encodal.idm;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

/** Shared links go to a floating icon: the link is read in the background while the person keeps browsing. */
final class FloatShare {
    static final String KEY = "float_on";

    private FloatShare() { }

    static boolean canDraw(android.content.Context c) {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
    }

    static boolean isPlaylist(String u) {
        return u != null && u.contains("/playlist") && u.contains("list=");
    }

    static boolean on(android.content.Context c) {
        return Prefs.getBool(c, KEY, true);
    }

    /** Opens the "Display over other apps" screen of this app. */
    static void askPermission(Activity a) {
        try {
            a.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + a.getPackageName())));
        } catch (Throwable ignored) { }
    }

    /** Once, on the first start: explains the floating icon and opens the permission screen. */
    static void maybeAsk(final Activity a) {
        if (!on(a) || canDraw(a) || Prefs.getBool(a, "float_asked", false) || a.isFinishing()) return;
        Prefs.putBool(a, "float_asked", true);
        try {
            new android.app.AlertDialog.Builder(a)
                    .setTitle("Floating download icon")
                    .setMessage("Share a link from any app and an icon floats above it while the qualities are read, so you can keep browsing and download in one tap.\n\nThis needs \"Display over other apps\".")
                    .setPositiveButton("Allow", (d, w) -> askPermission(a))
                    .setNegativeButton("Not now", null).show();
        } catch (Throwable ignored) { }
    }

    /** True when the link was handed to the floating icon (the caller then leaves the screen). */
    static boolean take(Activity a, String url) {
        if (url == null || !url.startsWith("http") || !on(a)) return false;
        if (!canDraw(a)) {
            if (!Prefs.getBool(a, "float_asked", false)) {
                Prefs.putBool(a, "float_asked", true);
                Toast.makeText(a, "Allow \"Display over other apps\" to get the floating download icon", Toast.LENGTH_LONG).show();
                askPermission(a);
            }
            return false;
        }
        if (!isPlaylist(url)) { try { Resolver.prefetch(a, url); } catch (Throwable ignored) { } }
        try { a.startService(new Intent(a, FloatService.class).putExtra("url", url)); } catch (Throwable e) { return false; }
        return true;
    }
}
