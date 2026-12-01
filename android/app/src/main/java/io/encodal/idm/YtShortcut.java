package io.encodal.idm;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.widget.Toast;

/** Home-screen shortcut that opens the YouTube screen directly. */
final class YtShortcut {
    private YtShortcut() { }

    static String name(Activity a) {
        String n = Prefs.getStr(a, "yt_shortcut", "YouTube").trim();
        return n.isEmpty() ? "YouTube" : n;
    }

    private static Bitmap icon() {
        int s = 432; // adaptive icon canvas (108dp at 4x): the visible part is the centre 72dp
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        c.drawRect(0, 0, s, s, p);
        p.setColor(0xFFFF0000);
        c.drawRoundRect(new RectF(s * .24f, s * .32f, s * .76f, s * .68f), s * .09f, s * .09f, p);
        p.setColor(0xFFFFFFFF);
        Path t = new Path();
        t.moveTo(s * .44f, s * .41f); t.lineTo(s * .60f, s * .50f); t.lineTo(s * .44f, s * .59f); t.close();
        c.drawPath(t, p);
        return b;
    }

    static void pin(Activity a) {
        if (Build.VERSION.SDK_INT < 26) { Toast.makeText(a, "Shortcuts need Android 8 or newer", Toast.LENGTH_SHORT).show(); return; }
        try {
            ShortcutManager sm = a.getSystemService(ShortcutManager.class);
            if (sm == null || !sm.isRequestPinShortcutSupported()) { Toast.makeText(a, "Your launcher does not allow pinned shortcuts", Toast.LENGTH_LONG).show(); return; }
            String n = name(a);
            Intent open = new Intent(a, YouTubeActivity.class).setAction(Intent.ACTION_MAIN).putExtra("shortcut", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            ShortcutInfo si = new ShortcutInfo.Builder(a, "yt-" + System.currentTimeMillis())
                    .setShortLabel(n).setLongLabel(n)
                    .setIcon(Icon.createWithAdaptiveBitmap(icon()))
                    .setIntent(open).build();
            sm.requestPinShortcut(si, null);
        } catch (Throwable e) {
            Toast.makeText(a, "Could not add the shortcut", Toast.LENGTH_SHORT).show();
        }
    }
}
