package com.rahack21.depthwall;

import android.content.Context;
import android.content.res.AssetFileDescriptor;

import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.channels.FileChannel;
import java.util.Collections;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/** Depth Anything V2 Small, run on the phone. Nothing is uploaded. */
final class DepthModel {
    private static final String FILE = "depth_anything_v2_small_int8.onnx";
    private static final float[] MEAN = {0.485f, 0.456f, 0.406f}, STD = {0.229f, 0.224f, 0.225f};

    private DepthModel() {}

    /** Returns one value per pixel, larger meaning nearer. */
    static float[] run(Context c, int[] rgb, int w, int h) throws Exception {
        int n = w * h;
        FloatBuffer in = ByteBuffer.allocateDirect(n * 12).order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (int k = 0; k < 3; k++) {
            int shift = 16 - 8 * k;
            for (int i = 0; i < n; i++) in.put((((rgb[i] >> shift) & 255) / 255f - MEAN[k]) / STD[k]);
        }
        in.rewind();
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        ByteBuffer model;
        // The model is stored uncompressed in the APK, so it can be mapped instead of copied.
        try (AssetFileDescriptor fd = c.getAssets().openFd(FILE);
             FileInputStream s = new FileInputStream(fd.getFileDescriptor())) {
            model = s.getChannel().map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getLength());
        }
        try (OrtSession.SessionOptions o = new OrtSession.SessionOptions()) {
            o.setIntraOpNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
            o.setCPUArenaAllocator(false);
            o.setMemoryPatternOptimization(false);
            try (OrtSession session = env.createSession(model, o);
                 OnnxTensor x = OnnxTensor.createTensor(env, in, new long[]{1, 3, h, w});
                 OrtSession.Result r = session.run(Collections.singletonMap("image", x))) {
                FloatBuffer out = ((OnnxTensor) r.get(0)).getFloatBuffer();
                if (out.remaining() != n) throw new IllegalStateException("Unexpected depth size");
                float[] d = new float[n];
                out.get(d);
                return d;
            }
        }
    }
}
