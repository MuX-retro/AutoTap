package com.autotap;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import android.content.Context;
import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Collections;

/** Детектор людей (YOLOv8n, класс 0 "person") через ONNX Runtime. */
class Yolo {
    private static final int N = 640;
    private static OrtEnvironment env;
    private static OrtSession session;
    private static boolean failed = false;

    /** Возвращает {x, y, conf} ближайшего к центру персонажа или null. Координаты в пикселях экрана. */
    static synchronized double[] detect(Context c, Bitmap sw, int fullW, int fullH) {
        if (failed) return null;
        try {
            if (session == null) {
                InputStream in = c.getAssets().open("yolo.onnx");
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                in.close();
                env = OrtEnvironment.getEnvironment();
                OrtSession.SessionOptions so = new OrtSession.SessionOptions();
                so.setIntraOpNumThreads(4);
                session = env.createSession(bo.toByteArray(), so);
            }
        } catch (Throwable e) {
            failed = true;
            AutoTapService.status = "YOLO: не удалось загрузить модель (" + e + ")";
            return null;
        }
        try {
            int x0 = (int) (0.28 * fullW), y0 = (int) (0.16 * fullH);
            int cw = (int) (0.52 * fullW), ch = (int) (0.68 * fullH);
            Bitmap crop = Bitmap.createBitmap(sw, x0, y0, cw, ch);
            float sc = (float) N / cw;
            int rw = N, rh = Math.min(N, Math.round(ch * sc));
            Bitmap rs = Bitmap.createScaledBitmap(crop, rw, rh, true);
            int[] px = new int[rw * rh];
            rs.getPixels(px, 0, rw, 0, 0, rw, rh);
            float[] data = new float[3 * N * N];
            Arrays.fill(data, 114f / 255f);
            for (int y = 0; y < rh; y++) {
                for (int x = 0; x < rw; x++) {
                    int p = px[y * rw + x];
                    data[y * N + x] = ((p >> 16) & 255) / 255f;
                    data[N * N + y * N + x] = ((p >> 8) & 255) / 255f;
                    data[2 * N * N + y * N + x] = (p & 255) / 255f;
                }
            }
            OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), new long[]{1, 3, N, N});
            OrtSession.Result r = session.run(Collections.singletonMap("images", t));
            float[][][] out = (float[][][]) r.get(0).getValue();
            float[][] o = out[0];
            int n = o[0].length;
            double bestD = 1e18;
            double[] best = null;
            for (int i = 0; i < n; i++) {
                float conf = o[4][i];
                if (conf < 0.35f) continue;
                float cx = o[0][i], cy = o[1][i], w = o[2][i], h = o[3][i];
                if (cy - h / 2f > rh) continue;
                double sx = x0 + cx / sc;
                double sy = y0 + (cy - h / 2f + 0.3f * h) / sc;   // верх рамки + 30% высоты (грудь/голова)
                double dx = sx - fullW / 2.0, dy = sy - fullH / 2.0;
                double d = dx * dx + dy * dy;
                if (d < bestD) { bestD = d; best = new double[]{sx, sy, conf}; }
            }
            r.close();
            t.close();
            crop.recycle();
            rs.recycle();
            return best;
        } catch (Throwable e) {
            AutoTapService.status = "YOLO ошибка: " + e;
            return null;
        }
    }
}
