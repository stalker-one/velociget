package io.encodal.idm;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

/** Start-up animation (4 s, the brand intro played at 2x speed). Tap to skip. Never blocks the app: any problem goes straight to the home screen. */
public class SplashActivity extends Activity implements SurfaceHolder.Callback {
    private MediaPlayer mp;
    private boolean done;
    private FrameLayout rootV;
    private SurfaceView surf;
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000109);
        SurfaceView sv = new SurfaceView(this);
        sv.getHolder().addCallback(this);
        root.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        root.setOnClickListener(v -> next());
        rootV = root; surf = sv;
        setContentView(root);
        h.postDelayed(this::next, 5200);   // safety net
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        try {
            mp = MediaPlayer.create(this, R.raw.splash);   // already prepared
            if (mp == null) { next(); return; }
            mp.setDisplay(holder);
            mp.setVolume(0f, 0f);
            mp.setOnVideoSizeChangedListener((m, w, hh) -> fill(w, hh));
            mp.setOnCompletionListener(m -> next());
            mp.setOnErrorListener((m, a, c) -> { next(); return true; });
            fill(mp.getVideoWidth(), mp.getVideoHeight());
            mp.start();
        } catch (Throwable e) { next(); }
    }

    /** Cover the screen: the picture is scaled until it fills both directions (the edges are only dark particles). */
    private void fill(int vw, int vh) {
        if (vw <= 0 || vh <= 0) return;
        if (rootV == null || surf == null) return;
        View sv = rootV, s = surf;
        int sw = sv.getWidth(), sh = sv.getHeight();
        if (sw <= 0 || sh <= 0) { sv.post(() -> fill(vw, vh)); return; }
        float k = Math.max(sw / (float) vw, sh / (float) vh);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(vw * k), Math.round(vh * k), android.view.Gravity.CENTER);
        s.setLayoutParams(lp);
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int f, int w, int hh) { }
    @Override public void surfaceDestroyed(SurfaceHolder holder) { }

    private void next() {
        if (done) return;
        done = true;
        h.removeCallbacksAndMessages(null);
        try { if (mp != null) { mp.release(); mp = null; } } catch (Throwable ignored) { }
        Intent i = new Intent(this, MainActivity.class);
        startActivity(i);
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        h.removeCallbacksAndMessages(null);
        try { if (mp != null) mp.release(); } catch (Throwable ignored) { }
    }
}
