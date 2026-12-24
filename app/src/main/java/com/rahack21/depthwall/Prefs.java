package com.rahack21.depthwall;

import android.content.Context;
import android.content.SharedPreferences;

/** Everything the user can change, shared by the app and the live wallpaper. */
final class Prefs {
    static final String SCENE = "scene", DEPTH = "depth", RESPONSE = "response", SMOOTH = "smooth",
            PAN = "pan", FPS = "fps", CLOCK = "clock", SWIPE = "swipe", SWAY = "sway", SAVER = "saver",
            BEHIND = "clock_behind", CLOCK_X = "clock_x", CLOCK_Y = "clock_y", CLOCK_SIZE = "clock_size", FONT = "clock_font";

    int depth, response, smooth, pan, fps, clockX, clockY, clockSize;
    boolean clock, behind, swipe, sway, saver;
    String scene, font;

    static SharedPreferences store(Context c) {
        return c.getSharedPreferences("depthwall", Context.MODE_PRIVATE);
    }

    static Prefs read(Context c) {
        SharedPreferences p = store(c);
        Prefs o = new Prefs();
        o.depth = p.getInt(DEPTH, 50);
        o.response = p.getInt(RESPONSE, 50);
        o.smooth = p.getInt(SMOOTH, 50);
        o.pan = p.getInt(PAN, 500);
        o.fps = p.getInt(FPS, 60);
        o.clock = p.getBoolean(CLOCK, false);
        o.behind = p.getBoolean(BEHIND, true);
        o.clockX = p.getInt(CLOCK_X, 500);
        o.clockY = p.getInt(CLOCK_Y, 160);
        o.clockSize = ClockLayout.size(p.getInt(CLOCK_SIZE, 100));
        o.font = p.getString(FONT, ClockFonts.SYSTEM);
        o.swipe = p.getBoolean(SWIPE, true);
        o.sway = p.getBoolean(SWAY, false);
        o.saver = p.getBoolean(SAVER, false);
        o.scene = p.getString(SCENE, null);
        return o;
    }
}
