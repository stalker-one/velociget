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
            if (panel != null) refreshPanel();
            // spin only while something is still being read; afterwards just watch for changes
            ui.postDelayed(this, ready ? 500 : 50);
        }
    };

    private void openSheet(String u) {
        hidePanel();
        try {
            startActivity(new Intent(this, YtSheetActivity.class).setAction(Intent.ACTION_VIEW).setData(Uri.parse(u))
                    .putExtra("details", true).putExtra("float", true).putExtra("playlist", u.contains("/playlist") && u.contains("list="))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK)   // one sheet at a time: a new one replaces the old, never a pile of windows
                    );
        } catch (Throwable ignored) { }
    }

    /** Tap on the icon: one link opens its download sheet at once, several links show a list to pick from. */
    private void tapped() {
        if (panel != null) { hidePanel(); return; }
        if (urls.size() == 1) openSheet(urls.get(0)); else showPanel();
    }

    private LinearLayout panelBox;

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
            row.setOnClickListener(v -> openSheet(u));
            panelBox.addView(row);
        }
    }

    private void hidePanel() {
        try { if (panel != null && wm != null) wm.removeView(panel); } catch (Throwable ignored) { }
        panel = null;
        panelBox = null;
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
