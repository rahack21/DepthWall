package com.rahack21.depthwall;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Clock fonts: the phone's own, the ones in the app, and files the user has added. */
final class ClockFonts {
    static final String SYSTEM = "";
    private static final String ASSET = "asset:", FILE = "file:";
    private static final String[] BUILT_IN = {"BebasNeue", "Righteous", "AbrilFatface", "PoiretOne", "Pacifico",
            "Monoton", "PressStart2P"};
    private static final int MAX_BYTES = 30 << 20;

    private ClockFonts() {}

    static List<String> all(Context c) {
        List<String> out = new ArrayList<>();
        out.add(SYSTEM);
        String[] own = dir(c).list();
        if (own != null) {
            Arrays.sort(own, String.CASE_INSENSITIVE_ORDER);
            for (String n : own) if (!n.endsWith(".part")) out.add(FILE + n);
        }
        for (String n : BUILT_IN) out.add(ASSET + n);
        return out;
    }

    static boolean isOwn(String id) {
        return id.startsWith(FILE);
    }

    static String name(Context c, String id) {
        if (id.startsWith(ASSET)) {
            return id.substring(ASSET.length()).replaceAll("(?<=[a-z])(?=[A-Z0-9])", " ");
        }
        if (id.equals(Prefs.SAME_FONT)) return c.getString(R.string.same);
        if (isOwn(id)) return id.substring(FILE.length()).replaceFirst("\\.[^.]*$", "");
        return c.getString(R.string.font_system);
    }

    /** Never fails: a missing or broken font gives the phone's own. */
    static Typeface load(Context c, String id) {
        return load(c, id, "sans-serif-medium");
    }

    static Typeface load(Context c, String id, String fallback) {
        Typeface t = null;
        try {
            if (id.startsWith(ASSET)) {
                t = new Typeface.Builder(c.getAssets(),
                        "fonts/" + id.substring(ASSET.length()) + "-Regular.ttf").build();
            } else if (isOwn(id)) {
                t = new Typeface.Builder(new File(dir(c), id.substring(FILE.length()))).build();
            }
        } catch (RuntimeException e) {
            Log.w("DepthWall", "Cannot load font " + id, e);
        }
        return t != null ? t : Typeface.create(fallback, Typeface.NORMAL);
    }

    /** Copies a font file into the app. Throws if it is not a font Android can use. */
    static String add(Context c, Uri uri) throws IOException {
        File d = dir(c);
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("Cannot create " + d);
        String name = displayName(c, uri).replaceAll("[^\\p{L}\\p{N} ._-]", "").trim();
        if (name.length() > 60) name = name.substring(name.length() - 60);
        if (name.replace(".", "").isEmpty()) name = "Font";
        if (name.startsWith(".")) name = "Font" + name;
        File part = new File(d, "new.part");
        try {
            try (InputStream in = c.getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(part)) {
                if (in == null) throw new IOException("Cannot open file");
                byte[] buf = new byte[16384];
                int total = 0;
                for (int n; (n = in.read(buf)) > 0; ) {
                    if (total == 0 && !looksLikeFont(buf, n)) throw new IOException("Not a font");
                    if ((total += n) > MAX_BYTES) throw new IOException("Font is too large");
                    out.write(buf, 0, n);
                }
            }
            Typeface t;
            try {
                t = new Typeface.Builder(part).build();
            } catch (RuntimeException e) {
                throw new IOException(e);
            }
            if (t == null) throw new IOException("Android cannot read this font");
            // A new name each time, so a font that is in use is never overwritten.
            String base = name.replaceFirst("\\.[^.]*$", ""), end = name.substring(base.length());
            File to = new File(d, name);
            for (int i = 2; to.exists(); i++) to = new File(d, base + " " + i + end);
            if (!part.renameTo(to)) throw new IOException("Cannot save font");
            return FILE + to.getName();
        } finally {
            part.delete();
        }
    }

    static void remove(Context c, String id) {
        if (isOwn(id)) new File(dir(c), id.substring(FILE.length())).delete();
    }

    private static boolean looksLikeFont(byte[] b, int n) {
        if (n < 4) return false;
        int tag = (b[0] & 255) << 24 | (b[1] & 255) << 16 | (b[2] & 255) << 8 | (b[3] & 255);
        return tag == 0x00010000 || tag == 0x4F54544F /* OTTO */ || tag == 0x74727565 /* true */
                || tag == 0x74746366 /* ttcf */;
    }

    private static String displayName(Context c, Uri uri) {
        try (Cursor q = c.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst() && q.getString(0) != null) return q.getString(0);
        } catch (RuntimeException e) {
            Log.w("DepthWall", "No file name", e);
        }
        String last = uri.getLastPathSegment();
        return last == null ? "Font" : last;
    }

    private static File dir(Context c) {
        return new File(c.getFilesDir(), "fonts");
    }
}
