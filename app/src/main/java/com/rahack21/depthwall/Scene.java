package com.rahack21.depthwall;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** A picture that has been prepared for 3D: colour, painted-out background and depth. */
final class Scene {
    private static final int MAX_SIDE = 2560;
    /** Depth map size. The model works in 14 pixel patches. */
    private static final int DEPTH_PIXELS = 420_000, PATCH = 14;

    Bitmap color, back, depth;
    float split;

    static File dir(Context c, String id) {
        return new File(new File(c.getFilesDir(), "scenes"), id);
    }

    static Scene load(Context c, String id) throws IOException {
        File d = dir(c, id);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        Scene s = new Scene();
        s.color = BitmapFactory.decodeFile(new File(d, "color.jpg").getPath(), o);
        s.back = BitmapFactory.decodeFile(new File(d, "back.png").getPath(), o);
        s.depth = BitmapFactory.decodeFile(new File(d, "depth.png").getPath(), o);
        if (s.color == null || s.back == null || s.depth == null) throw new IOException("Scene is incomplete");
        s.split = Float.parseFloat(new String(Files.readAllBytes(new File(d, "split.txt").toPath()),
                StandardCharsets.UTF_8).trim());
        return s;
    }

    void recycle() {
        color.recycle();
        back.recycle();
        depth.recycle();
    }

    /** Finds the depth of a picture and saves the result. Slow: call off the main thread. */
    static String create(Context c, Uri uri) throws Exception {
        Bitmap color = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getContentResolver(), uri),
                Scene::setUpDecoder);
        int[] size = depthSize(color.getWidth(), color.getHeight());
        int[] rgb = pixels(color, size[0], size[1]);
        float[] raw = DepthModel.run(c, rgb, size[0], size[1]);
        return save(c, color, rgb, raw, size[0], size[1]);
    }

    /** The bundled scene ships with its own depth map, so the first launch is instant. */
    static String createDemo(Context c) throws Exception {
        Bitmap color = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getAssets(), "demo.jpg"),
                Scene::setUpDecoder);
        Bitmap map;
        try (InputStream in = c.getAssets().open("demo_depth.png")) {
            map = BitmapFactory.decodeStream(in);
        }
        int w = map.getWidth(), h = map.getHeight();
        int[] px = pixels(map, w, h);
        float[] raw = new float[px.length];
        for (int i = 0; i < px.length; i++) raw[i] = px[i] & 255;
        return save(c, color, pixels(color, w, h), raw, w, h);
    }

    static int[] depthSize(int w, int h) {
        double k = Math.sqrt((double) DEPTH_PIXELS / ((double) w * h));
        int a = (int) Math.round(w * k / PATCH), b = (int) Math.round(h * k / PATCH);
        return new int[]{Math.max(14, Math.min(96, a)) * PATCH, Math.max(14, Math.min(96, b)) * PATCH};
    }

    private static void setUpDecoder(ImageDecoder d, ImageDecoder.ImageInfo info, ImageDecoder.Source src) {
        int w = info.getSize().getWidth(), h = info.getSize().getHeight();
        float k = Math.min(1f, MAX_SIDE / (float) Math.max(w, h));
        d.setTargetSize(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)));
        d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
        d.setOnPartialImageListener(e -> false);
    }

    private static int[] pixels(Bitmap b, int w, int h) {
        // Halve first, so a large reduction does not skip pixels and add noise.
        Bitmap cur = b;
        while (cur.getWidth() >= w * 2 && cur.getHeight() >= h * 2) {
            cur = swap(b, cur, Bitmap.createScaledBitmap(cur, cur.getWidth() / 2, cur.getHeight() / 2, true));
        }
        if (cur.getWidth() != w || cur.getHeight() != h) {
            cur = swap(b, cur, Bitmap.createScaledBitmap(cur, w, h, true));
        }
        int[] px = new int[w * h];
        cur.getPixels(px, 0, w, 0, 0, w, h);
        if (cur != b) cur.recycle();
        return px;
    }

    private static Bitmap swap(Bitmap keep, Bitmap old, Bitmap next) {
        if (old != keep && old != next) old.recycle();
        return next;
    }

    private static String save(Context c, Bitmap color, int[] rgb, float[] raw, int w, int h) throws IOException {
        DepthProcessor.Layers l = DepthProcessor.process(raw, rgb, w, h);
        String id = Long.toString(System.currentTimeMillis(), 36);
        File d = dir(c, id);
        if (!d.mkdirs()) throw new IOException("Cannot create " + d);
        try {
            write(new File(d, "color.jpg"), color, Bitmap.CompressFormat.JPEG, 95);
            write(new File(d, "back.png"), Bitmap.createBitmap(l.back, w, h, Bitmap.Config.ARGB_8888),
                    Bitmap.CompressFormat.PNG, 100);
            write(new File(d, "depth.png"), Bitmap.createBitmap(l.depth, w, h, Bitmap.Config.ARGB_8888),
                    Bitmap.CompressFormat.PNG, 100);
            Files.write(new File(d, "split.txt").toPath(), Float.toString(l.split).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            delete(d);
            throw e;
        }
        return id;
    }

    private static void write(File f, Bitmap b, Bitmap.CompressFormat format, int quality) throws IOException {
        try (OutputStream out = new FileOutputStream(f)) {
            if (!b.compress(format, quality, out)) throw new IOException("Cannot save " + f.getName());
        }
        b.recycle();
    }

    /** Removes every saved scene except the two named ones (current and previous). */
    static void prune(Context c, String keepA, String keepB) {
        File[] all = new File(c.getFilesDir(), "scenes").listFiles();
        if (all == null) return;
        for (File d : all) {
            if (!d.getName().equals(keepA) && !d.getName().equals(keepB)) delete(d);
        }
    }

    private static void delete(File d) {
        File[] files = d.listFiles();
        if (files != null) for (File f : files) f.delete();
        d.delete();
    }
}
