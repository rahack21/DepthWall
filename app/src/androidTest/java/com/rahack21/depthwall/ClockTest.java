package com.rahack21.depthwall;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.graphics.Typeface;
import android.net.Uri;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;

@RunWith(AndroidJUnit4.class)
public class ClockTest {
    private final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();

    @Test
    public void addsAndRemovesAFontFile() throws Exception {
        File f = new File(c.getCacheDir(), "My Font.ttf");
        f.delete();
        try (InputStream in = c.getAssets().open("fonts/Righteous-Regular.ttf")) {
            Files.copy(in, f.toPath());
        }
        String a = ClockFonts.add(c, Uri.fromFile(f)), b = ClockFonts.add(c, Uri.fromFile(f));
        assertEquals("My Font", ClockFonts.name(c, a));
        assertFalse(a.equals(b));
        assertTrue(ClockFonts.all(c).contains(a));
        ClockFonts.remove(c, a);
        ClockFonts.remove(c, b);
        assertFalse(ClockFonts.all(c).contains(a));
    }

    @Test
    public void refusesFilesThatAreNotFonts() throws Exception {
        File text = new File(c.getCacheDir(), "text.ttf"), broken = new File(c.getCacheDir(), "broken.ttf");
        Files.write(text.toPath(), "hello".getBytes());
        Files.write(broken.toPath(), new byte[]{0, 1, 0, 0, 9, 9, 9, 9, 9, 9, 9, 9, 9, 9});
        int before = ClockFonts.all(c).size();
        for (File f : new File[]{text, broken}) {
            try {
                ClockFonts.add(c, Uri.fromFile(f));
                fail(f.getName() + " was accepted");
            } catch (IOException expected) {
                assertEquals(before, ClockFonts.all(c).size());
            }
        }
    }

    @Test
    public void bundledFontsLoad() {
        Typeface fallback = ClockFonts.load(c, "asset:Missing");
        for (String id : ClockFonts.all(c)) {
            if (!id.isEmpty()) assertFalse(id, fallback.equals(ClockFonts.load(c, id)));
        }
    }

    @Test
    public void clockStaysOnScreen() {
        for (float screen : new float[]{0.45f, 0.75f, 2.2f}) {
            for (int size : new int[]{30, 100, 115}) {
                for (int p : new int[]{0, 500, 1000}) {
                    ClockLayout l = new ClockLayout(p, p, size, screen);
                    assertTrue(l.left >= 0f && l.top >= 0f && l.left + l.width <= 1.001f && l.top + l.height <= 1.001f);
                }
            }
        }
    }
}
