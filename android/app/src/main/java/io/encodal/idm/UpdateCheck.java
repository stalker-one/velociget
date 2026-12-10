package io.encodal.idm;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONObject;

/** Looks for a newer version when the app opens (once per run) and offers it in a dialog. */
final class UpdateCheck {
    private UpdateCheck() { }
    private static boolean done;

    static void run(Activity a) { run(a, false); }

    static void run(Activity a, boolean force) {
        if (done && !force) return;
        done = true;
        final String json = a.getString(R.string.update_json);
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL("https://github.com/stalker-one/velociget/releases/latest/download/" + json).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setRequestProperty("User-Agent", "IDM-By-Encodal");
                c.setInstanceFollowRedirects(true);
                String txt;
                try (InputStream in = c.getInputStream()) {
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] b = new byte[4096];
                    int n;
                    while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                    txt = bo.toString("UTF-8");
                }
                JSONObject v = new JSONObject(txt);
                long remote = v.optLong("versionCode");
                long mine = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).getLongVersionCode();
                if (remote <= mine) return;
                String name = v.optString("versionName"), notes = v.optString("notes").trim();
                long mb = v.optLong("size") / 1048576L;
                a.runOnUiThread(() -> {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    String msg = "Version " + name + (mb > 0 ? " (" + mb + " MB)" : "") + " is ready. Update now downloads it and asks Android to install; your downloads and settings stay.\n\n" + (notes.length() > 600 ? notes.substring(0, 600) + "…" : notes);
                    new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                            .setTitle("Update available")
                            .setMessage(msg)
                            .setPositiveButton("Update now", (d, w) -> a.startActivity(new Intent(a, UpdateActivity.class).putExtra("auto", true)))
                            .setNegativeButton("Later", null).show();
                });
            } catch (Throwable ignored) { }
        }).start();
    }
}
