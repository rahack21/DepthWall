package com.rahack21.depthwall;

/**
 * Turns a raw depth map into the layers the shader needs. Plain Java with no Android
 * classes, so it can also run and be tested on a desktop JVM.
 */
final class DepthProcessor {
    static final class Layers {
        int width, height;
        /** Packed 0xFFrrggbb: r = depth, g = depth behind objects, b = object edge. */
        int[] depth;
        /** The picture with near objects painted out near their edges. */
        int[] back;
        /** Depth that best separates subject from background. */
        float split;
    }

    /** Largest parallax the renderer uses, as a fraction of the visible width. */
    static final float MAX_SHIFT = 0.06f;
    private static final float STEP = 0.10f;

    private DepthProcessor() {}

    static Layers process(float[] raw, int[] rgb, int w, int h) {
        int n = w * h;
        float[] d = normalise(raw);
        // Grow objects a little so their soft, anti-aliased rim moves with them.
        d = window(window(d, w, h, 1, true), w, h, 1, true);

        int reach = Math.max(4, Math.round(MAX_SHIFT * Math.min(w, h) * 1.15f));
        // An edge with depth step s can uncover at most s * reach pixels, so near steps look
        // far and small steps look only close by. This keeps each layer's fill from its own
        // neighbour instead of from the farthest thing around.
        float[] hole = new float[n];
        float[] low = d;
        final int scales = 7;
        for (int s = 1; s <= scales; s++) {
            low = window(d, w, h, Math.max(1, reach * s / scales), false);
            float need = Math.max(STEP, (s - 1f) / scales);
            for (int i = 0; i < n; i++) if (d[i] - low[i] > need) hole[i] = 1f;
        }
        hole = window(hole, w, h, 3, true);

        // r, g, b, depth, weight
        float[][] c = new float[5][n];
        for (int i = 0; i < n; i++) {
            if (hole[i] > 0f) continue;
            c[0][i] = (rgb[i] >> 16) & 255;
            c[1][i] = (rgb[i] >> 8) & 255;
            c[2][i] = rgb[i] & 255;
            c[3][i] = d[i];
            // The inside of the object itself is a poor guess for what lies behind it.
            c[4][i] = d[i] - low[i] > STEP ? 0.03f : 1f;
        }
        fill(c, hole, w, h);

        float[] hi = window(d, w, h, 1, true);
        float[] lo = window(d, w, h, 1, false);
        Layers out = new Layers();
        out.width = w;
        out.height = h;
        out.depth = new int[n];
        out.back = new int[n];
        for (int i = 0; i < n; i++) {
            float t = clamp01((hi[i] - lo[i] - 0.05f) / 0.08f);
            float edge = t * t * (3f - 2f * t);
            float zb = Math.min(c[3][i], d[i]);
            out.depth[i] = 0xFF000000 | b(d[i] * 255f) << 16 | b(zb * 255f) << 8 | b(edge * 255f);
            out.back[i] = 0xFF000000 | b(c[0][i]) << 16 | b(c[1][i]) << 8 | b(c[2][i]);
        }
        out.split = otsu(d);
        return out;
    }

    private static int b(float v) {
        return Math.max(0, Math.min(255, Math.round(v)));
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    /** Scales to 0..1, ignoring the most extreme half percent at each end. */
    private static float[] normalise(float[] raw) {
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (float v : raw) {
            if (v < min) min = v;
            if (v > max) max = v;
        }
        float[] out = new float[raw.length];
        if (!(max - min > 1e-6f)) return out; // completely flat picture
        int[] hist = new int[2048];
        float k = 2047f / (max - min);
        for (float v : raw) hist[(int) ((v - min) * k)]++;
        int cut = raw.length / 200, a = 0, z = 2047;
        for (int s = 0; a < 2047 && (s += hist[a]) <= cut; ) a++;
        for (int s = 0; z > a + 1 && (s += hist[z]) <= cut; ) z--;
        float lo = min + a / k, hi = min + (z + 1) / k;
        for (int i = 0; i < raw.length; i++) out[i] = clamp01((raw[i] - lo) / (hi - lo));
        return out;
    }

    /** Separable min or max over a square window. */
    private static float[] window(float[] in, int w, int h, int r, boolean max) {
        float[] tmp = new float[in.length], out = new float[in.length];
        for (int y = 0; y < h; y++) line(in, tmp, y * w, 1, w, r, max);
        for (int x = 0; x < w; x++) line(tmp, out, x, w, h, r, max);
        return out;
    }

    /** Sliding window with a monotonic queue: cost does not depend on r. */
    private static void line(float[] in, float[] out, int off, int step, int n, int r, boolean max) {
        int[] q = new int[n];
        int head = 0, tail = 0;
        for (int i = 0; i < n + r; i++) {
            if (i < n) {
                float v = in[off + i * step];
                while (tail > head) {
                    float u = in[off + q[tail - 1] * step];
                    if (max ? u <= v : u >= v) tail--;
                    else break;
                }
                q[tail++] = i;
            }
            int o = i - r;
            if (o < 0) continue;
            while (q[head] < o - r) head++;
            out[off + o * step] = in[off + q[head] * step];
        }
    }

    /**
     * Fills holes (or, with no mask, low-weight pixels) from their surroundings, using an
     * image pyramid.
     */
    private static void fill(float[][] c, float[] hole, int w, int h) {
        if (w <= 2 && h <= 2) return;
        int hw = (w + 1) / 2, hh = (h + 1) / 2;
        float[][] s = new float[5][hw * hh];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x, j = (y / 2) * hw + x / 2;
                float a = c[4][i];
                if (a <= 0f) continue;
                for (int k = 0; k < 4; k++) s[k][j] += c[k][i] * a;
                s[4][j] += a;
            }
        }
        for (int j = 0; j < hw * hh; j++) {
            float a = s[4][j];
            if (a <= 0f) continue;
            for (int k = 0; k < 4; k++) s[k][j] /= a;
            s[4][j] = Math.min(1f, a);
        }
        fill(s, null, hw, hh);
        for (int y = 0; y < h; y++) {
            float fy = Math.max(0f, Math.min(hh - 1f, (y - 0.5f) / 2f));
            int y0 = (int) fy, y1 = Math.min(hh - 1, y0 + 1);
            fy -= y0;
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float a = hole == null ? c[4][i] : 1f - hole[i];
                if (a >= 1f) continue;
                float fx = Math.max(0f, Math.min(hw - 1f, (x - 0.5f) / 2f));
                int x0 = (int) fx, x1 = Math.min(hw - 1, x0 + 1);
                fx -= x0;
                for (int k = 0; k < 4; k++) {
                    float top = s[k][y0 * hw + x0] * (1 - fx) + s[k][y0 * hw + x1] * fx;
                    float bot = s[k][y1 * hw + x0] * (1 - fx) + s[k][y1 * hw + x1] * fx;
                    c[k][i] = c[k][i] * a + (top * (1 - fy) + bot * fy) * (1 - a);
                }
                c[4][i] = 1f;
            }
        }
    }

    private static float otsu(float[] d) {
        int[] hist = new int[256];
        for (float v : d) hist[b(v * 255f)]++;
        double all = 0;
        for (int i = 0; i < 256; i++) all += (double) i * hist[i];
        double sum = 0, best = -1;
        long count = 0;
        int at = 128;
        for (int i = 0; i < 255; i++) {
            count += hist[i];
            sum += (double) i * hist[i];
            long rest = d.length - count;
            if (count == 0 || rest == 0) continue;
            double diff = sum / count - (all - sum) / rest;
            double v = diff * diff * count * rest;
            if (v > best) {
                best = v;
                at = i;
            }
        }
        return Math.max(0.2f, Math.min(0.85f, (at + 0.5f) / 255f));
    }
}
