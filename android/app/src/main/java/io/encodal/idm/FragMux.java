package io.encodal.idm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Joins a video-only and a sound-only fragmented MP4 (the DASH files of Instagram, YouTube and others) into one file without re-encoding.
 * Android's own muxer refuses some codecs (VP9, AV1) in MP4, which used to leave the picture without sound.
 */
final class FragMux {
    private FragMux() { }

    private static final int MAX_BOX = 96 * 1024 * 1024;

    private static long u32(byte[] b, int p) {
        return ((b[p] & 0xFFL) << 24) | ((b[p + 1] & 0xFFL) << 16) | ((b[p + 2] & 0xFFL) << 8) | (b[p + 3] & 0xFFL);
    }

    private static void put32(byte[] b, int p, long v) {
        b[p] = (byte) (v >> 24);
        b[p + 1] = (byte) (v >> 16);
        b[p + 2] = (byte) (v >> 8);
        b[p + 3] = (byte) v;
    }

    private static String type(byte[] b) { return new String(b, 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1); }

    private static int find(byte[] b, int from, int to, String t) {
        for (int p = from; p + 8 <= to; ) {
            long sz = u32(b, p);
            if (sz < 8 || p + sz > to) return -1;
            if (new String(b, p + 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1).equals(t)) return p;
            p += (int) sz;
        }
        return -1;
    }

    private static int end(byte[] b, int box) { return box + (int) u32(b, box); }

    private static final class Src {
        final InputStream in;
        Src(InputStream in) { this.in = in; }

        private boolean full(byte[] b, int off, int len) throws IOException {
            int got = 0;
            while (got < len) {
                int n = in.read(b, off + got, len - got);
                if (n < 0) { if (got == 0) return false; throw new IOException("file ends inside a box"); }
                got += n;
            }
            return true;
        }

        byte[] next() throws IOException {
            byte[] h = new byte[8];
            if (!full(h, 0, 8)) return null;
            long sz = u32(h, 0);
            if (sz < 8 || sz > MAX_BOX) throw new IOException("box of " + sz + " bytes is not supported");
            byte[] b = new byte[(int) sz];
            System.arraycopy(h, 0, b, 0, 8);
            if (sz > 8) full(b, 8, (int) sz - 8);
            return b;
        }
    }

    private static final class Frag {
        byte[] moof, mdat;
        double t;
    }

    private static final class Track {
        byte[] ftyp, moov;
        double scale = 1;
    }

    private static Track open(Src s) throws IOException {
        Track t = new Track();
        byte[] b;
        while ((b = s.next()) != null) {
            String ty = type(b);
            if (ty.equals("ftyp")) t.ftyp = b;
            else if (ty.equals("moov")) { t.moov = b; break; }
        }
        if (t.moov == null) throw new IOException("no moov");
        if (find(t.moov, 8, t.moov.length, "mvex") < 0) throw new IOException("not a fragmented file");
        int trak = find(t.moov, 8, t.moov.length, "trak");
        if (trak < 0) throw new IOException("no track");
        int mdia = find(t.moov, trak + 8, end(t.moov, trak), "mdia");
        int mdhd = mdia < 0 ? -1 : find(t.moov, mdia + 8, end(t.moov, mdia), "mdhd");
        if (mdhd < 0) throw new IOException("no mdhd");
        t.scale = Math.max(1, u32(t.moov, mdhd + (t.moov[mdhd + 8] == 1 ? 28 : 20)));
        return t;
    }

    private static Frag nextFrag(Src s, double scale) throws IOException {
        byte[] b, moof = null;
        while ((b = s.next()) != null) {
            String ty = type(b);
            if (ty.equals("moof")) moof = b;
            else if (ty.equals("mdat") && moof != null) {
                Frag f = new Frag();
                f.moof = moof;
                f.mdat = b;
                int traf = find(moof, 8, moof.length, "traf");
                int tfdt = traf < 0 ? -1 : find(moof, traf + 8, end(moof, traf), "tfdt");
                if (tfdt >= 0) {
                    long hi = moof[tfdt + 8] == 1 ? u32(moof, tfdt + 12) : 0;
                    long lo = moof[tfdt + 8] == 1 ? u32(moof, tfdt + 16) : u32(moof, tfdt + 12);
                    f.t = ((hi << 32) | lo) / scale;
                }
                return f;
            }
        }
        return null;
    }

    private static int trackId(byte[] m, int trak) {
        int tk = find(m, trak + 8, end(m, trak), "tkhd");
        if (tk < 0) throw new IllegalStateException("no tkhd");
        return (int) u32(m, tk + (m[tk + 8] == 1 ? 28 : 20));
    }

    private static void setTrackId(byte[] m, int trak, int id) {
        int tk = find(m, trak + 8, end(m, trak), "tkhd");
        put32(m, tk + (m[tk + 8] == 1 ? 28 : 20), id);
    }

    private static byte[] slice(byte[] b, int from, int to) {
        byte[] r = new byte[to - from];
        System.arraycopy(b, from, r, 0, r.length);
        return r;
    }

    private static byte[] box(String ty, ByteArrayOutputStream body) {
        byte[] c = body.toByteArray();
        byte[] r = new byte[8 + c.length];
        put32(r, 0, r.length);
        for (int i = 0; i < 4; i++) r[4 + i] = (byte) ty.charAt(i);
        System.arraycopy(c, 0, r, 8, c.length);
        return r;
    }

    private static byte[] joinMoov(byte[] vm, byte[] am, int atid) {
        int mvhd = find(vm, 8, vm.length, "mvhd");
        int vtrak = find(vm, 8, vm.length, "trak");
        int mvex = find(vm, 8, vm.length, "mvex");
        int atrak = find(am, 8, am.length, "trak");
        int amvex = find(am, 8, am.length, "mvex");
        int atrex = amvex < 0 ? -1 : find(am, amvex + 8, end(am, amvex), "trex");
        if (mvhd < 0 || vtrak < 0 || mvex < 0 || atrak < 0 || atrex < 0) throw new IllegalStateException("unexpected file layout");
        byte[] mh = slice(vm, mvhd, end(vm, mvhd));
        put32(mh, vm[mvhd + 8] == 1 ? 116 : 104, atid + 1L);
        byte[] at = slice(am, atrak, end(am, atrak));
        setTrackId(at, 0, atid);
        byte[] tx = slice(am, atrex, end(am, atrex));
        put32(tx, 12, atid);
        ByteArrayOutputStream ex = new ByteArrayOutputStream();
        ex.write(vm, mvex + 8, end(vm, mvex) - mvex - 8);
        ex.write(tx, 0, tx.length);
        ByteArrayOutputStream mo = new ByteArrayOutputStream();
        mo.write(mh, 0, mh.length);
        mo.write(vm, vtrak, end(vm, vtrak) - vtrak);
        mo.write(at, 0, at.length);
        byte[] exb = box("mvex", ex);
        mo.write(exb, 0, exb.length);
        return box("moov", mo);
    }

    private static void patch(Frag f, int tid, long seq) {
        byte[] m = f.moof;
        int mfhd = find(m, 8, m.length, "mfhd");
        if (mfhd >= 0) put32(m, mfhd + 12, seq);
        int traf = find(m, 8, m.length, "traf");
        int tfhd = traf < 0 ? -1 : find(m, traf + 8, end(m, traf), "tfhd");
        if (tfhd < 0) throw new IllegalStateException("no tfhd");
        if ((m[tfhd + 11] & 1) != 0) throw new IllegalStateException("absolute data offsets");
        put32(m, tfhd + 12, tid);
    }

    private static boolean hasStsd(byte[] m, int trak) {
        int mdia = find(m, trak + 8, end(m, trak), "mdia");
        int minf = mdia < 0 ? -1 : find(m, mdia + 8, end(m, mdia), "minf");
        int stbl = minf < 0 ? -1 : find(m, minf + 8, end(m, minf), "stbl");
        return stbl >= 0 && find(m, stbl + 8, end(m, stbl), "stsd") >= 0;
    }

    /** Short outline of the boxes in the start of a file, e.g. "ftyp:28 moov:900{mvhd:108 trak:500{tkhd mdia{...}}}": what the file really contains. */
    static String describe(InputStream in) {
        try {
            byte[] b = new byte[512 * 1024];
            int got = 0, r;
            while (got < b.length && (r = in.read(b, got, b.length - got)) > 0) got += r;
            StringBuilder sb = new StringBuilder();
            outline(b, 0, got, 0, sb);
            return sb.toString().trim();
        } catch (Throwable e) {
            return "?";
        }
    }

    private static void outline(byte[] b, int from, int to, int depth, StringBuilder sb) {
        int shown = 0;
        for (int p = from; p + 8 <= to && shown < 14; shown++) {
            long sz = u32(b, p);
            String t = new String(b, p + 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1).replaceAll("[^\\x20-\\x7e]", "?");
            sb.append(' ').append(t).append(':').append(sz);
            boolean kid = t.equals("moov") || t.equals("trak") || t.equals("mdia") || t.equals("minf") || t.equals("stbl") || t.equals("mvex");
            if (kid && depth < 5 && sz >= 8) {
                sb.append('{');
                outline(b, p + 8, (int) Math.min(to, p + sz), depth + 1, sb);
                sb.append(" }");
            }
            if (sz < 8) break;
            p += (int) Math.min(sz, Integer.MAX_VALUE - p);
        }
    }

    /** null when the file is a fragmented MP4 holding at least two tracks that each have a sample description; else why not. */
    static String check(InputStream in) {
        try {
            Track t = open(new Src(in));
            int n = 0;
            for (int p = 8; p + 8 <= t.moov.length; ) {
                long sz = u32(t.moov, p);
                if (sz < 8) break;
                if (new String(t.moov, p + 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1).equals("trak")) {
                    if (!hasStsd(t.moov, p)) return "a track has no sample description";
                    n++;
                }
                p += (int) sz;
            }
            return n >= 2 ? null : "only " + n + " track(s)";
        } catch (Throwable e) {
            return String.valueOf(e.getMessage());
        }
    }

    static void merge(InputStream video, InputStream audio, OutputStream out) throws Exception {
        Src vs = new Src(video), as = new Src(audio);
        Track v = open(vs), a = open(as);
        if (!hasStsd(v.moov, find(v.moov, 8, v.moov.length, "trak"))) throw new IOException("the picture file has no sample description");
        if (!hasStsd(a.moov, find(a.moov, 8, a.moov.length, "trak"))) throw new IOException("the sound file has no sample description");
        int vtid = trackId(v.moov, find(v.moov, 8, v.moov.length, "trak"));
        int atid = vtid + 1;
        byte[] moov = joinMoov(v.moov, a.moov, atid);
        if (v.ftyp != null) out.write(v.ftyp);
        out.write(moov);
        Frag fv = nextFrag(vs, v.scale), fa = nextFrag(as, a.scale);
        if (fv == null || fa == null) throw new IOException("no media fragments");
        long seq = 1;
        while (fv != null || fa != null) {
            boolean useV = fa == null || (fv != null && fv.t <= fa.t);
            Frag f = useV ? fv : fa;
            patch(f, useV ? vtid : atid, seq++);
            out.write(f.moof);
            out.write(f.mdat);
            if (useV) fv = nextFrag(vs, v.scale); else fa = nextFrag(as, a.scale);
        }
        out.flush();
    }
}
