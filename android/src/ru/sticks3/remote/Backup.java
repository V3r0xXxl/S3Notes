package ru.sticks3.remote;

import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Резервная копия заметок одним файлом и восстановление из неё.
 * Формат — обычный JSON, читаемый глазами; работает и по Bluetooth, и по Wi‑Fi.
 */
public final class Backup {
    private Backup() {}

    public static final String APP_TAG = "StickS3 Notes";

    /** Имя файла вида sticks3-notes-2026-12-09-1830.json */
    public static String fileName() {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", java.util.Locale.US);
        return "sticks3-notes-" + f.format(new java.util.Date()) + ".json";
    }

    /** Собирает копию всех заметок устройства. Блокирует — вызывать из фонового потока. */
    public static String build(Link l) throws Exception {
        JSONObject root = new JSONObject();
        root.put("app", APP_TAG);
        root.put("v", 1);
        root.put("created", System.currentTimeMillis());
        JSONArray arr = new JSONArray();
        JSONArray list = l.notes().optJSONArray("notes");
        int count = 0;
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.getJSONObject(i);
                int id = o.optInt("id", 0);
                if (id <= 0) continue;
                String text;
                try {
                    text = l.noteGet(id);
                } catch (Exception e) {
                    text = "";                                  // одну заметку не смогли — остальные сохраним
                }
                JSONObject n = new JSONObject();
                n.put("id", id);
                n.put("name", o.optString("name", ""));
                n.put("text", text);
                arr.put(n);
                count++;
            }
        }
        root.put("count", count);
        root.put("notes", arr);
        return root.toString(1);
    }

    /** Восстанавливает заметки. Возвращает текст-отчёт. Блокирует — вызывать из фонового потока. */
    public static String restore(Link l, String json) throws Exception {
        JSONObject root = new JSONObject(json);
        JSONArray arr = root.optJSONArray("notes");
        if (arr == null) throw new java.io.IOException("Это не файл резервной копии StickS3");

        Set<Integer> used = new HashSet<Integer>();
        JSONArray cur = l.notes().optJSONArray("notes");
        if (cur != null) for (int i = 0; i < cur.length(); i++) used.add(cur.getJSONObject(i).optInt("id", 0));

        int same = 0, added = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject n = arr.getJSONObject(i);
            String text = n.optString("text", "");
            String name = n.optString("name", "");
            int id = n.optInt("id", 0);
            if (text.length() == 0 && name.length() == 0) continue;
            if (text.length() == 0) text = name;
            if (id > 0 && !used.contains(id)) {
                l.notePut(id, text);                            // свободный номер — кладём на прежнее место
                used.add(id);
                same++;
            } else {
                int nid = l.noteNew(name.length() > 0 ? name : firstLine(text));
                l.notePut(nid, text);
                used.add(nid);
                added++;
            }
        }
        return "Восстановлено: " + (same + added) + " (на своих местах " + same + ", новых " + added + ")";
    }

    /** Сколько заметок в файле копии (для проверки перед восстановлением). */
    public static int count(String json) {
        try {
            return new JSONObject(json).optInt("count", -1);
        } catch (Exception e) {
            return -1;
        }
    }

    public static String firstLine(String s) {
        int i = s.indexOf('\n');
        String t = (i >= 0 ? s.substring(0, i) : s).trim();
        return t.length() > 60 ? t.substring(0, 60) : t;
    }
}
