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

/** The draggable download icon that floats above other apps after a link was shared. */
public class FloatService extends Service {
    private WindowManager wm;
    private Bubble bubble;
    private WindowManager.LayoutParams lp;
    private String url = "";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private long shownAt;

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent in, int flags, int startId) {
        String u = in == null ? null : in.getStringExtra("url");
        if (u == null) { stopSelf(); return START_NOT_STICKY; }
        url = u;
        shownAt = System.currentTimeMillis();
        try {
            if (bubble == null) show(); else { bubble.ready = false; bubble.invalidate(); }
        } catch (Throwable e) { stopSelf(); }
        return START_NOT_STICKY;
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
        ui.post(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (bubble == null) return;
            bubble.spin += 14;
            if (!bubble.ready && Resolver.status(url) == 2) bubble.ready = true;
            bubble.invalidate();
            if (System.currentTimeMillis() - shownAt > 10 * 60 * 1000L) { close(); return; }
            ui.postDelayed(this, 50);
        }
    };

    private void open() {
        final String u = url;
        close();
        try {
            startActivity(new Intent(this, YtSheetActivity.class).setAction(Intent.ACTION_VIEW).setData(Uri.parse(u))
                    .putExtra("details", true).putExtra("float", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK));
        } catch (Throwable ignored) { }
    }

    private void close() {
        ui.removeCallbacksAndMessages(null);
        try { if (bubble != null && wm != null) wm.removeView(bubble); } catch (Throwable ignored) { }
        bubble = null;
        stopSelf();
    }

    @Override
    public void onDestroy() {
        ui.removeCallbacksAndMessages(null);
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
                        lp.x = (int) (e.getRawX() + dx);
                        lp.y = (int) (e.getRawY() + dy);
                        try { wm.updateViewLayout(this, lp); } catch (Throwable ignored) { }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved) { open(); return true; }
                    if (lp.y > dm.heightPixels * 0.86f) { close(); return true; }   // dropped at the bottom: dismiss
                    lp.x = lp.x + getWidth() / 2 < dm.widthPixels / 2 ? dp(6) : dm.widthPixels - getWidth() - dp(6);
                    try { wm.updateViewLayout(this, lp); } catch (Throwable ignored) { }
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }
    }
}
