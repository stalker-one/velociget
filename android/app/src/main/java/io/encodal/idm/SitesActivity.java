package io.encodal.idm;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** All the sites the app can read video from: tap one to open it in the built-in browser, then grab. */
public class SitesActivity extends Activity {
    static final class Site {
        final String name, url, glyph;
        final int color;
        Site(String n, String u, int c, String g) { name = n; url = u; color = c; glyph = g; }
    }

    static final Site[] FAVORITE = {
        new Site("YouTube", "https://m.youtube.com/", 0xFFEF4444, "▶"),
        new Site("Facebook", "https://m.facebook.com/", 0xFF1877F2, "f"),
        new Site("Instagram", "https://www.instagram.com/", 0xFFD6249F, "◎"),
        new Site("Google", "https://www.google.com/", 0xFF4285F4, "G"),
        new Site("TikTok", "https://www.tiktok.com/", 0xFF111111, "♪"),
        new Site("Vimeo", "https://vimeo.com/", 0xFF1AB7EA, "V"),
        new Site("Pinterest", "https://www.pinterest.com/", 0xFFE60023, "P"),
        new Site("Dailymotion", "https://www.dailymotion.com/", 0xFF0066DC, "d"),
    };
    static final Site[] ENTERTAINMENT = {
        new Site("TED", "https://www.ted.com/", 0xFFE62B1E, "TED"),
        new Site("Snapchat", "https://www.snapchat.com/", 0xFFFFD400, "◌"),
        new Site("Snack Video", "https://www.snackvideo.com/", 0xFFFFA000, "▶"),
        new Site("Threads", "https://www.threads.net/", 0xFF111111, "@"),
        new Site("X", "https://x.com/", 0xFF000000, "X"),
        new Site("Reddit", "https://www.reddit.com/", 0xFFFF4500, "r"),
        new Site("Twitch", "https://www.twitch.tv/", 0xFF9146FF, "T"),
        new Site("SoundCloud", "https://soundcloud.com/", 0xFFFF5500, "☁"),
    };
    static final Site[] MORE = {
        new Site("Bilibili", "https://www.bilibili.com/", 0xFF00A1D6, "B"),
        new Site("Likee", "https://likee.video/", 0xFF7C3AED, "L"),
        new Site("Bandcamp", "https://bandcamp.com/", 0xFF1DA0C3, "b"),
        new Site("Rumble", "https://rumble.com/", 0xFF85C742, "R"),
        new Site("Odysee", "https://odysee.com/", 0xFFEF1970, "O"),
        new Site("Streamable", "https://streamable.com/", 0xFF0F90FA, "S"),
        new Site("Tumblr", "https://www.tumblr.com/", 0xFF001935, "t"),
        new Site("LinkedIn", "https://www.linkedin.com/", 0xFF0A66C2, "in"),
    };

    static void open(Activity a, Site s) {
        if (YtHandoff.isYoutube(s.url) && YtHandoff.open(a, null)) return;
        if (YtHandoff.isYoutube(s.url)) { a.startActivity(new Intent(a, YouTubeActivity.class)); return; }
        a.startActivity(new Intent(a, BrowserActivity.class).putExtra("url", s.url));
    }

    /** A site tile: coloured rounded square with a mark, the name below. */
    static View tile(final Activity a, final Site s, int sizeDp) {
        float d = a.getResources().getDisplayMetrics().density;
        boolean dark = (a.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(0, (int) (8 * d), 0, (int) (8 * d));
        TextView ic = new TextView(a);
        ic.setText(s.glyph);
        ic.setGravity(Gravity.CENTER);
        ic.setTextColor(s.color == 0xFFFFD400 ? Color.BLACK : Color.WHITE);
        ic.setTextSize(s.glyph.length() > 2 ? 15 : 26);
        ic.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(sizeDp * 0.26f * d);
        g.setColor(s.color);
        ic.setBackground(g);
        col.addView(ic, new LinearLayout.LayoutParams((int) (sizeDp * d), (int) (sizeDp * d)));
        TextView t = new TextView(a);
        t.setText(s.name);
        t.setTextSize(12);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(dark ? 0xFFB8C4D6 : 0xFF475569);
        t.setPadding(0, (int) (6 * d), 0, 0);
        col.addView(t);
        col.setOnClickListener(v -> open(a, s));
        return col;
    }

    private static void section(Activity a, LinearLayout body, String title, Site[] sites, boolean dark) {
        float d = a.getResources().getDisplayMetrics().density;
        TextView h = new TextView(a);
        h.setText(title);
        h.setTextSize(19);
        h.setTextColor(dark ? Color.WHITE : 0xFF0F172A);
        h.setPadding((int) (16 * d), (int) (22 * d), 0, (int) (6 * d));
        body.addView(h);
        LinearLayout line = null;
        for (int i = 0; i < sites.length; i++) {
            if (i % 4 == 0) { line = new LinearLayout(a); line.setPadding((int) (8 * d), 0, (int) (8 * d), 0); body.addView(line); }
            line.addView(tile(a, sites[i], 56), new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        float d = getResources().getDisplayMetrics().density;
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int bg = dark ? 0xFF0B1220 : 0xFFF6F8FC;
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        if (!dark) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding((int) (8 * d), (int) (30 * d), (int) (16 * d), (int) (10 * d));
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(30);
        back.setTextColor(dark ? Color.WHITE : 0xFF0F172A);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams((int) (48 * d), (int) (44 * d)));
        TextView ti = new TextView(this);
        ti.setText("Sites");
        ti.setTextSize(20);
        ti.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        ti.setTextColor(dark ? Color.WHITE : 0xFF0F172A);
        bar.addView(ti);
        root.addView(bar);
        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        section(this, body, "Favorite", FAVORITE, dark);
        section(this, body, "Entertainment", ENTERTAINMENT, dark);
        section(this, body, "More sites", MORE, dark);
        TextView note = new TextView(this);
        note.setText("Open a site, play a video or page, and the app finds the download for you. Any other address works too: paste it on the home screen.");
        note.setTextSize(13);
        note.setGravity(Gravity.CENTER);
        note.setTextColor(dark ? 0xFF94A3B8 : 0xFF64748B);
        note.setPadding((int) (28 * d), (int) (28 * d), (int) (28 * d), (int) (40 * d));
        body.addView(note);
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }
}
