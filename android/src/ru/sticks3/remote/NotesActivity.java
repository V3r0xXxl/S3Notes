package ru.sticks3.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

public class NotesActivity extends Activity {
    private static final int REQ_SAVE = 41;
    private static final int REQ_OPEN = 42;
    private static final int REQ_PHOTO = 43;
    private final List<JSONObject> items = new ArrayList<JSONObject>();
    private ListView list;
    private NotesAdapter adapter;
    private TextView empty, counter;

    static String fmt(long n) {
        if (n < 1024) return n + " Б";
        if (n < 1048576) return String.format("%.1f КБ", n / 1024f);
        return String.format("%.2f МБ", n / 1048576f);
    }

    class NotesAdapter extends BaseAdapter {
        public int getCount() { return items.size(); }
        public Object getItem(int i) { return items.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i, View v, ViewGroup p) {
            Activity ctx = NotesActivity.this;
            LinearLayout row = new LinearLayout(ctx);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 14), Ui.dp(ctx, 12));
            JSONObject o = items.get(i);
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView t = Ui.text(ctx, o.optString("name", "Заметка"), 16, Ui.TEXT, false);
            t.setSingleLine(true);
            col.addView(t);
            String sub = fmt(o.optLong("size", 0));
            if (o.optInt("img", 0) == 1) sub = "Фото · " + sub;
            col.addView(Ui.text(ctx, sub, 11, Ui.DIM, false));
            row.addView(col, Ui.lp(0, -2, 1));
            row.addView(Ui.text(ctx, String.valueOf(o.optInt("id")), 12, Ui.ACCENT, true));
            row.setBackgroundColor(i % 2 == 0 ? 0xFF0F1A24 : Ui.BG);
            return row;
        }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Conn.init(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        LinearLayout head = Ui.backBar(this, "Заметки");
        counter = Ui.text(this, "", 12, Ui.DIM, false);
        head.addView(counter);
        Button add = Ui.button(this, "＋", Ui.ACCENT, Ui.CARD, Ui.STROKE);
        add.setTextSize(20);
        Ui.click(add, new Runnable() { public void run() { createNote(); } });
        head.addView(add, Ui.margin(this, Ui.dp(this, 44), Ui.dp(this, 38), 8, 0, 0, 0));
        Button photo = Ui.button(this, "▣", Ui.TEXT, Ui.CARD, Ui.STROKE);
        photo.setTextSize(17);
        Ui.click(photo, new Runnable() { public void run() { pickPhoto(); } });
        head.addView(photo, Ui.margin(this, Ui.dp(this, 44), Ui.dp(this, 38), 6, 0, 0, 0));
        root.addView(head);

        list = new ListView(this);
        list.setDivider(null);
        adapter = new NotesAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) { open(items.get(pos).optInt("id")); }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) { menu(items.get(pos).optInt("id")); return true; }
        });
        root.addView(list, Ui.lp(-1, 0, 1));
        empty = Ui.text(this, "Заметок нет.\nНажмите ＋, чтобы создать.", 15, Ui.DIM, false);
        empty.setGravity(Gravity.CENTER);
        empty.setVisibility(View.GONE);
        root.addView(empty, Ui.lp(-1, 0, 1));
        // одна кнопка — весь архив заметок в один файл (и обратно)
        LinearLayout bottom = Ui.row(this);
        Button refresh = Ui.button(this, "⟳", Ui.TEXT, Ui.CARD, Ui.STROKE);
        refresh.setTextSize(18);
        Ui.click(refresh, new Runnable() { public void run() { load(); } });
        Button save = Ui.button(this, "⇩ Копия", Ui.ACCENT, Ui.CARD, Ui.STROKE);
        Ui.click(save, new Runnable() { public void run() { backup(); } });
        Button open = Ui.button(this, "⇧ Восстановить", Ui.TEXT, Ui.CARD, Ui.STROKE);
        Ui.click(open, new Runnable() { public void run() { askRestore(); } });
        bottom.addView(refresh, Ui.lp(Ui.dp(this, 46), Ui.dp(this, 44), 0));
        bottom.addView(save, Ui.lp(0, Ui.dp(this, 44), 1));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1.2f);
        lp2.leftMargin = Ui.dp(this, 6);
        bottom.addView(open, lp2);
        root.addView(bottom, Ui.margin(this, -1, -2, 12, 6, 12, 12));
        setContentView(root);
    }

    // ---------- резервная копия одной кнопкой ----------
    private void backup() {
        if (Conn.link() == null) { Ui.toast(this, "Нет подключения к устройству"); return; }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, Backup.fileName());
        startActivityForResult(i, REQ_SAVE);
    }

    private void askRestore() {
        if (Conn.link() == null) { Ui.toast(this, "Нет подключения к устройству"); return; }
        new AlertDialog.Builder(this)
                .setTitle("Восстановить из копии?")
                .setMessage("Заметки из файла добавятся к текущим: те, что были с теми же номерами, останутся, "
                        + "остальные лягут на свободные места. Ничего не удаляется.")
                .setPositiveButton("Выбрать файл", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { pickRestore(); }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void pickRestore() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_OPEN);
    }

    private void saveBackup(final android.net.Uri uri) {
        Conn.run(new Job() {
            String json;
            int count;
            public void work() throws Exception {
                json = Backup.build(Conn.link());
                count = Backup.count(json);
                java.io.OutputStream out = getContentResolver().openOutputStream(uri);
                if (out == null) throw new java.io.IOException("не удалось открыть файл");
                try {
                    out.write(json.getBytes("UTF-8"));
                    out.flush();
                } finally { out.close(); }
            }
            public void done() {
                Ui.toast(NotesActivity.this, "Копия сохранена: " + (count < 0 ? "" : count + " заметок"));
            }
            public void fail(Exception e) { Ui.toast(NotesActivity.this, "Копия не сохранена: " + Ui.err(e)); }
        });
    }

    private void restoreFrom(final android.net.Uri uri) {
        Conn.run(new Job() {
            String json;
            String msg;
            public void work() throws Exception {
                java.io.InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) throw new java.io.IOException("не удалось открыть файл");
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                try {
                    while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                } finally { in.close(); }
                json = new String(bo.toByteArray(), "UTF-8");
                if (Backup.count(json) < 0) throw new java.io.IOException("это не файл копии StickS3");
                msg = Backup.restore(Conn.link(), json);
            }
            public void done() { Ui.toast(NotesActivity.this, msg); load(); }
            public void fail(Exception e) { Ui.toast(NotesActivity.this, "Не восстановлено: " + Ui.err(e)); }
        });
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_PHOTO && res == RESULT_OK && data != null && data.getData() != null) {
            addPhoto(data.getData());
            return;
        }
        if ((req == REQ_SAVE || req == REQ_OPEN) && res == RESULT_OK && data != null && data.getData() != null) {
            if (req == REQ_SAVE) saveBackup(data.getData());
            else restoreFrom(data.getData());
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override protected void onResume() { super.onResume(); load(); }

    private void load() {
        final Link l = Conn.link();
        if (l == null) { Ui.toast(this, "Нет подключения"); return; }
        Conn.run(new Job() {
            final List<JSONObject> tmp = new ArrayList<JSONObject>();
            public void work() throws Exception {
                JSONArray a = l.notes().optJSONArray("notes");
                if (a != null) for (int i = 0; i < a.length(); i++) tmp.add(a.getJSONObject(i));
            }
            public void done() {
                items.clear();
                items.addAll(tmp);
                adapter.notifyDataSetChanged();
                counter.setText(String.valueOf(items.size()));
                empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                list.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
                // виджет на рабочем столе показывает число заметок и последнюю
                Conn.prefs().edit().putInt("w_count", items.size()).apply();
                QuickNoteWidget.updateAll(NotesActivity.this);
            }
            public void fail(Exception e) { Ui.toast(NotesActivity.this, "Нет связи: " + Ui.err(e)); }
        });
    }

    // ---------- фото-заметка ----------
    private void pickPhoto() {
        if (Conn.link() == null) { Ui.toast(this, "Нет подключения к устройству"); return; }
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(Intent.createChooser(i, "Выберите фото"), REQ_PHOTO);
    }

    private void addPhoto(final android.net.Uri uri) {
        final Link l = Conn.link();
        if (l == null) return;
        Ui.toast(this, "Готовлю фото…");
        Conn.run(new Job() {
            int id;
            public void work() throws Exception {
                byte[] px = loadRgb565(uri);
                id = l.noteNew("Фото");
                l.imagePut(id, px, null);
            }
            public void done() {
                Ui.toast(NotesActivity.this, "Фото на устройстве");
                load();
            }
            public void fail(Exception e) {
                Ui.toast(NotesActivity.this, "Фото не отправлено: " + Ui.err(e));
            }
        });
    }

    /** Картинка из галереи -> ровно 135x240 RGB565 little-endian (как экран устройства). */
    private byte[] loadRgb565(android.net.Uri uri) throws Exception {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        java.io.InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new java.io.IOException("нет доступа к файлу");
        try { android.graphics.BitmapFactory.decodeStream(in, null, o); } finally { in.close(); }
        if (o.outWidth <= 0 || o.outHeight <= 0) throw new java.io.IOException("это не картинка");

        int sample = 1;
        while (o.outWidth / (sample * 2) >= Proto.IMG_W && o.outHeight / (sample * 2) >= Proto.IMG_H) sample *= 2;

        o = new android.graphics.BitmapFactory.Options();
        o.inSampleSize = sample;
        o.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888;
        in = getContentResolver().openInputStream(uri);
        if (in == null) throw new java.io.IOException("нет доступа к файлу");
        android.graphics.Bitmap src;
        try { src = android.graphics.BitmapFactory.decodeStream(in, null, o); } finally { in.close(); }
        if (src == null) throw new java.io.IOException("не удалось прочитать картинку");

        // обрезаем по центру под пропорции 135:240, чтобы фото не растягивалось
        float sw = src.getWidth(), sh = src.getHeight();
        float target = (float) Proto.IMG_W / Proto.IMG_H;
        float cw = sw, ch = sh;
        if (sw / sh > target) cw = sh * target;
        else ch = sw / target;
        int cwi = Math.max(1, Math.round(cw)), chi = Math.max(1, Math.round(ch));
        int x0 = Math.max(0, Math.round((sw - cwi) / 2f));
        int y0 = Math.max(0, Math.round((sh - chi) / 2f));
        android.graphics.Bitmap crop = android.graphics.Bitmap.createBitmap(src, x0, y0, cwi, chi);
        android.graphics.Bitmap dst = android.graphics.Bitmap.createScaledBitmap(crop, Proto.IMG_W, Proto.IMG_H, true);

        int[] argb = new int[Proto.IMG_W * Proto.IMG_H];
        dst.getPixels(argb, 0, Proto.IMG_W, 0, 0, Proto.IMG_W, Proto.IMG_H);
        if (dst != crop) crop.recycle();
        dst.recycle();
        src.recycle();

        byte[] out = new byte[Proto.IMG_BYTES];
        for (int i = 0, k = 0; i < argb.length; i++) {
            int c = argb[i];
            int v = (((c >> 19) & 0x1F) << 11) | (((c >> 10) & 0x3F) << 5) | ((c >> 3) & 0x1F);
            out[k++] = (byte) v;
            out[k++] = (byte) (v >> 8);
        }
        return out;
    }

    private void open(int id) {
        Intent i = new Intent(this, EditorActivity.class);
        i.putExtra("id", id);
        startActivity(i);
    }

    private void createNote() {
        final Link l = Conn.link();
        if (l == null) return;
        Conn.run(new Job() {
            int id;
            public void work() throws Exception { id = l.noteNew(""); }
            public void done() { open(id); }
            public void fail(Exception e) { Ui.toast(NotesActivity.this, "Не удалось создать: " + Ui.err(e)); }
        });
    }

    private void menu(final int id) {
        new AlertDialog.Builder(this).setItems(new String[]{"Переименовать", "Удалить"}, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { if (w == 0) rename(id); else delete(id); }
        }).show();
    }

    private void rename(final int id) {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setHint("Название заметки");
        new AlertDialog.Builder(this).setTitle("Переименовать").setView(et)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        final String n = et.getText().toString();
                        Conn.run(new Job() {
                            public void work() throws Exception { Conn.link().noteRename(id, n); }
                            public void done() { load(); }
                            public void fail(Exception e) { Ui.toast(NotesActivity.this, Ui.err(e)); }
                        });
                    }
                }).setNegativeButton("Отмена", null).show();
    }

    private void delete(final int id) {
        new AlertDialog.Builder(this).setTitle("Удалить заметку?")
                .setPositiveButton("Удалить", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        Conn.run(new Job() {
                            public void work() throws Exception { Conn.link().noteDelete(id); }
                            public void done() { load(); }
                            public void fail(Exception e) { Ui.toast(NotesActivity.this, Ui.err(e)); }
                        });
                    }
                }).setNegativeButton("Отмена", null).show();
    }
}
