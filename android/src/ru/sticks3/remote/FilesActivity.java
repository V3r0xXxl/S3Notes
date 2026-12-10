package ru.sticks3.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Файлы на устройстве: загрузка с телефона, скачивание, удаление. Работает по Wi‑Fi и по Bluetooth. */
public class FilesActivity extends Activity {
    private static final int PICK = 41, SAVE = 42;
    private final List<JSONObject> items = new ArrayList<JSONObject>();
    private ListView list;
    private BaseAdapter adapter;
    private TextView info, progress;
    private String pendingName;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Conn.init(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        LinearLayout head = Ui.backBar(this, "Файлы");
        Button up = Ui.button(this, "Загрузить", Ui.ACCENT, Ui.CARD, Ui.STROKE);
        Ui.click(up, new Runnable() {
            public void run() {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.setType("*/*");
                i.addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(Intent.createChooser(i, "Выберите файл"), PICK);
            }
        });
        head.addView(up);
        root.addView(head);
        info = Ui.text(this, "", 12, Ui.DIM, false);
        info.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 4));
        root.addView(info);
        progress = Ui.text(this, "", 12, Ui.ACCENT, false);
        progress.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), Ui.dp(this, 4));
        root.addView(progress);

        list = new ListView(this);
        list.setDivider(null);
        adapter = new BaseAdapter() {
            public int getCount() { return items.size(); }
            public Object getItem(int i) { return items.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View v, ViewGroup p) {
                Activity ctx = FilesActivity.this;
                LinearLayout row = new LinearLayout(ctx);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 14), Ui.dp(ctx, 12));
                JSONObject o = items.get(i);
                LinearLayout col = new LinearLayout(ctx);
                col.setOrientation(LinearLayout.VERTICAL);
                TextView t = Ui.text(ctx, o.optString("name", "file"), 15, Ui.TEXT, false);
                t.setSingleLine(true);
                col.addView(t);
                col.addView(Ui.text(ctx, NotesActivity.fmt(o.optLong("size", 0)), 11, Ui.DIM, false));
                row.addView(col, Ui.lp(0, -2, 1));
                row.addView(Ui.text(ctx, "↓", 18, Ui.ACCENT, true));
                row.setBackgroundColor(i % 2 == 0 ? 0xFF0F1A24 : Ui.BG);
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) { download(items.get(pos).optString("name")); }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) { confirmDelete(items.get(pos).optString("name")); return true; }
        });
        root.addView(list, Ui.lp(-1, 0, 1));
        TextView hint = Ui.text(this, "Нажмите на файл — скачать. Долгое нажатие — удалить.", 12, Ui.DIM, false);
        hint.setPadding(Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 14), Ui.dp(this, 12));
        root.addView(hint);
        setContentView(root);
    }

    @Override protected void onResume() { super.onResume(); load(); }

    private void load() {
        final Link l = Conn.link();
        if (l == null) { info.setText("Нет подключения"); return; }
        Conn.run(new Job() {
            final List<JSONObject> tmp = new ArrayList<JSONObject>();
            long free, total;
            public void work() throws Exception {
                JSONObject j = l.files();
                free = j.optLong("free");
                total = j.optLong("total");
                JSONArray a = j.optJSONArray("files");
                if (a != null) for (int i = 0; i < a.length(); i++) tmp.add(a.getJSONObject(i));
            }
            public void done() {
                items.clear();
                items.addAll(tmp);
                adapter.notifyDataSetChanged();
                info.setText("Свободно " + NotesActivity.fmt(free) + " из " + NotesActivity.fmt(total) + (items.isEmpty() ? " · файлов нет" : ""));
            }
            public void fail(Exception e) { info.setText("Нет связи: " + Ui.err(e)); }
        });
    }

    private void setProgress(final String what, final long done, final long total) {
        Conn.post(new Runnable() {
            public void run() {
                progress.setText(total > 0 ? what + " " + (done * 100 / total) + "%" : what + " " + NotesActivity.fmt(done));
            }
        });
    }

    // ---------- загрузка на устройство ----------
    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (req == PICK) upload(uri);
        else if (req == SAVE) saveTo(uri);
    }

    private void upload(final Uri uri) {
        final Link l = Conn.link();
        if (l == null) return;
        String n = "file";
        long sz = -1;
        Cursor c = getContentResolver().query(uri, null, null, null, null);
        if (c != null) {
            try {
                if (c.moveToFirst()) {
                    int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME), si = c.getColumnIndex(OpenableColumns.SIZE);
                    if (ni >= 0) n = c.getString(ni);
                    if (si >= 0 && !c.isNull(si)) sz = c.getLong(si);
                }
            } finally { c.close(); }
        }
        final String name = n;
        final long size = sz;
        Conn.run(new Job() {
            public void work() throws Exception {
                InputStream in = getContentResolver().openInputStream(uri);
                try {
                    l.fileUpload(name, in, size, new Link.Progress() { public void on(long d, long t) { setProgress("Загрузка…", d, t); } });
                } finally { if (in != null) in.close(); }
            }
            public void done() { progress.setText(""); Ui.toast(FilesActivity.this, "Загружено: " + name); load(); }
            public void fail(Exception e) { progress.setText(""); Ui.toast(FilesActivity.this, "Ошибка: " + Ui.err(e)); load(); }
        });
    }

    // ---------- скачивание ----------
    private void download(String name) {
        pendingName = name;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(i, SAVE);
    }

    private void saveTo(final Uri uri) {
        final Link l = Conn.link();
        final String name = pendingName;
        if (l == null || name == null) return;
        Conn.run(new Job() {
            public void work() throws Exception {
                OutputStream out = getContentResolver().openOutputStream(uri);
                try {
                    l.fileDownload(name, out, new Link.Progress() { public void on(long d, long t) { setProgress("Скачивание…", d, t); } });
                } finally { if (out != null) out.close(); }
            }
            public void done() { progress.setText(""); Ui.toast(FilesActivity.this, "Сохранено"); }
            public void fail(Exception e) { progress.setText(""); Ui.toast(FilesActivity.this, "Ошибка: " + Ui.err(e)); }
        });
    }

    private void confirmDelete(final String name) {
        new AlertDialog.Builder(this).setTitle("Удалить «" + name + "»?")
                .setPositiveButton("Удалить", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        Conn.run(new Job() {
                            public void work() throws Exception { Conn.link().fileDelete(name); }
                            public void done() { load(); }
                            public void fail(Exception e) { Ui.toast(FilesActivity.this, Ui.err(e)); }
                        });
                    }
                }).setNegativeButton("Отмена", null).show();
    }
}
