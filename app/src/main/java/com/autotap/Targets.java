package com.autotap;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Список целей: встроенный дракон + картинки, добавленные пользователем. */
public class Targets {
    static class T {
        String id, name;
        boolean enabled = true, builtin = false;
    }

    static final String BUILTIN = "builtin_dragon";
    static final String TERROR = "builtin_terror";
    static final String YOLO = "builtin_yolo";

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("targets", Context.MODE_PRIVATE);
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "targets");
        d.mkdirs();
        return d;
    }

    static File file(Context c, String id) {
        return new File(dir(c), id + ".png");
    }

    static List<T> load(Context c) {
        ArrayList<T> out = new ArrayList<>();
        try {
            String s = sp(c).getString("list", null);
            if (s != null) {
                JSONArray a = new JSONArray(s);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    T t = new T();
                    t.id = o.getString("id");
                    t.name = o.getString("name");
                    t.enabled = o.optBoolean("on", true);
                    t.builtin = o.optBoolean("builtin", false);
                    out.add(t);
                }
            }
        } catch (Exception e) {
            // начнём с пустого списка
        }
        String[][] defs = {{BUILTIN, "Скелет-дракон (встроенный)"}, {YOLO, "Нейросеть: ищет людей/персонажей (режим FPS)"}, {TERROR, "Террорист — оранжевая форма (режим FPS)"}};
        for (int i = 0; i < defs.length; i++) {
            boolean has = false;
            for (T t : out) if (t.id.equals(defs[i][0])) has = true;
            if (!has) {
                T t = new T();
                t.id = defs[i][0];
                t.name = defs[i][1];
                t.builtin = true;
                out.add(i, t);
            }
        }
        return out;
    }

    static void save(Context c, List<T> l) {
        JSONArray a = new JSONArray();
        for (T t : l) {
            try {
                a.put(new JSONObject().put("id", t.id).put("name", t.name)
                        .put("on", t.enabled).put("builtin", t.builtin));
            } catch (Exception e) {
                // пропускаем
            }
        }
        sp(c).edit().putString("list", a.toString()).apply();
    }

    static void add(Context c, Bitmap b, String name) {
        List<T> l = load(c);
        T t = new T();
        t.id = "t" + System.currentTimeMillis();
        t.name = name;
        try {
            FileOutputStream o = new FileOutputStream(file(c, t.id));
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
            o.close();
        } catch (Exception e) {
            return;
        }
        l.add(t);
        save(c, l);
    }

    static void delete(Context c, String id) {
        List<T> l = load(c);
        for (Iterator<T> it = l.iterator(); it.hasNext(); ) {
            T t = it.next();
            if (t.id.equals(id) && !t.builtin) {
                it.remove();
                file(c, id).delete();
            }
        }
        save(c, l);
    }
}
