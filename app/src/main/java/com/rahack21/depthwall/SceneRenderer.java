package com.rahack21.depthwall;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.os.Process;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.Choreographer;
import android.view.Surface;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Draws a scene on a surface from its own thread. Used by the live wallpaper and the preview.
 *
 * Battery: a frame is drawn only while something is moving. Once the springs settle the
 * frame loop stops completely, and while the surface is hidden the sensor is off too.
 */
final class SceneRenderer implements Choreographer.FrameCallback, SensorEventListener {
    private static final String TAG = "DepthWall";
    private static final float FOCUS = 0.35f;
    /** Device rotation, in radians, that gives most of the effect at normal response. */
    private static final float FULL_TILT = 0.32f;

    private final Context context;
    private final HandlerThread thread = new HandlerThread("depth-render", Process.THREAD_PRIORITY_DISPLAY);
    private final Handler handler;
    private final SensorManager sensors;
    private final PowerManager power;

    // Everything below is touched only on the render thread.
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext gl = EGL14.EGL_NO_CONTEXT;
    private EGLSurface target = EGL14.EGL_NO_SURFACE;
    private EGLConfig config;
    private Surface surface;
    private int program, uCenter, uSpan, uOff, uDolly, uSteps, uEdge, uClockRect, uClockZ;
    private final int[] textures = new int[4];
    private FloatBuffer quad;

    private int width, height, imageW = 1, imageH = 1, rotation;
    private float split = 0.5f, page = 0.5f, dragX, dragY;
    private Prefs prefs;
    private String loaded, clockText;
    private boolean visible, listening, looping, locked, released;
    private long lastFrame, swayStart;
    private int frames;
    private final Spring x = new Spring(), y = new Spring(), dolly = new Spring(), pan = new Spring();
    private final TiltTracker tilt = new TiltTracker();
    private float tiltX, tiltY;
    private final float[] quaternion = new float[4];

    SceneRenderer(Context c) {
        context = c.getApplicationContext();
        sensors = context.getSystemService(SensorManager.class);
        power = context.getSystemService(PowerManager.class);
        prefs = Prefs.read(context);
        pan.snap(prefs.pan / 1000f);
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    // ---- Calls from other threads ----

    void setSurface(Surface s, int w, int h, int displayRotation) {
        handler.post(() -> {
            rotation = displayRotation;
            if (surface != s) {
                dropSurface();
                surface = s;
            }
            width = w;
            height = h;
            hintFrameRate();
            clockText = null;
            debug("Surface " + w + "x" + h);
            draw();
            debug("First draw done");
            wake();
        });
    }

    /** Returns only once the surface is no longer in use. */
    void clearSurface() {
        runAndWait(() -> {
            dropSurface();
            surface = null;
        });
    }

    /** Draws a frame before returning, for when the system needs one straight away. */
    void redrawNow() {
        runAndWait(this::draw);
    }

    void setVisible(boolean v, boolean keyguard) {
        handler.post(() -> {
            boolean appeared = v && !visible;
            boolean unlocked = v && locked && !keyguard;
            visible = v;
            locked = keyguard;
            debug("Visible " + v + ", locked " + keyguard);
            updateSensor();
            if (!v) {
                stop();
                return;
            }
            if (appeared) {
                tilt.reset();
                tiltX = tiltY = 0f;
            }
            if (appeared || unlocked) {
                dolly.value = -0.10f;
                dolly.target = 0f;
            }
            retarget();
            wake();
        });
    }

    void settingsChanged() {
        handler.post(() -> {
            Prefs old = prefs;
            prefs = Prefs.read(context);
            pan.target = prefs.pan / 1000f;
            if (old.fps != prefs.fps || old.saver != prefs.saver || old.sway != prefs.sway) {
                hintFrameRate();
                stopListening();
                updateSensor();
            }
            if (old.sway && !prefs.sway) tiltX = tiltY = 0f;
            retarget();
            wake(); // when hidden, the change is drawn the next time it is shown
        });
    }

    /** Moves the clock while a finger is down. The caller saves the result afterwards. */
    void setClock(int x, int y, int size) {
        handler.post(() -> {
            prefs.clockX = x;
            prefs.clockY = y;
            prefs.clockSize = size;
            wake();
        });
    }

    void setPage(float p) {
        handler.post(() -> {
            page = p;
            retarget();
            wake();
        });
    }

    /** Finger movement in the preview, for trying the effect without tilting. */
    void setDrag(float dx, float dy) {
        handler.post(() -> {
            dragX = dx;
            dragY = dy;
            retarget();
            wake();
        });
    }

    void minuteTick() {
        handler.post(() -> {
            if (visible && prefs.clock) draw();
        });
    }

    void powerModeChanged() {
        handler.post(() -> {
            stopListening();
            updateSensor();
            hintFrameRate();
            retarget();
            wake();
        });
    }

    void release() {
        runAndWait(() -> {
            released = true;
            visible = false;
            stop();
            stopListening();
            dropContext();
        });
        thread.quitSafely();
    }

    /** Off unless switched on with: adb shell setprop log.tag.DepthWall DEBUG */
    private void debug(String s) {
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, Integer.toHexString(hashCode()) + " " + s);
    }

    private void runAndWait(Runnable r) {
        CountDownLatch done = new CountDownLatch(1);
        if (!handler.post(() -> {
            try {
                r.run();
            } finally {
                done.countDown();
            }
        })) return;
        try {
            done.await(4, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---- Motion ----

    private boolean saving() {
        return prefs.saver || power.isPowerSaveMode();
    }

    private void updateSensor() {
        if (!visible || prefs.sway) {
            stopListening();
            return;
        }
        if (listening) return;
        Sensor s = saving() ? null : sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        int delay = SensorManager.SENSOR_DELAY_GAME;
        if (s == null) {
            s = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (saving()) delay = SensorManager.SENSOR_DELAY_UI;
        }
        tilt.reset();
        if (s != null) listening = sensors.registerListener(this, s, delay, handler);
    }

    private void stopListening() {
        if (listening) sensors.unregisterListener(this);
        listening = false;
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        if (!listening) return;
        if (e.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            tilt.onGravity(e.values[0], e.values[1], e.values[2], e.timestamp);
        } else {
            SensorManager.getQuaternionFromVector(quaternion, e.values);
            tilt.onRotation(quaternion[1], quaternion[2], quaternion[3], quaternion[0], e.timestamp);
        }
        float k = (0.4f + prefs.response / 100f * 1.2f) / FULL_TILT;
        float rx = tilt.rx, ry = tilt.ry, sx, sy;
        switch (rotation) {
            case Surface.ROTATION_90: sx = -ry; sy = rx; break;
            case Surface.ROTATION_180: sx = -rx; sy = -ry; break;
            case Surface.ROTATION_270: sx = ry; sy = -rx; break;
            default: sx = rx; sy = ry;
        }
        // tanh: gentle near the limit instead of a hard stop.
        float nx = -(float) Math.tanh(sy * k), ny = -(float) Math.tanh(sx * k);
        // Ignore hand tremor and sensor noise, so a phone at rest draws nothing.
        if (Math.abs(nx - tiltX) + Math.abs(ny - tiltY) < 0.012f) return;
        tiltX = nx;
        tiltY = ny;
        retarget();
        wake();
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void retarget() {
        float swipe = prefs.swipe ? (page - 0.5f) * 1.2f : 0f;
        x.target = clamp(tiltX + swipe + dragX);
        y.target = clamp(tiltY + dragY);
    }

    private static float clamp(float v) {
        return Math.max(-1f, Math.min(1f, v));
    }

    private float strength() {
        return DepthProcessor.MAX_SHIFT * (0.1f + 0.9f * prefs.depth / 100f);
    }

    private int fps() {
        return saving() || prefs.sway ? 30 : prefs.fps;
    }

    private void hintFrameRate() {
        if (Build.VERSION.SDK_INT >= 30 && surface != null && surface.isValid()) {
            try {
                surface.setFrameRate(fps(), Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
            } catch (RuntimeException e) {
                Log.w(TAG, "Frame rate hint refused", e);
            }
        }
    }

    private void wake() {
        if (looping || !visible || surface == null || released) return;
        looping = true;
        lastFrame = 0;
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void stop() {
        if (looping) Choreographer.getInstance().removeFrameCallback(this);
        looping = false;
    }

    @Override
    public void doFrame(long now) {
        if (!looping) return;
        long gap = now - lastFrame;
        if (lastFrame != 0 && gap < 1_000_000_000L / fps() - 2_000_000L) {
            Choreographer.getInstance().postFrameCallback(this);
            return;
        }
        float dt = lastFrame == 0 ? 1f / 60f : Math.min(gap * 1e-9f, 0.05f);
        lastFrame = now;
        if (prefs.sway) {
            if (swayStart == 0) swayStart = now;
            double t = (now - swayStart) * 1e-9;
            tiltX = 0.75f * (float) Math.sin(t * 0.7);
            tiltY = 0.45f * (float) Math.sin(t * 0.47);
            retarget();
        }
        float omega = 20f - prefs.smooth / 100f * 15f;
        x.step(dt, omega);
        y.step(dt, omega);
        pan.step(dt, 14f);
        dolly.step(dt, 4.5f);

        // Stop once what is left to move is under a sixth of a pixel.
        float eps = 0.15f / Math.max(1f, strength() * width);
        boolean still = !prefs.sway && x.settled(eps) && y.settled(eps)
                && pan.settled(0.0002f) && dolly.settled(0.0003f);
        if (still) {
            x.snap(x.target);
            y.snap(y.target);
            pan.snap(pan.target);
            dolly.snap(0f);
        }
        draw();
        frames++;
        if (still) {
            debug("Idle after " + frames + " frames");
            frames = 0;
            looping = false;
        }
        else if (looping) Choreographer.getInstance().postFrameCallback(this);
    }

    // ---- Drawing ----

    private void draw() {
        if (surface == null || !surface.isValid() || width == 0 || height == 0 || released) return;
        try {
            if (!prepare()) return;
            if (prefs.scene != null && !prefs.scene.equals(loaded)) loadScene();
            GLES20.glViewport(0, 0, width, height);
            if (loaded == null) {
                GLES20.glClearColor(0.04f, 0.04f, 0.07f, 1f);
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            } else {
                drawScene();
            }
            if (!EGL14.eglSwapBuffers(display, target)) {
                int e = EGL14.eglGetError();
                Log.w(TAG, "Swap failed: " + e);
                if (e == EGL14.EGL_CONTEXT_LOST) dropContext();
                else dropSurface();
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "Cannot draw", e);
            dropContext();
        }
    }

    private void drawScene() {
        float s = strength(), screen = width / (float) height, image = imageW / (float) imageH;
        float d = dolly.value;
        // Zoom in just enough that shifting never shows the edge of the picture.
        float zoom = (1f + FOCUS * Math.abs(d)) / (1f - 2f * s * (1f - FOCUS));
        float fx = Math.min(1f, screen / image), fy = Math.min(1f, image / screen);
        GLES20.glUniform2f(uCenter, fx / 2f + (1f - fx) * pan.value, 0.5f);
        GLES20.glUniform2f(uSpan, fx / zoom, fy / zoom);
        GLES20.glUniform2f(uOff, x.value * s, y.value * s * screen);
        GLES20.glUniform1f(uDolly, d);
        float px = ((float) Math.hypot(x.value, y.value) * s + Math.abs(d) * 0.5f) * width;
        // About one step per 4 pixels of parallax: small movements cost less.
        GLES20.glUniform1f(uSteps, Math.max(4f, Math.min(20f, (float) Math.ceil(px / 4f))));
        GLES20.glUniform1f(uEdge, Math.min(1f, px / 4f));

        boolean clock = prefs.clock && !locked;
        if (clock) {
            updateClock();
            ClockLayout at = new ClockLayout(prefs.clockX, prefs.clockY, prefs.clockSize, screen);
            GLES20.glUniform4f(uClockRect, at.left, at.top, 1f / at.width, 1f / at.height);
        }
        GLES20.glUniform2f(uClockZ, prefs.behind ? split : 1.04f, clock ? 0.95f : 0f);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    private void updateClock() {
        Date now = new Date();
        java.text.DateFormat f = DateFormat.is24HourFormat(context)
                ? new java.text.SimpleDateFormat("HH:mm", Locale.getDefault())
                : new java.text.SimpleDateFormat("h:mm", Locale.getDefault());
        String time = f.format(now);
        String date = new java.text.SimpleDateFormat(
                DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), Locale.getDefault()).format(now);
        String dateFont = prefs.dateFont.equals(Prefs.SAME_FONT) ? prefs.font : prefs.dateFont;
        int dateColor = prefs.dateColor == Prefs.SAME_COLOR ? prefs.color : prefs.dateColor;
        String text = time + "\n" + date + "\n" + prefs.font + "\n" + dateFont + "\n" + prefs.color + "\n" + dateColor;
        if (text.equals(clockText)) return;
        clockText = text;
        Bitmap b = Bitmap.createBitmap(1536, 768, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(1.5f, 1.5f); // laid out on a 1024 x 512 grid
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setColor(dateColor);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(ClockFonts.load(context, dateFont, "sans-serif"));
        p.setTextSize(50f);
        float wide = p.measureText(date);
        if (wide > 960f) p.setTextSize(50f * 960f / wide);
        c.drawText(date, 512f, 62f, p);

        // Fonts differ a lot in width and height, so fit the digits to the same box. Measuring
        // eights instead of the real time stops the size from jumping every minute.
        p.setColor(prefs.color);
        p.setTypeface(ClockFonts.load(context, prefs.font));
        p.setTextSize(300f);
        String widest = time.replaceAll("\\p{Nd}", "8");
        Rect r = new Rect();
        p.getTextBounds(widest, 0, widest.length(), r);
        float w = Math.max(r.width(), p.measureText(widest));
        p.setTextSize(300f * Math.min(980f / Math.max(1f, w), 330f / Math.max(1, r.height())));
        p.getTextBounds(widest, 0, widest.length(), r);
        c.drawText(time, 512f, 98f - r.top, p);
        upload(3, b);
    }

    private void loadScene() {
        try {
            Scene s = Scene.load(context, prefs.scene);
            split = s.split;
            imageW = s.color.getWidth();
            imageH = s.color.getHeight();
            upload(0, s.color);
            upload(1, s.back);
            upload(2, s.depth);
            loaded = prefs.scene;
            dolly.value = -0.10f;
            dolly.target = 0f;
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Cannot load scene", e);
        }
    }

    private void upload(int unit, Bitmap b) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[unit]);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
        b.recycle();
    }

    // ---- OpenGL set-up ----

    private boolean prepare() {
        if (gl == EGL14.EGL_NO_CONTEXT) createContext();
        if (target == EGL14.EGL_NO_SURFACE) {
            target = EGL14.eglCreateWindowSurface(display, config, surface, new int[]{EGL14.EGL_NONE}, 0);
            if (target == null || target == EGL14.EGL_NO_SURFACE) {
                target = EGL14.EGL_NO_SURFACE;
                Log.w(TAG, "No window surface: " + EGL14.eglGetError());
                return false;
            }
            if (!EGL14.eglMakeCurrent(display, target, target, gl)) {
                Log.w(TAG, "Cannot use surface: " + EGL14.eglGetError());
                dropContext();
                return false;
            }
        }
        if (program == 0) createProgram();
        return true;
    }

    private void createContext() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        if (!EGL14.eglInitialize(display, v, 0, v, 1)) throw new IllegalStateException("No EGL");
        int[] want = {EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE,
                EGL14.EGL_WINDOW_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE};
        EGLConfig[] found = new EGLConfig[1];
        if (!EGL14.eglChooseConfig(display, want, 0, found, 0, 1, v, 0) || v[0] < 1) {
            throw new IllegalStateException("No EGL config");
        }
        config = found[0];
        gl = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        if (gl == null || gl == EGL14.EGL_NO_CONTEXT) {
            gl = EGL14.EGL_NO_CONTEXT;
            throw new IllegalStateException("No GL context");
        }
    }

    private void createProgram() {
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, "scene.vert"));
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, "scene.frag"));
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("Link: " + GLES20.glGetProgramInfoLog(p));
        program = p;
        GLES20.glUseProgram(p);
        quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).rewind();
        int pos = GLES20.glGetAttribLocation(p, "aPos");
        GLES20.glEnableVertexAttribArray(pos);
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, quad);
        uCenter = GLES20.glGetUniformLocation(p, "uCenter");
        uSpan = GLES20.glGetUniformLocation(p, "uSpan");
        uOff = GLES20.glGetUniformLocation(p, "uOff");
        uDolly = GLES20.glGetUniformLocation(p, "uDolly");
        uSteps = GLES20.glGetUniformLocation(p, "uSteps");
        uEdge = GLES20.glGetUniformLocation(p, "uEdge");
        uClockRect = GLES20.glGetUniformLocation(p, "uClockRect");
        uClockZ = GLES20.glGetUniformLocation(p, "uClockZ");
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uFocus"), FOCUS);
        GLES20.glGenTextures(4, textures, 0);
        String[] names = {"uColor", "uBack", "uDepth", "uClock"};
        for (int i = 0; i < 4; i++) {
            GLES20.glUniform1i(GLES20.glGetUniformLocation(p, names[i]), i);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + i);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[i]);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        }
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDisable(GLES20.GL_DITHER);
        loaded = null;
        clockText = null;
    }

    private int shader(int type, String asset) {
        String src;
        try (InputStream in = context.getAssets().open(asset)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            src = b.toString("UTF-8");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(asset + ": " + GLES20.glGetShaderInfoLog(s));
        return s;
    }

    private void dropSurface() {
        if (target != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(display, target);
        }
        target = EGL14.EGL_NO_SURFACE;
    }

    private void dropContext() {
        dropSurface();
        if (gl != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, gl);
        gl = EGL14.EGL_NO_CONTEXT;
        program = 0;
        loaded = null;
        clockText = null;
    }
}
