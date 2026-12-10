package ru.sticks3.remote;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.json.JSONObject;

/** Связь по Bluetooth LE (как у Flipper): запросы и ответы идут кадрами через две характеристики. */
public final class BleLink extends Link {
    public static final UUID SVC = UUID.fromString("a7c10000-5333-4a5f-9b6e-4e6f74657353");
    public static final UUID RX = UUID.fromString("a7c10001-5333-4a5f-9b6e-4e6f74657353");   // телефон -> устройство
    public static final UUID TX = UUID.fromString("a7c10002-5333-4a5f-9b6e-4e6f74657353");   // устройство -> телефон
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Context ctx;
    private final BluetoothDevice dev;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic rx, tx;

    private volatile boolean open = false;
    private volatile int mtu = 23;
    private volatile boolean noRsp = false;           // запись без подтверждения — после первого успешного обмена

    private final Object stateLock = new Object();
    private boolean connected, servicesDone, mtuDone, descDone;

    private final Semaphore writeSem = new Semaphore(0);
    private volatile int writeStatus = -1;

    private final Proto.Parser parser = new Proto.Parser();
    private final ReentrantLock callLock = new ReentrantLock(true);
    private final Object replyLock = new Object();
    private Proto.Frame reply;
    private volatile int waitId = -1;
    private int nextId = 0;

    public BleLink(Context ctx, BluetoothDevice dev) {
        this.ctx = ctx.getApplicationContext();
        this.dev = dev;
    }

    public BluetoothDevice device() { return dev; }
    public String name() { String n = null; try { n = dev.getName(); } catch (SecurityException e) { /* нет разрешения */ } return n != null ? n : dev.getAddress(); }

    @Override public String kind() { return "ble"; }
    @Override public String describe() { return "Bluetooth · " + name(); }
    @Override public boolean isOpen() { return open; }

    @Override public void close() {
        open = false;
        wakeAll();
        BluetoothGatt g = gatt;
        gatt = null;
        if (g != null) {
            try { g.disconnect(); } catch (Exception e) { /* ignore */ }
            try { g.close(); } catch (Exception e) { /* ignore */ }
        }
    }

    private void wakeAll() {
        synchronized (stateLock) { stateLock.notifyAll(); }
        synchronized (replyLock) { replyLock.notifyAll(); }
        writeSem.release();
    }

    // ---------- обратные вызовы GATT ----------
    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == 0) {
                synchronized (stateLock) { connected = true; stateLock.notifyAll(); }
            } else {
                boolean wasOpen = open;
                open = false;
                synchronized (stateLock) { connected = false; connFailStatus = status; stateLock.notifyAll(); }
                wakeAll();
                try { g.close(); } catch (Exception e) { /* ignore */ }
                if (wasOpen) Conn.onLinkLost(BleLink.this);
            }
        }

        @Override public void onMtuChanged(BluetoothGatt g, int m, int status) {
            if (status == 0) mtu = m;
            synchronized (stateLock) { mtuDone = true; stateLock.notifyAll(); }
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            synchronized (stateLock) { servicesDone = status == 0; servicesStatus = status; stateLock.notifyAll(); }
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            synchronized (stateLock) { descDone = status == 0; stateLock.notifyAll(); }
        }

        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            writeStatus = status;
            writeSem.release();
        }

        // Android 13+ вызывает этот вариант, до 12 — следующий
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            if (value != null) onData(value);
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] v = c.getValue();
            if (v != null) onData(v);
        }
    };

    private int connFailStatus = 0, servicesStatus = 0;

    private boolean waitState(long ms, StateCheck chk) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        synchronized (stateLock) {
            while (!chk.ok()) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) return false;
                stateLock.wait(left);
            }
        }
        return true;
    }

    private interface StateCheck { boolean ok(); }

    private void onData(byte[] v) {
        parser.feed(v);
        Proto.Frame f;
        while ((f = parser.next()) != null) {
            if (f.op == Proto.OP_EVT_FRAME) {
                FrameListener l = frameListener;
                if (l != null && f.data.length >= 4) l.onFrame(Proto.u32(f.data, 0));
            } else if (f.id == waitId) {
                synchronized (replyLock) { reply = f; replyLock.notifyAll(); }
            }
        }
    }

    // ---------- подключение ----------
    /** Блокирует, пока не будет готова связь (в том числе пока пользователь вводит PIN). */
    public void connect(Status st) throws Exception {
        if (st != null) st.on("Подключение к " + name() + "…");
        parser.reset();
        gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE);
        if (gatt == null) throw new IOException("Bluetooth недоступен");
        if (!waitState(20000, new StateCheck() { public boolean ok() { return connected || connFailStatus != 0; } }) || !connected) {
            int s = connFailStatus;
            close();
            throw new IOException(s == 133 || s == 0
                    ? "Не удалось подключиться. Убедитесь, что StickS3 рядом, и если устройство уже сопрягалось — удалите «" + name() + "» в настройках Bluetooth телефона."
                    : "Ошибка подключения (код " + s + ")");
        }
        open = true;
        try { gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH); } catch (Exception e) { /* ignore */ }
        try {
            if (gatt.requestMtu(517)) waitState(3000, new StateCheck() { public boolean ok() { return mtuDone || !open; } });
        } catch (Exception e) { /* MTU необязателен */ }
        if (!gatt.discoverServices()) { close(); throw new IOException("Не удалось запросить сервисы"); }
        if (!waitState(15000, new StateCheck() { public boolean ok() { return servicesDone || !open; } }) || !servicesDone) {
            close();
            throw new IOException("Устройство не ответило на запрос сервисов");
        }
        BluetoothGattService svc = gatt.getService(SVC);
        if (svc == null) { close(); throw new IOException("Это не StickS3 Notes (нет нужного сервиса). Если прошивка обновлена — сбросьте кэш Bluetooth: выключите и включите Bluetooth на телефоне."); }
        rx = svc.getCharacteristic(RX);
        tx = svc.getCharacteristic(TX);
        if (rx == null || tx == null) { close(); throw new IOException("Несовместимая версия прошивки"); }

        gatt.setCharacteristicNotification(tx, true);
        BluetoothGattDescriptor d = tx.getDescriptor(CCCD);
        if (d == null) { close(); throw new IOException("Нет дескриптора уведомлений"); }
        d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        gatt.writeDescriptor(d);
        if (!waitState(8000, new StateCheck() { public boolean ok() { return descDone || !open; } }) || !descDone) {
            close();
            throw new IOException("Не удалось включить уведомления");
        }

        // Первый обмен идёт «с подтверждением»: именно на нём Android запускает сопряжение по PIN.
        long deadline = System.currentTimeMillis() + 120000;
        boolean told = false;
        for (;;) {
            try {
                call(Proto.OP_HELLO, null, 5000);
                break;
            } catch (IOException e) {
                if (!open || System.currentTimeMillis() > deadline) {
                    close();
                    throw new IOException("Не удалось подключиться: " + e.getMessage() + ". Если вы вводили PIN — проверьте, что он совпал с экраном StickS3.");
                }
                if (!told && st != null) {
                    int bs = BluetoothDevice.BOND_NONE;
                    try { bs = dev.getBondState(); } catch (SecurityException se) { /* ignore */ }
                    if (bs == BluetoothDevice.BOND_BONDING || bs == BluetoothDevice.BOND_NONE) {
                        st.on("Введите PIN-код с экрана StickS3 в окне Bluetooth на телефоне…");
                        told = true;
                    }
                }
                Thread.sleep(600);
            }
        }
        noRsp = true;
        if (st != null) st.on("Подключено");
    }

    // ---------- обмен кадрами ----------
    private void writeAll(byte[] msg, int timeoutMs) throws Exception {
        int chunk = Math.max(20, Math.min(mtu - 3, 240));
        for (int off = 0; off < msg.length; off += chunk) {
            int n = Math.min(chunk, msg.length - off);
            byte[] part = new byte[n];
            System.arraycopy(msg, off, part, 0, n);
            BluetoothGatt g = gatt;
            if (g == null || !open) throw new IOException("нет связи");
            writeSem.drainPermits();
            writeStatus = -1;
            rx.setValue(part);
            rx.setWriteType(noRsp ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            boolean started = false;
            for (int t = 0; t < 50 && !started; t++) {
                started = g.writeCharacteristic(rx);
                if (!started) Thread.sleep(10);
            }
            if (!started) throw new IOException("Bluetooth занят");
            if (!writeSem.tryAcquire(timeoutMs, TimeUnit.MILLISECONDS)) throw new IOException("тайм-аут записи");
            if (!open) throw new IOException("нет связи");
            if (writeStatus != BluetoothGatt.GATT_SUCCESS) throw new IOException("ошибка записи (код " + writeStatus + ")");
        }
    }

    /** Запрос и ожидание ответа. Одновременно выполняется один запрос. */
    private byte[] call(int op, byte[] payload, int timeoutMs) throws Exception {
        callLock.lock();
        try {
            if (!open) throw new IOException("нет связи");
            if (payload != null && payload.length > Proto.MAX_PAYLOAD) throw new IOException("Слишком большой объём данных для Bluetooth");
            int id = (++nextId) & 0xFFFF;
            if (id == 0) id = ++nextId;
            synchronized (replyLock) { reply = null; }
            waitId = id;
            writeAll(Proto.build(op, id, payload), timeoutMs);
            long end = System.currentTimeMillis() + timeoutMs;
            Proto.Frame f;
            synchronized (replyLock) {
                while (reply == null && open) {
                    long left = end - System.currentTimeMillis();
                    if (left <= 0) throw new IOException("устройство не отвечает");
                    replyLock.wait(left);
                }
                f = reply;
                reply = null;
            }
            if (f == null) throw new IOException("нет связи");
            if (f.op == Proto.OP_ERR) throw new IOException(Proto.str(f.data));
            return f.data;
        } finally {
            waitId = -1;
            callLock.unlock();
        }
    }

    private static JSONObject json(byte[] b) throws Exception { return new JSONObject(Proto.str(b)); }

    @Override public JSONObject state() throws Exception { return json(call(Proto.OP_HELLO, null, 6000)); }
    @Override public void key(String k) throws Exception { call(Proto.OP_KEY, Proto.utf8(k), 5000); }

    @Override public Proto.Screen screen(int since) throws Exception {
        byte[] p = new byte[4];
        Proto.put32(p, 0, since);
        Proto.Screen s = Proto.decodeScreen(call(Proto.OP_SCREEN, p, 10000));
        if (s == null) throw new IOException("повреждённый кадр");
        return s;
    }

    @Override public JSONObject notes() throws Exception { return json(call(Proto.OP_NOTES, null, 10000)); }

    @Override public String noteGet(int id) throws Exception {
        byte[] p = new byte[4];
        Proto.put32(p, 0, id);
        return Proto.str(call(Proto.OP_NOTE_GET, p, 10000));
    }

    @Override public void notePut(int id, String text) throws Exception {
        byte[] t = Proto.utf8(text);
        if (t.length > Proto.MAX_PAYLOAD - 8)
            throw new IOException("Заметка больше " + ((Proto.MAX_PAYLOAD - 8) / 1024) + " КБ — для Bluetooth слишком много. Подключитесь по Wi‑Fi.");
        call(Proto.OP_NOTE_PUT, Proto.withId(id, t), 15000);
    }

    @Override public int noteNew(String name) throws Exception {
        return json(call(Proto.OP_NOTE_NEW, Proto.utf8(name), 8000)).getInt("id");
    }

    @Override public void noteRename(int id, String name) throws Exception {
        call(Proto.OP_NOTE_REN, Proto.withId(id, Proto.utf8(name)), 8000);
    }

    @Override public void noteDelete(int id) throws Exception {
        byte[] p = new byte[4];
        Proto.put32(p, 0, id);
        call(Proto.OP_NOTE_DEL, p, 8000);
    }

    @Override public JSONObject files() throws Exception { return json(call(Proto.OP_FILES, null, 10000)); }
    @Override public void fileDelete(String name) throws Exception { call(Proto.OP_FILE_DEL, Proto.utf8(name), 8000); }

    @Override public void fileDownload(String name, OutputStream out, Progress p) throws Exception {
        byte[] nm = Proto.utf8(name);
        long off = 0, total = -1;
        do {
            byte[] req = new byte[8 + nm.length];
            Proto.put32(req, 0, (int) off);
            Proto.put32(req, 4, 4096);
            System.arraycopy(nm, 0, req, 8, nm.length);
            byte[] r = call(Proto.OP_FILE_READ, req, 15000);
            if (r.length < 4) throw new IOException("пустой ответ");
            total = Proto.u32(r, 0) & 0xFFFFFFFFL;
            int got = r.length - 4;
            if (got == 0 && off < total) throw new IOException("файл оборвался");
            out.write(r, 4, got);
            off += got;
            if (p != null) p.on(off, total);
        } while (off < total);
    }

    @Override public void fileUpload(String name, InputStream in, long size, Progress p) throws Exception {
        if (size < 0) {                                 // размер неизвестен — читаем в память
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            size = bo.size();
            in = new java.io.ByteArrayInputStream(bo.toByteArray());
        }
        call(Proto.OP_FILE_BEGIN, Proto.withId((int) size, Proto.utf8(name)), 10000);
        byte[] buf = new byte[2048];
        long off = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            byte[] chunk = new byte[n];
            System.arraycopy(buf, 0, chunk, 0, n);
            call(Proto.OP_FILE_WRITE, Proto.withId((int) off, chunk), 15000);
            off += n;
            if (p != null) p.on(off, size);
        }
        call(Proto.OP_FILE_END, null, 10000);
    }

    // ---------- фото-заметка ----------
    private static final int IMG_CHUNK = 4096;

    @Override public void imagePut(int id, byte[] px, Progress p) throws Exception {
        if (px == null || px.length != Proto.IMG_BYTES)
            throw new IOException("неверный размер картинки");
        for (int off = 0; off < px.length; off += IMG_CHUNK) {
            int n = Math.min(IMG_CHUNK, px.length - off);
            byte[] req = new byte[8 + n];
            Proto.put32(req, 0, id);
            Proto.put32(req, 4, off);
            System.arraycopy(px, off, req, 8, n);
            call(Proto.OP_IMG_PUT, req, 25000);
            if (p != null) p.on(off + n, px.length);
        }
        byte[] tail = new byte[8];
        Proto.put32(tail, 0, id);
        Proto.put32(tail, 4, px.length);
        call(Proto.OP_IMG_END, tail, 20000);
    }

    @Override public JSONObject setKV(String kv) throws Exception { return json(call(Proto.OP_SET_PUT, Proto.utf8(kv), 8000)); }

    @Override public void format() throws Exception { call(Proto.OP_FORMAT, null, 30000); }

    // ---------- обновление прошивки по Bluetooth ----------
    private static final int OTA_CHUNK = 4096;

    @Override public void firmwareUpdate(InputStream in, long size, Link.Progress p) throws Exception {
        final int CH = OTA_CHUNK;
        byte[] buf = new byte[CH];
        long sent = 0;
        int crc = Proto.crc32Start();

        // 1) начало: сообщаем размер (если неизвестен — считаем в память, образ прошивки небольшой)
        if (size <= 0) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[CH];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            byte[] all = bo.toByteArray();
            size = all.length;
            in = new ByteArrayInputStream(all);
        }
        if (size <= 0) throw new IOException("Пустой файл прошивки");

        byte[] head = new byte[4];
        Proto.put32(head, 0, (int) size);
        JSONObject r = json(call(Proto.OP_OTA_BEGIN, head, 15000));
        long max = r.optLong("max", 0);
        if (max > 0 && size > max) {
            call(Proto.OP_OTA_ABORT, null, 5000);
            throw new IOException("Образ больше свободного слота: " + fmtSize(size) + " > " + fmtSize(max));
        }

        // 2) данные
        try {
            while (sent < size) {
                int want = (int) Math.min(CH, size - sent);
                int got = 0;
                while (got < want) {
                    int n = in.read(buf, got, want - got);
                    if (n < 0) break;
                    got += n;
                }
                if (got <= 0) throw new IOException("Файл закончился раньше времени");
                crc = Proto.crc32Update(crc, buf, 0, got);
                byte[] req = new byte[4 + got];
                Proto.put32(req, 0, (int) sent);
                System.arraycopy(buf, 0, req, 4, got);
                byte[] ack = call(Proto.OP_OTA_DATA, req, 30000);
                long recv = ack.length >= 4 ? (Proto.u32(ack, 0) & 0xFFFFFFFFL) : -1;
                if (recv >= 0 && recv != sent + got) throw new IOException("Сбой записи (устройство приняло " + recv + " из " + (sent + got) + ")");
                sent += got;
                if (p != null) p.on(sent, size);
            }

            // 3) финал: CRC + переключение на новую прошивку + перезагрузка
            byte[] tail = new byte[4];
            Proto.put32(tail, 0, Proto.crc32Finish(crc));
            String err = null;
            try {
                call(Proto.OP_OTA_END, tail, 20000);
            } catch (Exception e) {
                // устройство отвечает и сразу перезагружается — потеря ответа не считается ошибкой
                err = e.getMessage();
            }
            if (err != null && !("нет связи".equals(err) || (err != null && err.contains("не отвечает"))))
                throw new IOException("Устройство отклонило прошивку: " + err);
        } catch (IOException e) {
            try { call(Proto.OP_OTA_ABORT, null, 4000); } catch (Exception ignore) { /* уже нет связи */ }
            throw e;
        }
    }

    private static String fmtSize(long n) {
        if (n < 1024) return n + " Б";
        if (n < 1048576) return String.format(java.util.Locale.US, "%.1f КБ", n / 1024f);
        return String.format(java.util.Locale.US, "%.2f МБ", n / 1048576f);
    }

    /** Удаляет сопряжение с телефона (скрытый метод Android; если не вышло — вернёт false). */
    public static boolean unpair(BluetoothDevice d) {
        try {
            return (Boolean) d.getClass().getMethod("removeBond").invoke(d);
        } catch (Exception e) {
            return false;
        }
    }
}
