package ru.sticks3.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONObject;

/** Настройки устройства: поворот экрана, Wi‑Fi (своя точка / домашняя сеть), Bluetooth, яркость. */
public class SettingsActivity extends Activity {
    private LinearLayout col;
    private TextView info;
    private EditText ssid, pass;
    private boolean loaded = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Conn.init(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.addView(Ui.backBar(this, "Настройки устройства"));
        ScrollView sv = new ScrollView(this);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 24));
        sv.addView(col);
        root.addView(sv, Ui.lp(-1, 0, 1));
        info = Ui.text(this, "Загрузка…", 13, Ui.DIM, false);
        col.addView(info);
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        final Link l = Conn.link();
        if (l == null) { info.setText("Нет подключения. Вернитесь и подключитесь к устройству."); return; }
        Conn.run(new Job() {
            JSONObject s;
            public void work() throws Exception { s = l.state(); }
            public void done() { build(s); }
            public void fail(Exception e) { info.setText("Не удалось прочитать настройки: " + Ui.err(e)); }
        });
    }

    private void apply(final String kv, final String okMsg) {
        final Link l = Conn.link();
        if (l == null) return;
        Conn.run(new Job() {
            public void work() throws Exception { l.setKV(kv); }
            public void done() { if (okMsg != null) Ui.toast(SettingsActivity.this, okMsg); }
            public void fail(Exception e) { Ui.toast(SettingsActivity.this, "Связь прервана: " + Ui.err(e)); }
        });
    }

    private void section(String t) {
        col.addView(Ui.text(this, t, 12, Ui.DIM, true), Ui.margin(this, -1, -2, 0, 18, 0, 4));
    }

    private void build(JSONObject s) {
        col.removeAllViews();
        loaded = true;
        int rotMode = s.optInt("rotmode", 0);
        section("ПОВОРОТ ЭКРАНА");
        new Ui.Chips(this, col, new String[]{"0°", "90°", "180°", "270°", "Авто"}, rotMode) {
            public void pick(int i) { apply("rot=" + (i == 4 ? "auto" : String.valueOf(i)) + "\n", null); }
        };
        col.addView(Ui.text(this, "«Авто» — экран сам поворачивается по акселерометру. Если поворачивается наоборот — включите инверсию.", 12, Ui.DIM, false));
        new Ui.Chips(this, col, new String[]{"Авто: обычное", "Авто: инверсия"}, s.optInt("rinv", 0)) {
            public void pick(int i) { apply("rinv=" + i + "\n", null); }
        };

        section("BLUETOOTH");
        new Ui.Chips(this, col, new String[]{"Выключен", "Включён"}, s.optInt("ble", 1)) {
            public void pick(int i) { apply("ble=" + i + "\n", null); }
        };
        new Ui.Chips(this, col, new String[]{"Без PIN", "Сопряжение по PIN"}, s.optInt("blesec", 1)) {
            public void pick(int i) {
                apply("blesec=" + i + "\n", "Устройство перезагрузится — подключитесь заново");
            }
        };
        Button forget = Ui.button(this, "Забыть сопряжения на устройстве", Ui.DANGER, Ui.CARD, 0xFF4A1D24);
        Ui.click(forget, new Runnable() { public void run() { apply("act=bleforget\n", "Готово"); } });
        col.addView(forget, Ui.margin(this, -1, Ui.dp(this, 44), 0, 0, 0, 0));

        section("WI‑FI");
        new Ui.Chips(this, col, new String[]{"Выкл", "Своя точка", "Домашняя сеть"}, s.optInt("wmode", 1)) {
            public void pick(int i) { apply("wmode=" + i + "\n", "Wi‑Fi переключается — связь по Wi‑Fi может прерваться"); }
        };
        col.addView(Ui.text(this, "«Домашняя сеть»: StickS3 подключится к вашему роутеру (если не получится за 15 с — включит свою точку StickS3-Notes). Телефон должен быть в той же сети.", 12, Ui.DIM, false));
        ssid = field("Имя сети (SSID)", s.optString("home", ""), false);
        pass = field("Пароль сети", "", true);
        Button save = Ui.button(this, "Сохранить и подключиться к сети", 0xFF00151F, Ui.ACCENT, Ui.ACCENT);
        Ui.click(save, new Runnable() {
            public void run() {
                String n = ssid.getText().toString();
                if (n.length() == 0) { Ui.toast(SettingsActivity.this, "Введите имя сети"); return; }
                apply("ssid=" + n.replace("\n", " ") + "\nwpass=" + pass.getText().toString().replace("\n", " ") + "\nwmode=2\n",
                        "Сохранено. Адрес появится в меню StickS3 → «Сеть и сопряжение»");
            }
        });
        col.addView(save, Ui.margin(this, -1, Ui.dp(this, 46), 0, 6, 0, 0));

        section("ЯРКОСТЬ");
        int br = s.optInt("bright", 80);
        int sel = Math.max(0, Math.min(4, (br - 10) / 20));
        new Ui.Chips(this, col, new String[]{"20%", "40%", "60%", "80%", "100%"}, sel) {
            public void pick(int i) { apply("bright=" + (20 + i * 20) + "\n", null); }
        };

        section("НОЧНОЙ РЕЖИМ И ЗАТУХАНИЕ");
        new Ui.Chips(this, col, new String[]{"Выкл", "Авто по часам", "Всегда"}, s.optInt("night", 0)) {
            public void pick(int i) { apply("night=" + i + "\n", null); }
        };
        col.addView(Ui.text(this, "«Авто» берёт время с телефона при подключении. Ночью экран светит мягче и не слепит.", 12, Ui.DIM, false));
        final EditText nStart = numField("Начало, час", s.optInt("nstart", 22));
        final EditText nEnd = numField("Конец, час", s.optInt("nend", 7));
        final EditText nBright = numField("Яркость ночью, %", s.optInt("nbright", 12));
        Button saveNight = Ui.button(this, "Сохранить время и яркость ночи", Ui.TEXT, Ui.CARD, Ui.STROKE);
        Ui.click(saveNight, new Runnable() {
            public void run() {
                apply("nstart=" + clamp(nStart, 0, 23) + "\nnend=" + clamp(nEnd, 0, 23)
                        + "\nnbright=" + clamp(nBright, 1, 100) + "\n", "Сохранено");
            }
        });
        col.addView(saveNight, Ui.margin(this, -1, Ui.dp(this, 44), 0, 6, 0, 0));

        col.addView(Ui.text(this, "Погасить подсветку после простоя:", 13, Ui.DIM, false), Ui.margin(this, -1, -2, 0, 10, 0, 0));
        int ds = s.optInt("dimsec", 30);
        int dimSel = 0;
        int[] dimOpts = {0, 30, 60, 120, 300};
        for (int i = 0; i < dimOpts.length; i++) if (dimOpts[i] == ds) dimSel = i;
        new Ui.Chips(this, col, new String[]{"Не гасить", "30 с", "1 мин", "2 мин", "5 мин"}, dimSel) {
            public void pick(int i) {
                int[] v = {0, 30, 60, 120, 300};
                apply("dimsec=" + v[i] + "\n", null);
            }
        };
        final EditText dBright = numField("Яркость затухания, %", s.optInt("dbright", 5));
        Button saveDim = Ui.button(this, "Сохранить яркость затухания", Ui.TEXT, Ui.CARD, Ui.STROKE);
        Ui.click(saveDim, new Runnable() {
            public void run() { apply("dbright=" + clamp(dBright, 1, 100) + "\n", "Сохранено"); }
        });
        col.addView(saveDim, Ui.margin(this, -1, Ui.dp(this, 44), 0, 6, 0, 0));

        section("ОБНОВЛЕНИЕ ПРОШИВКИ");
        col.addView(Ui.text(this, "Прошивку можно залить с телефона по текущему подключению — без кабеля. Устройство перезагрузится само, заметки и настройки сохранятся.", 12, Ui.DIM, false));
        Button ota = Ui.button(this, "Обновить прошивку…", 0xFF00151F, Ui.ACCENT, Ui.ACCENT);
        Ui.click(ota, new Runnable() {
            public void run() { startActivity(new Intent(SettingsActivity.this, OtaActivity.class)); }
        });
        col.addView(ota, Ui.margin(this, -1, Ui.dp(this, 46), 0, 8, 0, 0));

        section("УСТРОЙСТВО");
        StringBuilder sb = new StringBuilder();
        sb.append("Прошивка ").append(s.optString("fw")).append("\nBluetooth: ").append(s.optString("blename"));
        sb.append("\nАдрес: ").append(s.optString("ip"));
        if (s.optInt("sta", 0) == 1) sb.append(" (домашняя сеть ").append(s.optString("home")).append(")");
        sb.append("\nЭкран ").append(s.optInt("w")).append("×").append(s.optInt("h")).append(", батарея ").append(s.optInt("batt")).append("%");
        sb.append("\nПамять: свободно ").append(s.optLong("free") / 1024).append(" КБ из ").append(s.optLong("total") / 1024).append(" КБ");
        sb.append("\nОЗУ свободно: ").append(s.optLong("heap") / 1024).append(" КБ");
        if (s.optInt("uf", 1) == 0) sb.append("\n⚠ Шрифт Unicode не прошит (нужен ufont.bin) — иероглифы и эмодзи не отобразятся");
        col.addView(Ui.text(this, sb.toString(), 13, Ui.TEXT, false));

        Button reboot = Ui.button(this, "Перезагрузить устройство", Ui.TEXT, Ui.CARD, Ui.STROKE);
        Ui.click(reboot, new Runnable() { public void run() { apply("act=reboot\n", "Перезагрузка…"); } });
        col.addView(reboot, Ui.margin(this, -1, Ui.dp(this, 44), 0, 10, 0, 0));
        Button other = Ui.button(this, "Сменить устройство / способ подключения", Ui.ACCENT, Ui.CARD, Ui.STROKE);
        Ui.click(other, new Runnable() {
            public void run() { startActivity(new Intent(SettingsActivity.this, ConnectActivity.class)); }
        });
        col.addView(other, Ui.margin(this, -1, Ui.dp(this, 44), 0, 8, 0, 0));
    }

    private EditText field(String hint, String value, boolean secret) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(value);
        e.setHint(hint);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.DIM);
        e.setInputType(secret ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD) : InputType.TYPE_CLASS_TEXT);
        e.setBackground(Ui.bg(0xFF08111A, Ui.STROKE, 10, this));
        e.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        col.addView(e, Ui.margin(this, -1, -2, 0, 6, 0, 0));
        return e;
    }

    /** Числовое поле в общем ряду (не на всю ширину). */
    private EditText numField(String hint, int value) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(String.valueOf(value));
        e.setHint(hint);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.DIM);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setBackground(Ui.bg(0xFF08111A, Ui.STROKE, 10, this));
        e.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        col.addView(e, Ui.margin(this, -1, Ui.dp(this, 44), 0, 4, 0, 0));
        return e;
    }

    private static int clamp(EditText e, int lo, int hi) {
        int v;
        try {
            v = Integer.parseInt(e.getText().toString().trim());
        } catch (Exception x) {
            v = lo;
        }
        return Math.max(lo, Math.min(hi, v));
    }
}
