package io.encodal.idm;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Runs a JavaScript text in a hidden WebView and returns what the script wrote with console.log.
 *  yt-dlp uses it (through python/jsc_android.py) to solve YouTube's "n" speed-limit check, which a phone has no other JavaScript runtime for. */
public final class JsRun {
    private JsRun() { }

    static volatile Context app;

    static void init(Context c) { if (app == null) app = c.getApplicationContext(); }

    public static String run(final String script) throws Exception {
        if (app == null) throw new Exception("No JavaScript engine available");
        final String wrapped = "(function(){var __o=[];var console={log:function(x){__o.push(String(x));}};"
                + "try{" + script + "\n}catch(e){__o.push(JSON.stringify({type:'error',error:String((e&&e.stack)||e)}));}"
                + "return __o.join('\\n');})()";
        final CountDownLatch done = new CountDownLatch(1);
        final String[] out = {null};
        final String[] err = {null};
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                final WebView w = new WebView(app);
                w.getSettings().setJavaScriptEnabled(true);
                w.setWebViewClient(new WebViewClient() {
                    @Override public void onPageFinished(WebView v, String url) {
                        v.evaluateJavascript(wrapped, r -> {
                            try { out[0] = new org.json.JSONArray("[" + r + "]").getString(0); } catch (Throwable t) { err[0] = String.valueOf(t); }
                            try { v.destroy(); } catch (Throwable ignored) { }
                            done.countDown();
                        });
                    }
                });
                w.loadDataWithBaseURL("https://www.youtube.com/", "<html><body></body></html>", "text/html", "utf-8", null);
            } catch (Throwable t) {
                err[0] = String.valueOf(t);
                done.countDown();
            }
        });
        if (!done.await(100, TimeUnit.SECONDS)) throw new Exception("The JavaScript engine took too long");
        if (err[0] != null) throw new Exception(err[0]);
        return out[0] == null ? "" : out[0];
    }
}
