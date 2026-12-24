package com.rahack21.depthwall;

/**
 * Turns sensor readings into a small rotation away from the way the phone is normally
 * being held. The resting pose drifts slowly towards the current one, so the picture
 * comes back to centre whether you sit, stand or lie down. No Android classes.
 */
final class TiltTracker {
    private static final float RECENTRE_SECONDS = 5f;
    private final float[] base = new float[4];
    private final float[] smooth = new float[3];
    private boolean ready;
    private long last;
    /** Rotation about the device x and y axes, in radians. */
    float rx, ry;

    void reset() {
        ready = false;
        rx = ry = 0f;
    }

    private float blend(long nanos, float tau) {
        float dt = Math.max(0f, Math.min(0.2f, (nanos - last) * 1e-9f));
        return 1f - (float) Math.exp(-dt / tau);
    }

    /** Unit quaternion, device to world. */
    void onRotation(float x, float y, float z, float w, long nanos) {
        if (!ready) {
            set(x, y, z, w, nanos);
            return;
        }
        float dot = base[0] * x + base[1] * y + base[2] * z + base[3] * w;
        if (dot < 0f) {
            x = -x; y = -y; z = -z; w = -w;
        }
        float a = blend(nanos, RECENTRE_SECONDS);
        last = nanos;
        base[0] += (x - base[0]) * a;
        base[1] += (y - base[1]) * a;
        base[2] += (z - base[2]) * a;
        base[3] += (w - base[3]) * a;
        float len = (float) Math.sqrt(base[0] * base[0] + base[1] * base[1] + base[2] * base[2] + base[3] * base[3]);
        for (int i = 0; i < 4; i++) base[i] /= Math.max(len, 1e-6f);
        // conjugate(base) * q
        rx = 2f * (base[3] * x - base[0] * w - base[1] * z + base[2] * y);
        ry = 2f * (base[3] * y - base[1] * w - base[2] * x + base[0] * z);
    }

    /** Accelerometer only: cheaper, and works on phones with no gyroscope. */
    void onGravity(float x, float y, float z, long nanos) {
        float len = (float) Math.sqrt(x * x + y * y + z * z);
        if (len < 1f) return;
        x /= len; y /= len; z /= len;
        if (!ready) {
            smooth[0] = x; smooth[1] = y; smooth[2] = z;
            set(x, y, z, 0f, nanos);
            return;
        }
        float s = blend(nanos, 0.12f), a = blend(nanos, RECENTRE_SECONDS);
        last = nanos;
        smooth[0] += (x - smooth[0]) * s;
        smooth[1] += (y - smooth[1]) * s;
        smooth[2] += (z - smooth[2]) * s;
        for (int i = 0; i < 3; i++) base[i] += (smooth[i] - base[i]) * a;
        float dx = smooth[0] - base[0], dy = smooth[1] - base[1], dz = smooth[2] - base[2];
        rx = dy * base[2] - dz * base[1];
        ry = dz * base[0] - dx * base[2];
    }

    private void set(float a, float b, float c, float d, long nanos) {
        base[0] = a; base[1] = b; base[2] = c; base[3] = d;
        last = nanos;
        rx = ry = 0f;
        ready = true;
    }
}
