package io.encodal.idm;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import java.util.ArrayList;
import java.util.List;

/** The draggable download icon that floats above other apps after a link was shared. */
public class FloatService extends Service {
    private WindowManager wm;
    private Bubble bubble;
    private WindowManager.LayoutParams lp;
    private final List<String> urls = new ArrayList<>();
    private View panel;
    private View target;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent in, int flags, int startId) {
        PoToken.warm(this);
        PyEngine.warm(this);
        String u = in == null ? null : in.getStringExtra("url");
        if (u == null) { stopSelf(); return START_NOT_STICKY; }
        urls.remove(u);
        urls.add(u);
        try {
            if (bubble == null) show(); else { bubble.pop(); ui.removeCallbacks(tick); ui.post(tick); }
        } catch (Throwable e) { stopSelf(); }
        return START_STICKY;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void show() {
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        bubble = new Bubble(this);
        int size = dp(58);
        lp = new WindowManager.LayoutParams(size, size,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        lp.x = dm.widthPixels - size - dp(6);
        lp.y = (int) (dm.heightPixels * 0.40f);
        wm.addView(bubble, lp);
        bubble.setScaleX(0f);
        bubble.setScaleY(0f);
        bubble.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(new OvershootInterpolator(2f)).start();
        ui.post(tick);
    }

    private boolean allReady() {
        for (String u : urls) if (!FloatShare.isPlaylist(u) && Resolver.status(u) != 2) return false;
        return !urls.isEmpty();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (bubble == null) return;
            boolean ready = allReady();
            bubble.ready = ready;
            bubble.spin += 14;
            bubble.invalidate();
            if (panel != null && !quickOn) refreshPanel();
            // spin only while something is still being read; afterwards just watch for changes
            ui.postDelayed(this, ready ? 500 : 50);
        }
    };

    /** The full download sheet (preview, rename, more options) in its own window. */
    private void openSheet(String u) {
        hidePanel();
        try {
            startActivity(new Intent(this, YtSheetActivity.class).setAction(Intent.ACTION_VIEW).setData(Uri.parse(u))
                    .putExtra("details", true).putExtra("float", true).putExtra("playlist", u.contains("/playlist") && u.contains("list="))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        } catch (Throwable ignored) { }
    }

    /** A link opens as a panel drawn over the other app: no extra window, nothing added to recent apps. Playlists still use the sheet. */
    private void openQuick(final String u) {
        if (FloatShare.isPlaylist(u)) { openSheet(u); return; }
        hidePanel();
        chosen = null;
        quickOn = true;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        panelBox = new LinearLayout(this);
        panelBox.setOrientation(LinearLayout.VERTICAL);
        panelBox.setPadding(dp(16), dp(14), dp(16), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFFFFF7ED);
        g.setCornerRadius(dp(28));
        panelBox.setElevation(dp(12));
        panelBox.setBackground(g);
        panel = panelBox;
        WindowManager.LayoutParams pl = new WindowManager.LayoutParams((int) (dm.widthPixels * 0.92f), WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        pl.gravity = Gravity.CENTER;
        panelBox.setOnTouchListener((v, e) -> { if (e.getAction() == MotionEvent.ACTION_OUTSIDE) hidePanel(); return false; });
        try { wm.addView(panelBox, pl); } catch (Throwable e) { panel = null; panelBox = null; openSheet(u); return; }
        final View mine = panelBox;
        final long t0 = System.currentTimeMillis();
        final boolean[] shown = {false};
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (panel != mine) return;   // closed, or another link took the panel
            Extractor.Info in = null;
            String err = null;
            try { in = Resolver.peek(u); } catch (Throwable e) { err = String.valueOf(e.getMessage()); }
            if (err == null && in == null && System.currentTimeMillis() - t0 < 90000) {
                if (!shown[0]) { drawQuick(u, null, null); shown[0] = true; }
                ui.postDelayed(tick[0], 120);
                return;
            }
            quickMs = System.currentTimeMillis() - t0;
            if (in != null && in.fmts.isEmpty()) err = "No downloadable video was found";
            drawQuick(u, in, err == null && in == null ? "Taking too long" : err);
        };
        ui.post(tick[0]);
    }

    private Extractor.Fmt chosen;
    private long quickT0, quickMs;

    private TextView label(String t, int sp, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        if (bold) v.setTypeface(null, android.graphics.Typeface.BOLD);
        return v;
    }

    private void drawQuick(final String u, final Extractor.Info in, final String err) {
        if (panelBox == null) return;
        stopPlayer();
        panelBox.removeAllViews();
        String ttl = in != null && in.title != null && !in.title.isEmpty() ? in.title : Resolver.title(u);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView h = label(ttl != null && !ttl.isEmpty() ? ttl : "Reading the link…", 17, 0xFF431407, true);
        h.setMaxLines(2);
        h.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(h, new LinearLayout.LayoutParams(0, -2, 1));
        TextView x = label("✕", 18, 0xFF64748B, false);
        x.setPadding(dp(14), dp(4), 0, dp(4));
        x.setOnClickListener(v -> hidePanel());
        head.addView(x);
        panelBox.addView(head);
        if (in == null && err == null) {
            LinearLayout w = new LinearLayout(this);
            w.setGravity(Gravity.CENTER_VERTICAL);
            w.setPadding(0, dp(18), 0, dp(18));
            android.widget.ProgressBar pb = new android.widget.ProgressBar(this);
            w.addView(pb, new LinearLayout.LayoutParams(dp(30), dp(30)));
            TextView t = label("Finding qualities…", 14, 0xFF64748B, false);
            t.setPadding(dp(12), 0, 0, 0);
            w.addView(t);
            panelBox.addView(w);
            TextView cancel = label("Cancel", 14, 0xFF1565FF, true);
            cancel.setPadding(0, dp(4), 0, dp(4));
            cancel.setOnClickListener(v -> hidePanel());
            panelBox.addView(cancel);
            return;
        }
        if (err != null) {
            TextView w = label(err.length() > 140 ? err.substring(0, 140) + "…" : err, 14, 0xFFB3261E, false);
            w.setPadding(0, dp(12), 0, dp(12));
            panelBox.addView(w);
            TextView more = label("Open the full sheet  ›", 14, 0xFF1565FF, true);
            more.setPadding(0, dp(4), 0, dp(2));
            more.setOnClickListener(v -> openSheet(u));
            panelBox.addView(more);
            return;
        }
        // picture with a play button
        final android.widget.FrameLayout fr = new android.widget.FrameLayout(this);
        final android.widget.ImageView im = new android.widget.ImageView(this);
        im.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        GradientDrawable ib = new GradientDrawable();
        ib.setColor(0xFF1F1410);
        ib.setCornerRadius(dp(18));
        fr.setBackground(ib);
        fr.setClipToOutline(true);
        im.setClipToOutline(true);
        fr.addView(im, new android.widget.FrameLayout.LayoutParams(-1, -1));
        TextView play = label("▶", 22, 0xFF0F172A, true);
        play.setGravity(Gravity.CENTER);
        GradientDrawable pg = new GradientDrawable();
        pg.setShape(GradientDrawable.OVAL);
        pg.setColor(0xCCFFFFFF);
        play.setBackground(pg);
        fr.addView(play, new android.widget.FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, (int) (getResources().getDisplayMetrics().widthPixels * 0.92f * 0.88f * 9f / 16f));
        fp.topMargin = dp(10);
        panelBox.addView(fr, fp);
        if (in.thumb != null && in.thumb.startsWith("http")) {
            final String tu = in.thumb;
            new Thread(() -> {
                try {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(tu).openConnection();
                    c.setConnectTimeout(4000);
                    c.setReadTimeout(4000);
                    final android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeStream(c.getInputStream());
                    ui.post(() -> im.setImageBitmap(bm));
                } catch (Throwable ignored) { }
            }).start();
        }
        if (chosen == null || !in.fmts.contains(chosen)) {
            chosen = null;
            for (Extractor.Fmt f : in.fmts) if (f.video) { chosen = f; break; }   // best picture first
            if (chosen == null && !in.fmts.isEmpty()) chosen = in.fmts.get(0);
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int rows = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (final Extractor.Fmt f : in.fmts) {
                if (pass == 0 ? !f.video : (f.video || !f.audio)) continue;
                if (rows++ > 14) break;
                boolean on = f == chosen;
                String det = f.detail == null ? "" : f.detail, size = f.size > 0 ? MainActivity.sizeText(f.size) : "";
                StringBuilder rest = new StringBuilder();
                for (String part : det.split("\\s*[·•]\\s*")) {
                    if (part.isEmpty()) continue;
                    if (part.matches("(?s).*\\d (KB|MB|GB).*")) { if (size.isEmpty()) size = part.trim(); continue; }
                    if (rest.length() > 0) rest.append("  ·  ");
                    rest.append(part.trim());
                }
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(14), dp(10), dp(14), dp(10));
                GradientDrawable rb = new GradientDrawable();
                rb.setColor(on ? 0xFFFFE8E0 : 0xFFFFFFFF);
                rb.setCornerRadius(dp(16));
                rb.setStroke(dp(on ? 2 : 1), on ? 0xFFF97316 : 0xFFFDE4CC);
                row.setBackground(rb);
                android.widget.FrameLayout rd = new android.widget.FrameLayout(this);
                View ring = new View(this);
                GradientDrawable rg = new GradientDrawable();
                rg.setShape(GradientDrawable.OVAL);
                rg.setColor(0);
                rg.setStroke(dp(2), on ? 0xFFF97316 : 0xFFCBD5E1);
                ring.setBackground(rg);
                rd.addView(ring, new android.widget.FrameLayout.LayoutParams(dp(24), dp(24)));
                if (on) {
                    View in2 = new View(this);
                    GradientDrawable ig = new GradientDrawable();
                    ig.setShape(GradientDrawable.OVAL);
                    ig.setColor(0xFFF97316);
                    in2.setBackground(ig);
                    rd.addView(in2, new android.widget.FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER));
                }
                LinearLayout.LayoutParams rdl = new LinearLayout.LayoutParams(dp(24), dp(24));
                rdl.rightMargin = dp(14);
                row.addView(rd, rdl);
                LinearLayout tx = new LinearLayout(this);
                tx.setOrientation(LinearLayout.VERTICAL);
                tx.addView(label((pass == 1 ? "♪ " : "") + f.label, 17, 0xFF431407, true));
                if (rest.length() > 0) tx.addView(label(rest.toString(), 12, 0xFF9A7B6B, false));
                row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
                if (!size.isEmpty()) row.addView(label(size, 15, on ? 0xFFEA580C : 0xFF431407, true));
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
                rp.topMargin = dp(8);
                row.setOnClickListener(v -> { chosen = f; drawQuick(u, in, null); });
                col.addView(row, rp);
            }
        }
        sv.addView(col);
        panelBox.addView(sv, new LinearLayout.LayoutParams(-1, Math.min(dp(230), (int) (getResources().getDisplayMetrics().heightPixels * 0.3f))));
        final Extractor.Fmt pick = chosen;
        play.setOnClickListener(v -> playInline(fr, play, in, previewFmt(in, pick)));
        LinearLayout dl = new LinearLayout(this);
        dl.setGravity(Gravity.CENTER);
        Ico dic = new Ico(this, Ico.DOWNLOAD);
        dic.color(0xFFFFFFFF);
        dl.addView(dic, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView dtx = label(pick == null ? "Download" : "Download" + (pick.size > 0 ? "  •  " + MainActivity.sizeText(pick.size) : ""), 17, 0xFFFFFFFF, true);
        dtx.setPadding(dp(10), 0, 0, 0);
        dl.addView(dtx);
        GradientDrawable db = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFFF97316, 0xFFEC4899});
        db.setCornerRadius(dp(30));
        dl.setBackground(db);
        LinearLayout.LayoutParams dp0 = new LinearLayout.LayoutParams(-1, dp(58));
        dp0.topMargin = dp(14);
        dl.setOnClickListener(v -> { if (pick != null) startQuick(u, in, pick); });
        panelBox.addView(dl, dp0);
        TextView more = label("More options  ›", 14, 0xFFEA580C, true);
        more.setPadding(0, dp(12), 0, dp(2));
        more.setOnClickListener(v -> openSheet(u));
        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.addView(more, new LinearLayout.LayoutParams(0, -2, 1));
        if (quickMs > 0) foot.addView(label("Ready in " + String.format(java.util.Locale.US, "%.1f", quickMs / 1000.0) + " s", 12, 0xFF94A3B8, false));
        panelBox.addView(foot);
    }

    /** Plays the chosen quality right inside the panel: no app or window opens. */
    private void playInline(final android.widget.FrameLayout fr, final View playBtn, Extractor.Info in, Extractor.Fmt f) {
        if (f == null || f.url == null || f.url.isEmpty()) return;
        stopPlayer();
        try {
            final android.view.TextureView tv = new android.view.TextureView(this);
            fr.addView(tv, 1, new android.widget.FrameLayout.LayoutParams(-1, -1));
            playBtn.setVisibility(View.GONE);
            java.util.Map<String, String> hd = new java.util.HashMap<>();
            if (f.headers != null) for (String ln : f.headers.split("\\r?\\n")) { int k = ln.indexOf(':'); if (k > 0) hd.put(ln.substring(0, k).trim(), ln.substring(k + 1).trim()); }
            androidx.media3.datasource.DefaultHttpDataSource.Factory hf = new androidx.media3.datasource.DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(hd);
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory msf = new androidx.media3.exoplayer.source.DefaultMediaSourceFactory(new androidx.media3.datasource.DefaultDataSource.Factory(this, hf));
            androidx.media3.exoplayer.source.MediaSource src = msf.createMediaSource(androidx.media3.common.MediaItem.fromUri(f.url));
            if (f.audioUrl != null && !f.audioUrl.isEmpty()) {
                androidx.media3.exoplayer.source.MediaSource au = msf.createMediaSource(androidx.media3.common.MediaItem.fromUri(f.audioUrl));
                src = new androidx.media3.exoplayer.source.MergingMediaSource(src, au);
            }
            final androidx.media3.exoplayer.ExoPlayer p = new androidx.media3.exoplayer.ExoPlayer.Builder(this).setLoadControl(new androidx.media3.exoplayer.DefaultLoadControl.Builder().setBufferDurationsMs(15000, 60000, 500, 1500).setPrioritizeTimeOverSizeThresholds(true).build()).build();
            final android.widget.ProgressBar spin = new android.widget.ProgressBar(this);
            fr.addView(spin, new android.widget.FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
            qPlayer = p;
            p.setVideoTextureView(tv);
            p.setMediaSource(src);
            p.setPlayWhenReady(true);
            p.addListener(new androidx.media3.common.Player.Listener() {
                @Override public void onPlaybackStateChanged(int st) { spin.setVisibility(st == androidx.media3.common.Player.STATE_BUFFERING ? View.VISIBLE : View.GONE); }
                @Override public void onPlayerError(androidx.media3.common.PlaybackException e) {
                    android.widget.Toast.makeText(FloatService.this, "Could not play this quality: " + e.getErrorCodeName(), android.widget.Toast.LENGTH_LONG).show();
                    stopPlayer();
                    for (int i = fr.getChildCount() - 1; i >= 0; i--) { View c = fr.getChildAt(i); if (c instanceof android.view.TextureView || c instanceof android.widget.FrameLayout || c instanceof android.widget.ProgressBar) fr.removeViewAt(i); }
                    playBtn.setVisibility(View.VISIBLE);
                }
            });
            p.prepare();
            final android.widget.FrameLayout ctl = new android.widget.FrameLayout(this);
            ctl.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x55000000, 0x11000000, 0xAA000000}));
            fr.addView(ctl, new android.widget.FrameLayout.LayoutParams(-1, -1));
            LinearLayout mid = new LinearLayout(this);
            mid.setGravity(Gravity.CENTER);
            final Ico b10 = new Ico(this, Ico.BACK10), pp = new Ico(this, Ico.PAUSE), f10 = new Ico(this, Ico.FWD10);
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(dp(44), dp(44));
            ml.leftMargin = dp(18); ml.rightMargin = dp(18);
            mid.addView(b10, ml);
            mid.addView(pp, new LinearLayout.LayoutParams(dp(56), dp(56)));
            mid.addView(f10, ml);
            ctl.addView(mid, new android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
            LinearLayout bar = new LinearLayout(this);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(dp(10), 0, dp(6), dp(4));
            final TextView tcur = label("0:00", 11, 0xFFFFFFFF, false), tdur = label("0:00", 11, 0xFFFFFFFF, false);
            final android.widget.SeekBar sb = new android.widget.SeekBar(this);
            sb.setMax(1000);
            final TextView spd = label("1x", 12, 0xFFFFFFFF, true);
            spd.setPadding(dp(10), dp(6), dp(10), dp(6));
            final Ico mute = new Ico(this, Ico.VOL), full = new Ico(this, Ico.FULL);
            bar.addView(tcur);
            bar.addView(sb, new LinearLayout.LayoutParams(0, dp(34), 1));
            bar.addView(tdur);
            bar.addView(spd);
            bar.addView(mute, new LinearLayout.LayoutParams(dp(30), dp(30)));
            bar.addView(full, new LinearLayout.LayoutParams(dp(30), dp(30)));
            ctl.addView(bar, new android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            final boolean[] seeking = {false}, big = {false};
            final float[] rates = {1f, 1.25f, 1.5f, 2f, 0.75f};
            final int[] ri = {0};
            final Runnable[] hide = new Runnable[1];
            hide[0] = () -> { if (qPlayer == p && p.isPlaying()) ctl.setVisibility(View.GONE); };
            final Runnable[] loop = new Runnable[1];
            loop[0] = () -> {
                if (qPlayer != p) return;
                long d = p.getDuration(), c = p.getCurrentPosition();
                if (d > 0 && !seeking[0]) { sb.setProgress((int) (1000L * c / d)); tcur.setText(clock(c)); tdur.setText(clock(d)); }
                pp.setKind(p.isPlaying() ? Ico.PAUSE : Ico.PLAY);
                ui.postDelayed(loop[0], 400);
            };
            ui.post(loop[0]);
            sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(android.widget.SeekBar x, int v, boolean user) { if (user && p.getDuration() > 0) tcur.setText(clock(p.getDuration() * v / 1000)); }
                @Override public void onStartTrackingTouch(android.widget.SeekBar x) { seeking[0] = true; }
                @Override public void onStopTrackingTouch(android.widget.SeekBar x) { if (p.getDuration() > 0) p.seekTo(p.getDuration() * x.getProgress() / 1000); seeking[0] = false; }
            });
            pp.setOnClickListener(v -> { if (p.isPlaying()) p.pause(); else p.play(); ui.removeCallbacks(hide[0]); ui.postDelayed(hide[0], 3000); });
            b10.setOnClickListener(v -> p.seekTo(Math.max(0, p.getCurrentPosition() - 10000)));
            f10.setOnClickListener(v -> p.seekTo(p.getCurrentPosition() + 10000));
            spd.setOnClickListener(v -> { ri[0] = (ri[0] + 1) % rates.length; p.setPlaybackSpeed(rates[ri[0]]); spd.setText((rates[ri[0]] == (int) rates[ri[0]] ? String.valueOf((int) rates[ri[0]]) : String.valueOf(rates[ri[0]])) + "x"); });
            mute.setOnClickListener(v -> { boolean m = p.getVolume() > 0; p.setVolume(m ? 0f : 1f); mute.setKind(m ? Ico.MUTE : Ico.VOL); });
            full.setOnClickListener(v -> {
                big[0] = !big[0];
                for (int i = 0; i < panelBox.getChildCount(); i++) { View c = panelBox.getChildAt(i); if (c != fr) c.setVisibility(big[0] ? View.GONE : View.VISIBLE); }
                android.view.ViewGroup.LayoutParams fl = fr.getLayoutParams();
                DisplayMetrics m = getResources().getDisplayMetrics();
                fl.height = big[0] ? (int) (m.heightPixels * 0.55f) : (int) (m.widthPixels * 0.92f * 0.88f * 9f / 16f);
                fr.setLayoutParams(fl);
                full.setKind(big[0] ? Ico.FULL : Ico.FULL);
            });
            View.OnClickListener tap = v -> {
                if (ctl.getVisibility() == View.VISIBLE) ctl.setVisibility(View.GONE);
                else { ctl.setVisibility(View.VISIBLE); ui.removeCallbacks(hide[0]); ui.postDelayed(hide[0], 3000); }
            };
            tv.setOnClickListener(tap);
            ctl.setOnClickListener(tap);
            ui.postDelayed(hide[0], 3500);
        } catch (Throwable e) {
            android.widget.Toast.makeText(this, "Could not play: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /** The preview plays a light stream (up to 480p) so it starts fast and does not stall; the download keeps the quality you chose. */
    private Extractor.Fmt previewFmt(Extractor.Info in, Extractor.Fmt pick) {
        Extractor.Fmt best = null;
        int bh = 0;
        for (Extractor.Fmt f : in.fmts) {
            if (!f.video || f.url == null || f.url.isEmpty() || !(f.audio || (f.audioUrl != null && !f.audioUrl.isEmpty()))) continue;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{3,4})p").matcher(f.label == null ? "" : f.label);
            if (!m.find()) continue;
            int h = Integer.parseInt(m.group(1));
            if (h <= 480 && h > bh) { bh = h; best = f; }
        }
        return best != null ? best : pick;
    }

    private static String clock(long ms) {
        long t = ms / 1000;
        return t >= 3600 ? String.format(java.util.Locale.US, "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60) : String.format(java.util.Locale.US, "%d:%02d", t / 60, t % 60);
    }

    private void previewQuick(Extractor.Info in, Extractor.Fmt f) {
        if (f == null) return;
        try {
            String title = in.title == null ? "" : in.title;
            Intent p;
            if (getResources().getBoolean(R.bool.is_youtube)) {
                java.util.ArrayList<String> uu = new java.util.ArrayList<>(), nn = new java.util.ArrayList<>(), tt = new java.util.ArrayList<>();
                uu.add(f.url);
                nn.add(title);
                tt.add(in.thumb == null ? "" : in.thumb);
                p = new Intent(this, YtPlayerActivity.class).putStringArrayListExtra("uris", uu).putStringArrayListExtra("names", nn).putStringArrayListExtra("thumbs", tt)
                        .putExtra("headers", f.headers == null ? "" : f.headers).putExtra("audio_uri", f.audioUrl == null ? "" : f.audioUrl);
            } else {
                p = new Intent(this, PreviewActivity.class).putExtra("audio_uri", f.audioUrl == null ? "" : f.audioUrl).putExtra("uri", f.url)
                        .putExtra("headers", f.headers == null ? "" : f.headers).putExtra("mime", f.video ? "video/mp4" : "audio/mp4").putExtra("title", title);
            }
            startActivity(p.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable e) {
            android.widget.Toast.makeText(this, "Could not play: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void startQuick(String u, Extractor.Info in, Extractor.Fmt f) {
        try {
            String ext = f.ext == null || f.ext.isEmpty() ? (f.video ? "mp4" : "m4a") : f.ext;
            String base = (in.title == null || in.title.isEmpty() ? "video" : in.title).replaceAll("[\\\\/:*?\"<>|\\r\\n]", " ").trim();
            if (base.length() > 90) base = base.substring(0, 90).trim();
            String name = base + " (" + f.label + ")." + ext;
            Intent s = new Intent(this, DownloadService.class).setAction(DownloadService.ADD)
                    .putExtra("url", f.url).putExtra("connections", Prefs.conns(this)).putExtra("name", name);
            if (f.headers != null && !f.headers.isEmpty()) s.putExtra("headers", f.headers);
            if (f.audioUrl != null && !f.audioUrl.isEmpty()) s.putExtra("audio", f.audioUrl).putExtra("audioHeaders", f.audioHeaders);
            if (f.hls) s.putExtra("hls", true);
            if (in.thumb != null && !in.thumb.isEmpty()) s.putExtra("thumb", in.thumb);
            if (in.uploader != null && !in.uploader.isEmpty()) s.putExtra("chan", in.uploader);
            if (getResources().getBoolean(R.bool.is_youtube)) s.putExtra("page", Resolver.canon(u));
            startForegroundService(s);
            android.widget.Toast.makeText(this, "Download started", android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            android.widget.Toast.makeText(this, "Could not start: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        hidePanel();
        urls.remove(u);
        if (urls.isEmpty()) close(); else if (bubble != null) bubble.invalidate();
    }

    /** Tap on the icon: one link opens its download sheet at once, several links show a list to pick from. */
    private void tapped() {
        if (panel != null) { hidePanel(); return; }
        if (urls.size() == 1) openQuick(urls.get(0)); else showPanel();
    }

    private LinearLayout panelBox;
    private boolean quickOn;

    private void showPanel() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        panelBox = new LinearLayout(this);
        panelBox.setOrientation(LinearLayout.VERTICAL);
        panelBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFFFFFFFF);
        g.setCornerRadius(dp(18));
        panelBox.setBackground(g);
        panel = panelBox;
        WindowManager.LayoutParams pl = new WindowManager.LayoutParams((int) (dm.widthPixels * 0.88f), WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        pl.gravity = Gravity.CENTER;
        panelBox.setOnTouchListener((v, e) -> { if (e.getAction() == MotionEvent.ACTION_OUTSIDE) hidePanel(); return false; });
        refreshPanel();
        try { wm.addView(panelBox, pl); } catch (Throwable e) { panel = null; }
    }

    private void refreshPanel() {
        if (panelBox == null) return;
        panelBox.removeAllViews();
        TextView h = new TextView(this);
        h.setText("Links  ·  " + urls.size());
        h.setTextSize(15);
        h.setTextColor(0xFF0F172A);
        h.setTypeface(null, android.graphics.Typeface.BOLD);
        h.setPadding(0, 0, 0, dp(6));
        panelBox.addView(h);
        for (final String u : new ArrayList<>(urls)) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(9), 0, dp(9));
            int st = FloatShare.isPlaylist(u) ? 2 : Resolver.status(u);
            TextView dot = new TextView(this);
            dot.setText(st == 2 ? "●" : "○");
            dot.setTextColor(st == 2 ? 0xFF16A34A : 0xFF1565FF);
            dot.setPadding(0, 0, dp(10), 0);
            row.addView(dot);
            TextView t = new TextView(this);
            String ttl = FloatShare.isPlaylist(u) ? "Playlist" : Resolver.title(u);
            String shown = ttl != null && !ttl.isEmpty() ? ttl : u.replaceFirst("^https?://(www\\.|m\\.)?", "");
            t.setText(shown.length() > 46 ? shown.substring(0, 45) + "…" : shown);
            t.setTextSize(14);
            t.setTextColor(0xFF0F172A);
            t.setSingleLine(true);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            TextView x = new TextView(this);
            x.setText("✕");
            x.setTextColor(0xFF64748B);
            x.setPadding(dp(12), 0, 0, 0);
            x.setOnClickListener(v -> { urls.remove(u); if (urls.isEmpty()) close(); else refreshPanel(); });
            row.addView(x);
            row.setOnClickListener(v -> openQuick(u));
            panelBox.addView(row);
        }
    }

    private androidx.media3.exoplayer.ExoPlayer qPlayer;

    private void stopPlayer() {
        try { if (qPlayer != null) qPlayer.release(); } catch (Throwable ignored) { }
        qPlayer = null;
    }

    private void hidePanel() {
        stopPlayer();
        try { if (panel != null && wm != null) wm.removeView(panel); } catch (Throwable ignored) { }
        panel = null;
        panelBox = null;
        quickOn = false;
    }

    private void showTarget() {
        if (target != null) return;
        TextView t = new TextView(this);
        t.setText("✕");
        t.setTextSize(22);
        t.setTextColor(0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xDD1E293B);
        g.setCornerRadius(dp(30));
        t.setBackground(g);
        target = t;
        WindowManager.LayoutParams tp = new WindowManager.LayoutParams(dp(110), dp(54),
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT);
        tp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        tp.y = dp(36);
        try { wm.addView(target, tp); } catch (Throwable e) { target = null; return; }
        target.setAlpha(0f);
        target.animate().alpha(1f).setDuration(160).start();
    }

    private void hideTarget() {
        try { if (target != null && wm != null) wm.removeView(target); } catch (Throwable ignored) { }
        target = null;
    }

    private boolean overTarget() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float cx = lp.x + dp(29), cy = lp.y + dp(29);
        return Math.abs(cx - dm.widthPixels / 2f) < dp(70) && cy > dm.heightPixels - dp(150);
    }

    private void close() {
        ui.removeCallbacksAndMessages(null);
        hidePanel();
        hideTarget();
        try { if (bubble != null && wm != null) wm.removeView(bubble); } catch (Throwable ignored) { }
        bubble = null;
        stopSelf();
    }

    @Override
    public void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        hidePanel();
        hideTarget();
        try { if (bubble != null && wm != null) wm.removeView(bubble); } catch (Throwable ignored) { }
        bubble = null;
        super.onDestroy();
    }

    private final class Bubble extends View {
        boolean ready;
        float spin;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float dx, dy, sx, sy;
        private boolean moved;

        Bubble(Context c) { super(c); }

        void pop() {
            animate().cancel();
            setScaleX(0.7f); setScaleY(0.7f);
            animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new OvershootInterpolator(3f)).start();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), r = w / 2f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x33000000);
            c.drawCircle(r, r + dp(2), r - dp(3), p);
            p.setColor(ready ? 0xFF16A34A : 0xFF1565FF);
            c.drawCircle(r, r, r - dp(3), p);
            p.setColor(0xFFFFFFFF);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(3));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            Path a = new Path();
            a.moveTo(r, r - dp(11)); a.lineTo(r, r + dp(8));
            a.moveTo(r - dp(8), r + dp(1)); a.lineTo(r, r + dp(9)); a.lineTo(r + dp(8), r + dp(1));
            c.drawPath(a, p);
            c.drawLine(r - dp(10), r + dp(14), r + dp(10), r + dp(14), p);
            if (!ready) {
                p.setColor(0xCCFFFFFF);
                p.setStrokeWidth(dp(3));
                c.drawArc(new RectF(dp(2), dp(2), w - dp(2), w - dp(2)), spin, 90, false, p);
            }
            // red badge: how many links are waiting
            if (!urls.isEmpty()) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xFFEF4444);
                c.drawCircle(w - dp(11), dp(11), dp(10), p);
                p.setColor(0xFFFFFFFF);
                p.setTextSize(dp(12));
                p.setTextAlign(Paint.Align.CENTER);
                p.setFakeBoldText(true);
                c.drawText(String.valueOf(urls.size()), w - dp(11), dp(11) + dp(4), p);
                p.setFakeBoldText(false);
                p.setTextAlign(Paint.Align.LEFT);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    sx = e.getRawX(); sy = e.getRawY(); dx = lp.x - sx; dy = lp.y - sy; moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(e.getRawX() - sx) > dp(8) || Math.abs(e.getRawY() - sy) > dp(8)) moved = true;
                    if (moved) {
                        hidePanel();
                        showTarget();
                        if (target != null) target.setScaleX(overTarget() ? 1.25f : 1f);
                        if (target != null) target.setScaleY(overTarget() ? 1.25f : 1f);
                        lp.x = (int) (e.getRawX() + dx);
                        lp.y = (int) (e.getRawY() + dy);
                        try { wm.updateViewLayout(this, lp); } catch (Throwable ignored) { }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved) { tapped(); return true; }
                    boolean drop = overTarget();
                    hideTarget();
                    if (drop) { close(); return true; }   // dropped on the cross: the icon and its links are gone
                    lp.x = lp.x + getWidth() / 2 < dm.widthPixels / 2 ? dp(6) : dm.widthPixels - getWidth() - dp(6);
                    try { wm.updateViewLayout(this, lp); } catch (Throwable ignored) { }
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }
    }
}
