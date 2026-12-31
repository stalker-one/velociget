package io.encodal.idm;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** One place where the person decides every permission; nothing here is asked for automatically. */
public class PermissionsActivity extends Activity {
    private LinearLayout box;

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFFF8FAFC);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(40), dp(16), dp(24));
        sv.addView(box);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        box.removeAllViews();
        TextView h = new TextView(this);
        h.setText("Permissions");
        h.setTextSize(24);
        h.setTextColor(0xFF0F172A);
        h.setTypeface(null, android.graphics.Typeface.BOLD);
        box.addView(h);
        TextView s = new TextView(this);
        s.setText("Choose what this app may do. Nothing is switched on without you.");
        s.setTextSize(14);
        s.setTextColor(0xFF64748B);
        s.setPadding(0, dp(4), 0, dp(14));
        box.addView(s);

        boolean draw = FloatShare.canDraw(this);
        row("Floating download icon", "Shows the icon and the quality list over other apps (Display over other apps).", draw,
                () -> FloatShare.askPermission(this));

        boolean notif = Build.VERSION.SDK_INT < 33 || checkSelfPermission("android.permission.POST_NOTIFICATIONS") == android.content.pm.PackageManager.PERMISSION_GRANTED;
        row("Notifications", "Download progress and the \"finished\" message.", notif, () -> {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED
                    && shouldShowRequestPermissionRationale("android.permission.POST_NOTIFICATIONS") || Build.VERSION.SDK_INT >= 33 && !Prefs.getBool(this, "notif_asked", false)) {
                Prefs.putBool(this, "notif_asked", true);
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
            } else {
                try {
                    startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
                } catch (Throwable e) { openDetails(); }
            }
        });

        boolean files = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
        row("All files access", "Lets downloads be saved to and read from any folder you pick.", files, () -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
            } catch (Throwable e) { openDetails(); }
        });

        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        boolean bat = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        row("Run in the background", "Keeps downloads going when the screen is off.", bat, () -> {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
            } catch (Throwable e) { openDetails(); }
        });

        TextView all = new TextView(this);
        all.setText("Open all app settings  ›");
        all.setTextSize(15);
        all.setTextColor(0xFF2563EB);
        all.setPadding(0, dp(18), 0, dp(8));
        all.setOnClickListener(v -> openDetails());
        box.addView(all);
    }

    private void openDetails() {
        try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); } catch (Throwable ignored) { }
    }

    private void row(String title, String sub, boolean ok, final Runnable act) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        g.setCornerRadius(dp(14));
        g.setStroke(dp(1), 0xFFE2E8F0);
        r.setBackground(g);
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        TextView a = new TextView(this);
        a.setText(title);
        a.setTextSize(16);
        a.setTextColor(0xFF0F172A);
        t.addView(a);
        TextView c = new TextView(this);
        c.setText(sub);
        c.setTextSize(13);
        c.setTextColor(0xFF64748B);
        c.setPadding(0, dp(2), 0, 0);
        t.addView(c);
        TextView st = new TextView(this);
        st.setText(ok ? "Allowed" : "Not allowed");
        st.setTextSize(13);
        st.setTextColor(ok ? 0xFF16A34A : 0xFFB3261E);
        st.setTypeface(null, android.graphics.Typeface.BOLD);
        st.setPadding(0, dp(4), 0, 0);
        t.addView(st);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        TextView btn = new TextView(this);
        btn.setText(ok ? "Manage" : "Allow");
        btn.setTextSize(14);
        btn.setTextColor(Color.WHITE);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(16), dp(9), dp(16), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ok ? 0xFF64748B : 0xFF2563EB);
        bg.setCornerRadius(dp(20));
        btn.setBackground(bg);
        btn.setOnClickListener(v -> act.run());
        r.addView(btn);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        box.addView(r, lp);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        onResume();
    }
}
