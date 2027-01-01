package io.encodal.idm;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.InputStream;
import java.util.Locale;

/** Opens a finished download the way a player would; a file that cannot be played must never be shown as complete. */
final class Verify {
    private Verify() { }

    private static boolean mediaName(String n) {
        n = n.toLowerCase(Locale.ROOT);
        return n.matches(".*\\.(mp4|m4v|mov|mkv|webm|3gp|m4a|mp3|aac|ogg|opus|wav|flac)$");
    }

    private static boolean audioName(String n) {
        return n.toLowerCase(Locale.ROOT).matches(".*\\.(m4a|mp3|aac|ogg|opus|wav|flac)$");
    }

    /** null when the file is fine, else the reason (with the first boxes of the file, so a bad file can be understood). */
    static String check(Context ctx, Item it, boolean expectSound) {
        if (!mediaName(it.name)) return null;
        Uri uri = Uri.parse(it.uri);
        if (it.joined) {
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                String bad = FragMux.check(in);
                return bad == null ? null : bad + head(ctx, uri);
            } catch (Throwable e) {
                return String.valueOf(e.getMessage());
            }
        }
        MediaExtractor x = new MediaExtractor();
        try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
            x.setDataSource(pfd.getFileDescriptor());
            int v = 0, a = 0;
            long dur = 0;
            for (int i = 0; i < x.getTrackCount(); i++) {
                MediaFormat f = x.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m == null) continue;
                if (m.startsWith("video/")) v++;
                if (m.startsWith("audio/")) a++;
                if (f.containsKey(MediaFormat.KEY_DURATION)) dur = Math.max(dur, f.getLong(MediaFormat.KEY_DURATION));
            }
            boolean audioOnly = audioName(it.name);
            if (!audioOnly && v == 0) return "no picture track" + head(ctx, uri);
            if (audioOnly && a == 0) return "no sound track" + head(ctx, uri);
            if (expectSound && !audioOnly && a == 0) return "no sound track" + head(ctx, uri);
            if (dur <= 0) return "no length" + head(ctx, uri);
            return null;
        } catch (Throwable e) {
            return String.valueOf(e.getMessage()) + head(ctx, uri);
        } finally {
            x.release();
        }
    }

    private static String head(Context ctx, Uri uri) {
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (true) return " [" + FragMux.describe(in) + "]";
            StringBuilder sb = new StringBuilder(" [");
            long pos = 0;
            for (int k = 0; k < 8; k++) {
                byte[] h = new byte[8];
                int got = 0;
                while (got < 8) { int r = in.read(h, got, 8 - got); if (r < 0) break; got += r; }
                if (got < 8) break;
                long sz = ((h[0] & 255L) << 24) | ((h[1] & 255L) << 16) | ((h[2] & 255L) << 8) | (h[3] & 255L);
                String t = new String(h, 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1).replaceAll("[^\\x20-\\x7e]", "?");
                sb.append(k > 0 ? " " : "").append(t).append(":").append(sz);
                if (sz < 8) break;
                long skip = sz - 8;
                while (skip > 0) { long s = in.skip(skip); if (s <= 0) break; skip -= s; }
                if (skip > 0) break;
                pos += sz;
            }
            return sb.append("]").toString();
        } catch (Throwable e) {
            return "";
        }
    }
}
