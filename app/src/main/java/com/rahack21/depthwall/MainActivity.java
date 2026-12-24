package com.rahack21.depthwall;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.WallpaperInfo;
import android.app.WallpaperManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Full-screen live preview with the controls in a panel at the bottom. */
public class MainActivity extends Activity implements SurfaceHolder.Callback2 {
    private static final int PICK = 1, PICK_FONT = 2;
    private static final int PANEL = 0xF0121019, TEXT = 0xFFF4EFEA, MUTED = 0xFFB0A8B4, LINE = 0xFF383342,
            ACCENT = 0xFFFFAF6E, ON_ACCENT = 0xFF2A1405;
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    private SceneRenderer renderer;
    private SharedPreferences store;
    private Prefs prefs;
    private LinearLayout panel, busy, clockGroup, fontRow;
    private TextView apply, busyText;
    private boolean working;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = Prefs.store(this);
        prefs = Prefs.read(this);
        renderer = new SceneRenderer(this);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0A0A12);
        SurfaceView preview = new SurfaceView(this);
        preview.getHolder().addCallback(this);
        preview.setContentDescription(getString(R.string.preview));
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        setUpTouch(preview);
        buildPanel(root);
        buildBusy(root);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int left, right, bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = i.left; right = i.right; bottom = i.bottom;
            } else {
                left = in.getSystemWindowInsetLeft();
                right = in.getSystemWindowInsetRight();
                bottom = in.getSystemWindowInsetBottom();
            }
            panel.setPadding(dp(20) + left, dp(16), dp(20) + right, dp(14) + bottom);
            return in;
        });
        setContentView(root);

        if (prefs.scene == null) prepare(null);
        if (state == null) handleShare(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShare(intent);
    }

    private void handleShare(Intent i) {
        if (i == null || !Intent.ACTION_SEND.equals(i.getAction())) return;
        Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (u != null) prepare(u);
    }

    @Override
    protected void onStart() {
        super.onStart();
        renderer.setVisible(true, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        apply.setText(isActive() ? R.string.applied : R.string.apply);
    }

    @Override
    protected void onStop() {
        renderer.setVisible(false, false);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        renderer.release();
        super.onDestroy();
    }

    // ---- Preview ----

    @Override
    public void surfaceCreated(SurfaceHolder h) {}

    @Override
    public void surfaceChanged(SurfaceHolder h, int format, int w, int height) {
        renderer.setSurface(h.getSurface(), w, height, getWindowManager().getDefaultDisplay().getRotation());
    }

    @Override
    public void surfaceRedrawNeeded(SurfaceHolder h) {
        renderer.redrawNow();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder h) {
        renderer.clearSurface();
    }

    private void setUpTouch(View v) {
        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        float[] start = new float[2];
        // moved: not a tap. onClock: this gesture changes the clock, not the 3D view.
        boolean[] moved = new boolean[1], onClock = new boolean[1];
        Prefs[] at = new Prefs[1]; // settings when the finger went down
        int[] now = new int[3]; // clock x, y, size
        float[] pinch = new float[1];
        ScaleGestureDetector scale = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScaleBegin(ScaleGestureDetector d) {
                        if (at[0] == null || !at[0].clock) return false;
                        moved[0] = onClock[0] = true;
                        pinch[0] = now[2];
                        renderer.setDrag(0f, 0f);
                        return true;
                    }

                    @Override
                    public boolean onScale(ScaleGestureDetector d) {
                        pinch[0] *= d.getScaleFactor();
                        now[2] = ClockLayout.size(pinch[0]);
                        renderer.setClock(now[0], now[1], now[2]);
                        return true;
                    }
                });
        v.setOnClickListener(x -> togglePanel());
        v.setOnTouchListener((view, e) -> {
            float w = view.getWidth(), h = view.getHeight();
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                Prefs p = at[0] = Prefs.read(this);
                now[0] = p.clockX;
                now[1] = p.clockY;
                now[2] = p.clockSize;
                start[0] = e.getX();
                start[1] = e.getY();
                moved[0] = false;
                onClock[0] = p.clock && new ClockLayout(p.clockX, p.clockY, p.clockSize, w / h)
                        .contains(e.getX() / w, e.getY() / h);
            }
            scale.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_POINTER_DOWN:
                    moved[0] = true; // a two finger gesture is never a tap
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (e.getPointerCount() > 1) return true;
                    float dx = e.getX() - start[0], dy = e.getY() - start[1];
                    if (!moved[0] && Math.hypot(dx, dy) > slop) moved[0] = true;
                    if (!moved[0] || at[0] == null) return true;
                    if (!onClock[0]) {
                        renderer.setDrag(-2.4f * dx / w, -2.4f * dy / w);
                    } else if (now[2] == at[0].clockSize) { // the finger left after a pinch does not drag
                        ClockLayout box = new ClockLayout(at[0].clockX, at[0].clockY, now[2], w / h);
                        now[0] = box.movedX(at[0].clockX, dx / w);
                        now[1] = box.movedY(at[0].clockY, dy / h);
                        renderer.setClock(now[0], now[1], now[2]);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    renderer.setDrag(0f, 0f);
                    if (moved[0] && onClock[0]) {
                        changed(store.edit().putInt(Prefs.CLOCK_X, now[0]).putInt(Prefs.CLOCK_Y, now[1])
                                .putInt(Prefs.CLOCK_SIZE, now[2]));
                        showValue(Prefs.CLOCK_X, now[0]);
                        showValue(Prefs.CLOCK_Y, now[1]);
                        showValue(Prefs.CLOCK_SIZE, now[2]);
                    }
                    if (!moved[0] && e.getActionMasked() == MotionEvent.ACTION_UP) view.performClick();
                    return true;
                default:
                    return true;
            }
        });
    }

    private void togglePanel() {
        boolean hide = panel.getTranslationY() == 0f;
        panel.animate().translationY(hide ? panel.getHeight() : 0f).setDuration(260).start();
    }

    // ---- Panel ----

    private void buildPanel(FrameLayout root) {
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(PANEL);
        float r = dp(24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(bg);

        TextView hint = text(getString(R.string.hint), 13, MUTED);
        panel.addView(hint, wide(0));

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        slider(list, R.string.depth, Prefs.DEPTH, 100, prefs.depth);
        slider(list, R.string.response, Prefs.RESPONSE, 100, prefs.response);
        slider(list, R.string.smooth, Prefs.SMOOTH, 100, prefs.smooth);
        slider(list, R.string.position, Prefs.PAN, 1000, prefs.pan);
        toggle(list, R.string.clock, R.string.clock_note, Prefs.CLOCK, prefs.clock);
        buildClock(list);
        toggle(list, R.string.swipe, R.string.swipe_note, Prefs.SWIPE, prefs.swipe);
        toggle(list, R.string.saver, R.string.saver_note, Prefs.SAVER, prefs.saver);
        toggle(list, R.string.sway, R.string.sway_note, Prefs.SWAY, prefs.sway);
        frameRates(list);
        int max = Math.round(getResources().getDisplayMetrics().heightPixels * 0.30f);
        ScrollView scroll = new ScrollView(this) {
            @Override
            protected void onMeasure(int w, int h) {
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
            }
        };
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(20));
        scroll.addView(list);
        panel.addView(scroll, wide(6));

        LinearLayout row = new LinearLayout(this);
        TextView pick = button(getString(R.string.pick), false);
        pick.setOnClickListener(v -> pick());
        apply = button(getString(R.string.apply), true);
        apply.setOnClickListener(v -> apply());
        row.addView(pick, new LinearLayout.LayoutParams(0, -1, 1f));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1.35f);
        p.setMarginStart(dp(10));
        row.addView(apply, p);
        panel.addView(row, wide(12));
        root.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
    }

    private void buildClock(LinearLayout list) {
        clockGroup = new LinearLayout(this);
        clockGroup.setOrientation(LinearLayout.VERTICAL);
        clockGroup.addView(text(getString(R.string.clock_hint), 13, MUTED), wide(2));
        clockGroup.addView(text(getString(R.string.font), 15, TEXT), wide(12));
        HorizontalScrollView fonts = new HorizontalScrollView(this);
        fonts.setHorizontalScrollBarEnabled(false);
        fontRow = new LinearLayout(this);
        fontRow.setBaselineAligned(false);
        fonts.addView(fontRow);
        clockGroup.addView(fonts, wide(8));
        fillFonts();
        slider(clockGroup, R.string.clock_size, Prefs.CLOCK_SIZE, ClockLayout.MAX_SIZE, prefs.clockSize);
        ((SeekBar) clockGroup.findViewWithTag(Prefs.CLOCK_SIZE)).setMin(ClockLayout.MIN_SIZE);
        slider(clockGroup, R.string.clock_x, Prefs.CLOCK_X, 1000, prefs.clockX);
        slider(clockGroup, R.string.clock_y, Prefs.CLOCK_Y, 1000, prefs.clockY);
        toggle(clockGroup, R.string.behind, R.string.behind_note, Prefs.BEHIND, prefs.behind);
        clockGroup.setVisibility(prefs.clock ? View.VISIBLE : View.GONE);
        list.addView(clockGroup, wide(0));
    }

    /** One sample per font, each drawn in that font, with "add" first. */
    private void fillFonts() {
        String current = Prefs.read(this).font;
        fontRow.removeAllViews();
        TextView add = button(getString(R.string.font_add), false);
        add.setOnClickListener(v -> pickFont());
        fontChip(add);
        for (String id : ClockFonts.all(this)) {
            String name = ClockFonts.name(this, id);
            TextView b = button("12:45\n" + name, id.equals(current));
            android.text.SpannableString s = new android.text.SpannableString("12:45\n" + name);
            s.setSpan(new android.text.style.AbsoluteSizeSpan(22, true), 0, 5, 0);
            s.setSpan(new android.text.style.TypefaceSpan("sans-serif"), 5, s.length(), 0);
            s.setSpan(new android.text.style.AbsoluteSizeSpan(12, true), 5, s.length(), 0);
            b.setTypeface(ClockFonts.load(this, id));
            b.setText(s);
            b.setMaxLines(2);
            b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            b.setMaxWidth(dp(150));
            b.setContentDescription(name);
            b.setSelected(id.equals(current));
            b.setOnClickListener(v -> {
                changed(store.edit().putString(Prefs.FONT, id));
                for (int i = 1; i < fontRow.getChildCount(); i++) {
                    View o = fontRow.getChildAt(i);
                    o.setSelected(o == v);
                    style((TextView) o, o == v);
                }
            });
            if (ClockFonts.isOwn(id)) {
                b.setOnLongClickListener(v -> {
                    askRemove(id, name);
                    return true;
                });
            }
            fontChip(b);
        }
    }

    private void fontChip(TextView t) {
        t.setPadding(dp(16), dp(8), dp(16), dp(8));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(68));
        p.setMarginEnd(dp(8));
        fontRow.addView(t, p);
    }

    private void askRemove(String id, String name) {
        new AlertDialog.Builder(this)
                .setMessage(getString(R.string.font_remove, name))
                .setPositiveButton(R.string.remove, (d, w) -> {
                    if (id.equals(Prefs.read(this).font)) changed(store.edit().putString(Prefs.FONT, ClockFonts.SYSTEM));
                    ClockFonts.remove(this, id);
                    fillFonts();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void pickFont() {
        // Many file apps do not know font types, so allow every file and check it afterwards.
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try {
            startActivityForResult(i, PICK_FONT);
        } catch (ActivityNotFoundException e) {
            say(R.string.no_files);
        }
    }

    private void addFont(Uri uri) {
        android.content.Context app = getApplicationContext();
        WORK.execute(() -> {
            String id = null;
            try {
                id = ClockFonts.add(app, uri);
                Prefs.store(app).edit().putString(Prefs.FONT, id).commit();
            } catch (java.io.IOException | RuntimeException e) {
                Log.w("DepthWall", "Cannot add font", e);
            }
            boolean ok = id != null;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (ok) {
                    renderer.settingsChanged();
                    fillFonts();
                } else {
                    say(R.string.font_bad);
                }
            });
        });
    }

    private void buildBusy(FrameLayout root) {
        busy = new LinearLayout(this);
        busy.setGravity(Gravity.CENTER_VERTICAL);
        busy.setPadding(dp(18), dp(14), dp(22), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(PANEL);
        bg.setCornerRadius(dp(28));
        busy.setBackground(bg);
        ProgressBar spin = new ProgressBar(this);
        spin.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        busy.addView(spin, new LinearLayout.LayoutParams(dp(26), dp(26)));
        busyText = text(getString(R.string.finding), 15, TEXT);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMarginStart(dp(14));
        busy.addView(busyText, p);
        busy.setVisibility(View.GONE);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        at.topMargin = dp(140);
        root.addView(busy, at);
    }

    private void slider(LinearLayout list, int label, String key, int max, int value) {
        TextView t = text(getString(label), 15, TEXT);
        list.addView(t, wide(10));
        SeekBar s = new SeekBar(this);
        s.setTag(key);
        s.setMax(max);
        s.setProgress(value);
        s.setContentDescription(getString(label));
        s.setProgressTintList(ColorStateList.valueOf(ACCENT));
        s.setThumbTintList(ColorStateList.valueOf(ACCENT));
        s.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF8A8296));
        s.setPadding(dp(10), dp(8), dp(10), dp(8));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar b, int v, boolean user) {
                if (user) changed(store.edit().putInt(key, v));
            }

            @Override
            public void onStartTrackingTouch(SeekBar b) {}

            @Override
            public void onStopTrackingTouch(SeekBar b) {}
        });
        list.addView(s, wide(0));
    }

    private void toggle(LinearLayout list, int label, int note, String key, boolean on) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(text(getString(label), 15, TEXT));
        words.addView(text(getString(note), 13, MUTED));
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        Switch s = new Switch(this);
        s.setChecked(on);
        s.setContentDescription(getString(label));
        int[][] states = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(states, new int[]{ACCENT, 0xFFD0C9D6}));
        s.setTrackTintList(new ColorStateList(states, new int[]{ACCENT, 0xFF8A8296}));
        s.setOnCheckedChangeListener((b, v) -> {
            changed(store.edit().putBoolean(key, v));
            if (key.equals(Prefs.CLOCK)) clockGroup.setVisibility(v ? View.VISIBLE : View.GONE);
        });
        row.setOnClickListener(v -> s.toggle());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMarginStart(dp(12));
        row.addView(s, p);
        list.addView(row, wide(6));
    }

    private void frameRates(LinearLayout list) {
        list.addView(text(getString(R.string.fps), 15, TEXT), wide(12));
        LinearLayout row = new LinearLayout(this);
        int[] rates = {30, 60, 120};
        TextView[] all = new TextView[rates.length];
        for (int i = 0; i < rates.length; i++) {
            int rate = rates[i];
            TextView b = button(getString(R.string.fps_value, rate), rate == prefs.fps);
            all[i] = b;
            b.setSelected(rate == prefs.fps);
            b.setOnClickListener(v -> {
                for (TextView o : all) {
                    o.setSelected(o == v);
                    style(o, o == v);
                }
                changed(store.edit().putInt(Prefs.FPS, rate));
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) p.setMarginStart(dp(8));
            row.addView(b, p);
        }
        list.addView(row, wide(8));
    }

    private void changed(SharedPreferences.Editor e) {
        e.apply();
        renderer.settingsChanged();
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private TextView button(String s, boolean strong) {
        TextView t = text(s, 15, TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(50));
        t.setPadding(dp(8), dp(6), dp(8), dp(6));
        t.setFocusable(true);
        style(t, strong);
        return t;
    }

    private void style(TextView t, boolean strong) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(16));
        d.setColor(strong ? ACCENT : LINE);
        t.setTextColor(strong ? ON_ACCENT : TEXT);
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), d, null));
    }

    private LinearLayout.LayoutParams wide(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, -2);
        p.topMargin = dp(top);
        return p;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ---- Actions ----

    private void pick() {
        if (working) return;
        Intent i = Build.VERSION.SDK_INT >= 33 ? new Intent(MediaStore.ACTION_PICK_IMAGES)
                : new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            startActivityForResult(i, PICK);
        } catch (ActivityNotFoundException e) {
            say(R.string.no_picker);
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK && result == RESULT_OK && data != null && data.getData() != null) {
            prepare(data.getData());
        }
        if (request == PICK_FONT && result == RESULT_OK && data != null && data.getData() != null) {
            addFont(data.getData());
        }
    }

    /** Builds a scene from a picture, or the bundled one when uri is null. */
    private void prepare(Uri uri) {
        if (working && uri != null) {
            say(R.string.wait);
            return;
        }
        working = true;
        busyText.setText(uri == null ? R.string.starting : R.string.finding);
        busy.setVisibility(View.VISIBLE);
        android.content.Context app = getApplicationContext();
        WORK.execute(() -> {
            String id = null;
            try {
                id = uri == null ? Scene.createDemo(app) : Scene.create(app, uri);
                String before = Prefs.read(app).scene;
                Prefs.store(app).edit().putString(Prefs.SCENE, id).putInt(Prefs.PAN, 500).commit();
                Scene.prune(app, id, before);
            } catch (Exception | OutOfMemoryError | LinkageError e) {
                Log.e("DepthWall", "Cannot prepare picture", e);
            }
            boolean ok = id != null;
            runOnUiThread(() -> {
                working = false;
                if (isDestroyed()) return;
                busy.setVisibility(View.GONE);
                if (ok) {
                    renderer.settingsChanged();
                    if (uri != null) showPosition();
                } else {
                    say(R.string.failed);
                }
            });
        });
    }

    /** Shows the reset picture position after a new photo. */
    private void showPosition() {
        prefs = Prefs.read(this);
        showValue(Prefs.PAN, prefs.pan);
    }

    private void showValue(String key, int value) {
        SeekBar s = panel.findViewWithTag(key);
        if (s != null) s.setProgress(value);
    }

    private boolean isActive() {
        WallpaperInfo i = getSystemService(WallpaperManager.class).getWallpaperInfo();
        return i != null && getPackageName().equals(i.getPackageName());
    }

    private void apply() {
        if (isActive()) {
            say(R.string.already);
            return;
        }
        try {
            startActivity(new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    new ComponentName(this, DepthWallpaperService.class)));
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER));
            } catch (ActivityNotFoundException e2) {
                say(R.string.unsupported);
            }
        }
    }

    private void say(int text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }
}
