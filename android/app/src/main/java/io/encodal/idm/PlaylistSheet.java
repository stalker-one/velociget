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

    private static String curUrl = "";
    private static final java.util.Map<String, Object[]> PRE = new java.util.concurrent.ConcurrentHashMap<>();   // url -> {FutureTask, start time}

    /** Starts reading a playlist as soon as its link is known, so the sheet has it ready when it opens. */
    static void prefetch(final Context ctx, final String url) {
        if (url == null || url.isEmpty()) return;
        Object[] old = PRE.get(url);
        if (old != null && System.currentTimeMillis() - (Long) old[1] < 5 * 60_000L) return;
        final Context app = ctx.getApplicationContext();
        final java.util.concurrent.FutureTask<JSONObject> ft = new java.util.concurrent.FutureTask<>(() -> readNow(app, url));
        PRE.put(url, new Object[]{ft, System.currentTimeMillis()});
        new Thread(ft).start();
    }

    private static JSONObject fetch(Context app, String url) throws Exception {
        prefetch(app, url);
        try {
            return ((java.util.concurrent.FutureTask<JSONObject>) PRE.get(url)[0]).get(95, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            PRE.remove(url);
            Throwable c = e.getCause();
            throw c instanceof Exception ? (Exception) c : e;
        } catch (java.util.concurrent.TimeoutException e) {
            PRE.remove(url);
            throw new Exception("The playlist took too long to read");
        }
    }

    /** Both readers start together: the quick one usually answers in a second, the engine is the fallback. */
    private static JSONObject readNow(final Context app, final String url) throws Exception {
        final long t00 = System.currentTimeMillis();
        final java.util.concurrent.BlockingQueue<Object> got = new java.util.concurrent.LinkedBlockingQueue<>();
        new Thread(() -> { try { JSONObject q = Extractor.playlistQuick(url); if (q != null) got.add(q); else got.add("none"); } catch (Throwable e) { got.add("none"); } }).start();
        new Thread(() -> { try { got.add(PyEngine.playlist(app, url)); } catch (Throwable e) { got.add(e); } }).start();
        JSONObject pl0 = null;
        Throwable lastErr = null;
        for (int k = 0; k < 2 && pl0 == null; k++) {
            Object rr = got.poll(90, java.util.concurrent.TimeUnit.SECONDS);
            if (rr instanceof JSONObject) pl0 = (JSONObject) rr;
            else if (rr instanceof Throwable) lastErr = (Throwable) rr;
            else if (rr == null) break;
        }
        if (pl0 == null) throw new Exception(lastErr != null ? String.valueOf(lastErr.getMessage()) : "The playlist could not be read");
        pl0.put("ms", System.currentTimeMillis() - t00);
        if (!pl0.has("via")) pl0.put("via", "engine");
        return pl0;
    }

    /** When "Download the next episode" is on: after an episode finishes, the following one is added automatically. */
    static void autoNext(Context app, Item done) {
        try {
            JSONObject pl = fetch(app, done.plUrl);
            JSONArray arr = pl.optJSONArray("entries");
            if (arr == null || done.ep >= arr.length()) return;
            JSONObject e = arr.getJSONObject(done.ep);   // ep is the 1-based position, so this is the next one
            for (Item x : new ArrayList<>(DownloadService.ITEMS)) if (done.list.equals(x.list) && x.ep == done.ep + 1 && x.state != Item.ERROR && x.state != Item.CANCELED) return;
            Intent s = new Intent(app, DownloadService.class).setAction(DownloadService.ADD)
                    .putExtra("url", e.optString("url")).putExtra("page", e.optString("url")).putExtra("lazyH", done.plH)
                    .putExtra("connections", Prefs.conns(app)).putExtra("name", e.optString("title"))
                    .putExtra("list", done.list).putExtra("lthumb", done.listThumb).putExtra("ep", done.ep + 1).putExtra("thumb", e.optString("thumb"))
                    .putExtra("chan", done.chan).putExtra("plurl", done.plUrl);
            if (done.priv) s.putExtra("priv", true);
            app.startForegroundService(s);
            UI.post(() -> Toast.makeText(app, "Next episode added: " + e.optString("title"), Toast.LENGTH_SHORT).show());
        } catch (Throwable ignored) { }
    }

    static void show(final Activity host, final String url, final boolean closeHost, final boolean priv) {
        final Context app = host.getApplicationContext();
        curUrl = url;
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
        final ScrollView sv = new ScrollView(host);
        sv.addView(list);
        sheet.addView(sv, new LinearLayout.LayoutParams(-1, -2));

        final LinearLayout btns = new LinearLayout(host);
        btns.setPadding(0, dp(host, 12), 0, 0);
        final TextView cancel = tv(host, "Cancel", 15, 0xFF0B57D0, true);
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
                JSONObject pl0 = fetch(app, url);
                final JSONObject pl = pl0;
                JSONArray arr = pl.optJSONArray("entries");
                if (arr == null || arr.length() == 0) throw new Exception("No videos were found in this playlist");
                for (int i = 0; i < arr.length(); i++) entries.add(arr.getJSONObject(i));
                listTitle[0] = pl.optString("title", "Playlist");
                listThumb[0] = pl.optString("thumb");
                listChan[0] = pl.optString("uploader");
                final int n = entries.size();
                UI.post(() -> { title.setText(listTitle[0]); sub.setText(n + (n == 1 ? " video" : " videos") + (pl.optString("uploader").isEmpty() ? "" : "  ·  " + pl.optString("uploader")) + "  ·  read in " + String.format(java.util.Locale.US, "%.1f", pl.optLong("ms") / 1000.0) + " s (" + pl.optString("via") + ")"); });
                // the quality choices appear at once (no look-up of the first episode); each episode takes the best quality up to the chosen one
                final int[] heights = {2160, 1440, 1080, 720, 480, 360, 240, 0};
                int want = 1080;
                try { int q = Integer.parseInt(Prefs.getStr(host, "yt_quality", "0")); if (q > 0) want = q; } catch (Exception ignored) { }
                int def0 = 240;
                for (int h : heights) if (h > 0 && h <= want) { def0 = h; break; }
                final int[] def = {def0};
                final int cnt = entries.size();
                final int[] qs = new int[cnt];
                final boolean[] sel = new boolean[cnt];
                for (int i = 0; i < cnt; i++) { qs[i] = def0; sel[i] = true; }
                UI.post(() -> {
                    list.removeAllViews();
                    ViewGroup.LayoutParams sp = sv.getLayoutParams();
                    sp.height = (int) (host.getResources().getDisplayMetrics().heightPixels * 0.5f);
                    sv.setLayoutParams(sp);
                    final TextView defTv = tv(host, "", 15, 0xFF0B57D0, true);
                    final TextView allTv = tv(host, "Deselect all", 15, 0xFF0B57D0, true);
                    final TextView foot = tv(host, "", 15, Color.WHITE, true);
                    final List<TextView> dots = new ArrayList<>(), qtv = new ArrayList<>(), szv = new ArrayList<>();
                    final Runnable refresh = () -> {
                        int nsel = 0;
                        long tot = 0;
                        for (int i = 0; i < cnt; i++) {
                            boolean on = sel[i];
                            GradientDrawable dd = new GradientDrawable();
                            dd.setShape(GradientDrawable.OVAL);
                            dd.setColor(on ? 0xFF0B57D0 : Color.WHITE);
                            dd.setStroke(dp(host, 2), on ? 0xFF0B57D0 : 0xFFB0B7C3);
                            dots.get(i).setBackground(dd);
                            dots.get(i).setText(on ? "\u2713" : "");
                            qtv.get(i).setText(qName(qs[i]) + " \u25BE");
                            long e = estBytes(qs[i], entries.get(i).optLong("dur", 0));
                            szv.get(i).setText("#" + (i + 1) + (e > 0 ? "  \u00B7  \u2248 " + MainActivity.sizeText(e) : ""));
                            if (on) { nsel++; tot += e; }
                        }
                        defTv.setText("Default for all   " + qName(def[0]) + " \u25BE");
                        allTv.setText(nsel == cnt ? "Deselect all" : "Select all");
                        foot.setText(nsel == 0 ? "Select videos" : "Download " + nsel + (nsel == 1 ? " video" : " videos") + (tot > 0 ? "  (\u2248 " + MainActivity.sizeText(tot) + ")" : ""));
                        gbg.setColor(nsel == 0 ? 0xFFA8C7FA : 0xFF0B57D0);
                    };
                    final java.util.concurrent.ExecutorService tp = Executors.newFixedThreadPool(4);
                    final android.util.LruCache<String, Bitmap> cache = new android.util.LruCache<>(60);
                    for (int i = 0; i < cnt; i++) {
                        final int ix = i;
                        JSONObject e = entries.get(i);
                        LinearLayout row = new LinearLayout(host);
                        row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setPadding(0, dp(host, 8), 0, dp(host, 8));
                        TextView dot = tv(host, "", 13, Color.WHITE, true);
                        dot.setGravity(Gravity.CENTER);
                        dots.add(dot);
                        row.addView(dot, new LinearLayout.LayoutParams(dp(host, 24), dp(host, 24)));
                        android.widget.FrameLayout box = new android.widget.FrameLayout(host);
                        final ImageView im = new ImageView(host);
                        im.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        GradientDrawable ib = new GradientDrawable();
                        ib.setColor(0xFFE5E7EB);
                        ib.setCornerRadius(dp(host, 6));
                        im.setBackground(ib);
                        im.setClipToOutline(true);
                        box.addView(im, new android.widget.FrameLayout.LayoutParams(-1, -1));
                        long d = e.optLong("dur", 0);
                        if (d > 0) {
                            TextView dt = tv(host, (d >= 3600 ? (d / 3600) + ":" + String.format(Locale.US, "%02d", d % 3600 / 60) : String.valueOf(d / 60)) + ":" + String.format(Locale.US, "%02d", d % 60), 10, Color.WHITE, true);
                            dt.setPadding(dp(host, 4), 0, dp(host, 4), 0);
                            GradientDrawable db = new GradientDrawable();
                            db.setColor(0xAA000000);
                            db.setCornerRadius(dp(host, 3));
                            dt.setBackground(db);
                            android.widget.FrameLayout.LayoutParams dl = new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
                            dl.setMargins(0, 0, dp(host, 3), dp(host, 3));
                            box.addView(dt, dl);
                        }
                        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(host, 96), dp(host, 54));
                        bp.leftMargin = dp(host, 10);
                        row.addView(box, bp);
                        final String tu2 = e.optString("thumb");
                        if (!tu2.isEmpty()) tp.execute(() -> {
                            try {
                                Bitmap bm = cache.get(tu2);
                                if (bm == null) {
                                    java.net.HttpURLConnection hc = (java.net.HttpURLConnection) new URL(tu2).openConnection();
                                    hc.setConnectTimeout(4000);
                                    hc.setReadTimeout(4000);
                                    BitmapFactory.Options bo = new BitmapFactory.Options();
                                    bo.inSampleSize = 2;
                                    try (InputStream in = hc.getInputStream()) { bm = BitmapFactory.decodeStream(in, null, bo); }
                                    if (bm != null) cache.put(tu2, bm);
                                }
                                final Bitmap fb = bm;
                                if (fb != null) UI.post(() -> im.setImageBitmap(fb));
                            } catch (Exception ignored) { }
                        });
                        LinearLayout mid = new LinearLayout(host);
                        mid.setOrientation(LinearLayout.VERTICAL);
                        mid.setPadding(dp(host, 10), 0, dp(host, 6), 0);
                        TextView tt = tv(host, e.optString("title"), 14, 0xFF0F0F0F, false);
                        tt.setMaxLines(2);
                        tt.setEllipsize(android.text.TextUtils.TruncateAt.END);
                        TextView sz = tv(host, "", 12, 0xFF606060, false);
                        szv.add(sz);
                        mid.addView(tt);
                        mid.addView(sz);
                        row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1));
                        TextView qv = tv(host, "", 14, 0xFF0F0F0F, false);
                        qtv.add(qv);
                        qv.setPadding(dp(host, 6), dp(host, 10), dp(host, 4), dp(host, 10));
                        row.addView(qv);
                        qv.setOnClickListener(v -> pickQuality(host, qs[ix], h2 -> { qs[ix] = h2; refresh.run(); }));
                        View.OnClickListener tog = v -> { sel[ix] = !sel[ix]; refresh.run(); };
                        dot.setOnClickListener(tog);
                        mid.setOnClickListener(tog);
                        box.setOnClickListener(tog);
                        list.addView(row);
                    }
                    LinearLayout bar = new LinearLayout(host);
                    bar.setGravity(Gravity.CENTER_VERTICAL);
                    bar.setPadding(0, 0, 0, dp(host, 6));
                    bar.addView(defTv, new LinearLayout.LayoutParams(0, -2, 1));
                    bar.addView(allTv);
                    defTv.setOnClickListener(v -> pickQuality(host, def[0], h2 -> { def[0] = h2; for (int i = 0; i < cnt; i++) qs[i] = h2; refresh.run(); }));
                    allTv.setOnClickListener(v -> {
                        boolean any = false;
                        for (boolean b : sel) if (b) { any = true; break; }
                        for (int i = 0; i < cnt; i++) sel[i] = !any;
                        refresh.run();
                    });
                    list.addView(bar, 0);
                    // the button row shows the live count instead of the plain "Download" word
                    btns.removeAllViews();
                    LinearLayout.LayoutParams nb1 = new LinearLayout.LayoutParams(dp(host, 96), dp(host, 52));
                    nb1.rightMargin = dp(host, 6);
                    LinearLayout.LayoutParams nb2 = new LinearLayout.LayoutParams(0, dp(host, 52), 1);
                    nb2.leftMargin = dp(host, 6);
                    btns.addView(cancel, nb1);
                    foot.setGravity(Gravity.CENTER);
                    foot.setBackground(gbg);
                    btns.addView(foot, nb2);
                    refresh.run();
                    foot.setOnClickListener(v -> {
                        List<JSONObject> pick = new ArrayList<>();
                        List<Integer> ph = new ArrayList<>(), pe = new ArrayList<>();
                        for (int i = 0; i < cnt; i++) if (sel[i]) { pick.add(entries.get(i)); ph.add(qs[i]); pe.add(i + 1); }
                        if (pick.isEmpty()) return;
                        dlg.dismiss();
                        queueAll(host, app, pick, ph, pe, listTitle[0], listThumb[0], listChan[0], priv);
                    });
                    dlg.setOnDismissListener(d -> { tp.shutdownNow(); if (closeHost) host.finish(); });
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

    private static String qName(int h) { return h == 0 ? "Audio only" : h + "p"; }

    /** Rough size of one video: a typical bitrate for the quality times its length (the real size is known only when the video is looked up). */
    private static long estBytes(int h, long durSec) {
        if (durSec <= 0) return 0;
        double mbps = h >= 2160 ? 16 : h >= 1440 ? 9 : h >= 1080 ? 4.5 : h >= 720 ? 2.5 : h >= 480 ? 1.1 : h >= 360 ? 0.65 : h > 0 ? 0.4 : 0.13;
        return (long) (mbps * 1e6 / 8 * durSec);
    }

    private interface Pick { void on(int h); }

    private static void pickQuality(Activity host, int cur, final Pick p) {
        final int[] hs = {2160, 1440, 1080, 720, 480, 360, 240, 0};
        String[] names = new String[hs.length];
        int at = 0;
        for (int i = 0; i < hs.length; i++) { names[i] = qName(hs[i]); if (hs[i] == cur) at = i; }
        new android.app.AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setSingleChoiceItems(names, at, (d, w) -> { d.dismiss(); p.on(hs[w]); }).show();
    }

    /** Adds the chosen episodes to the list at once; each is looked up only when it gets a download slot. */
    private static void queueAll(final Activity host, final Context app, final List<JSONObject> entries, final List<Integer> heights, final List<Integer> eps, final String listTitle, final String listThumb, final String listChan, final boolean priv) {
        for (int i = 0; i < entries.size(); i++) {
            JSONObject e = entries.get(i);
            Intent s = new Intent(app, DownloadService.class).setAction(DownloadService.ADD)
                    .putExtra("url", e.optString("url")).putExtra("page", e.optString("url")).putExtra("lazyH", heights.get(i))
                    .putExtra("connections", Prefs.conns(app)).putExtra("name", e.optString("title"))
                    .putExtra("list", listTitle).putExtra("lthumb", listThumb).putExtra("ep", eps.get(i)).putExtra("thumb", e.optString("thumb"))
                    .putExtra("chan", listChan).putExtra("plurl", curUrl);
            if (priv) s.putExtra("priv", true);
            app.startForegroundService(s);
        }
        UI.post(() -> Toast.makeText(app, entries.size() + " videos added", Toast.LENGTH_SHORT).show());
    }

    /** Looks one lazily-added episode up and fills in its links (called by the download service when a slot is free). */
    static void resolveLazy(Context app, Item it) throws Exception {
        Extractor.Info in;
        try { in = PyEngine.probe(app, it.page); }
        catch (Exception first) { Thread.sleep(1500); in = PyEngine.probe(app, it.page); }   // one more try: a single refusal from YouTube should not fail an episode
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
