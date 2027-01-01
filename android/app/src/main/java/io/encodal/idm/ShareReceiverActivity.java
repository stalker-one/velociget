package io.encodal.idm;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Receives a link shared from another app. It has no screen: with the floating icon on, the link goes to the icon and this
 * activity closes at once, so no app window opens or stays in recent apps. With the icon off the link is passed to the app as before.
 */
public class ShareReceiverActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        String text = in == null ? null : in.getStringExtra(Intent.EXTRA_TEXT);
        String url = null;
        if (text != null) {
            Matcher m = Pattern.compile("https?://\\S+").matcher(text);
            if (m.find()) url = m.group();
        }
        boolean handed = false;
        try { handed = url != null && FloatShare.take(this, url); } catch (Throwable ignored) { }
        if (!handed && in != null) {
            try {
                Class<?> to = getResources().getBoolean(R.bool.is_youtube) ? YouTubeActivity.class : MainActivity.class;
                startActivity(new Intent(in).setComponent(new android.content.ComponentName(this, to)).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored) { }
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
