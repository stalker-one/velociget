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

        items.addAll(Store.finished(this));
        applyMode();
        resort();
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

    private void resort() {
        Comparator<Item> c;
        switch (sort) {
            case 1: c = (a, b2) -> Long.compare(a.finishedAt > 0 ? a.finishedAt : a.created, b2.finishedAt > 0 ? b2.finishedAt : b2.created); break;
            case 2: c = (a, b2) -> a.name.compareToIgnoreCase(b2.name); break;
            case 3: c = (a, b2) -> Long.compare(b2.total, a.total); break;
            default: c = (a, b2) -> Long.compare(b2.finishedAt > 0 ? b2.finishedAt : b2.created, a.finishedAt > 0 ? a.finishedAt : a.created);
        }
        Collections.sort(items, c);
        sortBtn.setText("Sort by: " + SORTS[sort] + "  ▾");
        countView.setText(items.size() + (items.size() == 1 ? " video" : " videos"));
        adapter.notifyDataSetChanged();
    }

    private static String clock(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private void play(Item it) {
        startActivity(new Intent(this, PreviewActivity.class).putExtra("uri", it.uri).putExtra("title", it.name).putExtra("mime", it.mime));
    }

    private void menu(final Item it) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setTitle(it.name)
                .setItems(new String[]{"Play", "Share", "Remove file"}, (d, w) -> {
                    if (w == 0) play(it);
                    else if (w == 1) {
                        try {
                            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType(it.mime).putExtra(Intent.EXTRA_STREAM, Uri.parse(it.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share"));
                        } catch (Exception ignored) { }
                    } else {
                        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setTitle("Remove file?").setMessage(it.name)
                                .setPositiveButton("Remove", (d2, w2) -> {
                                    try { getContentResolver().delete(Uri.parse(it.uri), null, null); } catch (Exception ignored) { }
                                    items.remove(it);
                                    resort();
                                }).setNegativeButton("Cancel", null).show();
                    }
                }).show();
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View old, ViewGroup parent) {
            final Item it = items.get(pos);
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
            TextView title = text(it.name, 14, Color.WHITE, true);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            info.addView(title);
            String sub = MainActivity.sizeText(Math.max(0, it.total));
            if (it.finishedAt > 0) sub += "  ·  " + android.text.format.DateUtils.getRelativeTimeSpanString(it.finishedAt, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS);
            TextView st = text(sub, 12, 0xFF9CA3AF, false);
            st.setPadding(0, dp(3), 0, 0);
            info.addView(st);
            cell.addView(info, gridMode ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1));
            if (!gridMode) cell.setGravity(Gravity.CENTER_VERTICAL);
            cell.setOnClickListener(v -> play(it));
            cell.setOnLongClickListener(v -> { menu(it); return true; });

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
                        try { bm = getContentResolver().loadThumbnail(u, new Size(480, 270), null); } catch (Exception ignored) { }
                    }
                    if (bm == null) bm = r.getFrameAtTime(Math.min(len * 1000 / 5, 5_000_000L), MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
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

    @Override protected void onDestroy() { pool.shutdownNow(); super.onDestroy(); }
}
