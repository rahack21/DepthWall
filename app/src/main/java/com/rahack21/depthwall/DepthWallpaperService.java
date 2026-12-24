package com.rahack21.depthwall;

import android.app.KeyguardManager;
import android.app.WallpaperColors;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.PowerManager;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;
import android.view.WindowManager;

import java.io.File;

public class DepthWallpaperService extends WallpaperService {
    @Override
    public Engine onCreateEngine() {
        return new DepthEngine();
    }

    private final class DepthEngine extends Engine implements SharedPreferences.OnSharedPreferenceChangeListener {
        private SceneRenderer renderer;
        private boolean receiving;

        private final BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (Intent.ACTION_USER_PRESENT.equals(i.getAction())) renderer.setVisible(isVisible(), false);
                else if (PowerManager.ACTION_POWER_SAVE_MODE_CHANGED.equals(i.getAction())) renderer.powerModeChanged();
                else renderer.minuteTick();
            }
        };

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            setOffsetNotificationsEnabled(true);
            renderer = new SceneRenderer(DepthWallpaperService.this);
            Prefs.store(DepthWallpaperService.this).registerOnSharedPreferenceChangeListener(this);
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int w, int h) {
            WindowManager wm = getSystemService(WindowManager.class);
            renderer.setSurface(holder.getSurface(), w, h, wm.getDefaultDisplay().getRotation());
        }

        @Override
        public void onSurfaceRedrawNeeded(SurfaceHolder holder) {
            renderer.redrawNow();
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            renderer.clearSurface();
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            listen(visible);
            renderer.setVisible(visible, !isPreview() && getSystemService(KeyguardManager.class).isKeyguardLocked());
        }

        private void listen(boolean on) {
            if (on == receiving) return;
            receiving = on;
            if (on) {
                IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
                f.addAction(Intent.ACTION_TIME_CHANGED);
                f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
                f.addAction(Intent.ACTION_USER_PRESENT);
                f.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
                registerReceiver(receiver, f);
            } else {
                unregisterReceiver(receiver);
            }
        }

        @Override
        public void onOffsetsChanged(float x, float y, float stepX, float stepY, int pxX, int pxY) {
            // Launchers that do not report pages send a step of 0 or an offset that never changes.
            renderer.setPage(stepX > 0f && stepX <= 1f ? x : 0.5f);
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences p, String key) {
            renderer.settingsChanged();
            if (Prefs.SCENE.equals(key)) notifyColorsChanged();
        }

        /** Lets the system theme follow the picture. */
        @Override
        public WallpaperColors onComputeColors() {
            String id = Prefs.read(DepthWallpaperService.this).scene;
            if (id == null) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 8;
            Bitmap b = BitmapFactory.decodeFile(
                    new File(Scene.dir(DepthWallpaperService.this, id), "color.jpg").getPath(), o);
            if (b == null) return null;
            WallpaperColors c = WallpaperColors.fromBitmap(b);
            b.recycle();
            return c;
        }

        @Override
        public void onDestroy() {
            Prefs.store(DepthWallpaperService.this).unregisterOnSharedPreferenceChangeListener(this);
            listen(false);
            renderer.release();
            super.onDestroy();
        }
    }
}
