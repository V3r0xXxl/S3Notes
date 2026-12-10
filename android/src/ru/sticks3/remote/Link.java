package ru.sticks3.remote;

import java.io.InputStream;
import java.io.OutputStream;
import org.json.JSONObject;

/** Канал связи с устройством. Две реализации: Wi-Fi (HttpLink) и Bluetooth LE (BleLink). Все вызовы блокирующие — вызывать через Conn.run(). */
public abstract class Link {
    public interface Progress { void on(long done, long total); }
    public interface Status { void on(String text); }
    public interface FrameListener { void onFrame(int frameNo); }

    protected volatile FrameListener frameListener;

    public void setFrameListener(FrameListener l) { frameListener = l; }

    public abstract String kind();               // "ble" / "wifi"
    public abstract String describe();           // для строки состояния
    public abstract boolean isOpen();
    public abstract void close();

    public abstract JSONObject state() throws Exception;
    public abstract void key(String k) throws Exception;
    public abstract Proto.Screen screen(int since) throws Exception;

    public abstract JSONObject notes() throws Exception;
    public abstract String noteGet(int id) throws Exception;
    public abstract void notePut(int id, String text) throws Exception;
    public abstract int noteNew(String name) throws Exception;
    public abstract void noteRename(int id, String name) throws Exception;
    public abstract void noteDelete(int id) throws Exception;

    /** Отправляет фото-заметку на устройство: 135x240 RGB565 (Proto.IMG_BYTES). */
    public abstract void imagePut(int id, byte[] rgb565, Progress p) throws Exception;

    public abstract JSONObject files() throws Exception;
    public abstract void fileDelete(String name) throws Exception;
    public abstract void fileDownload(String name, OutputStream out, Progress p) throws Exception;
    public abstract void fileUpload(String name, InputStream in, long size, Progress p) throws Exception;

    /** Настройки устройства: строки "ключ=значение\n". Возвращает новое состояние. */
    public abstract JSONObject setKV(String kv) throws Exception;
    public abstract void format() throws Exception;

    /**
     * Обновление прошивки без кабеля: образ приложения (.bin) уходит в свободный OTA-слот,
     * устройство проверяет его и перезагружается. size может быть -1, если размер неизвестен.
     */
    public abstract void firmwareUpdate(InputStream in, long size, Progress p) throws Exception;
}
