package com.autotap;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/** Выделение цели рамкой на картинке. Щипок - масштаб, два пальца - сдвиг, один палец - рамка. */
public class CropActivity extends Activity {
    static final int BG = 0xFF0E1020, ACC = 0xFF7C5CFF, TXT = 0xFFF1F3FF, SUB = 0xFF8C93B8;

    private CropView cv;
    private EditText name;

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable rr(int color, int r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(r));
        return d;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        Bitmap bmp = BitmapFactory.decodeFile(new File(getCacheDir(), "pending.png").getPath());
        if (bmp == null) {
            Toast.makeText(this, "Нет картинки", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));

        TextView title = new TextView(this);
        title.setText("Выдели цель рамкой");
        title.setTextColor(TXT);
        title.setTextSize(20);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Один палец — рамка, щипок — масштаб, два пальца — сдвиг. Обводи цель как можно плотнее.");
        hint.setTextColor(SUB);
        hint.setTextSize(13);
        hint.setPadding(0, dp(4), 0, dp(10));
        root.addView(hint);

        cv = new CropView(this);
        cv.setBitmap(bmp);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(cv, clp);

        name = new EditText(this);
        name.setHint("Название цели");
        name.setText("Цель");
        name.setTextColor(TXT);
        name.setHintTextColor(SUB);
        name.setInputType(InputType.TYPE_CLASS_TEXT);
        name.setBackground(rr(0xFF181C33, 12));
        name.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(10);
        root.addView(name, nlp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(10);
        root.addView(row, rlp);

        Button cancel = new Button(this);
        cancel.setText("Отмена");
        cancel.setAllCaps(false);
        cancel.setTextColor(TXT);
        cancel.setBackground(rr(0xFF2A2F4F, 14));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(50), 1f);
        blp.rightMargin = dp(8);
        row.addView(cancel, blp);

        Button save = new Button(this);
        save.setText("Сохранить цель");
        save.setAllCaps(false);
        save.setTextColor(0xFFFFFFFF);
        save.setBackground(rr(ACC, 14));
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Bitmap crop = cv.getCrop();
                if (crop == null) {
                    Toast.makeText(CropActivity.this, "Сначала выдели цель рамкой", Toast.LENGTH_SHORT).show();
                    return;
                }
                String n = name.getText().toString().trim();
                if (n.isEmpty()) n = "Цель";
                Targets.add(CropActivity.this, crop, n);
                AutoTapService s = AutoTapService.instance;
                if (s != null) s.reloadTargets();
                setResult(RESULT_OK);
                finish();
            }
        });
        row.addView(save, new LinearLayout.LayoutParams(0, dp(50), 1f));

        setContentView(root);
    }

    static class CropView extends View {
        private Bitmap bmp;
        private float scale = 1, minScale = 1, tx, ty;
        private RectF sel;
        private float sx0, sy0, downX, downY;
        private boolean drawing, multi;
        private float lastFx, lastFy;
        private final Paint dim = new Paint();
        private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ScaleGestureDetector sgd;

        CropView(android.content.Context c) {
            super(c);
            dim.setColor(0xAA000000);
            border.setColor(0xFF7C5CFF);
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(4f);
            sgd = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScaleBegin(ScaleGestureDetector d) {
                    lastFx = d.getFocusX(); lastFy = d.getFocusY();
                    return true;
                }
                @Override public boolean onScale(ScaleGestureDetector d) {
                    float fx = d.getFocusX(), fy = d.getFocusY();
                    float ns = Math.max(minScale, Math.min(minScale * 16f, scale * d.getScaleFactor()));
                    float f = ns / scale;
                    tx = fx - (fx - tx) * f + (fx - lastFx);
                    ty = fy - (fy - ty) * f + (fy - lastFy);
                    scale = ns;
                    lastFx = fx; lastFy = fy;
                    invalidate();
                    return true;
                }
            });
        }

        void setBitmap(Bitmap b) {
            bmp = b;
            fit();
            invalidate();
        }

        private void fit() {
            if (bmp == null || getWidth() == 0) return;
            minScale = Math.min(getWidth() / (float) bmp.getWidth(), getHeight() / (float) bmp.getHeight());
            scale = minScale;
            tx = (getWidth() - bmp.getWidth() * scale) / 2f;
            ty = (getHeight() - bmp.getHeight() * scale) / 2f;
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            fit();
        }

        private float ix(float vx) { return (vx - tx) / scale; }
        private float iy(float vy) { return (vy - ty) / scale; }

        @Override protected void onDraw(Canvas c) {
            c.drawColor(0xFF000000);
            if (bmp == null) return;
            c.save();
            c.translate(tx, ty);
            c.scale(scale, scale);
            c.drawBitmap(bmp, 0, 0, null);
            c.restore();
            if (sel != null) {
                float l = sel.left * scale + tx, t = sel.top * scale + ty;
                float r = sel.right * scale + tx, b = sel.bottom * scale + ty;
                c.drawRect(0, 0, getWidth(), t, dim);
                c.drawRect(0, b, getWidth(), getHeight(), dim);
                c.drawRect(0, t, l, b, dim);
                c.drawRect(r, t, getWidth(), b, dim);
                c.drawRect(l, t, r, b, border);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            sgd.onTouchEvent(e);
            if (e.getPointerCount() > 1) {
                multi = true;
                return true;
            }
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    multi = false;
                    drawing = false;
                    downX = e.getX(); downY = e.getY();
                    sx0 = ix(downX); sy0 = iy(downY);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (multi || bmp == null) break;
                    if (!drawing && Math.hypot(e.getX() - downX, e.getY() - downY) > 12) drawing = true;
                    if (drawing) {
                        float x = Math.max(0, Math.min(bmp.getWidth(), ix(e.getX())));
                        float y = Math.max(0, Math.min(bmp.getHeight(), iy(e.getY())));
                        float a = Math.max(0, Math.min(bmp.getWidth(), sx0));
                        float b = Math.max(0, Math.min(bmp.getHeight(), sy0));
                        sel = new RectF(Math.min(a, x), Math.min(b, y), Math.max(a, x), Math.max(b, y));
                        invalidate();
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    multi = false;
                    drawing = false;
                    break;
                default:
                    break;
            }
            return true;
        }

        Bitmap getCrop() {
            if (sel == null || bmp == null) return null;
            int l = (int) sel.left, t = (int) sel.top;
            int w = (int) sel.width(), h = (int) sel.height();
            if (w < 8 || h < 8) return null;
            w = Math.min(w, bmp.getWidth() - l);
            h = Math.min(h, bmp.getHeight() - t);
            return Bitmap.createBitmap(bmp, l, t, w, h);
        }
    }
}
