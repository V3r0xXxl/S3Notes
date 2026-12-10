package ru.sticks3.remote;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Текущее подключение, фоновые задачи и привязка трафика к Wi‑Fi. */
public final class Conn {
    private Conn() {}

    public interface LostListener { void onLost(Link l); }

    private static Context app;
    private static volatile Link link;
    private static final ExecutorService io = Executors.newFixedThreadPool(3);
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static volatile LostListener lostListener;
    private static boolean watching = false;
    private static ConnectivityManager.NetworkCallback specCb;

    public static void init(Context c) {
        if (app == null) app = c.getApplicationContext();
        startWifiWatch();
    }

    public static Context ctx() { return app; }
    public static Link link() { Link l = link; return (l != null && l.isOpen()) ? l : null; }
    public static void setLostListener(LostListener l) { lostListener = l; }

    public static void set(Link l) {
        Link old = link;
        link = l;
        if (old != null && old != l) old.close();
        if (l != null) {
            SharedPreferences.Editor e = prefs().edit();
            e.putString("kind", l.kind());
            if (l instanceof BleLink) {
                e.putString("bleAddr", ((BleLink) l).device().getAddress());
                e.putString("bleName", ((BleLink) l).name());
            } else if (l instanceof HttpLink) {
                e.putString("host", ((HttpLink) l).host());
            }
            e.apply();
        }
    }

    public static void forget() {
        Link l = link;
        link = null;
        if (l != null) l.close();
        prefs().edit().remove("kind").apply();
    }

    public static SharedPreferences prefs() { return app.getSharedPreferences("s3", Context.MODE_PRIVATE); }
    public static String lastKind() { return prefs().getString("kind", ""); }
    public static String lastHost() { return prefs().getString("host", "192.168.4.1"); }

    static void onLinkLost(final Link l) {
        ui.post(new Runnable() {
            public void run() {
                LostListener ll = lostListener;
                if (ll != null) ll.onLost(l);
            }
        });
    }

    /** Выполняет work() в фоне, затем done() или fail() в главном потоке. */
    public static void run(final Job j) {
        io.execute(new Runnable() {
            public void run() {
                try {
                    j.work();
                    ui.post(new Runnable() { public void run() { j.done(); } });
                } catch (final Exception e) {
                    ui.post(new Runnable() { public void run() { j.fail(e); } });
                }
            }
        });
    }

    public static void post(Runnable r) { ui.post(r); }
    public static void postDelayed(Runnable r, long ms) { ui.postDelayed(r, ms); }
    public static void cancel(Runnable r) { ui.removeCallbacks(r); }

    // ---------- Bluetooth ----------
    public static BluetoothAdapter btAdapter() {
        BluetoothManager m = (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
        return m == null ? null : m.getAdapter();
    }

    /** Подключается к последнему использованному устройству. Блокирует. */
    public static Link reconnectLast(Link.Status st) throws Exception {
        String kind = lastKind();
        if ("ble".equals(kind)) {
            String addr = prefs().getString("bleAddr", "");
            BluetoothAdapter a = btAdapter();
            if (a == null || !a.isEnabled()) throw new java.io.IOException("Bluetooth выключен");
            if (addr.length() == 0) throw new java.io.IOException("Нет сохранённого устройства");
            BluetoothDevice d = a.getRemoteDevice(addr);
            BleLink b = new BleLink(app, d);
            b.connect(st);
            set(b);
            return b;
        } else if ("wifi".equals(kind)) {
            HttpLink h = new HttpLink(lastHost());
            h.state();
            set(h);
            return h;
        }
        throw new java.io.IOException("Нет сохранённого подключения");
    }

    // ---------- Wi‑Fi: чтобы запросы к устройству не уходили в мобильный интернет ----------
    public static void bindWifiNow() {
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    cm.bindProcessToNetwork(n);
                    return;
                }
            }
            cm.bindProcessToNetwork(null);
        } catch (Exception e) { /* нет прав — работаем как есть */ }
    }

    private static void startWifiWatch() {
        if (watching) return;
        watching = true;
        try {
            final ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkRequest req = new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build();
            cm.registerNetworkCallback(req, new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { try { cm.bindProcessToNetwork(n); } catch (Exception e) { /* ignore */ } }
                @Override public void onLost(Network n) { bindWifiNow(); }
            });
        } catch (Exception e) { /* ignore */ }
        bindWifiNow();
    }

    /** Android 10+: подключиться к точке StickS3-Notes прямо из приложения (система покажет подтверждение). */
    public static void joinDeviceAp(final Link.Status st) {
        if (Build.VERSION.SDK_INT < 29) {
            st.on("На этой версии Android подключитесь к сети StickS3-Notes вручную в настройках Wi‑Fi (пароль passw0rd).");
            return;
        }
        try {
            final ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            WifiNetworkSpecifier spec = new WifiNetworkSpecifier.Builder().setSsid("StickS3-Notes").setWpa2Passphrase("passw0rd").build();
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .setNetworkSpecifier(spec).build();
            if (specCb != null) { try { cm.unregisterNetworkCallback(specCb); } catch (Exception e) { /* ignore */ } }
            specCb = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(final Network n) {
                    try { cm.bindProcessToNetwork(n); } catch (Exception e) { /* ignore */ }
                    post(new Runnable() { public void run() { st.on("Подключено к StickS3-Notes. Адрес 192.168.4.1"); } });
                }
                @Override public void onUnavailable() {
                    post(new Runnable() { public void run() { st.on("Не удалось подключиться к StickS3-Notes. Включите Wi‑Fi на устройстве (удерживайте A) и повторите."); } });
                }
            };
            st.on("Подтвердите подключение к StickS3-Notes в окне системы…");
            cm.requestNetwork(req, specCb, 30000);
        } catch (Exception e) {
            st.on("Ошибка: " + e.getMessage());
        }
    }
}
