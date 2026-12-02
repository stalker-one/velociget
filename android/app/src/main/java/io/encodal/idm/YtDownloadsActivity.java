package io.encodal.idm;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Downloads page of the YouTube shortcut: storage overview, filters, live progress, finished videos and playlists as series. */
public class YtDownloadsActivity extends Activity {
    static final android.util.LruCache<String, Bitmap> THUMBS = new android.util.LruCache<>(200);
    static final Map<String, Long> DURS = new HashMap<>();
    static final int RED = 0xFFE60000, INK = 0xFF0F0F0F, GREY = 0xFF606060, LINE = 0xFFE5E5E5, PAGE = 0xFFF9F9F9;

    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final List<Item> all = new ArrayList<>();
    private final Map<Integer, long[]> spd = new HashMap<>(); // id -> {last bytes, last time, bytes per second}
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final List<Object[]> rows = new ArrayList<>(); // {type, payload...}
    private static final int R_SECTION = 0, R_UNIT = 1, R_PAIR = 2, R_EMPTY = 3;

    private ListView listView;
    private Adapter adapter;
    private TextView countPill, usedText, availText, totalText, sortBtn, modeBtn;
    private View usedBar;
    private FrameLayout usedTrack;
    private final TextView[] chips = new TextView[4];
    private final TextView[] chipCount = new TextView[4];
    private int filter; // 0 all, 1 downloading, 2 completed, 3 queued
    private boolean gridMode;
    private int sort;
    private static final String[] SORTS = {"Newest first", "Oldest first", "Name (A to Z)", "Largest first"};
    private static final String[] CHIP_NAMES = {"All", "Downloading", "Completed", "Queued"};

    /** One row of the page: a single download, or all episodes of one playlist. */
    static final class Unit {
        String list = "";
        final List<Item> eps = new ArrayList<>();
        Item first() { return eps.get(0); }
        boolean group() { return !list.isEmpty(); }
        boolean anyState(int s) { for (Item i : eps) if (i.state == s) return true; return false; }
        boolean allDone() { for (Item i : eps) if (i.state != Item.DONE) return false; return true; }
        boolean running() { for (Item i : eps) if (i.state == Item.DOWNLOADING || i.state == Item.PAUSED || i.state == Item.ERROR) return true; return false; }
        boolean onlyQueued() { boolean q = false; for (Item i : eps) { if (i.state == Item.QUEUED) q = true; else if (i.state != Item.DONE) return false; } return q; }
        long newest() { long t = 0; for (Item i : eps) t = Math.max(t, i.finishedAt > 0 ? i.finishedAt : i.created); return t; }
        long size() { long t = 0; for (Item i : eps) t += Math.max(0, i.total); return t; }
        String name() { return group() ? list : first().name; }
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        gridMode = "grid".equals(Prefs.getStr(this, "yt_dl_mode", "list"));
        try { sort = Integer.parseInt(Prefs.getStr(this, "yt_dl_sort", "0")); } catch (Exception e) { sort = 0; }
        getWindow().setStatusBarColor(PAGE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().setNavigationBarColor(PAGE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAGE);

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        listView.addHeaderView(header(), null, false);
        adapter = new Adapter();
        listView.setAdapter(adapter);
        root.addView(listView, new LinearLayout.LayoutParams(-1, -1));
        setContentView(root);
        reload();
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable shape(int fill, int radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private View header() {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.VERTICAL);
        h.setPadding(dp(16), dp(14), dp(16), dp(4));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = text("←", 24, INK, false);
        back.setPadding(0, 0, dp(14), 0);
        back.setOnClickListener(v -> finish());
        top.addView(back);
        top.addView(text("Downloads", 28, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        countPill = text("", 13, INK, false);
        countPill.setPadding(dp(14), dp(8), dp(14), dp(8));
        countPill.setBackground(shape(0xFFF2F2F2, 18, LINE));
        top.addView(countPill);
        h.addView(top);

        // storage card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(14));
        card.setBackground(shape(Color.WHITE, 16, LINE));
        LinearLayout r1 = new LinearLayout(this);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        TextView ic = text("↓", 22, RED, true);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(shape(0xFFFDE8E8, 28, 0));
        r1.addView(ic, new LinearLayout.LayoutParams(dp(50), dp(50)));
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(14), 0, 0, 0);
        mid.addView(text("Storage used", 13, INK, false));
        usedText = text("", 20, INK, true);
        mid.addView(usedText);
        r1.addView(mid, new LinearLayout.LayoutParams(0, -2, 1));
        TextView manage = text("Manage", 14, RED, true);
        manage.setOnClickListener(v -> manage());
        r1.addView(manage);
        card.addView(r1);
        usedTrack = new FrameLayout(this);
        usedTrack.setBackground(shape(0xFFE0E0E0, 4, 0));
        usedBar = new View(this);
        usedBar.setBackground(shape(RED, 4, 0));
        usedTrack.addView(usedBar, new FrameLayout.LayoutParams(dp(4), -1));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, dp(6));
        tl.topMargin = dp(14);
        card.addView(usedTrack, tl);
        LinearLayout r2 = new LinearLayout(this);
        r2.setPadding(0, dp(8), 0, 0);
        availText = text("", 12, GREY, false);
        totalText = text("", 12, GREY, false);
        r2.addView(availText, new LinearLayout.LayoutParams(0, -2, 1));
        r2.addView(totalText);
        card.addView(r2);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
        cl.topMargin = dp(16);
        h.addView(card, cl);

        // filter chips
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout cr = new LinearLayout(this);
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout chip = new LinearLayout(this);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(14), dp(9), dp(12), dp(9));
            TextView nm = text(CHIP_NAMES[i], 14, INK, true);
            chips[i] = nm;
            chip.addView(nm);
            TextView cn = text("0", 11, GREY, true);
            cn.setGravity(Gravity.CENTER);
            cn.setPadding(dp(6), dp(1), dp(6), dp(1));
            chipCount[i] = cn;
            LinearLayout.LayoutParams cnl = new LinearLayout.LayoutParams(-2, -2);
            cnl.leftMargin = dp(8);
            chip.addView(cn, cnl);
            chip.setTag(i);
            chip.setOnClickListener(v -> { filter = idx; refreshChips(); rebuild(); });
            LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-2, -2);
            ll.rightMargin = dp(8);
            cr.addView(chip, ll);
        }
        hs.addView(cr);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.topMargin = dp(16);
        h.addView(hs, hl);

        // sort + view
        LinearLayout tools = new LinearLayout(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        sortBtn = text("", 13, GREY, true);
        sortBtn.setPadding(0, dp(10), dp(10), dp(10));
        sortBtn.setOnClickListener(v -> {
            PopupMenu pm = new PopupMenu(this, sortBtn);
            for (int i = 0; i < SORTS.length; i++) pm.getMenu().add(0, i, i, (i == sort ? "✓  " : "     ") + SORTS[i]);
            pm.setOnMenuItemClickListener(mi -> {
                sort = mi.getItemId();
                Prefs.putStr(this, "yt_dl_sort", String.valueOf(sort));
                rebuild();
                return true;
            });
            pm.show();
        });
        tools.addView(sortBtn, new LinearLayout.LayoutParams(0, -2, 1));
        modeBtn = text("", 13, GREY, true);
        modeBtn.setPadding(dp(10), dp(10), 0, dp(10));
        modeBtn.setOnClickListener(v -> {
            gridMode = !gridMode;
            Prefs.putStr(this, "yt_dl_mode", gridMode ? "grid" : "list");
            rebuild();
        });
        tools.addView(modeBtn);
        h.addView(tools);
        refreshChips();
        return h;
    }

    private void refreshChips() {
        for (int i = 0; i < 4; i++) {
            boolean on = i == filter;
            View chip = (View) chips[i].getParent();
            chip.setBackground(on ? shape(RED, 20, RED) : shape(Color.WHITE, 20, LINE));
            chips[i].setTextColor(on ? Color.WHITE : INK);
            if (i == 0) {
                chipCount[i].setVisibility(View.GONE);
            } else {
                chipCount[i].setTextColor(on ? Color.WHITE : GREY);
                chipCount[i].setBackground(shape(on ? 0x33FFFFFF : 0xFFF0F0F0, 10, 0));
            }
        }
    }

    @Override protected void onResume() { super.onResume(); ui.removeCallbacks(tick); ui.post(tick); }
    @Override protected void onPause() { ui.removeCallbacks(tick); super.onPause(); }
    @Override protected void onDestroy() { ui.removeCallbacks(tick); pool.shutdownNow(); super.onDestroy(); }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            boolean busy = reload();
            if (busy) adapter.notifyDataSetChanged();
            ui.postDelayed(this, 900);
        }
    };

    /** Live downloads (running ones come from the service) plus everything saved. Returns true while something is active. */
    private boolean reload() {
        Map<Integer, Item> m = new LinkedHashMap<>();
        for (Item it : Store.all(this)) m.put(it.id, it);
        for (Item it : DownloadService.ITEMS) if (it.state != Item.CANCELED) m.put(it.id, it);
        boolean busy = false;
        long now = System.currentTimeMillis();
        List<Item> fresh = new ArrayList<>();
        for (Item it : m.values()) {
            if (!it.priv) continue;
            if (it.state == Item.DONE && (it.uri == null || it.uri.isEmpty())) continue;
            fresh.add(it);
            if (it.active()) {
                busy = true;
                long d = it.done();
                long[] sp = spd.get(it.id);
                if (sp == null) spd.put(it.id, new long[]{d, now, 0});
                else if (now - sp[1] >= 800) {
                    long inst = (d - sp[0]) * 1000 / Math.max(1, now - sp[1]);
                    sp[2] = sp[2] == 0 ? inst : (sp[2] * 6 + inst * 4) / 10;
                    sp[0] = d;
                    sp[1] = now;
                }
            }
        }
        boolean changed = busy || fresh.size() != all.size() || !all.containsAll(fresh);
        if (changed) {
            all.clear();
            all.addAll(fresh);
            rebuild();
        }
        return busy;
    }

    private List<Unit> units() {
        Map<String, Unit> groups = new LinkedHashMap<>();
        List<Unit> out = new ArrayList<>();
        for (Item it : all) {
            if (it.list != null && !it.list.isEmpty()) {
                Unit u = groups.get(it.list);
                if (u == null) { u = new Unit(); u.list = it.list; groups.put(it.list, u); out.add(u); }
                u.eps.add(it);
            } else {
                Unit u = new Unit();
                u.eps.add(it);
                out.add(u);
            }
        }
        for (Unit u : groups.values()) Collections.sort(u.eps, (a, b) -> Integer.compare(a.ep, b.ep));
        return out;
    }

    private void rebuild() {
        List<Unit> us = units();
        List<Unit> run = new ArrayList<>(), queued = new ArrayList<>(), done = new ArrayList<>();
        int videos = 0;
        long used = 0;
        for (Item it : all) if (it.state == Item.DONE) { videos++; used += Math.max(0, it.total); }
        for (Unit u : us) {
            if (u.running()) run.add(u);
            else if (u.onlyQueued()) queued.add(u);
            else if (u.allDone()) done.add(u);
            else run.add(u);
        }
        final Comparator<Unit> base;
        switch (sort) {
            case 1: base = (a, b) -> Long.compare(a.newest(), b.newest()); break;
            case 2: base = (a, b) -> a.name().compareToIgnoreCase(b.name()); break;
            case 3: base = (a, b) -> Long.compare(b.size(), a.size()); break;
            default: base = (a, b) -> Long.compare(b.newest(), a.newest());
        }
        Collections.sort(run, base);
        Collections.sort(queued, base);
        Collections.sort(done, base);

        rows.clear();
        if (filter == 0 || filter == 1) addSection("DOWNLOADING NOW", run, true);
        if (filter == 0 || filter == 3) addSection("QUEUED", queued, false);
        if (filter == 0 || filter == 2) addSection("COMPLETED", done, false);
        if (rows.isEmpty()) rows.add(new Object[]{R_EMPTY});

        int[] counts = {0, run.size(), done.size(), queued.size()};
        for (int i = 1; i < 4; i++) chipCount[i].setText(String.valueOf(counts[i]));
        countPill.setText("↓  " + videos + (videos == 1 ? " video" : " videos"));
        sortBtn.setText("Sort: " + SORTS[sort] + "  ▾");
        modeBtn.setText(gridMode ? "☰  List view" : "▦  Grid view");
        usedText.setText(MainActivity.sizeText(used));
        long total = 0, free = 0;
        try {
            StatFs fs = new StatFs(Environment.getExternalStorageDirectory().getPath());
            total = fs.getTotalBytes();
            free = fs.getAvailableBytes();
        } catch (Exception ignored) { }
        usedText.setText(MainActivity.sizeText(used) + (total > 0 ? "  of " + MainActivity.sizeText(total) : ""));
        availText.setText(free > 0 ? MainActivity.sizeText(free) + " available" : "");
        totalText.setText(videos + (videos == 1 ? " video" : " videos") + "  •  " + MainActivity.sizeText(used));
        final int w = total > 0 ? Math.max(dp(6), (int) ((double) used / total * Math.max(1, usedTrack.getWidth() > 0 ? usedTrack.getWidth() : getResources().getDisplayMetrics().widthPixels - dp(66)))) : dp(6);
        usedBar.getLayoutParams().width = w;
        usedBar.requestLayout();
        adapter.notifyDataSetChanged();
    }

    private void addSection(String title, List<Unit> list, boolean live) {
        if (list.isEmpty()) return;
        rows.add(new Object[]{R_SECTION, title, live});
        if (gridMode) {
            for (int i = 0; i < list.size(); i += 2) rows.add(new Object[]{R_PAIR, list.get(i), i + 1 < list.size() ? list.get(i + 1) : null});
        } else {
            for (Unit u : list) rows.add(new Object[]{R_UNIT, u});
        }
    }

    private void manage() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setTitle("Manage downloads")
                .setItems(new String[]{"Delete all finished videos", "Clear failed downloads"}, (d, w) -> {
                    if (w == 0) {
                        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setTitle("Delete all finished videos?")
                                .setMessage("The files are removed from your phone.")
                                .setPositiveButton("Delete", (d2, w2) -> { for (Item it : new ArrayList<>(all)) if (it.state == Item.DONE) removeItem(it); reload(); rebuild(); })
                                .setNegativeButton("Cancel", null).show();
                    } else {
                        for (Item it : new ArrayList<>(all)) if (it.state == Item.ERROR) removeItem(it);
                        rebuild();
                    }
                }).show();
    }

    // ------------------------------------------------------------------ actions

    static String clock(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    static String title(Item it) {
        String n = it.name == null || it.name.isEmpty() ? it.url : it.name;
        int dot = n.lastIndexOf('.');
        return dot > 0 && n.length() - dot <= 5 ? n.substring(0, dot) : n;
    }

    private void play(Item it) {
        startActivity(new Intent(this, PreviewActivity.class).putExtra("uri", it.uri).putExtra("title", it.name).putExtra("mime", it.mime));
    }

    private void open(Unit u) {
        if (u.group()) {
            startActivity(new Intent(this, YtSeriesActivity.class).putExtra("list", u.list));
        } else if (u.first().state == Item.DONE) play(u.first());
        else pauseOrResume(u.first());
    }

    static void pauseOrResume(Activity a, Item it) {
        if (it.active()) it.stop = true;
        else if (it.state != Item.DONE) {
            it.stop = false;
            if (it.state == Item.ERROR) it.error = "";
            a.startForegroundService(new Intent(a, DownloadService.class).setAction(DownloadService.RESUME).putExtra("id", it.id));
        }
    }

    private void pauseOrResume(Item it) { pauseOrResume(this, it); }

    private void removeItem(Item it) {
        if (it.active()) { it.cancel = true; it.stop = true; }
        Segmented.drop(this, it.uri);
        DownloadService.ITEMS.remove(it);
        Store.save(this, DownloadService.ITEMS.isEmpty() ? Store.all(this) : DownloadService.ITEMS);
        all.remove(it);
    }

    private void menu(final Unit u) {
        if (u.group()) {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setTitle(u.list)
                    .setItems(new String[]{"Open", "Remove all episodes"}, (d, w) -> {
                        if (w == 0) open(u);
                        else new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setTitle("Remove all episodes?").setMessage(u.list)
                                .setPositiveButton("Remove", (d2, w2) -> { for (Item it : new ArrayList<>(u.eps)) removeItem(it); rebuild(); })
                                .setNegativeButton("Cancel", null).show();
                    }).show();
            return;
        }
        final Item it = u.first();
        final boolean done = it.state == Item.DONE;
        final String[] opts = done ? new String[]{"Play", "Share", "Remove file"} : new String[]{it.active() ? "Pause" : "Resume", "Cancel download"};
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setTitle(it.name)
                .setItems(opts, (d, w) -> {
                    if (!done) {
                        if (w == 0) pauseOrResume(it); else { removeItem(it); rebuild(); }
                    } else if (w == 0) play(it);
                    else if (w == 1) {
                        try {
                            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType(it.mime).putExtra(Intent.EXTRA_STREAM, Uri.parse(it.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share"));
                        } catch (Exception ignored) { }
                    } else {
                        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setTitle("Remove file?").setMessage(it.name)
                                .setPositiveButton("Remove", (d2, w2) -> { removeItem(it); rebuild(); }).setNegativeButton("Cancel", null).show();
                    }
                }).show();
    }

    // ------------------------------------------------------------------ thumbnails

    static boolean dark(Bitmap b) {
        if (b == null) return true;
        long sum = 0;
        int n = 0;
        for (int y = 2; y < b.getHeight(); y += Math.max(1, b.getHeight() / 8))
            for (int x = 2; x < b.getWidth(); x += Math.max(1, b.getWidth() / 8)) {
                int p = b.getPixel(x, y);
                sum += (Color.red(p) + Color.green(p) + Color.blue(p)) / 3;
                n++;
            }
        return n == 0 || sum / n < 14;
    }

    static void loadRemote(final Activity a, ExecutorService pool, final String url, final ImageView img) {
        Bitmap c = THUMBS.get(url);
        if (c != null) { img.setImageBitmap(c); return; }
        try {
            pool.execute(() -> {
                try (java.io.InputStream in = new java.net.URL(url).openStream()) {
                    final Bitmap bm = android.graphics.BitmapFactory.decodeStream(in);
                    if (bm == null) return;
                    THUMBS.put(url, bm);
                    a.runOnUiThread(() -> img.setImageBitmap(bm));
                } catch (Exception ignored) { }
            });
        } catch (Exception ignored) { }
    }

    /** Fills the picture and the length of a finished video, reading the file in the background. */
    static void loadThumb(final Activity a, ExecutorService pool, final Item it, final ImageView img, final TextView dur) {
        final boolean remote = it.thumb != null && !it.thumb.isEmpty();
        if (remote) loadRemote(a, pool, it.thumb, img);
        if (it.state != Item.DONE || it.uri == null || it.uri.isEmpty()) { if (dur != null) dur.setVisibility(View.GONE); return; }
        final String key = it.uri;
        Bitmap cached = remote ? null : THUMBS.get(key);
        Long d = DURS.get(key);
        if (cached != null) img.setImageBitmap(cached);
        if (dur != null) { if (d != null && d > 0) dur.setText(clock(d)); else dur.setVisibility(View.GONE); }
        if (remote ? d != null : (cached != null && d != null)) return;
        try {
            pool.execute(() -> {
                Bitmap bm = null;
                long len = 0;
                try {
                    Uri u = Uri.parse(it.uri);
                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                    if ("content".equals(u.getScheme())) r.setDataSource(a, u); else r.setDataSource(u.getPath() != null ? u.getPath() : it.uri);
                    String ds = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    if (ds != null) len = Long.parseLong(ds);
                    if (!remote && Build.VERSION.SDK_INT >= 29 && "content".equals(u.getScheme())) {
                        try { Bitmap t = a.getContentResolver().loadThumbnail(u, new Size(480, 270), null); if (!dark(t)) bm = t; } catch (Exception ignored) { }
                    }
                    double[] at = {0.10, 0.25, 0.5, 0.05};
                    for (int i = 0; !remote && bm == null && i < at.length; i++) {
                        Bitmap f = r.getFrameAtTime((long) (len * 1000 * at[i]), MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                        if (f != null && (!dark(f) || i == at.length - 1)) bm = f;
                    }
                    r.release();
                } catch (Throwable ignored) { }
                final Bitmap fb = bm;
                final long fl = len;
                if (fb != null) THUMBS.put(key, fb);
                DURS.put(key, fl);
                a.runOnUiThread(() -> {
                    if (fb != null && !remote) img.setImageBitmap(fb);
                    if (dur != null && fl > 0) { dur.setText(clock(fl)); dur.setVisibility(View.VISIBLE); }
                });
            });
        } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------ rows

    private String statusLine(Item it) {
        long[] sp = spd.get(it.id);
        long done = it.done();
        String size = it.total > 0 ? MainActivity.sizeText(done) + " of " + MainActivity.sizeText(it.total) : MainActivity.sizeText(done);
        switch (it.state) {
            case Item.DOWNLOADING: {
                String line = size;
                if (sp != null && sp[2] > 0) {
                    line += "  •  " + MainActivity.sizeText(sp[2]) + "/s";
                    if (it.total > 0) line += "  •  ~" + clock(((it.total - done) / Math.max(1, sp[2])) * 1000) + " left";
                }
                return (it.phase != null && !it.phase.isEmpty() ? it.phase + "  •  " : "") + line;
            }
            case Item.QUEUED: return "Queued  •  Waiting to start";
            case Item.PAUSED: return size + "  •  Paused";
            case Item.ERROR: return "Failed  •  " + (it.error == null || it.error.isEmpty() ? "tap to retry" : it.error);
            default: return size;
        }
    }

    private View unitView(final Unit u, boolean grid) {
        final boolean group = u.group();
        final Item it = u.first();
        boolean doneAll = u.allDone();
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(grid ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        cell.setPadding(grid ? 0 : dp(16), dp(grid ? 0 : 10), grid ? 0 : dp(12), dp(grid ? 0 : 10));

        FrameLayout box = new FrameLayout(this);
        final ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setBackground(shape(0xFFE3E3E3, 10, 0));
        img.setClipToOutline(true);
        box.addView(img, new FrameLayout.LayoutParams(-1, -1));
        final TextView dur = text("", 11, Color.WHITE, true);
        dur.setPadding(dp(5), dp(1), dp(5), dp(1));
        dur.setBackground(shape(0xCC000000, 4, 0));
        FrameLayout.LayoutParams dl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        dl.setMargins(0, 0, dp(6), dp(6));
        box.addView(dur, dl);
        Item thumbItem = null;
        for (Item e : u.eps) if (e.state == Item.DONE || (e.thumb != null && !e.thumb.isEmpty())) { thumbItem = e; break; }
        if (thumbItem != null) {
            if (!group && thumbItem.state == Item.DONE) {
                TextView pl = text("▶", 15, Color.WHITE, false);
                pl.setGravity(Gravity.CENTER);
                GradientDrawable pg = new GradientDrawable();
                pg.setShape(GradientDrawable.OVAL);
                pg.setColor(0x88000000);
                pl.setBackground(pg);
                pl.setPadding(dp(3), 0, 0, 0);
                box.addView(pl, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));
            }
            loadThumb(this, pool, thumbItem, img, group ? null : dur);
            if (group) dur.setVisibility(View.GONE);
        } else {
            TextView ar = text(it.state == Item.ERROR ? "!" : it.active() ? "↓" : "❚❚", 24, 0xFF9CA3AF, true);
            ar.setGravity(Gravity.CENTER);
            box.addView(ar, new FrameLayout.LayoutParams(-1, -1));
            dur.setVisibility(View.GONE);
        }
        if (group) {
            TextView badge = text("▤  " + u.eps.size(), 11, Color.WHITE, true);
            badge.setPadding(dp(6), dp(2), dp(6), dp(2));
            badge.setBackground(shape(0xCC000000, 4, 0));
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
            bl.setMargins(0, 0, dp(6), dp(6));
            box.addView(badge, bl);
        } else if (doneAll) {
            TextView ck = text("✓", 12, RED, true);
            ck.setGravity(Gravity.CENTER);
            ck.setBackground(shape(Color.WHITE, 11, 0));
            FrameLayout.LayoutParams kl = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.BOTTOM | Gravity.START);
            kl.setMargins(dp(6), 0, 0, dp(6));
            box.addView(ck, kl);
        }
        if (grid) {
            int w = (getResources().getDisplayMetrics().widthPixels - dp(42)) / 2;
            cell.addView(box, new LinearLayout.LayoutParams(-1, w * 9 / 16));
        } else {
            cell.addView(box, new LinearLayout.LayoutParams(dp(150), dp(84)));
        }

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(grid ? dp(2) : dp(12), grid ? dp(6) : 0, dp(2), 0);
        TextView title = text(group ? u.list : title(it), 14, INK, true);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(title);

        if (doneAll) {
            String sub = MainActivity.sizeText(u.size());
            if (group) sub = u.eps.size() + " episodes  •  " + sub;
            TextView st = text(sub, 12, GREY, false);
            st.setPadding(0, dp(3), 0, 0);
            info.addView(st);
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0, dp(6), 0, 0);
            long when = u.newest();
            TextView dn = text("✓ Downloaded" + (when > 0 ? "  •  " + new SimpleDateFormat("MMM d", Locale.getDefault()).format(new Date(when)) : ""), 12, 0xFF2E7D32, false);
            line.addView(dn, new LinearLayout.LayoutParams(0, -2, 1));
            if (!grid) {
                TextView watch = text(group ? "▶ Open" : "▷ Watch", 13, RED, true);
                watch.setPadding(dp(14), dp(6), dp(14), dp(6));
                watch.setBackground(shape(Color.WHITE, 16, RED));
                watch.setOnClickListener(v -> open(u));
                line.addView(watch);
            }
            info.addView(line);
        } else {
            long done = 0, total = 0;
            int finished = 0;
            for (Item e : u.eps) { done += e.done(); total += e.total > 0 ? e.total : 0; if (e.state == Item.DONE) finished++; }
            if (group) { for (Item e : u.eps) if (e.state == Item.DONE) done = done - e.done() + Math.max(0, e.total); }
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(1000);
            int pr;
            if (group) pr = (int) (finished * 1000L / Math.max(1, u.eps.size()));
            else pr = total > 0 ? (int) (done * 1000 / total) : 0;
            pb.setProgress(pr);
            pb.setIndeterminate(!group && it.state == Item.DOWNLOADING && it.total <= 0);
            pb.setProgressTintList(android.content.res.ColorStateList.valueOf(it.state == Item.ERROR && !group ? 0xFFB91C1C : RED));
            pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFE0E0E0));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, dp(4));
            pp.topMargin = dp(8);
            info.addView(pb, pp);
            String s;
            if (group) {
                Item cur = null;
                for (Item e : u.eps) if (e.state == Item.DOWNLOADING) { cur = e; break; }
                s = finished + " of " + u.eps.size() + " episodes" + (cur != null ? "  •  " + statusLine(cur) : "  •  " + (u.anyState(Item.ERROR) ? "some failed" : "paused"));
            } else s = statusLine(it);
            TextView st = text(s, 12, !group && it.state == Item.ERROR ? 0xFFB91C1C : RED, false);
            st.setPadding(0, dp(5), 0, 0);
            st.setMaxLines(2);
            info.addView(st);
        }
        cell.addView(info, grid ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1));

        if (!grid) {
            TextView act;
            if (!doneAll && !group) {
                act = text(it.active() ? "❚❚" : "▶", 13, INK, true);
                act.setGravity(Gravity.CENTER);
                act.setBackground(shape(0xFFEDEDED, 18, 0));
                act.setOnClickListener(v -> pauseOrResume(it));
                LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(dp(36), dp(36));
                al.leftMargin = dp(6);
                cell.addView(act, al);
            } else {
                act = text("⋮", 20, INK, true);
                act.setGravity(Gravity.CENTER);
                act.setOnClickListener(v -> menu(u));
                cell.addView(act, new LinearLayout.LayoutParams(dp(30), dp(36)));
            }
            cell.setGravity(Gravity.CENTER_VERTICAL);
        }
        cell.setOnClickListener(v -> open(u));
        cell.setOnLongClickListener(v -> { menu(u); return true; });
        return cell;
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View old, ViewGroup parent) {
            Object[] r = rows.get(pos);
            int type = (Integer) r[0];
            if (type == R_SECTION) {
                LinearLayout l = new LinearLayout(YtDownloadsActivity.this);
                l.setGravity(Gravity.CENTER_VERTICAL);
                l.setPadding(dp(16), dp(18), dp(16), dp(6));
                if ((Boolean) r[2]) {
                    View dot = new View(YtDownloadsActivity.this);
                    dot.setBackground(shape(RED, 4, 0));
                    LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(8), dp(8));
                    dl.rightMargin = dp(8);
                    l.addView(dot, dl);
                }
                l.addView(text((String) r[1], 12, GREY, false));
                return l;
            }
            if (type == R_EMPTY) {
                TextView t = text(filter == 0 ? "No downloads yet.\nOpen a video in YouTube and tap the download button." : "Nothing here.", 14, GREY, false);
                t.setGravity(Gravity.CENTER);
                t.setPadding(dp(30), dp(60), dp(30), dp(60));
                return t;
            }
            if (type == R_PAIR) {
                LinearLayout l = new LinearLayout(YtDownloadsActivity.this);
                l.setPadding(dp(16), dp(8), dp(16), dp(8));
                l.addView(unitView((Unit) r[1], true), new LinearLayout.LayoutParams(0, -2, 1));
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(0, -2, 1);
                rl.leftMargin = dp(10);
                if (r[2] != null) l.addView(unitView((Unit) r[2], true), rl); else l.addView(new View(YtDownloadsActivity.this), rl);
                return l;
            }
            return unitView((Unit) r[1], false);
        }
    }
}
