package com.autotap;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Path;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

public class AutoTapService extends AccessibilityService {
    static volatile AutoTapService instance;
    static volatile boolean running = false;
    static volatile String status = "";
    static volatile int taps = 0;
    static volatile int shots = 0;

    // настройки (меняются из MainActivity)
    static volatile boolean tapEnabled = true;   // авто-клик кнопки 👆
    static volatile boolean aimEnabled = true;   // наводиться на цели
    static volatile boolean fireEnabled = true;  // стрелять (выкл = только наводка)
    static volatile boolean invX = false, invY = false; // ручной разворот наводки
    static volatile boolean snap = false;        // резкая наводка: полный шаг, быстрые свайпы
    static volatile boolean fpsMode = false;     // режим «Стрельба 2»: без кнопки ОГОНЬ, кнопка огня слева
    static volatile double sens = 0.75;          // порог совпадения для целей-картинок
    static volatile double tapThr = 0.75;        // порог кнопки 👆
    static volatile int tol = 18;                // допуск наводки, px
    static volatile double damp = 0.8;           // шаг наводки (0.3 - 1.0)

    // калибровка наводки: на сколько px сдвигается картинка при свайпе в 1 px
    static volatile boolean kxOk = false, kyOk = false;
    static volatile double kx = 0, ky = 0;

    private static final int S = 4;
    private static final double FIRE_THR = 0.60;
    private static final double[] SCALES = {0.75, 0.9, 1.0, 1.1, 1.3};
    private static final int CELL = 24, BONE_MIN = 150, ORANGE_MIN = 6;
    private static final int CAL_SWIPE = 60;

    private final Executor exec = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private Tpl tapTpl, fireTpl;
    private volatile TargetRt[] rts = new TargetRt[0];

    private int lastW = 0, lastH = 0;
    private volatile int calState = 0;
    private float[] calRef;
    private boolean lastSwipe = false;
    private double lastSx, lastSy, prevDx, prevDy;
    private int wrongX = 0, wrongY = 0;

    static class Tpl {
        float[] t; int w, h, s; double n; int fw, fh;
    }

    static class TargetRt {
        String id, name; boolean builtin; Tpl[] tpls;
    }

    static class Frame {
        int W, H; float[] g; double[] I, I2;
        Frame(float[] g, int W, int H) {
            this.g = g; this.W = W; this.H = H;
            int w1 = W + 1;
            I = new double[w1 * (H + 1)];
            I2 = new double[w1 * (H + 1)];
            for (int y = 0; y < H; y++) {
                double rs = 0, rs2 = 0;
                for (int x = 0; x < W; x++) {
                    double v = g[y * W + x];
                    rs += v; rs2 += v * v;
                    I[(y + 1) * w1 + x + 1] = I[y * w1 + x + 1] + rs;
                    I2[(y + 1) * w1 + x + 1] = I2[y * w1 + x + 1] + rs2;
                }
            }
        }
    }

    @Override
    protected void onServiceConnected() {
        instance = this;
        try {
            tapTpl = makeTpl(loadAsset("button.png"), 1.0, S);
            fireTpl = makeTpl(loadAsset("fire.png"), 1.0, S);
            SharedPreferences cal = getSharedPreferences("cal", MODE_PRIVATE);
            if (cal.contains("kx") && cal.contains("ky")) {
                kx = cal.getFloat("kx", 0); ky = cal.getFloat("ky", 0);
                kxOk = Math.abs(kx) > 0.05; kyOk = Math.abs(ky) > 0.05;
            }
            reloadTargets();
            status = "Готов";
        } catch (Throwable e) {
            status = "Ошибка запуска: " + e;
        }
    }

    void reloadTargets() {
        ArrayList<TargetRt> out = new ArrayList<>();
        try {
            List<Targets.T> list = Targets.load(this);
            for (Targets.T t : list) {
                if (!t.enabled) continue;
                TargetRt r = new TargetRt();
                r.name = t.name;
                r.id = t.id;
                if (t.builtin) {
                    r.builtin = true;
                    out.add(r);
                    continue;
                }
                Bitmap b = BitmapFactory.decodeFile(Targets.file(this, t.id).getPath());
                if (b == null) continue;
                int s = (b.getWidth() * b.getHeight() > 16 * 1000) ? 2 * S : S;
                r.tpls = new Tpl[SCALES.length];
                for (int i = 0; i < SCALES.length; i++) r.tpls[i] = makeTpl(b, SCALES[i], s);
                out.add(r);
            }
        } catch (Throwable e) {
            status = "Ошибка целей: " + e;
        }
        rts = out.toArray(new TargetRt[0]);
    }

    private Bitmap loadAsset(String name) throws Exception {
        InputStream in = getAssets().open(name);
        Bitmap b = BitmapFactory.decodeStream(in);
        in.close();
        return b;
    }

    private static Bitmap down(Bitmap b, int tw, int th) {
        while (b.getWidth() / 2 >= tw && b.getHeight() / 2 >= th) {
            b = Bitmap.createScaledBitmap(b, b.getWidth() / 2, b.getHeight() / 2, true);
        }
        return Bitmap.createScaledBitmap(b, tw, th, true);
    }

    private static Tpl makeTpl(Bitmap full, double sc, int s) {
        Tpl p = new Tpl();
        p.fw = full.getWidth(); p.fh = full.getHeight(); p.s = s;
        p.w = Math.max(4, (int) Math.round(p.fw * sc / s));
        p.h = Math.max(4, (int) Math.round(p.fh * sc / s));
        float[] g = gray(down(full, p.w, p.h));
        double mean = 0;
        for (float v : g) mean += v;
        mean /= g.length;
        p.t = new float[g.length];
        double sq = 0;
        for (int i = 0; i < g.length; i++) {
            p.t[i] = (float) (g[i] - mean);
            sq += p.t[i] * p.t[i];
        }
        p.n = Math.sqrt(sq);
        return p;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }

    @Override
    public boolean onUnbind(Intent intent) {
        running = false;
        instance = null;
        return super.onUnbind(intent);
    }

    void start() {
        if (running) return;
        lastSwipe = false; wrongX = 0; wrongY = 0;
        reloadTargets();
        running = true;
        main.post(loop);
    }

    void stop() {
        running = false;
        calState = 0;
    }

    void startCalibration() {
        calState = 1;
        status = "Калибровка...";
        if (!running) {
            running = true;
            main.post(loop);
        }
    }

    /** Снимок экрана через delayMs и открытие окна выбора цели. */
    void captureTarget(long delayMs) {
        main.postDelayed(new Runnable() {
            @Override public void run() {
                takeScreenshot(Display.DEFAULT_DISPLAY, exec, new TakeScreenshotCallback() {
                    @Override public void onSuccess(ScreenshotResult r) {
                        try {
                            Bitmap b = toBitmap(r);
                            FileOutputStream o = new FileOutputStream(new File(getCacheDir(), "pending.png"));
                            b.compress(Bitmap.CompressFormat.PNG, 100, o);
                            o.close();
                            b.recycle();
                            status = "Снимок сохранён. Открой AutoTap и нажми «Обрезать снимок».";
                            Intent i = new Intent(AutoTapService.this, CropActivity.class);
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            startActivity(i);
                        } catch (Throwable e) {
                            status = "Ошибка снимка: " + e;
                        }
                    }
                    @Override public void onFailure(int code) {
                        status = "Ошибка снимка: " + code;
                    }
                });
            }
        }, delayMs);
    }

    private static Bitmap toBitmap(ScreenshotResult r) {
        HardwareBuffer hb = r.getHardwareBuffer();
        Bitmap hw = Bitmap.wrapHardwareBuffer(hb, r.getColorSpace());
        Bitmap sw = hw.copy(Bitmap.Config.ARGB_8888, false);
        hb.close();
        hw.recycle();
        return sw;
    }

    private final Runnable loop = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            takeScreenshot(Display.DEFAULT_DISPLAY, exec, new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult r) {
                    long delay = 500;
                    try {
                        delay = process(toBitmap(r));
                    } catch (Throwable e) {
                        status = "Ошибка: " + e;
                    }
                    if (running) main.postDelayed(loop, delay);
                }

                @Override
                public void onFailure(int errorCode) {
                    status = "Ошибка скриншота: " + errorCode;
                    if (running) main.postDelayed(loop, 1000);
                }
            });
        }
    };

    /** Поиск шаблона. Возвращает {score, x, y}. */
    private static double[] match(Frame f, Tpl p, int x0, int y0, int x1, int y1, int step) {
        x0 = Math.max(0, x0); y0 = Math.max(0, y0);
        x1 = Math.min(f.W, x1); y1 = Math.min(f.H, y1);
        int N = p.w * p.h, w1 = f.W + 1, W = f.W;
        double best = -1; int bx = 0, by = 0;
        for (int y = y0; y <= y1 - p.h; y += step) {
            for (int x = x0; x <= x1 - p.w; x += step) {
                double s = f.I[(y + p.h) * w1 + x + p.w] - f.I[y * w1 + x + p.w]
                        - f.I[(y + p.h) * w1 + x] + f.I[y * w1 + x];
                double s2 = f.I2[(y + p.h) * w1 + x + p.w] - f.I2[y * w1 + x + p.w]
                        - f.I2[(y + p.h) * w1 + x] + f.I2[y * w1 + x];
                double var = s2 - s * s / N;
                if (var < 1e-3) continue;
                double num = 0;
                for (int j = 0; j < p.h; j++) {
                    int gi = (y + j) * W + x, ti = j * p.w;
                    for (int i = 0; i < p.w; i++) num += p.t[ti + i] * f.g[gi + i];
                }
                double score = num / (Math.sqrt(var) * p.n);
                if (score > best) { best = score; bx = x; by = y; }
            }
        }
        return new double[]{best, bx, by};
    }

    private static float[] half(float[] g, int W, int H) {
        int w2 = W / 2, h2 = H / 2;
        float[] o = new float[w2 * h2];
        for (int y = 0; y < h2; y++) {
            for (int x = 0; x < w2; x++) {
                o[y * w2 + x] = 0.25f * (g[2 * y * W + 2 * x] + g[2 * y * W + 2 * x + 1]
                        + g[(2 * y + 1) * W + 2 * x] + g[(2 * y + 1) * W + 2 * x + 1]);
            }
        }
        return o;
    }

    /** Встроенный дракон: светлые кости + оранжевые рёбра. Возвращает {x, y} или null. */
    private static double[] findDragon(Bitmap sw, int fullW, int fullH) {
        int rad = (int) (0.46 * fullH);
        int cx = fullW / 2, cy = fullH / 2;
        int x0 = Math.max(0, cx - rad), y0 = Math.max(0, cy - rad);
        int side = Math.min(2 * rad, Math.min(fullW - x0, fullH - y0));
        int[] px = new int[side * side];
        sw.getPixels(px, 0, side, x0, y0, side, side);

        int w1 = side + 1;
        int[] Ib = new int[w1 * w1];
        int[] Io = new int[w1 * w1];
        for (int y = 0; y < side; y++) {
            int rb = 0, ro = 0;
            for (int x = 0; x < side; x++) {
                int c = px[y * side + x];
                int R = (c >> 16) & 255, G = (c >> 8) & 255, B = c & 255;
                int mx = Math.max(R, Math.max(G, B)), mn = Math.min(R, Math.min(G, B));
                if ((mx - mn) * 100 < 22 * mx && mx > 150 && B >= R - 12) rb++;
                if (R > 215 && G > 120 && G < 215 && B < 110) ro++;
                Ib[(y + 1) * w1 + x + 1] = Ib[y * w1 + x + 1] + rb;
                Io[(y + 1) * w1 + x + 1] = Io[y * w1 + x + 1] + ro;
            }
        }
        int maxCells = ((side - CELL) / 12 + 1);
        int[] cxs = new int[maxCells * maxCells], cys = new int[maxCells * maxCells];
        int[] cbs = new int[maxCells * maxCells], cos = new int[maxCells * maxCells];
        int n = 0;
        for (int y = 0; y + CELL <= side; y += 12) {
            for (int x = 0; x + CELL <= side; x += 12) {
                int b = Ib[(y + CELL) * w1 + x + CELL] - Ib[y * w1 + x + CELL]
                        - Ib[(y + CELL) * w1 + x] + Ib[y * w1 + x];
                int o = Io[(y + CELL) * w1 + x + CELL] - Io[y * w1 + x + CELL]
                        - Io[(y + CELL) * w1 + x] + Io[y * w1 + x];
                if (o >= ORANGE_MIN && b >= BONE_MIN) {
                    cxs[n] = x + CELL / 2; cys[n] = y + CELL / 2; cbs[n] = b; cos[n] = o; n++;
                }
            }
        }
        if (n == 0) return null;
        int bi = 0; long bs = -1;
        for (int i = 0; i < n; i++) {
            long s = cbs[i] + 4L * cos[i];
            if (s > bs) { bs = s; bi = i; }
        }
        double sw2 = 0, ax = 0, ay = 0;
        for (int i = 0; i < n; i++) {
            if (Math.abs(cxs[i] - cxs[bi]) <= 80 && Math.abs(cys[i] - cys[bi]) <= 80) {
                sw2 += cos[i];
                ax += cxs[i] * (double) cos[i];
                ay += cys[i] * (double) cos[i];
            }
        }
        return new double[]{ax / sw2 + x0, ay / sw2 + y0};
    }

    /** Оранжевая куртка + светлый платок над ней, только в центре экрана. Возвращает {x, y} или null. */
    private static double[] findOrange(Bitmap sw, int W, int H) {
        int[] px = new int[W * H];
        sw.getPixels(px, 0, W, 0, 0, W, H);
        int w1 = W + 1;
        int[] I = new int[w1 * (H + 1)];
        int yTop = (int) (0.16 * H), yBot = (int) (0.84 * H);
        int xL = (int) (0.28 * W), xR = (int) (0.80 * W);
        int xPanel = (int) (0.72 * W), yPanel = (int) (0.34 * H);
        for (int y = 0; y < H; y++) {
            int row = 0;
            for (int x = 0; x < W; x++) {
                boolean ok = false;
                if (y >= yTop && y < yBot && x >= xL && x < xR && !(y < yPanel && x >= xPanel)) {
                    ok = isOrange(px[y * W + x]);
                }
                if (ok) row++;
                I[(y + 1) * w1 + x + 1] = I[y * w1 + x + 1] + row;
            }
        }
        int c = Math.max(8, W / 100), step = Math.max(1, c / 2);
        int best = 0, bx = 0, by = 0;
        for (int y = 0; y + c <= H; y += step) {
            for (int x = 0; x + c <= W; x += step) {
                int sm = I[(y + c) * w1 + x + c] - I[y * w1 + x + c] - I[(y + c) * w1 + x] + I[y * w1 + x];
                if (sm > best) { best = sm; bx = x + c / 2; by = y + c / 2; }
            }
        }
        if (best < c * c * 0.25) return null;
        int r = (int) (0.07 * W);
        double sx = 0, sy = 0; int n = 0, minY = H;
        for (int y = Math.max(yTop, by - r); y < Math.min(yBot, by + r); y++) {
            for (int x = Math.max(xL, bx - r); x < Math.min(xR, bx + r); x++) {
                if (y < yPanel && x >= xPanel) continue;
                if (isOrange(px[y * W + x])) { sx += x; sy += y; n++; if (y < minY) minY = y; }
            }
        }
        if (n < c * c * 0.25) return null;
        double cx = sx / n, cy = sy / n;

        // над курткой должен быть светлый платок (голова)
        int bw = (int) (0.035 * W);
        int y0 = Math.max(0, minY - (int) (0.11 * H)), y1 = Math.min(H, minY + (int) (0.02 * H));
        int x0 = (int) Math.max(0, cx - bw), x1 = (int) Math.min(W, cx + bw);
        int light = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int p = px[y * W + x];
                int R = (p >> 16) & 255, G = (p >> 8) & 255, B = p & 255;
                int mx = Math.max(R, Math.max(G, B)), mn = Math.min(R, Math.min(G, B));
                if (mx > 184 && (mx - mn) * 100 < 18 * mx) light++;
            }
        }
        int need = (int) (150.0 * W * W / (2460.0 * 2460.0));
        if (light < need) return null;
        return new double[]{cx, cy};
    }

    private static boolean isOrange(int c) {
        int R = (c >> 16) & 255, G = (c >> 8) & 255, B = c & 255;
        if (R < G || R < B || R < 90 || G <= B) return false;
        int d = R - B;
        if (d * 100 < 70 * R) return false;           // насыщенность > 0.7
        int g = (G - B) * 100;
        return g >= 10 * d && g <= 33 * d;            // оттенок ~6-20°
    }

    private long process(Bitmap sw) {
        final int fullW = sw.getWidth(), fullH = sw.getHeight();
        lastW = fullW; lastH = fullH;
        int W = fullW / S, H = fullH / S;
        Bitmap small = down(sw, W, H);
        float[] g = gray(small);
        small.recycle();
        if (calState != 0) {
            sw.recycle();
            return calStep(g, W, H);
        }
        Frame f4 = new Frame(g, W, H);

        if (fpsMode) {
            if (!aimEnabled) {
                sw.recycle();
                status = "FPS: наводка выключена";
                return 600;
            }
            if (!(kxOk && kyOk)) {
                sw.recycle();
                calState = 1;
                status = "Авто-калибровка (стой на месте, смотри на стену/землю)...";
                return 100;
            }
            double[] aimF = findBest(sw, g, W, H, fullW, fullH, f4, true);
            sw.recycle();
            return aimStep(aimF, fullW, fullH, (int) (fullW * 0.255), (int) (fullH * 0.19));
        }

        // режим прицела: видна кнопка ОГОНЬ?
        double[] fr = match(f4, fireTpl, (int) (W * 0.55), (int) (H * 0.25), W, H, 2);
        if (fr[0] >= FIRE_THR) {
            final int fireX = ((int) fr[1]) * S + fireTpl.fw / 2;
            final int fireY = ((int) fr[2]) * S + fireTpl.fh / 2;
            if (!aimEnabled) {
                sw.recycle();
                status = "Прицел. Наводка выключена";
                return 600;
            }
            if (!(kxOk && kyOk)) {
                sw.recycle();
                calState = 1;
                status = "Авто-калибровка прицела...";
                return 100;
            }
            double[] aim = findBest(sw, g, W, H, fullW, fullH, f4, false);
            sw.recycle();
            return aimStep(aim, fullW, fullH, fireX, fireY);
        }
        sw.recycle();
        lastSwipe = false;

        if (!tapEnabled) {
            status = "Жду режим прицела...";
            return 500;
        }
        double[] m = match(f4, tapTpl, 0, 0, W, H, 2);
        status = String.format("Кнопка 👆: %.2f (порог %.2f)", m[0], tapThr);
        if (m[0] >= tapThr) {
            final int cx = ((int) m[1]) * S + tapTpl.fw / 2;
            final int cy = ((int) m[2]) * S + tapTpl.fh / 2;
            main.post(new Runnable() { @Override public void run() { tap(cx, cy); } });
            taps++;
            status += " | НАЖАЛ";
            return 1000;
        }
        return 400;
    }

    /** Лучшая цель среди включённых. Возвращает {x, y, score, indexName} или null. */
    private double[] findBest(Bitmap sw, float[] g, int W, int H, int fullW, int fullH, Frame f4, boolean fps) {
        TargetRt[] list = rts;
        double[] best = null;
        String bestName = "";
        Frame f8 = null;
        int rad = (int) (0.46 * fullH);
        int cx = fullW / 2, cy = fullH / 2;
        for (TargetRt t : list) {
            if (t.builtin) {
                double[] d = null;
                double conf = 0.9;
                if (fps && Targets.YOLO.equals(t.id)) {
                    double[] y = Yolo.detect(this, sw, fullW, fullH);
                    if (y != null) { d = new double[]{y[0], y[1]}; conf = 0.95; }
                }
                else if (fps && Targets.TERROR.equals(t.id)) d = findOrange(sw, fullW, fullH);
                else if (!fps && Targets.BUILTIN.equals(t.id)) d = findDragon(sw, fullW, fullH);
                if (d != null && (best == null || best[2] < conf)) {
                    best = new double[]{d[0], d[1], conf};
                    bestName = t.name;
                }
                continue;
            }
            for (Tpl p : t.tpls) {
                Frame f = f4;
                if (p.s != S) {
                    if (f8 == null) f8 = new Frame(half(g, W, H), W / 2, H / 2);
                    f = f8;
                }
                int s = p.s;
                double[] m = fps ? match(f, p, 0, 0, f.W, f.H, 2)
                        : match(f, p, (cx - rad) / s, (cy - rad) / s, (cx + rad) / s, (cy + rad) / s, 2);
                if (m[0] < sens - 0.05) continue;
                int bx = (int) m[1], by = (int) m[2];
                double[] r2 = match(f, p, bx - 2, by - 2, bx + p.w + 3, by + p.h + 3, 1);
                if (r2[0] >= sens && (best == null || r2[0] > best[2])) {
                    best = new double[]{(r2[1] + p.w / 2.0) * s, (r2[2] + p.h / 2.0) * s, r2[0]};
                    bestName = t.name;
                }
            }
        }
        if (best != null) status = String.format("Цель: %s (%.2f)", bestName, best[2]);
        return best;
    }

    private long aimStep(double[] aim, int fullW, int fullH, final int fireX, final int fireY) {
        if (aim == null) {
            if (lastSwipe) {
                final float bx0 = sx0(fullW), by0 = sy0(fullH);
                final float bx1 = (float) (bx0 - lastSx), by1 = (float) (by0 - lastSy);
                main.post(new Runnable() { @Override public void run() { swipe(bx0, by0, bx1, by1); } });
                lastSwipe = false;
                status = "Цель пропала после свайпа — вернул камеру";
                return 700;
            }
            status = "Прицел: цель не найдена";
            return 400;
        }
        boolean hadSwipe = lastSwipe;
        lastSwipe = false;
        double dx = aim[0] - fullW / 2.0, dy = aim[1] - fullH / 2.0;
        if (hadSwipe) {
            // авто-проверка направления: если ошибка растёт после свайпа 2 раза подряд — разворачиваем ось
            if (lastSx != 0) {
                if (Math.abs(dx) > Math.abs(prevDx) + 15) wrongX++;
                else if (Math.abs(dx) < Math.abs(prevDx) - 5) wrongX = 0;
                if (wrongX >= 2) { kx = -kx; wrongX = 0; saveCal(); status = "Направление X было обратным — развернул"; }
            }
            if (lastSy != 0) {
                if (Math.abs(dy) > Math.abs(prevDy) + 15) wrongY++;
                else if (Math.abs(dy) < Math.abs(prevDy) - 5) wrongY = 0;
                if (wrongY >= 2) { ky = -ky; wrongY = 0; saveCal(); status = "Направление Y было обратным — развернул"; }
            }
        }
        if (Math.abs(dx) <= tol && Math.abs(dy) <= tol) {
            if (fireEnabled) {
                main.post(new Runnable() { @Override public void run() { tap(fireX, fireY); } });
                shots++;
                status = String.format("ОГОНЬ! (смещ. %.0f,%.0f)", dx, dy);
                return 1300;
            }
            status = String.format("На цели (без выстрела), смещ. %.0f,%.0f", dx, dy);
            return 500;
        }
        double kxe = invX ? -kx : kx, kye = invY ? -ky : ky;
        double sx = Math.abs(dx) > tol ? shape(-dx / kxe * (snap ? 1.0 : damp), 10) : 0;
        double sy = Math.abs(dy) > tol ? shape(-dy / kye * (snap ? 1.0 : damp), 10) : 0;
        lastSx = sx; lastSy = sy; prevDx = dx; prevDy = dy;
        lastSwipe = true;
        final float x0 = sx0(fullW), y0 = sy0(fullH);
        final float x1 = (float) (x0 + sx), y1 = (float) (y0 + sy);
        main.post(new Runnable() { @Override public void run() { swipe(x0, y0, x1, y1); } });
        status = String.format("Навожу: смещ. %.0f,%.0f", dx, dy);
        return snap ? 300 : 550;
    }

    // ---------------- калибровка ----------------

    private long calStep(float[] g, int W, int H) {
        final float x0 = sx0(lastW), y0 = sy0(lastH);
        if (calState == 1) {
            calRef = g.clone();
            main.post(new Runnable() { @Override public void run() { swipe(x0, y0, x0 + CAL_SWIPE, y0); } });
            calState = 2;
            return 800;
        }
        if (calState == 2) {
            int s = estimateShift(calRef, g, W, H, true);
            main.post(new Runnable() { @Override public void run() { swipe(x0, y0, x0 - CAL_SWIPE, y0); } });
            double k = s * (double) S / CAL_SWIPE;
            if (Math.abs(s) >= 50 || Math.abs(k) < 0.05) {
                status = "Калибровка X не удалась. Встань в прицел на сцену с текстурой и повтори.";
                calState = 0;
                return 800;
            }
            kx = k;
            calState = 3;
            return 900;
        }
        if (calState == 3) {
            calRef = g.clone();
            main.post(new Runnable() { @Override public void run() { swipe(x0, y0, x0, y0 + CAL_SWIPE); } });
            calState = 4;
            return 800;
        }
        int s = estimateShift(calRef, g, W, H, false);
        main.post(new Runnable() { @Override public void run() { swipe(x0, y0, x0, y0 - CAL_SWIPE); } });
        double k = s * (double) S / CAL_SWIPE;
        calState = 0;
        if (Math.abs(s) >= 50 || Math.abs(k) < 0.05) {
            status = "Калибровка Y не удалась. Повтори на сцене с текстурой.";
            return 800;
        }
        ky = k;
        kxOk = true; kyOk = true;
        getSharedPreferences("cal", MODE_PRIVATE).edit()
                .putFloat("kx", (float) kx).putFloat("ky", (float) ky).apply();
        status = String.format("Калибровка готова: kx=%.2f ky=%.2f", kx, ky);
        return 800;
    }

    private static int estimateShift(float[] a, float[] b, int W, int H, boolean horiz) {
        int cx = W / 2, cy = H / 2, half = 70, maxS = 50;
        double best = Double.MAX_VALUE;
        int bs = 0;
        for (int s = -maxS; s <= maxS; s++) {
            double sum = 0; int n = 0;
            for (int y = cy - half; y < cy + half; y += 2) {
                for (int x = cx - half; x < cx + half; x += 2) {
                    int xb = horiz ? x + s : x, yb = horiz ? y : y + s;
                    sum += Math.abs(a[y * W + x] - b[yb * W + xb]);
                    n++;
                }
            }
            double m = sum / n;
            if (m < best) { best = m; bs = s; }
        }
        return bs;
    }

    private void saveCal() {
        getSharedPreferences("cal", MODE_PRIVATE).edit()
                .putFloat("kx", (float) kx).putFloat("ky", (float) ky).apply();
    }

    private float sx0(int W) { return (float) (W * (fpsMode ? 0.65 : 0.80)); }
    private float sy0(int H) { return (float) (H * (fpsMode ? 0.45 : 0.25)); }

    private static double shape(double s, double minAbs) {
        double sign = s < 0 ? -1 : 1;
        double a = Math.abs(s);
        if (a < minAbs) a = minAbs;
        if (a > 300) a = 300;
        return sign * a;
    }

    private void tap(int x, int y) {
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription gd = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 60))
                .build();
        dispatchGesture(gd, null, null);
    }

    private void swipe(float x0, float y0, float x1, float y1) {
        Path p = new Path();
        p.moveTo(x0, y0);
        p.lineTo(x1, y1);
        GestureDescription gd = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, snap ? 90 : 160))
                .build();
        dispatchGesture(gd, null, null);
    }

    private static float[] gray(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        float[] g = new float[w * h];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            g[i] = 0.299f * ((c >> 16) & 255) + 0.587f * ((c >> 8) & 255) + 0.114f * (c & 255);
        }
        return g;
    }
}
