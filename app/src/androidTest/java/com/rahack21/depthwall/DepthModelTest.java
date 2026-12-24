package com.rahack21.depthwall;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;

@RunWith(AndroidJUnit4.class)
public class DepthModelTest {
    /** Runs the whole photo path and compares the result with the scene's known depth. */
    @Test
    public void findsDepthInDemoPicture() throws Exception {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File f = new File(c.getCacheDir(), "in.jpg");
        f.delete();
        try (InputStream in = c.getAssets().open("demo.jpg")) {
            Files.copy(in, f.toPath());
        }
        long t = System.currentTimeMillis();
        Scene s = Scene.load(c, Scene.create(c, Uri.fromFile(f)));
        Log.i("DepthWall", "Photo converted in " + (System.currentTimeMillis() - t) + " ms");
        assertEquals(1080, s.color.getWidth());
        Bitmap want;
        try (InputStream in = c.getAssets().open("demo_depth.png")) {
            want = BitmapFactory.decodeStream(in);
        }
        want = Bitmap.createScaledBitmap(want, 60, 130, true);
        Bitmap got = Bitmap.createScaledBitmap(s.depth, 60, 130, true);
        double a = 0, b = 0, aa = 0, bb = 0, ab = 0;
        int n = 60 * 130;
        for (int i = 0; i < n; i++) {
            double p = want.getPixel(i % 60, i / 60) & 255, q = (got.getPixel(i % 60, i / 60) >> 16) & 255;
            a += p; b += q; aa += p * p; bb += q * q; ab += p * q;
        }
        double r = (n * ab - a * b) / Math.sqrt((n * aa - a * a) * (n * bb - b * b));
        Log.i("DepthWall", "Depth match " + r);
        assertTrue("Depth match " + r, r > 0.7);
    }
}
