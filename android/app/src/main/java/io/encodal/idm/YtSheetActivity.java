package io.encodal.idm;

import android.os.Bundle;
import android.view.View;

/** Download sheet shown on top of the YouTube screen, so choosing a quality never leaves YouTube. */
public class YtSheetActivity extends MainActivity {
    @Override
    protected void onCreate(Bundle b) {
        sheetOnly = true;
        back2yt = getIntent() != null && getIntent().getBooleanExtra("float", false);   // opened from the floating icon: closing just returns to the other app
        floatOpen = back2yt;
        super.onCreate(b);
        View c = findViewById(android.R.id.content);
        if (c != null) c.setVisibility(View.INVISIBLE);
        overridePendingTransition(0, 0);
    }

    private boolean back2yt, floatOpen;

    @Override
    protected void sheetHandoff() {
        back2yt = true;   // do not relaunch the YouTube page on top of the player
        super.finish();
        overridePendingTransition(0, 0);
    }

    /** Closing the sheet always lands on the YouTube page, never on the home screen (also after a preview player was opened from it). */
    @Override
    public void finish() {
        if (floatOpen) { super.finishAndRemoveTask(); return; }   // opened from the floating icon: leave nothing behind in recent apps
        if (!back2yt) {
            back2yt = true;
            try {
                startActivity(new android.content.Intent(this, YouTubeActivity.class)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP));
            } catch (Throwable ignored) { }
        }
        super.finish();
        overridePendingTransition(0, 0);
    }
}
