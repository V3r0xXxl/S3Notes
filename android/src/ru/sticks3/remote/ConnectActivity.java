package ru.sticks3.remote;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelUuid;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Подключение к StickS3: Bluetooth (поиск и сопряжение по PIN) или Wi‑Fi (адрес, поиск в сети, точка StickS3-Notes). */
public class ConnectActivity extends Activity {
    private static final int REQ_PERM = 7;

    private LinearLayout devices;
    private TextView btStatus, wifiStatus;
    private EditText host;
    private Button scanBtn;
    private BluetoothLeScanner scanner;
    private boolean scanning = false, busy = false;
    private final Set<String> seen = new HashSet<String>();
    private Discover discover;

    /** Нужные разрешения для Bluetooth на этой версии Android. */
    static String[] perms() {
        if (Build.VERSION.SDK_INT >= 31)
            return new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        if (Build.VERSION.SDK_INT >= 23)
            return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        return new String[0];
    }

    static boolean hasPerms(Context c) {
        for (String p : perms()) if (c.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Conn.init(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.addView(Ui.backBar(this, "Подключение"));

        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 20));
        sv.addView(col);
        root.addView(sv, Ui.lp(-1, 0, 1));

        // ---- Bluetooth ----
        col.addView(Ui.text(this, "BLUETOOTH", 12, Ui.DIM, true));
        col.addView(Ui.text(this, "Как у Flipper: включите питание StickS3, нажмите «Искать», выберите устройство. При первом подключении на экране StickS3 появится PIN — введите его в окне телефона.", 13, Ui.DIM, false),
                Ui.margin(this, -1, -2, 0, 4, 0, 8));
        scanBtn = Ui.button(this, "Искать устройства", 0xFF00151F, Ui.ACCENT, Ui.ACCENT);
        Ui.click(scanBtn, new Runnable() { public void run() { toggleScan(); } });
        col.addView(scanBtn, Ui.margin(this, -1, Ui.dp(this, 46), 0, 0, 0, 6));
        btStatus = Ui.text(this, "", 13, Ui.DIM, false);
        col.addView(btStatus);
        devices = new LinearLayout(this);
        devices.setOrientation(LinearLayout.VERTICAL);
        col.addView(devices, Ui.margin(this, -1, -2, 0, 4, 0, 0));

        // ---- Wi-Fi ----
        col.addView(Ui.text(this, "WI‑FI", 12, Ui.DIM, true), Ui.margin(this, -1, -2, 0, 22, 0, 0));
        col.addView(Ui.text(this, "Один и тот же Wi‑Fi: «Найти в сети» или введите адрес из меню StickS3 → «Сеть и сопряжение». Либо подключитесь к точке самого устройства.", 13, Ui.DIM, false),
                Ui.margin(this, -1, -2, 0, 4, 0, 8));
        host = new EditText(this);
        host.setSingleLine(true);
        host.setText(Conn.lastHost());
        host.setTextColor(Ui.TEXT);
        host.setHintTextColor(Ui.DIM);
        host.setHint("Адрес, например 192.168.1.50");
        host.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        host.setBackground(Ui.bg(0xFF08111A, Ui.STROKE, 10, this));
        host.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        col.addView(host, Ui.margin(this, -1, -2, 0, 0, 0, 8));
        LinearLayout wr = Ui.row(this);
        Button go = Ui.button(this, "Подключиться", Ui.TEXT, Ui.CARD, Ui.STROKE);
        Ui.click(go, new Runnable() { public void run() { connectWifi(host.getText().toString()); } });
        Button find = Ui.button(this, "Найти в сети", Ui.TEXT, Ui.CARD, Ui.STROKE);
        Ui.click(find, new Runnable() { public void run() { findInLan(); } });
        wr.addView(go, Ui.lp(0, Ui.dp(this, 46), 1));
        wr.addView(find, Ui.margin(this, 0, Ui.dp(this, 46), 8, 0, 0, 0));
        ((LinearLayout.LayoutParams) find.getLayoutParams()).weight = 1;
        col.addView(wr);
        Button ap = Ui.button(this, "Войти в точку StickS3-Notes", Ui.ACCENT, Ui.CARD, Ui.STROKE);
        Ui.click(ap, new Runnable() { public void run() { joinAp(); } });
        col.addView(ap, Ui.margin(this, -1, Ui.dp(this, 46), 0, 8, 0, 4));
        wifiStatus = Ui.text(this, "", 13, Ui.DIM, false);
        col.addView(wifiStatus);

        setContentView(root);
    }

    @Override protected void onStart() {
        super.onStart();
        if (!hasPerms(this) && perms().length > 0) requestPermissions(perms(), REQ_PERM);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (code == REQ_PERM && !hasPerms(this))
            btStatus.setText("Без разрешения Bluetooth поиск невозможен. Разрешите доступ в настройках приложения.");
    }

    @Override protected void onStop() {
        super.onStop();
        stopScan();
        if (discover != null) discover.stop();
    }

    // ---------- Bluetooth ----------
    private void toggleScan() {
        if (scanning) { stopScan(); return; }
        if (!hasPerms(this)) { requestPermissions(perms(), REQ_PERM); return; }
        BluetoothAdapter a = Conn.btAdapter();
        if (a == null) { btStatus.setText("На этом телефоне нет Bluetooth LE"); return; }
        if (!a.isEnabled()) { btStatus.setText("Включите Bluetooth на телефоне"); return; }
        scanner = a.getBluetoothLeScanner();
        if (scanner == null) { btStatus.setText("Bluetooth не готов — повторите"); return; }
        devices.removeAllViews();
        seen.clear();
        List<ScanFilter> f = new ArrayList<ScanFilter>();
        f.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(BleLink.SVC)).build());
        ScanSettings st = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        try {
            scanner.startScan(f, st, scanCb);
            scanning = true;
            scanBtn.setText("Остановить поиск");
            btStatus.setText(Build.VERSION.SDK_INT < 31 ? "Идёт поиск… (на Android 11 и старше должна быть включена геолокация)" : "Идёт поиск…");
            Conn.postDelayed(new Runnable() { public void run() { if (scanning) stopScan(); } }, 20000);
        } catch (SecurityException e) {
            btStatus.setText("Нет разрешения на поиск Bluetooth");
        }
    }

    private void stopScan() {
        if (!scanning) return;
        scanning = false;
        try { scanner.stopScan(scanCb); } catch (Exception e) { /* ignore */ }
        scanBtn.setText("Искать устройства");
        if (devices.getChildCount() == 0) btStatus.setText("Ничего не найдено. Проверьте, что Bluetooth на StickS3 включён (меню A2 → Bluetooth).");
        else btStatus.setText("Нажмите на устройство, чтобы подключиться. Долгое нажатие — забыть сопряжение.");
    }

    private final ScanCallback scanCb = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult r) {
            BluetoothDevice d = r.getDevice();
            if (!seen.add(d.getAddress())) return;
            String n = null;
            try { n = d.getName(); } catch (SecurityException e) { /* ignore */ }
            if (n == null && r.getScanRecord() != null) n = r.getScanRecord().getDeviceName();
            addDevice(d, n == null ? "StickS3" : n, r.getRssi());
        }

        @Override public void onScanFailed(int code) {
            btStatus.setText("Ошибка поиска (код " + code + ")");
            scanning = false;
            scanBtn.setText("Искать устройства");
        }
    };

    private void addDevice(final BluetoothDevice d, String name, int rssi) {
        Button b = Ui.button(this, name + "   " + d.getAddress() + "   " + rssi + " dBm", Ui.TEXT, Ui.CARD, Ui.STROKE);
        b.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        b.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        Ui.click(b, new Runnable() { public void run() { connectBle(d); } });
        b.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                boolean ok = BleLink.unpair(d);
                Ui.toast(ConnectActivity.this, ok ? "Сопряжение удалено" : "Удалите StickS3 вручную: Настройки → Bluetooth");
                return true;
            }
        });
        devices.addView(b, Ui.margin(this, -1, Ui.dp(this, 52), 0, 4, 0, 0));
    }

    private void connectBle(final BluetoothDevice d) {
        if (busy) return;
        stopScan();
        busy = true;
        final BleLink link = new BleLink(this, d);
        btStatus.setText("Подключение…");
        Conn.run(new Job() {
            public void work() throws Exception {
                link.connect(new Link.Status() {
                    public void on(final String t) { Conn.post(new Runnable() { public void run() { btStatus.setText(t); } }); }
                });
                Conn.set(link);
            }
            public void done() { busy = false; finish(); }
            public void fail(Exception e) {
                busy = false;
                link.close();
                btStatus.setText(Ui.err(e));
                new AlertDialog.Builder(ConnectActivity.this)
                        .setTitle("Не удалось подключиться")
                        .setMessage(Ui.err(e))
                        .setPositiveButton("Забыть сопряжение", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface x, int w) { BleLink.unpair(d); }
                        })
                        .setNegativeButton("Закрыть", null)
                        .show();
            }
        });
    }

    // ---------- Wi-Fi ----------
    private void connectWifi(final String h) {
        if (busy || h.trim().length() == 0) return;
        busy = true;
        wifiStatus.setText("Подключение к " + h.trim() + "…");
        Conn.bindWifiNow();
        final HttpLink link = new HttpLink(h);
        Conn.run(new Job() {
            public void work() throws Exception { link.state(); Conn.set(link); }
            public void done() { busy = false; finish(); }
            public void fail(Exception e) {
                busy = false;
                wifiStatus.setText("Нет связи: " + Ui.err(e) + "\nПроверьте, что телефон и StickS3 в одной сети и Wi‑Fi на устройстве включён.");
            }
        });
    }

    private void findInLan() {
        wifiStatus.setText("Ищу StickS3 в сети…");
        Conn.bindWifiNow();
        if (discover != null) discover.stop();
        discover = new Discover(this, new Discover.Cb() {
            public void found(final String hostAddr, final String name) {
                Conn.post(new Runnable() {
                    public void run() {
                        host.setText(hostAddr);
                        wifiStatus.setText("Найдено: " + name + " (" + hostAddr + ")");
                        connectWifi(hostAddr);
                    }
                });
            }
        });
        discover.start();
        Conn.postDelayed(new Runnable() {
            public void run() {
                if (wifiStatus.getText().toString().startsWith("Ищу"))
                    wifiStatus.setText("Не нашёл. В меню StickS3 → «Сеть и сопряжение» виден адрес — введите его вручную.");
            }
        }, 8000);
    }

    private void joinAp() {
        Conn.joinDeviceAp(new Link.Status() {
            public void on(String t) {
                wifiStatus.setText(t);
                if (t.startsWith("Подключено")) { host.setText("192.168.4.1"); connectWifi("192.168.4.1"); }
            }
        });
    }
}
