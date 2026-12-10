package ru.sticks3.remote;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Главный экран: зеркало экрана StickS3 + кнопки пульта. Работает и по Bluetooth, и по Wi‑Fi. */
public class MainActivity extends Activity {
    private ImageView screen;
    private TextView status;
    private Bitmap bmp;
    private int lastNo = -1;
    private boolean refreshing = false, active = false, connecting = false, asked = false;
    private String info = "";

    private final Runnable tick = new Runnable() { public void run() { refresh(); } };
    private final Runnable refreshNow = new Runnable() { public void run() { Conn.cancel(tick); refresh(); } };

    private final Conn.LostListener lostL = new Conn.LostListener() {
        public void onLost(Link l) {
            if (!active) return;
            setStatus("Связь потеряна — переподключаюсь…", false);
            Conn.postDelayed(new Runnable() { public void run() { autoConnect(); } }, 1500);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Conn.init(this);
        build();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
        if (bmp != null) showBitmap();
        setStatus(info, Conn.link() != null);
    }

    private Button key(String label, final String k, float sp) {
        Button b = Ui.button(this, label, Ui.TEXT, Ui.CARD, Ui.STROKE);
        b.setTextSize(sp);
        Ui.click(b, new Runnable() { public void run() { send(k); } });
        return b;
    }

    private void build() {
        boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        getWindow().setStatusBarColor(0xFF0E1A26);
        getWindow().setNavigationBarColor(Ui.BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        // шапка
        LinearLayout head = Ui.row(this);
        head.setBackgroundColor(0xFF0E1A26);
        head.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(Ui.text(this, "StickS3", 19, Ui.TEXT, true));
        status = Ui.text(this, "", 12, Ui.DIM, false);
        status.setSingleLine(true);
        titles.addView(status);
        head.addView(titles, Ui.lp(0, -2, 1));
        Button notes = Ui.button(this, "Заметки", Ui.ACCENT, 0, 0);
        Ui.click(notes, new Runnable() { public void run() { go(NotesActivity.class); } });
        Button files = Ui.button(this, "Файлы", Ui.ACCENT, 0, 0);
        Ui.click(files, new Runnable() { public void run() { go(FilesActivity.class); } });
        Button quick = Ui.button(this, "🎤", Ui.ACCENT, 0, 0);
        quick.setTextSize(18);
        Ui.click(quick, new Runnable() {
            public void run() { startActivity(quickNoteIntent(true)); }
        });
        Button set = Ui.button(this, "⚙", Ui.ACCENT, 0, 0);
        set.setTextSize(20);
        Ui.click(set, new Runnable() { public void run() { go(SettingsActivity.class); } });
        head.addView(notes);
        head.addView(files);
        head.addView(quick);
        head.addView(set);
        root.addView(head);

        // экран устройства
        screen = new ImageView(this);
        screen.setScaleType(ImageView.ScaleType.FIT_CENTER);
        screen.setBackground(Ui.bg(0xFF000000, Ui.STROKE, 14, this));
        screen.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));

        // кнопки
        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 10));
        LinearLayout r1 = Ui.row(this), r2 = Ui.row(this), r3 = Ui.row(this), r4 = Ui.row(this), r5 = Ui.row(this), r6 = Ui.row(this);
        int h = Ui.dp(this, 50);
        r1.addView(new View(this), Ui.lp(0, h, 1));
        r1.addView(key("▲", "up", 20), w1(h));
        r1.addView(new View(this), Ui.lp(0, h, 1));
        r2.addView(key("◀", "left", 20), w1(h));
        Button ok = key("OK", "ok", 16);
        ok.setTextColor(Ui.ACCENT);
        ok.setBackground(Ui.bg(0xFF0F3A4D, Ui.ACCENT, 12, this));
        r2.addView(ok, w1(h));
        r2.addView(key("▶", "right", 20), w1(h));
        r3.addView(new View(this), Ui.lp(0, h, 1));
        r3.addView(key("▼", "down", 20), w1(h));
        r3.addView(new View(this), Ui.lp(0, h, 1));
        r4.addView(key("Назад", "back", 14), w1(h));
        r4.addView(key("Меню", "menu", 14), w1(h));
        r4.addView(key("Новая", "new", 14), w1(h));
        r5.addView(key("⟳ Повернуть экран", "rot", 14), w1(h));
        r5.addView(key("Авто-поворот", "rotauto", 14), w1(h));
        r6.addView(key("＋ Быстрая заметка", "quick", 14), w1(h));
        r6.addView(key("🎤 Голос", "voice", 14), w1(h));
        pad.addView(r1); pad.addView(r2); pad.addView(r3); pad.addView(r4); pad.addView(r5); pad.addView(r6);

        Button conn = Ui.button(this, "Сменить подключение", Ui.DIM, 0, 0);
        conn.setTextSize(13);
        Ui.click(conn, new Runnable() { public void run() { go(ConnectActivity.class); } });
        pad.addView(conn, Ui.margin(this, -1, Ui.dp(this, 40), 0, 2, 0, 0));

        if (land) {
            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.HORIZONTAL);
            body.addView(screen, lpW(1.1f));
            ScrollView sv = new ScrollView(this);
            sv.addView(pad);
            body.addView(sv, lpW(1f));
            root.addView(body, Ui.lp(-1, 0, 1));
        } else {
            LinearLayout.LayoutParams sp = Ui.lp(-1, 0, 1);
            sp.setMargins(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 4));
            root.addView(screen, sp);
            root.addView(pad, new LinearLayout.LayoutParams(-1, -2));
        }
        setContentView(root);
    }

    private LinearLayout.LayoutParams w1(int h) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, h, 1);
        p.setMargins(Ui.dp(this, 4), Ui.dp(this, 3), Ui.dp(this, 4), Ui.dp(this, 3));
        return p;
    }

    private LinearLayout.LayoutParams lpW(float w) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, w);
        p.setMargins(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        return p;
    }

    private void go(Class<?> c) { startActivity(new Intent(this, c)); }

    private Intent quickNoteIntent(boolean voice) {
        Intent i = new Intent(this, QuickNoteActivity.class);
        i.putExtra("voice", voice);
        return i;
    }

    /** Отправляем на устройство текущее время телефона: по нему включается ночной режим «авто». */
    private void syncTime() {
        final Link l = Conn.link();
        if (l == null) return;
        Conn.run(new Job() {
            public void work() throws Exception {
                long tz = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000;
                l.setKV("time=" + (System.currentTimeMillis() / 1000 + tz) + "\n");
            }
            public void done() { }
            public void fail(Exception e) { }
        });
    }

    private void setStatus(String s, boolean ok) {
        info = s;
        if (status == null) return;
        status.setText(s);
        status.setTextColor(ok ? Ui.OK : Ui.DIM);
    }

    // ---------- жизненный цикл ----------
    @Override protected void onResume() {
        super.onResume();
        active = true;
        Conn.setLostListener(lostL);
        Conn.bindWifiNow();
        if (Conn.link() == null) autoConnect();
        else startLink();
    }

    @Override protected void onPause() {
        super.onPause();
        active = false;
        Conn.cancel(tick);
        Link l = Conn.link();
        if (l != null) l.setFrameListener(null);
    }

    private void startLink() {
        final Link l = Conn.link();
        if (l == null) return;
        setStatus(l.describe(), true);
        l.setFrameListener(new Link.FrameListener() {
            public void onFrame(int no) { if (no != lastNo) Conn.post(refreshNow); }
        });
        lastNo = -1;
        Conn.cancel(tick);
        refreshing = false;
        syncTime();
        QuickNoteWidget.updateAll(this);
        refresh();
    }

    private void autoConnect() {
        if (connecting || !active) return;
        if (Conn.lastKind().length() == 0 || !ConnectActivity.hasPerms(this)) {
            if (!asked) { asked = true; go(ConnectActivity.class); }
            else setStatus("Не подключено — нажмите «Сменить подключение»", false);
            return;
        }
        connecting = true;
        setStatus("Подключаюсь…", false);
        Conn.run(new Job() {
            public void work() throws Exception {
                Conn.reconnectLast(new Link.Status() {
                    public void on(final String t) { Conn.post(new Runnable() { public void run() { setStatus(t, false); } }); }
                });
            }
            public void done() { connecting = false; if (active) startLink(); }
            public void fail(Exception e) {
                connecting = false;
                setStatus("Нет подключения: " + Ui.err(e), false);
                if (!asked && active) { asked = true; go(ConnectActivity.class); }
                else if (active) Conn.postDelayed(new Runnable() { public void run() { if (Conn.link() == null) autoConnect(); } }, 6000);
            }
        });
    }

    // ---------- экран устройства ----------
    private void schedule(long ms) {
        Conn.cancel(tick);
        if (active) Conn.postDelayed(tick, ms);
    }

    private void refresh() {
        if (!active || refreshing) return;
        if (OtaActivity.running) return;                       // идёт запись прошивки — не мешаем
        final Link l = Conn.link();
        if (l == null) return;
        refreshing = true;
        Conn.run(new Job() {
            Proto.Screen s;
            public void work() throws Exception { s = l.screen(lastNo); }
            public void done() {
                refreshing = false;
                if (s != null && !s.same() && s.px != null) {
                    if (bmp == null || bmp.getWidth() != s.w || bmp.getHeight() != s.h)
                        bmp = Bitmap.createBitmap(s.w, s.h, Bitmap.Config.ARGB_8888);
                    bmp.setPixels(s.px, 0, s.w, 0, 0, s.w, s.h);
                    showBitmap();
                }
                if (s != null) lastNo = s.no;
                schedule("ble".equals(l.kind()) ? 4000 : 350);
            }
            public void fail(Exception e) {
                refreshing = false;
                if (Conn.link() != null) { setStatus("Нет ответа: " + Ui.err(e), false); schedule(2500); }
            }
        });
    }

    private void showBitmap() {
        BitmapDrawable d = new BitmapDrawable(getResources(), bmp);
        d.setFilterBitmap(false);                      // чёткие пиксели без размытия
        screen.setImageDrawable(d);
    }

    private void send(final String k) {
        if ("quick".equals(k)) { startActivity(quickNoteIntent(false)); return; }
        if ("voice".equals(k)) { startActivity(quickNoteIntent(true)); return; }
        final Link l = Conn.link();
        if (l == null) { autoConnect(); return; }
        Conn.run(new Job() {
            public void work() throws Exception { l.key(k); }
            public void done() { Conn.postDelayed(refreshNow, 120); }
            public void fail(Exception e) { Ui.toast(MainActivity.this, Ui.err(e)); }
        });
    }
}
