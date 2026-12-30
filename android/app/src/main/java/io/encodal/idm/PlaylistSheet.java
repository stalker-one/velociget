package io.encodal.idm;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** "Download quality" sheet for a whole playlist: pick one quality, every episode is queued at it. */
final class PlaylistSheet {
    private PlaylistSheet() { }

    private static final ExecutorService QUEUE = Executors.newSingleThreadExecutor();
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private static final class Opt {
        int height; // 0 = audio only
        String label;
        long perVideo;
    }

    private static int dp(Context c, int v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static int heightOf(Extractor.Fmt f) {
        Matcher m = Pattern.compile("^(\\d{3,4})p").matcher(f.label == null ? "" : f.label);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private static String labelFor(int h) {
        if (h >= 2160) return "Ultra HD (" + h + "p)";
        if (h >= 1440) return "2K (" + h + "p)";
        if (h >= 1080) return "Full HD (" + h + "p)";
        if (h >= 720) return "High (" + h + "p)";
        if (h >= 480) return "Standard (" + h + "p)";
        if (h >= 360) return "Medium (" + h + "p)";
        return "Low (" + h + "p)";
    }

    private static TextView tv(Context c, String s, int sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static void show(final Activity host, final String url, final boolean closeHost, final boolean priv) {
        final Context app = host.getApplicationContext();
        final Dialog dlg = new Dialog(host, android.R.style.Theme_DeviceDefault_Light_Dialog_NoActionBar);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final LinearLayout sheet = new LinearLayout(host);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        float r = dp(host, 24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setBackground(bg);
        sheet.setPadding(dp(host, 20), dp(host, 10), dp(host, 20), dp(host, 14));

        View grab = new View(host);
        GradientDrawable gb = new GradientDrawable();
        gb.setColor(0xFFDADCE0);
        gb.setCornerRadius(dp(host, 3));
        grab.setBackground(gb);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(dp(host, 40), dp(host, 5));
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        sheet.addView(grab, gl);

        LinearLayout head = new LinearLayout(host);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(host, 14), 0, dp(host, 6));
        final ImageView thumb = new ImageView(host);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setClipToOutline(true);
        GradientDrawable th = new GradientDrawable();
        th.setColor(0xFFE5E7EB);
        th.setCornerRadius(dp(host, 8));
        thumb.setBackground(th);
        head.addView(thumb, new LinearLayout.LayoutParams(dp(host, 96), dp(host, 54)));
        LinearLayout hv = new LinearLayout(host);
        hv.setOrientation(LinearLayout.VERTICAL);
        hv.setPadding(dp(host, 12), 0, 0, 0);
        final TextView title = tv(host, "Reading the playlist…", 16, 0xFF0F0F0F, true);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        final TextView sub = tv(host, "", 13, 0xFF606060, false);
        hv.addView(title);
        hv.addView(sub);
        head.addView(hv, new LinearLayout.LayoutParams(0, -2, 1));
        sheet.addView(head);

        sheet.addView(tv(host, "Download quality", 20, 0xFF0F0F0F, false), new LinearLayout.LayoutParams(-2, -2));

        final LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        final ProgressBar spin = new ProgressBar(host);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(dp(host, 36), dp(host, 36));
        sl.gravity = Gravity.CENTER_HORIZONTAL;
        sl.topMargin = dp(host, 28);
        sl.bottomMargin = dp(host, 28);
        list.addView(spin, sl);
        ScrollView sv = new ScrollView(host);
        sv.addView(list);
        sheet.addView(sv, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout btns = new LinearLayout(host);
        btns.setPadding(0, dp(host, 12), 0, 0);
        TextView cancel = tv(host, "Cancel", 15, 0xFF0B57D0, true);
        TextView go = tv(host, "Download", 15, Color.WHITE, true);
        cancel.setGravity(Gravity.CENTER);
        go.setGravity(Gravity.CENTER);
        GradientDrawable cb = new GradientDrawable();
        cb.setCornerRadius(dp(host, 26));
        cb.setStroke(dp(host, 1), 0xFFB6C2D6);
        cancel.setBackground(cb);
        final GradientDrawable gbg = new GradientDrawable();
        gbg.setCornerRadius(dp(host, 26));
        gbg.setColor(0xFFA8C7FA);
        go.setBackground(gbg);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(host, 52), 1);
        b1.rightMargin = dp(host, 6);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, dp(host, 52), 1);
        b2.leftMargin = dp(host, 6);
        btns.addView(cancel, b1);
        btns.addView(go, b2);
        sheet.addView(btns);

        dlg.setContentView(sheet);
        dlg.setOnDismissListener(d -> { if (closeHost) host.finish(); });
        cancel.setOnClickListener(v -> dlg.dismiss());
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
        }
        dlg.show();

        final Opt[] chosen = new Opt[1];
        final List<JSONObject> entries = new ArrayList<>();
        final String[] listTitle = {""}, listThumb = {""}, listChan = {""};

        try { if (url.matches(".*[?&]v=[A-Za-z0-9_-]{11}.*")) Resolver.prefetch(host, url); } catch (Exception ignored) { }
        QUEUE.execute(() -> {
            try {
                JSONObject pl0 = Extractor.playlistQuick(url);
                if (pl0 == null) pl0 = PyEngine.playlist(app, url);
                final JSONObject pl = pl0;
                JSONArray arr = pl.optJSONArray("entries");
                if (arr == null || arr.length() == 0) throw new Exception("No videos were found in this playlist");
                for (int i = 0; i < arr.length(); i++) entries.add(arr.getJSONObject(i));
                listTitle[0] = pl.optString("title", "Playlist");
                listThumb[0] = pl.optString("thumb");
                listChan[0] = pl.optString("uploader");
                final int n = entries.size();
                UI.post(() -> { title.setText(listTitle[0]); sub.setText(n + (n == 1 ? " video" : " videos") + (pl.optString("uploader").isEmpty() ? "" : "  ·  " + pl.optString("uploader"))); });
                // the quality choices appear at once (no look-up of the first episode); each episode takes the best quality up to the chosen one
                final List<Opt> opts = new ArrayList<>();
                for (int h : new int[]{2160, 1440, 1080, 720, 480, 360, 240}) {
                    Opt o = new Opt();
                    o.height = h;
                    o.label = labelFor(h);
                    opts.add(o);
                }
                Opt au = new Opt();
                au.height = 0;
                au.label = "Audio only";
                opts.add(au);
                UI.post(() -> {
                    list.removeAllViews();
                    Opt pick = opts.get(0);
                    int want = 720;
                    try { int q = Integer.parseInt(Prefs.getStr(host, "yt_quality", "0")); if (q > 0) want = q; } catch (Exception ignored) { }
                    int bh = -1;
                    for (Opt o : opts) if (o.height > 0 && o.height <= want && o.height > bh) { pick = o; bh = o.height; }
                    chosen[0] = pick;
                    final List<LinearLayout> rowViews = new ArrayList<>();
                    final List<TextView> dots = new ArrayList<>();
                    final Runnable restyle = () -> {
                        for (int i = 0; i < opts.size(); i++) {
                            boolean on = opts.get(i) == chosen[0];
                            GradientDrawable rb = new GradientDrawable();
                            rb.setCornerRadius(dp(host, 14));
                            rb.setColor(on ? 0xFFE8F0FE : Color.WHITE);
                            rb.setStroke(dp(host, on ? 2 : 1), on ? 0xFF0B57D0 : 0xFFE0E3E8);
                            rowViews.get(i).setBackground(rb);
                            GradientDrawable dd = new GradientDrawable();
                            dd.setShape(GradientDrawable.OVAL);
                            dd.setColor(on ? 0xFF0B57D0 : Color.WHITE);
                            dd.setStroke(dp(host, 2), on ? 0xFF0B57D0 : 0xFFB0B7C3);
                            dots.get(i).setBackground(dd);
                            dots.get(i).setText(on ? "\u2713" : "");
                        }
                    };
                    for (final Opt o : opts) {
                        LinearLayout row = new LinearLayout(host);
                        row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setPadding(dp(host, 14), dp(host, 12), dp(host, 14), dp(host, 12));
                        TextView dot = tv(host, "", 13, Color.WHITE, true);
                        dot.setGravity(Gravity.CENTER);
                        dots.add(dot);
                        row.addView(dot, new LinearLayout.LayoutParams(dp(host, 24), dp(host, 24)));
                        TextView lb = tv(host, o.label, 16, 0xFF0F0F0F, false);
                        lb.setPadding(dp(host, 14), 0, 0, 0);
                        row.addView(lb, new LinearLayout.LayoutParams(0, -2, 1));
                        if (o.perVideo > 0) row.addView(tv(host, "\u2248 " + MainActivity.sizeText(o.perVideo * entries.size()), 14, 0xFF606060, false));
                        row.setOnClickListener(v -> { chosen[0] = o; restyle.run(); });
                        rowViews.add(row);
                        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
                        rp.topMargin = dp(host, 8);
                        list.addView(row, rp);
                    }
                    restyle.run();
                    gbg.setColor(0xFF0B57D0);
                    go.setOnClickListener(v -> {
                        if (chosen[0] == null) return;
                        dlg.dismiss();
                        queueAll(host, app, entries, chosen[0].height, listTitle[0], listThumb[0], listChan[0], priv);
                    });
                });
                final String tu = listThumb[0];
                if (!tu.isEmpty()) new Thread(() -> {
                    try {
                        java.net.HttpURLConnection hc = (java.net.HttpURLConnection) new URL(tu).openConnection();
                        hc.setConnectTimeout(4000);
                        hc.setReadTimeout(4000);
                        try (InputStream in = hc.getInputStream()) {
                            final Bitmap bm = BitmapFactory.decodeStream(in);
                            UI.post(() -> thumb.setImageBitmap(bm));
                        }
                    } catch (Exception ignored) { }
                }).start();
            } catch (final Exception e) {
                UI.post(() -> {
                    list.removeAllViews();
                    TextView er = tv(host, e.getMessage() == null ? "Could not read the playlist" : e.getMessage(), 14, 0xFFB91C1C, false);
                    er.setPadding(0, dp(host, 20), 0, dp(host, 20));
                    list.addView(er);
                    title.setText("Playlist");
                });
            }
        });
    }

    /** Resolves each episode in turn and hands it to the download service at the chosen quality. */
    private static void queueAll(final Activity host, final Context app, final List<JSONObject> entries, final int height, final String listTitle, final String listThumb, final String listChan, final boolean priv) {
        // every episode is added to the list at once; each one is looked up only when it gets a download slot
        for (int i = 0; i < entries.size(); i++) {
            JSONObject e = entries.get(i);
            Intent s = new Intent(app, DownloadService.class).setAction(DownloadService.ADD)
                    .putExtra("url", e.optString("url")).putExtra("page", e.optString("url")).putExtra("lazyH", height)
                    .putExtra("connections", Prefs.conns(app)).putExtra("name", e.optString("title"))
                    .putExtra("list", listTitle).putExtra("lthumb", listThumb).putExtra("ep", i + 1).putExtra("thumb", e.optString("thumb"))
                    .putExtra("chan", listChan);
            if (priv) s.putExtra("priv", true);
            app.startForegroundService(s);
        }
        UI.post(() -> Toast.makeText(app, entries.size() + " videos added", Toast.LENGTH_SHORT).show());
    }

    /** Looks one lazily-added episode up and fills in its links (called by the download service when a slot is free). */
    static void resolveLazy(Context app, Item it) throws Exception {
        Extractor.Info in = PyEngine.probe(app, it.page);
        Extractor.Fmt pick = null;
        int bestH = -1;
        for (Extractor.Fmt f : in.fmts) {
            if (it.lazyH == 0) { if (!f.video && f.audio) { pick = f; break; } continue; }
            if (!f.video || !(f.audio || !f.audioUrl.isEmpty())) continue;
            int h = heightOf(f);
            if (h <= it.lazyH && h > bestH) { pick = f; bestH = h; }
        }
        if (pick == null) for (Extractor.Fmt f : in.fmts) if (f.video && (f.audio || !f.audioUrl.isEmpty())) { pick = f; break; }
        if (pick == null) throw new Exception("No downloadable quality was found");
        it.url = pick.url;
        it.headers = (pick.headers == null ? "" : pick.headers) + MainActivity.advancedHeaders(app);
        if (pick.name != null && !pick.name.isEmpty()) it.name = pick.name;
        it.hls = pick.hls;
        if (!pick.audioUrl.isEmpty()) { it.audioUrl = pick.audioUrl; it.audioHeaders = pick.audioHeaders; }
        it.lazyH = -1;
    }
}
