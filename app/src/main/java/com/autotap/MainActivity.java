package com.autotap;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;

public class MainActivity extends Activity {
    static final int BG = 0xFF0E1020, CARD = 0xFF181C33, ACC = 0xFF7C5CFF, ACC2 = 0xFF22D3EE;
    static final int TXT = 0xFFF1F3FF, SUB = 0xFF8C93B8, OK = 0xFF34D399, BAD = 0xFFFB7185, LINE = 0xFF2A2F4F;
    static final int REQ_PICK = 1, REQ_CROP = 2;

    private SharedPreferences sp;
    private LinearLayout targetsBox;
    private View permCard;
    private Button startBtn, cropBtn;
    private TextView stateTv, statusTv, countTv, calTv;
    private View dot;
    private final Handler h = new Handler(Looper.getMainLooper());

    // ---------- helpers ----------
    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable rr(int color, int r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(r));
        return d;
    }

    private LinearLayout.LayoutParams lp(int w, int hgt, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, hgt);
        p.topMargin = dp(top);
        return p;
    }

    private LinearLayout card(LinearLayout parent, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rr(CARD, 20));
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        parent.addView(c, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12));
        if (title != null) {
            TextView t = new TextView(this);
            t.setText(title.toUpperCase());
            t.setTextColor(SUB);
            t.setTextSize(12);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setLetterSpacing(0.1f);
            c.addView(t);
        }
        return c;
    }

    private TextView text(LinearLayout p, String s, int color, float size, boolean bold, int top) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(size);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        p.addView(t, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, top));
        return t;
    }

    private Button button(LinearLayout p, String s, int color, int top, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(0xFFFFFFFF);
        b.setTextSize(15);
        b.setStateListAnimator(null);
        b.setBackground(rr(color, 14));
        b.setOnClickListener(l);
        p.addView(b, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(50), top));
        return b;
    }

    private Switch sw(LinearLayout p, String s, boolean init, int top, CompoundButton.OnCheckedChangeListener l) {
        Switch w = new Switch(this);
        w.setText(s);
        w.setTextColor(TXT);
        w.setTextSize(15);
        w.setChecked(init);
        w.setOnCheckedChangeListener(l);
        p.addView(w, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, top));
        return w;
    }

    private interface IntCb { void on(int v); }

    private void seek(LinearLayout p, final String label, final String unit, final int min, int max, int init, final IntCb cb) {
        final TextView t = text(p, label + ": " + init + unit, TXT, 14, false, 12);
        SeekBar s = new SeekBar(this);
        s.setMax(max - min);
        s.setProgress(init - min);
        s.getProgressDrawable().setTint(ACC);
        s.getThumb().setTint(ACC);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int pr, boolean user) {
                int v = pr + min;
                t.setText(label + ": " + v + unit);
                cb.on(v);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        p.addView(s, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
    }

    // ---------- UI ----------
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        sp = getSharedPreferences("cfg", MODE_PRIVATE);
        loadCfg();

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(24), dp(16), dp(32));
        sv.addView(root);

        TextView title = new TextView(this);
        title.setText("AutoTap");
        title.setTextColor(TXT);
        title.setTextSize(30);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        TextView sub = new TextView(this);
        sub.setText("Авто-клик, наводка на цели и калибровка");
        sub.setTextColor(SUB);
        sub.setTextSize(14);
        root.addView(sub);

        // служба не включена
        LinearLayout perm = card(root, null);
        permCard = perm;
        perm.setBackground(rr(0xFF3A1F2E, 20));
        text(perm, "Служба выключена", BAD, 16, true, 0);
        text(perm, "Включи AutoTap в «Спецвозможностях». На Android 13+ если переключатель серый: Настройки → Приложения → AutoTap → ⋮ → «Разрешить ограниченные настройки».", TXT, 13, false, 6);
        button(perm, "Открыть спецвозможности", BAD, 10, new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }
        });

        // статус
        LinearLayout st = card(root, null);
        LinearLayout stRow = new LinearLayout(this);
        stRow.setOrientation(LinearLayout.HORIZONTAL);
        stRow.setGravity(Gravity.CENTER_VERTICAL);
        st.addView(stRow);
        dot = new View(this);
        dot.setBackground(rr(SUB, 20));
        stRow.addView(dot, new LinearLayout.LayoutParams(dp(12), dp(12)));
        stateTv = new TextView(this);
        stateTv.setTextColor(TXT);
        stateTv.setTextSize(18);
        stateTv.setTypeface(Typeface.DEFAULT_BOLD);
        stateTv.setPadding(dp(10), 0, 0, 0);
        stRow.addView(stateTv);
        statusTv = text(st, "", SUB, 14, false, 8);
        countTv = text(st, "", ACC2, 13, false, 6);
        startBtn = button(st, "СТАРТ", ACC, 14, new View.OnClickListener() {
            @Override public void onClick(View v) {
                AutoTapService s = AutoTapService.instance;
                if (s == null) {
                    Toast.makeText(MainActivity.this, "Сначала включи службу", Toast.LENGTH_LONG).show();
                    return;
                }
                if (AutoTapService.running) s.stop(); else s.start();
            }
        });
        startBtn.setTextSize(17);

        // режимы
        LinearLayout md = card(root, "Режим работы");
        sw(md, "Наводиться на цели", AutoTapService.aimEnabled, 10, new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton c, boolean on) {
                AutoTapService.aimEnabled = on; saveCfg();
            }
        });
        sw(md, "Стрелять (выкл = только наводка)", AutoTapService.fireEnabled, 12, new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton c, boolean on) {
                AutoTapService.fireEnabled = on; saveCfg();
            }
        });
        sw(md, "Режим FPS («Стрельба 2»: без кнопки ОГОНЬ)", AutoTapService.fpsMode, 12, new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton c, boolean on) {
                AutoTapService.fpsMode = on; saveCfg();
            }
        });
        text(md, "Используй только на своём приватном сервере с ботами. Если зашёл живой игрок — сразу СТОП.", SUB, 12, false, 6);
        sw(md, "Резкая наводка (быстрые свайпы, полный шаг)", AutoTapService.snap, 12, new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton c, boolean on) {
                AutoTapService.snap = on; saveCfg();
            }
        });
        sw(md, "Развернуть наводку по X (если крутит не туда)", AutoTapService.invX, 12, new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton c, boolean on) {
                AutoTapService.invX = on; saveCfg();
            }
        });
        sw(md, "Развернуть наводку по Y", AutoTapService.invY, 12, new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton c, boolean on) {
                AutoTapService.invY = on; saveCfg();
            }
        });
        sw(md, "Авто-клик кнопки 👆", AutoTapService.tapEnabled, 12, new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton c, boolean on) {
                AutoTapService.tapEnabled = on; saveCfg();
            }
        });

        // калибровка
        LinearLayout cl = card(root, "Калибровка прицела");
        calTv = text(cl, "", TXT, 14, false, 8);
        text(cl, "Встань в режим прицела (чтобы была видна кнопка «ОГОНЬ»), нажми кнопку — приложение само свайпнет и поймёт, как двигается камера. Без калибровки в первый раз она запустится автоматически.", SUB, 12, false, 4);
        button(cl, "Откалибровать", ACC2, 10, new View.OnClickListener() {
            @Override public void onClick(View v) {
                AutoTapService s = AutoTapService.instance;
                if (s == null) {
                    Toast.makeText(MainActivity.this, "Сначала включи службу", Toast.LENGTH_LONG).show();
                    return;
                }
                s.startCalibration();
                Toast.makeText(MainActivity.this, "Открой игру в режиме прицела", Toast.LENGTH_LONG).show();
            }
        });

        // цели
        LinearLayout tg = card(root, "Цели");
        targetsBox = new LinearLayout(this);
        targetsBox.setOrientation(LinearLayout.VERTICAL);
        tg.addView(targetsBox);
        button(tg, "＋ Добавить цель из галереи", ACC, 12, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.setType("image/*");
                startActivityForResult(i, REQ_PICK);
            }
        });
        button(tg, "📸 Снять цель с экрана (через 5 сек)", 0xFF2A2F4F, 8, new View.OnClickListener() {
            @Override public void onClick(View v) {
                AutoTapService s = AutoTapService.instance;
                if (s == null) {
                    Toast.makeText(MainActivity.this, "Сначала включи службу", Toast.LENGTH_LONG).show();
                    return;
                }
                s.captureTarget(5000);
                Toast.makeText(MainActivity.this, "Открой игру и наведи на цель — снимок через 5 сек", Toast.LENGTH_LONG).show();
            }
        });
        cropBtn = button(tg, "✂ Обрезать последний снимок", 0xFF2A2F4F, 8, new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivityForResult(new Intent(MainActivity.this, CropActivity.class), REQ_CROP);
            }
        });
        text(tg, "Совет: для лучшей точности вырезай цель из скриншота игры с этого же телефона, рамкой как можно плотнее. Добавь несколько снимков с разными позами.", SUB, 12, false, 10);

        // тонкая настройка
        LinearLayout fn = card(root, "Тонкая настройка");
        seek(fn, "Чувствительность поиска цели", "%", 50, 95, (int) Math.round(AutoTapService.sens * 100), new IntCb() {
            @Override public void on(int v) { AutoTapService.sens = v / 100.0; saveCfg(); }
        });
        seek(fn, "Допуск наводки", " px", 8, 60, AutoTapService.tol, new IntCb() {
            @Override public void on(int v) { AutoTapService.tol = v; saveCfg(); }
        });
        seek(fn, "Плавность шага наводки", "%", 30, 100, (int) Math.round(AutoTapService.damp * 100), new IntCb() {
            @Override public void on(int v) { AutoTapService.damp = v / 100.0; saveCfg(); }
        });
        seek(fn, "Порог кнопки 👆", "%", 50, 95, (int) Math.round(AutoTapService.tapThr * 100), new IntCb() {
            @Override public void on(int v) { AutoTapService.tapThr = v / 100.0; saveCfg(); }
        });

        setContentView(sv);
        refreshTargets();
        h.post(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            AutoTapService s = AutoTapService.instance;
            permCard.setVisibility(s == null ? View.VISIBLE : View.GONE);
            boolean run = AutoTapService.running;
            stateTv.setText(s == null ? "Не подключено" : (run ? "Работает" : "Остановлено"));
            dot.setBackground(rr(s == null ? BAD : (run ? OK : SUB), 20));
            statusTv.setText(AutoTapService.status.isEmpty() ? "—" : AutoTapService.status);
            countTv.setText("Нажатий 👆: " + AutoTapService.taps + "    Выстрелов: " + AutoTapService.shots);
            startBtn.setText(run ? "СТОП" : "СТАРТ");
            startBtn.setBackground(rr(run ? BAD : ACC, 14));
            calTv.setText(AutoTapService.kxOk && AutoTapService.kyOk
                    ? String.format("✔ Откалибровано (X: %.2f, Y: %.2f)", AutoTapService.kx, AutoTapService.ky)
                    : "✖ Не откалибровано");
            calTv.setTextColor(AutoTapService.kxOk && AutoTapService.kyOk ? OK : BAD);
            cropBtn.setVisibility(new File(getCacheDir(), "pending.png").exists() ? View.VISIBLE : View.GONE);
            h.postDelayed(this, 400);
        }
    };

    private void refreshTargets() {
        targetsBox.removeAllViews();
        final List<Targets.T> list = Targets.load(this);
        for (final Targets.T t : list) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));

            if (t.builtin) {
                TextView em = new TextView(this);
                em.setText("🐉");
                em.setTextSize(24);
                em.setGravity(Gravity.CENTER);
                em.setBackground(rr(BG, 12));
                row.addView(em, new LinearLayout.LayoutParams(dp(52), dp(52)));
            } else {
                ImageView iv = new ImageView(this);
                iv.setBackground(rr(BG, 12));
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setPadding(dp(4), dp(4), dp(4), dp(4));
                Bitmap bm = BitmapFactory.decodeFile(Targets.file(this, t.id).getPath());
                if (bm != null) iv.setImageBitmap(bm);
                row.addView(iv, new LinearLayout.LayoutParams(dp(52), dp(52)));
            }

            TextView nm = new TextView(this);
            nm.setText(t.name);
            nm.setTextColor(TXT);
            nm.setTextSize(15);
            nm.setPadding(dp(12), 0, dp(8), 0);
            row.addView(nm, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Switch s = new Switch(this);
            s.setChecked(t.enabled);
            s.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(CompoundButton c, boolean on) {
                    t.enabled = on;
                    Targets.save(MainActivity.this, list);
                    AutoTapService sv = AutoTapService.instance;
                    if (sv != null) sv.reloadTargets();
                }
            });
            row.addView(s);

            if (!t.builtin) {
                TextView del = new TextView(this);
                del.setText("✕");
                del.setTextColor(BAD);
                del.setTextSize(20);
                del.setPadding(dp(14), dp(4), dp(4), dp(4));
                del.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Targets.delete(MainActivity.this, t.id);
                        AutoTapService sv = AutoTapService.instance;
                        if (sv != null) sv.reloadTargets();
                        refreshTargets();
                    }
                });
                row.addView(del);
            }
            targetsBox.addView(row);

            View line = new View(this);
            line.setBackgroundColor(LINE);
            targetsBox.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK && res == RESULT_OK && data != null && data.getData() != null) {
            try {
                Uri u = data.getData();
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 1;
                InputStream in = getContentResolver().openInputStream(u);
                Bitmap bm = BitmapFactory.decodeStream(in, null, o);
                if (in != null) in.close();
                if (bm == null) throw new Exception("не удалось открыть");
                FileOutputStream fo = new FileOutputStream(new File(getCacheDir(), "pending.png"));
                bm.compress(Bitmap.CompressFormat.PNG, 100, fo);
                fo.close();
                startActivityForResult(new Intent(this, CropActivity.class), REQ_CROP);
            } catch (Exception e) {
                Toast.makeText(this, "Ошибка: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
        if (req == REQ_CROP) {
            refreshTargets();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (targetsBox != null) refreshTargets();
    }

    private void loadCfg() {
        AutoTapService.aimEnabled = sp.getBoolean("aim", true);
        AutoTapService.fireEnabled = sp.getBoolean("fire", true);
        AutoTapService.tapEnabled = sp.getBoolean("tap", true);
        AutoTapService.fpsMode = sp.getBoolean("fps", false);
        AutoTapService.invX = sp.getBoolean("invX", false);
        AutoTapService.snap = sp.getBoolean("snap", false);
        AutoTapService.invY = sp.getBoolean("invY", false);
        AutoTapService.sens = sp.getFloat("sens", 0.75f);
        AutoTapService.tapThr = sp.getFloat("tapThr", 0.75f);
        AutoTapService.tol = sp.getInt("tol", 18);
        AutoTapService.damp = sp.getFloat("damp", 0.8f);
    }

    private void saveCfg() {
        sp.edit()
                .putBoolean("aim", AutoTapService.aimEnabled)
                .putBoolean("fire", AutoTapService.fireEnabled)
                .putBoolean("tap", AutoTapService.tapEnabled)
                .putBoolean("fps", AutoTapService.fpsMode)
                .putBoolean("invX", AutoTapService.invX)
                .putBoolean("snap", AutoTapService.snap)
                .putBoolean("invY", AutoTapService.invY)
                .putFloat("sens", (float) AutoTapService.sens)
                .putFloat("tapThr", (float) AutoTapService.tapThr)
                .putInt("tol", AutoTapService.tol)
                .putFloat("damp", (float) AutoTapService.damp)
                .apply();
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacks(tick);
        super.onDestroy();
    }
}
