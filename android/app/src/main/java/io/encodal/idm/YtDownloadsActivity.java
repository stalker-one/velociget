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
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Downloaded videos inside the YouTube shortcut: list or grid, sorted, with thumbnails. */
public class YtDownloadsActivity extends Activity {
    private static final android.util.LruCache<String, Bitmap> THUMBS = new android.util.LruCache<>(150);
    private static final Map<String, Long> DURS = new HashMap<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final List<Item> items = new ArrayList<>();
    private final Map<Integer, long[]> spd = new HashMap<>(); // id -> {last bytes, last time, bytes per second}
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            boolean busy = reload();
            if (busy) adapter.notifyDataSetChanged();
            ui.postDelayed(this, 900);
        }
    };
    private GridView grid;
    private Adapter adapter;
    private TextView sortBtn, modeBtn, countView;
    private boolean gridMode;
    private int sort; // 0 newest, 1 oldest, 2 name, 3 size

    private static final String[] SORTS = {"Newest first", "Oldest first", "Name (A to Z)", "Largest first"};

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        gridMode = "grid".equals(Prefs.getStr(this, "yt_dl_mode", "list"));
        try { sort = Integer.parseInt(Prefs.getStr(this, "yt_dl_sort", "0")); } catch (Exception e) { sort = 0; }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0F0F0F);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(6), dp(10), dp(10), dp(10));
        TextView back = text("←", 24, Color.WHITE, false);
        back.setPadding(dp(12), 0, dp(12), 0);
        back.setOnClickListener(v -> finish());
        top.addView(back);
        LinearLayout tt = new LinearLayout(this);
        tt.setOrientation(LinearLayout.VERTICAL);
        tt.addView(text("Downloads", 20, Color.WHITE, true));
        countView = text("", 12, 0xFF9CA3AF, false);
        tt.addView(countView);
        top.addView(tt, new LinearLayout.LayoutParams(0, -2, 1));
        modeBtn = chip("");
        modeBtn.setOnClickListener(v -> {
            gridMode = !gridMode;
            Prefs.putStr(this, "yt_dl_mode", gridMode ? "grid" : "list");
            applyMode();
        });
        top.addView(modeBtn);
        root.addView(top);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), 0, dp(16), dp(8));
        sortBtn = chip("");
        sortBtn.setOnClickListener(v -> {
            PopupMenu pm = new PopupMenu(this, sortBtn);
            for (int i = 0; i < SORTS.length; i++) pm.getMenu().add(0, i, i, (i == sort ? "✓  " : "     ") + SORTS[i]);
            pm.setOnMenuItemClickListener(mi -> {
                sort = mi.getItemId();
                Prefs.putStr(this, "yt_dl_sort", String.valueOf(sort));
                resort();
                return true;
            });
            pm.show();
        });
        bar.addView(sortBtn);
        root.addView(bar);

        grid = new GridView(this);
        grid.setVerticalSpacing(dp(10));
        grid.setHorizontalSpacing(dp(10));
        grid.setPadding(dp(12), 0, dp(12), dp(12));
        grid.setClipToPadding(false);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        adapter = new Adapter();
        grid.setAdapter(adapter);
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        reload();
        applyMode();
        resort();
    }

    @Override protected void onResume() { super.onResume(); ui.removeCallbacks(tick); ui.postDelayed(tick, 900); }
    @Override protected void onPause() { ui.removeCallbacks(tick); super.onPause(); }

    /** Live downloads (running ones come from the service) plus everything saved. Returns true while something is active. */
    private boolean reload() {
        Map<Integer, Item> m = new java.util.LinkedHashMap<>();
        for (Item it : Store.all(this)) m.put(it.id, it);
        for (Item it : DownloadService.ITEMS) if (it.state != Item.CANCELED) m.put(it.id, it);
        boolean busy = false;
        long now = System.currentTimeMillis();
        List<Item> fresh = new ArrayList<>();
        for (Item it : m.values()) {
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
                    sp[0] = d; sp[1] = now;
                }
            }
        }
        if (fresh.size() != items.size() || busy || !items.containsAll(fresh)) {
            items.clear();
            items.addAll(fresh);
            order();
            countView.setText(items.size() + (items.size() == 1 ? " download" : " downloads"));
        }
        return busy;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView chip(String s) {
        TextView t = text(s, 13, Color.WHITE, true);
        t.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(18));
        g.setColor(0xFF272727);
        t.setBackground(g);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private void applyMode() {
        grid.setNumColumns(gridMode ? 2 : 1);
        modeBtn.setText(gridMode ? "☰  List" : "▦  Grid");
        adapter.notifyDataSetChanged();
        grid.setAdapter(adapter);
    }

    private void order() { resort(false); }

    private void resort() { resort(true); }

    private void resort(boolean notify) {
        Comparator<Item> c;
        switch (sort) {
            case 1: c = (a, b2) -> Long.compare(a.finishedAt > 0 ? a.finishedAt : a.created, b2.finishedAt > 0 ? b2.finishedAt : b2.created); break;
            case 2: c = (a, b2) -> a.name.compareToIgnoreCase(b2.name); break;
            case 3: c = (a, b2) -> Long.compare(b2.total, a.total); break;
            default: c = (a, b2) -> Long.compare(b2.finishedAt > 0 ? b2.finishedAt : b2.created, a.finishedAt > 0 ? a.finishedAt : a.created);
        }
        final Comparator<Item> base = c;
        Collections.sort(items, (a, b2) -> {
            if (a.active() != b2.active()) return a.active() ? -1 : 1;
            boolean ad = a.state == Item.DONE, bd = b2.state == Item.DONE;
            if (ad != bd) return ad ? 1 : -1; // paused or failed sit above finished ones
            return base.compare(a, b2);
        });
        sortBtn.setText("Sort by: " + SORTS[sort] + "  ▾");
        countView.setText(items.size() + (items.size() == 1 ? " download" : " downloads"));
        if (notify) adapter.notifyDataSetChanged();
    }

    private static String clock(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private void play(Item it) {
        startActivity(new Intent(this, PreviewActivity.class).putExtra("uri", it.uri).putExtra("title", it.name).putExtra("mime", it.mime));
    }

    private void pauseOrResume(Item it) {
        if (it.active()) it.stop = true;
        else if (it.state != Item.DONE) {
            it.stop = false;
            startForegroundService(new Intent(this, DownloadService.class).setAction(DownloadService.RESUME).putExtra("id", it.id));
        }
    }

    private void removeItem(Item it) {
        if (it.active()) { it.cancel = true; it.stop = true; }
        try { if (it.uri != null && !it.uri.isEmpty()) getContentResolver().delete(Uri.parse(it.uri), null, null); } catch (Exception ignored) { }
        DownloadService.ITEMS.remove(it);
        Store.save(this, DownloadService.ITEMS.isEmpty() ? Store.all(this) : DownloadService.ITEMS);
        items.remove(it);
        resort();
    }

    private void menu(final Item it) {
        final boolean done = it.state == Item.DONE;
        final String[] opts = done ? new String[]{"Play", "Share", "Remove file"}
                : new String[]{it.active() ? "Pause" : "Resume", "Cancel download"};
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setTitle(it.name)
                .setItems(opts, (d, w) -> {
                    if (!done) {
                        if (w == 0) pauseOrResume(it); else removeItem(it);
                    } else if (w == 0) play(it);
                    else if (w == 1) {
                        try {
                            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType(it.mime).putExtra(Intent.EXTRA_STREAM, Uri.parse(it.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share"));
                        } catch (Exception ignored) { }
                    } else {
                        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setTitle("Remove file?").setMessage(it.name)
                                .setPositiveButton("Remove", (d2, w2) -> removeItem(it)).setNegativeButton("Cancel", null).show();
                    }
                }).show();
    }

    private static boolean dark(Bitmap b) {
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

    private String statusLine(Item it) {
        long[] sp = spd.get(it.id);
        long done = it.done();
        String size = it.total > 0 ? MainActivity.sizeText(done) + " of " + MainActivity.sizeText(it.total) : MainActivity.sizeText(done);
        switch (it.state) {
            case Item.DOWNLOADING: {
                String line = size;
                if (sp != null && sp[2] > 0) {
                    line += "  ·  " + MainActivity.sizeText(sp[2]) + "/s";
                    if (it.total > 0) { long left = (it.total - done) / Math.max(1, sp[2]); line += "  ·  " + clock(left * 1000) + " left"; }
                }
                return (it.phase != null && !it.phase.isEmpty() ? it.phase + "  ·  " : "") + line;
            }
            case Item.QUEUED: return "Waiting to start…";
            case Item.PAUSED: return "Paused  ·  " + size;
            case Item.ERROR: return "Failed  ·  " + (it.error == null || it.error.isEmpty() ? "tap to retry" : it.error);
            default: return size;
        }
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View old, ViewGroup parent) {
            final Item it = items.get(pos);
            final boolean done = it.state == Item.DONE;
            LinearLayout cell = new LinearLayout(YtDownloadsActivity.this);
            cell.setOrientation(gridMode ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            FrameLayout box = new FrameLayout(YtDownloadsActivity.this);
            final ImageView img = new ImageView(YtDownloadsActivity.this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable ph = new GradientDrawable();
            ph.setColor(0xFF272727);
            ph.setCornerRadius(dp(10));
            img.setBackground(ph);
            img.setClipToOutline(true);
            box.addView(img, new FrameLayout.LayoutParams(-1, -1));
            if (done) {
                TextView pl = text("▶", 16, Color.WHITE, false);
                pl.setGravity(Gravity.CENTER);
                GradientDrawable pg = new GradientDrawable();
                pg.setShape(GradientDrawable.OVAL);
                pg.setColor(0x99000000);
                pg.setStroke(dp(1), 0x55FFFFFF);
                pl.setBackground(pg);
                pl.setPadding(dp(3), 0, 0, 0);
                box.addView(pl, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
            } else {
                TextView ar = text(it.state == Item.ERROR ? "!" : it.active() ? "↓" : "❚❚", 26, 0xFF9CA3AF, true);
                ar.setGravity(Gravity.CENTER);
                box.addView(ar, new FrameLayout.LayoutParams(-1, -1));
            }
            final TextView dur = text("", 11, Color.WHITE, true);
            dur.setPadding(dp(5), dp(1), dp(5), dp(1));
            GradientDrawable dg = new GradientDrawable();
            dg.setColor(0xCC000000);
            dg.setCornerRadius(dp(4));
            dur.setBackground(dg);
            FrameLayout.LayoutParams dl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
            dl.setMargins(0, 0, dp(6), dp(6));
            box.addView(dur, dl);
            if (gridMode) {
                int w = (getResources().getDisplayMetrics().widthPixels - dp(34)) / 2;
                cell.addView(box, new LinearLayout.LayoutParams(-1, w * 9 / 16));
            } else {
                cell.addView(box, new LinearLayout.LayoutParams(dp(150), dp(84)));
            }
            LinearLayout info = new LinearLayout(YtDownloadsActivity.this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setPadding(gridMode ? dp(2) : dp(12), gridMode ? dp(6) : 0, dp(2), 0);
            TextView title = text(it.name.isEmpty() ? it.url : it.name, 14, Color.WHITE, true);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            info.addView(title);
            if (done) {
                String sub = MainActivity.sizeText(Math.max(0, it.total));
                if (it.finishedAt > 0) sub += "  ·  " + android.text.format.DateUtils.getRelativeTimeSpanString(it.finishedAt, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS);
                TextView st = text(sub, 12, 0xFF9CA3AF, false);
                st.setPadding(0, dp(3), 0, 0);
                info.addView(st);
            } else {
                android.widget.ProgressBar pb = new android.widget.ProgressBar(YtDownloadsActivity.this, null, android.R.attr.progressBarStyleHorizontal);
                pb.setMax(1000);
                pb.setProgress(it.total > 0 ? (int) (it.done() * 1000 / it.total) : 0);
                pb.setIndeterminate(it.state == Item.DOWNLOADING && it.total <= 0);
                pb.setProgressTintList(android.content.res.ColorStateList.valueOf(it.state == Item.ERROR ? 0xFFEF4444 : 0xFF3EA6FF));
                pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF3A3A3A));
                LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, dp(4));
                pp.topMargin = dp(8);
                info.addView(pb, pp);
                TextView st = text(statusLine(it), 12, it.state == Item.ERROR ? 0xFFFCA5A5 : 0xFF9CA3AF, false);
                st.setPadding(0, dp(5), 0, 0);
                st.setMaxLines(2);
                info.addView(st);
                if (it.total > 0) {
                    TextView pc = text((int) (it.done() * 100 / it.total) + "%", 12, 0xFF3EA6FF, true);
                    pc.setPadding(0, dp(2), 0, 0);
                    info.addView(pc);
                }
            }
            cell.addView(info, gridMode ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1));
            if (!gridMode) cell.setGravity(Gravity.CENTER_VERTICAL);
            cell.setOnClickListener(v -> { if (done) play(it); else pauseOrResume(it); });
            cell.setOnLongClickListener(v -> { menu(it); return true; });

            if (!done) { dur.setVisibility(View.GONE); return cell; }
            final String key = it.uri;
            Bitmap cached = THUMBS.get(key);
            Long d = DURS.get(key);
            if (cached != null) img.setImageBitmap(cached);
            if (d != null && d > 0) dur.setText(clock(d)); else dur.setVisibility(View.GONE);
            if (cached == null || d == null) pool.execute(() -> {
                Bitmap bm = null;
                long len = 0;
                try {
                    Uri u = Uri.parse(it.uri);
                    MediaMetadataRetriever r = new MediaMetadataRetriever();
                    if ("content".equals(u.getScheme())) r.setDataSource(YtDownloadsActivity.this, u); else r.setDataSource(u.getPath() != null ? u.getPath() : it.uri);
                    String ds = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    if (ds != null) len = Long.parseLong(ds);
                    if (Build.VERSION.SDK_INT >= 29 && "content".equals(u.getScheme())) {
                        try { Bitmap t = getContentResolver().loadThumbnail(u, new Size(480, 270), null); if (!dark(t)) bm = t; } catch (Exception ignored) { }
                    }
                    // a black first frame is common: try a few later positions until a real picture turns up
                    double[] at = {0.10, 0.25, 0.5, 0.05};
                    for (int i = 0; bm == null && i < at.length; i++) {
                        Bitmap f = r.getFrameAtTime((long) (len * 1000 * at[i]), MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                        if (f != null && (!dark(f) || i == at.length - 1)) bm = f;
                    }
                    r.release();
                } catch (Throwable ignored) { }
                final Bitmap fb = bm;
                final long fl = len;
                if (fb != null) THUMBS.put(key, fb);
                DURS.put(key, fl);
                runOnUiThread(() -> {
                    if (fb != null) img.setImageBitmap(fb);
                    if (fl > 0) { dur.setText(clock(fl)); dur.setVisibility(View.VISIBLE); }
                });
            });
            return cell;
        }
    }

    @Override protected void onDestroy() { ui.removeCallbacks(tick); pool.shutdownNow(); super.onDestroy(); }
}
