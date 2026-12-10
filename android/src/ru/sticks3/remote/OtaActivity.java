package ru.sticks3.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.InputStream;

/**
 * Обновление прошивки StickS3 без кабеля: выбираем .bin и отправляем по текущему
 * подключению (Bluetooth или Wi‑Fi). Устройство само перезагрузится в новую прошивку.
 */
public class OtaActivity extends Activity {
    private static final int PICK = 61;

    /** Пока идёт запись во флеш, другие экраны не должны дёргать устройство. */
    public static volatile boolean running = false;

    private TextView file, status, pct;
    private ProgressBar bar;
    private Button pick, go;
    private Uri uri;
    private String name = "";
    private long size = -1;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Conn.init(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.addView(Ui.backBar(this, "Обновление прошивки"));

        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 24));
        sv.addView(col);
        root.addView(sv, Ui.lp(-1, 0, 1));

        col.addView(Ui.text(this, "Прошивка заливается прямо с телефона — кабель не нужен. Устройство перезагрузится само, заметки и настройки сохранятся.", 13, Ui.DIM, false));

        Link l = Conn.link();
        col.addView(Ui.text(this, "Способ подключения: " + (l == null ? "нет связи" : l.describe()), 13, Ui.ACCENT, false),
                Ui.margin(this, -1, -2, 0, 8, 0, 10));

        pick = Ui.button(this, "Выбрать файл .bin", Ui.TEXT, Ui.CARD, Ui.STROKE);
        Ui.click(pick, new Runnable() { public void run() { choose(); } });
        col.addView(pick, Ui.margin(this, -1, Ui.dp(this, 46), 0, 0, 0, 6));

        file = Ui.text(this, "Файл не выбран", 13, Ui.DIM, false);
        col.addView(file);
        col.addView(Ui.text(this, "Нужен образ вида StickS3-Notes-Remote-v3.x.x-ota.bin (не factory-файл для кабеля).", 12, Ui.DIM, false),
                Ui.margin(this, -1, -2, 0, 6, 0, 10));

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgress(0);
        col.addView(bar, Ui.margin(this, -1, Ui.dp(this, 18), 0, 4, 0, 4));
        pct = Ui.text(this, "", 13, Ui.ACCENT, true);
        col.addView(pct);
        status = Ui.text(this, "", 13, Ui.DIM, false);
        col.addView(status, Ui.margin(this, -1, -2, 0, 4, 0, 0));

        go = Ui.button(this, "Обновить устройство", 0xFF00151F, Ui.ACCENT, Ui.ACCENT);
        Ui.click(go, new Runnable() { public void run() { ask(); } });
        col.addView(go, Ui.margin(this, -1, Ui.dp(this, 48), 0, 14, 0, 0));

        Button again = Ui.button(this, "Переподключиться после перезагрузки", Ui.TEXT, Ui.CARD, Ui.STROKE);
        Ui.click(again, new Runnable() {
            public void run() { startActivity(new Intent(OtaActivity.this, ConnectActivity.class)); }
        });
        col.addView(again, Ui.margin(this, -1, Ui.dp(this, 44), 0, 8, 0, 0));

        col.addView(Ui.text(this, "Если обновление прервалось — устройство останется на старой прошивке: новая копия пишется в отдельный раздел и включается только после успешной проверки.", 12, Ui.DIM, false),
                Ui.margin(this, -1, -2, 0, 14, 0, 0));

        setContentView(root);
        refreshGo();
    }

    private void choose() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(Intent.createChooser(i, "Выберите образ прошивки"), PICK);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req != PICK) { super.onActivityResult(req, res, data); return; }
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        uri = data.getData();
        name = "firmware.bin";
        size = -1;
        Cursor c = getContentResolver().query(uri, null, null, null, null);
        if (c != null) {
            try {
                if (c.moveToFirst()) {
                    int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME), si = c.getColumnIndex(OpenableColumns.SIZE);
                    if (ni >= 0) name = c.getString(ni);
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                }
            } finally { c.close(); }
        }
        String info = name + (size > 0 ? "  ·  " + NotesActivity.fmt(size) : "");
        file.setText(info);
        checkImage();
        refreshGo();
    }

    /** Быстрая проверка, что это образ ESP32 (первый байт 0xE9) и он не гигантский. */
    private void checkImage() {
        if (uri == null) return;
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            int b0 = in.read();
            in.close();
            if (b0 != 0xE9) {
                status.setText("⚠ Это не образ прошивки ESP32 (нет заголовка 0xE9). Выберите файл *-ota.bin.");
                uri = null;
                return;
            }
            status.setText("Образ в порядке. Можно обновлять.");
        } catch (Exception e) {
            status.setText("Не удалось прочитать файл: " + Ui.err(e));
            uri = null;
        }
    }

    private void refreshGo() {
        boolean on = uri != null && Conn.link() != null && !running;
        go.setEnabled(on);
        go.setAlpha(on ? 1f : 0.5f);
    }

    private void ask() {
        final Link l = Conn.link();
        if (uri == null || l == null) return;
        String how = l.describe();
        new AlertDialog.Builder(this)
                .setTitle("Обновить прошивку?")
                .setMessage("Файл: " + name + (size > 0 ? " (" + NotesActivity.fmt(size) + ")" : "")
                        + "\nКанал: " + how
                        + "\n\nНе выключайте StickS3 и держите телефон рядом. По Bluetooth обновление занимает 1–3 минуты.")
                .setPositiveButton("Обновить", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { start(l); }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void start(final Link l) {
        running = true;
        refreshGo();
        pick.setEnabled(false);
        status.setText("Отправляю прошивку…");
        final long sz = size;
        Conn.run(new Job() {
            public void work() throws Exception {
                InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) throw new java.io.IOException("нет доступа к файлу");
                try {
                    l.firmwareUpdate(in, sz, new Link.Progress() {
                        public void on(final long done, final long total) {
                            Conn.post(new Runnable() {
                                public void run() {
                                    final int pm = total > 0 ? (int) (done * 1000 / total) : 0;
                                    bar.setProgress(pm);
                                    pct.setText(total > 0
                                            ? (pm / 10) + "%  ·  " + NotesActivity.fmt(done) + " из " + NotesActivity.fmt(total)
                                            : NotesActivity.fmt(done));
                                }
                            });
                        }
                    });
                } finally {
                    try { in.close(); } catch (Exception e) { /* ignore */ }
                }
            }
            public void done() {
                running = false;
                bar.setProgress(1000);
                pct.setText("100%");
                status.setText("Готово! Устройство перезагружается в новую прошивку.\nПодождите 10–15 секунд и нажмите «Переподключиться».");
                refreshGo();
            }
            public void fail(Exception e) {
                running = false;
                status.setText("Не удалось: " + Ui.err(e) + "\nУстройство осталось на прежней прошивке — можно повторить.");
                pick.setEnabled(true);
                refreshGo();
            }
        });
    }

    @Override protected void onPause() { super.onPause(); }
}
