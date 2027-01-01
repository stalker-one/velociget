package io.encodal.idm;

import android.content.ContentResolver;
import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.ByteBuffer;

/** Puts a separate audio file into a video-only download (what ffmpeg does on the PC), using Android's own media tools. */
final class Merger {
    private Merger() { }

    static File audioFile(Context c, Item it) { return new File(c.getCacheDir(), "a" + it.id + ".bin"); }

    /** Fetches the sound track while the picture track downloads, so both finish together (several connections, so it never trails the picture). */
    static void fetchAudio(final Item it, File to) throws Exception {
        long total = -1;
        try {
            HttpURLConnection pc = Segmented.open(it.audioUrl, 0, 0, 8, it.audioHeaders);
            String cr0 = pc.getHeaderField("Content-Range");
            if (pc.getResponseCode() == 206 && cr0 != null && cr0.contains("/")) total = Long.parseLong(cr0.substring(cr0.indexOf('/') + 1).trim());
            pc.disconnect();
        } catch (Exception ignored) { }
        if (total > 1_000_000) {
            final int parts = total > 8_000_000 ? 6 : 3;
            final long seg = (total + parts - 1) / parts;
            final java.io.RandomAccessFile raf = new java.io.RandomAccessFile(to, "rw");
            final Throwable[] fail = new Throwable[1];
            final java.util.concurrent.atomic.AtomicLong got = new java.util.concurrent.atomic.AtomicLong();
            try {
                raf.setLength(total);
                Thread[] ts = new Thread[parts];
                for (int i = 0; i < parts; i++) {
                    final long from = i * seg, end = Math.min(total - 1, (i + 1) * seg - 1);
                    ts[i] = new Thread(() -> {
                        long pos = from;
                        int attempts = 0;
                        byte[] b = new byte[65536];
                        while (!it.stop && pos <= end && fail[0] == null) {
                            try {
                                HttpURLConnection c = Segmented.open(it.audioUrl, pos, end, 8, it.audioHeaders);
                                int code = c.getResponseCode();
                                if (code != 206) throw new Exception("Audio server answered " + code);
                                try (InputStream in = c.getInputStream()) {
                                    int n;
                                    while (!it.stop && (n = in.read(b)) > 0) {
                                        synchronized (raf) { raf.seek(pos); raf.write(b, 0, n); }
                                        pos += n;
                                        it.auxDone = got.addAndGet(n);
                                    }
                                }
                                c.disconnect();
                            } catch (Exception e) {
                                if (++attempts > 5) { fail[0] = e; return; }
                                try { Thread.sleep(800L * attempts); } catch (InterruptedException ie) { return; }
                            }
                        }
                    });
                    ts[i].start();
                }
                for (Thread t : ts) t.join();
            } finally {
                raf.close();
            }
            if (fail[0] != null) throw new Exception(String.valueOf(fail[0].getMessage()));
            if (it.stop) throw new Exception("stopped");
            return;
        }
        final long chunk = 8L * 1024 * 1024;
        long pos = 0;
        total = -1;
        try (FileOutputStream out = new FileOutputStream(to)) {
            while (!it.stop && (total < 0 || pos < total)) {
                HttpURLConnection c = Segmented.open(it.audioUrl, pos, pos + chunk - 1, 8, it.audioHeaders);
                int code = c.getResponseCode();
                if (code != 206 && code != 200) throw new Exception("Audio server answered " + code);
                String cr = c.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    try { total = Long.parseLong(cr.substring(cr.indexOf('/') + 1).trim()); } catch (Exception ignored) { }
                }
                try (InputStream in = c.getInputStream()) {
                    byte[] b = new byte[65536];
                    int n;
                    while (!it.stop && (n = in.read(b)) > 0) { out.write(b, 0, n); pos += n; it.auxDone = pos; }
                }
                c.disconnect();
                if (code == 200 || total < 0) break;
            }
        }
        if (it.stop) throw new Exception("stopped");
    }

    private static void fetch(String url, String headers, File to) throws Exception {
        final long chunk = 8L * 1024 * 1024;
        long pos = 0, total = -1;
        try (FileOutputStream out = new FileOutputStream(to)) {
            while (total < 0 || pos < total) {
                HttpURLConnection c = Segmented.open(url, pos, pos + chunk - 1, 8, headers);
                int code = c.getResponseCode();
                if (code != 206 && code != 200) throw new Exception("Audio server answered " + code);
                String cr = c.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    try { total = Long.parseLong(cr.substring(cr.indexOf('/') + 1).trim()); } catch (Exception ignored) { }
                }
                try (InputStream in = c.getInputStream()) {
                    byte[] b = new byte[65536];
                    int n;
                    while ((n = in.read(b)) > 0) { out.write(b, 0, n); pos += n; }
                }
                c.disconnect();
                if (code == 200 || total < 0) break; // no ranges: the whole file came at once
            }
        }
    }

    private static int track(MediaExtractor e, String prefix) {
        for (int i = 0; i < e.getTrackCount(); i++) {
            String m = e.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (m != null && m.startsWith(prefix)) return i;
        }
        return -1;
    }

    /** The joined file must open with one picture and one sound track, else it is never put in place of the download. */
    private static void verify(File f) throws Exception {
        MediaExtractor x = new MediaExtractor();
        try {
            x.setDataSource(f.getAbsolutePath());
            if (track(x, "video/") < 0 || track(x, "audio/") < 0) throw new Exception("joined file has " + x.getTrackCount() + " track(s)");
        } finally {
            x.release();
        }
    }

    static void merge(Context ctx, Item it) throws Exception {
        File audio = new File(ctx.getCacheDir(), "a" + it.id + ".bin");
        File out = new File(ctx.getCacheDir(), "m" + it.id + ".bin");
        ContentResolver cr = ctx.getContentResolver();
        Uri uri = Uri.parse(it.uri);
        try {
            if (!(it.audioReady && audio.exists() && audio.length() > 0)) fetch(it.audioUrl, it.audioHeaders, audio);

            // 1) join the two fragmented files directly (no re-encoding, no codec limits)
            Throwable fe = null;
            boolean joined = false;
            try (InputStream vi = cr.openInputStream(uri); InputStream ai = new FileInputStream(audio); OutputStream fo = new java.io.FileOutputStream(out)) {
                FragMux.merge(vi, ai, fo);
                fo.flush();
                joined = true;
            } catch (Throwable t) {
                fe = t;
            }
            if (joined) {
                try (InputStream chk = new FileInputStream(out)) {
                    String bad = FragMux.check(chk);
                    if (bad != null) { joined = false; fe = new Exception("joined file: " + bad); }
                } catch (Throwable t) { joined = false; fe = t; }
            }
            it.joined = joined;
            if (!joined) {
                // 2) Android's own muxer, for files that are not fragmented
                try {
            try (ParcelFileDescriptor vp = cr.openFileDescriptor(uri, "r")) {
                MediaExtractor ve = new MediaExtractor();
                MediaExtractor ae = new MediaExtractor();
                MediaMuxer mx = null;
                try {
                    ve.setDataSource(vp.getFileDescriptor());
                    ae.setDataSource(audio.getAbsolutePath());
                    int vt = track(ve, "video/"), at = track(ae, "audio/");
                    if (vt < 0 || at < 0) throw new Exception("no tracks");
                    ve.selectTrack(vt);
                    ae.selectTrack(at);
                    boolean webm = it.name.toLowerCase().endsWith(".webm");
                    mx = new MediaMuxer(out.getAbsolutePath(), webm ? MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM : MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                    int mv = mx.addTrack(ve.getTrackFormat(vt));
                    int ma = mx.addTrack(ae.getTrackFormat(at));
                    mx.start();

                    ByteBuffer buf = ByteBuffer.allocate(2 * 1024 * 1024);
                    MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
                    long vt0 = ve.getSampleTime(), at0 = ae.getSampleTime();
                    int soundSamples = 0;
                    while (vt0 >= 0 || at0 >= 0) {
                        boolean useV = at0 < 0 || (vt0 >= 0 && vt0 <= at0);
                        MediaExtractor ex = useV ? ve : ae;
                        buf.clear();
                        int n = ex.readSampleData(buf, 0);
                        if (n < 0) {
                            if (useV) vt0 = -1; else at0 = -1;
                            continue;
                        }
                        bi.offset = 0;
                        bi.size = n;
                        bi.presentationTimeUs = ex.getSampleTime();
                        bi.flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                        mx.writeSampleData(useV ? mv : ma, buf, bi);
                        if (!useV) soundSamples++;
                        ex.advance();
                        if (useV) vt0 = ex.getSampleTime(); else at0 = ex.getSampleTime();
                    }
                    if (soundSamples == 0) throw new Exception("the sound file gave no samples");
                    mx.stop();
                } finally {
                    try { if (mx != null) mx.release(); } catch (Exception ignored) { }
                    ve.release();
                    ae.release();
                }
            }
                    verify(out);
                } catch (Throwable mt) {
                    String why = "join: " + String.valueOf(fe == null ? "?" : fe.getMessage()) + "; muxer: " + String.valueOf(mt.getMessage());
                    try (InputStream ai = new FileInputStream(audio)) { why += " [sound file " + audio.length() + " bytes:" + FragMux.describe(ai) + "]"; } catch (Throwable ignored) { }
                    throw new Exception(why);
                }
            }

            try (InputStream in = new FileInputStream(out); OutputStream os = cr.openOutputStream(uri, "wt")) {
                if (os == null) throw new Exception("cannot write");
                byte[] b = new byte[1 << 20];
                int n;
                while ((n = in.read(b)) > 0) os.write(b, 0, n);
            }
        } finally {
            audio.delete();
            out.delete();
        }
    }
}
