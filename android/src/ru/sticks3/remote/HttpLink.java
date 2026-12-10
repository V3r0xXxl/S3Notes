package ru.sticks3.remote;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import org.json.JSONObject;

/** Связь по Wi-Fi: обычный HTTP к прошивке (своя точка 192.168.4.1 или адрес в домашней сети). */
public final class HttpLink extends Link {
    private final String base;
    private volatile boolean open = true;
    private int failures = 0;

    public HttpLink(String host) {
        host = host.trim();
        if (host.startsWith("http://")) host = host.substring(7);
        while (host.endsWith("/")) host = host.substring(0, host.length() - 1);
        this.base = "http://" + host;
    }

    public String host() { return base.substring(7); }
    @Override public String kind() { return "wifi"; }
    @Override public String describe() { return "Wi‑Fi · " + host(); }
    @Override public boolean isOpen() { return open; }
    @Override public void close() { open = false; }

    private HttpURLConnection conn(String path, String method, int timeout) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        c.setConnectTimeout(timeout);
        c.setReadTimeout(timeout);
        c.setRequestMethod(method);
        c.setUseCaches(false);
        return c;
    }

    private byte[] read(HttpURLConnection c) throws IOException {
        try {
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                in.close();
            }
            failures = 0;
            if (code >= 400) throw new IOException("HTTP " + code + " " + Proto.str(bo.toByteArray()));
            return bo.toByteArray();
        } catch (IOException e) {
            if (++failures >= 6) open = false;      // шесть подряд неудач — считаем, что связи нет
            throw e;
        } finally {
            c.disconnect();
        }
    }

    private byte[] get(String path, int timeout) throws IOException { return read(conn(path, "GET", timeout)); }

    private byte[] post(String path, byte[] body, String type, int timeout) throws IOException {
        HttpURLConnection c = conn(path, "POST", timeout);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", type);
        c.setFixedLengthStreamingMode(body.length);
        OutputStream o = c.getOutputStream();
        o.write(body);
        o.close();
        return read(c);
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static JSONObject json(byte[] b) throws Exception { return new JSONObject(Proto.str(b)); }

    @Override public JSONObject state() throws Exception { return json(get("/api/state", 3000)); }
    @Override public void key(String k) throws Exception { get("/key?b=" + enc(k), 3000); }

    @Override public Proto.Screen screen(int since) throws Exception {
        Proto.Screen s = Proto.decodeScreen(get("/screen.rle?f=" + since, 4000));
        if (s == null) throw new IOException("повреждённый кадр");
        return s;
    }

    @Override public JSONObject notes() throws Exception { return json(get("/api/notes", 5000)); }
    @Override public String noteGet(int id) throws Exception { return Proto.str(get("/api/note?id=" + id, 5000)); }

    @Override public void notePut(int id, String text) throws Exception {
        post("/api/note?id=" + id, Proto.utf8(text), "text/plain; charset=utf-8", 8000);
    }

    @Override public int noteNew(String name) throws Exception {
        return json(post("/api/new?name=" + enc(name), new byte[0], "text/plain", 5000)).getInt("id");
    }

    @Override public void noteRename(int id, String name) throws Exception {
        post("/api/rename?id=" + id + "&name=" + enc(name), new byte[0], "text/plain", 5000);
    }

    @Override public void noteDelete(int id) throws Exception { post("/api/delete?id=" + id, new byte[0], "text/plain", 5000); }
    @Override public JSONObject files() throws Exception { return json(get("/api/files", 5000)); }

    @Override public void fileDelete(String name) throws Exception {
        post("/api/deletefile?name=" + enc(name), new byte[0], "text/plain", 5000);
    }

    @Override public void fileDownload(String name, OutputStream out, Progress p) throws Exception {
        HttpURLConnection c = conn("/file?name=" + enc(name), "GET", 15000);
        try {
            if (c.getResponseCode() >= 400) throw new IOException("HTTP " + c.getResponseCode());
            long total = c.getContentLengthLong();
            InputStream in = c.getInputStream();
            byte[] buf = new byte[8192];
            long done = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                done += n;
                if (p != null) p.on(done, total);
            }
            in.close();
        } finally {
            c.disconnect();
        }
    }

    @Override public void fileUpload(String name, InputStream in, long size, Progress p) throws Exception {
        String boundary = "----s3" + System.currentTimeMillis();
        byte[] head = Proto.utf8("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + name.replace("\"", "_")
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n");
        byte[] tail = Proto.utf8("\r\n--" + boundary + "--\r\n");
        HttpURLConnection c = conn("/api/upload", "POST", 30000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        if (size >= 0) c.setFixedLengthStreamingMode(head.length + size + tail.length);
        else c.setChunkedStreamingMode(4096);
        try {
            OutputStream o = c.getOutputStream();
            o.write(head);
            byte[] buf = new byte[4096];
            long done = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                done += n;
                if (p != null) p.on(done, size);
            }
            o.write(tail);
            o.close();
            int code = c.getResponseCode();
            if (code >= 400) throw new IOException("HTTP " + code);
        } finally {
            c.disconnect();
        }
    }

    @Override public JSONObject setKV(String kv) throws Exception {
        return json(post("/api/set", Proto.utf8(kv), "text/plain; charset=utf-8", 8000));
    }

    @Override public void format() throws Exception { post("/api/format", new byte[0], "text/plain", 20000); }

    // ---------- фото-заметка ----------
    private static final int IMG_CHUNK = 12 * 1024;

    @Override public void imagePut(int id, byte[] px, Progress p) throws Exception {
        if (px == null || px.length != Proto.IMG_BYTES)
            throw new IOException("неверный размер картинки");
        for (int off = 0; off < px.length; off += IMG_CHUNK) {
            int n = Math.min(IMG_CHUNK, px.length - off);
            byte[] chunk = new byte[n];
            System.arraycopy(px, off, chunk, 0, n);
            post("/api/img?id=" + id + "&off=" + off, chunk, "application/octet-stream", 25000);
            if (p != null) p.on(off + n, px.length);
        }
        post("/api/imgend?id=" + id + "&size=" + px.length, new byte[0], "text/plain", 20000);
    }

    // ---------- обновление прошивки по Wi-Fi ----------
    @Override public void firmwareUpdate(InputStream in, long size, Link.Progress p) throws Exception {
        byte[] buf = new byte[8192];
        if (size <= 0) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            byte[] all = bo.toByteArray();
            size = all.length;
            in = new java.io.ByteArrayInputStream(all);
        }
        String boundary = "----s3ota" + System.currentTimeMillis();
        byte[] head = Proto.utf8("--" + boundary + "\r\nContent-Disposition: form-data; name=\"firmware\"; filename=\"fw.bin\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\n");
        byte[] tail = Proto.utf8("\r\n--" + boundary + "--\r\n");
        HttpURLConnection c = conn("/api/ota", "POST", 60000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        c.setFixedLengthStreamingMode(head.length + size + tail.length);
        long done = 0;
        try {
            OutputStream o = c.getOutputStream();
            o.write(head);
            int n;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                done += n;
                if (p != null) p.on(done, size);
            }
            o.write(tail);
            o.flush();
            o.close();
            // устройство отвечает и сразу перезагружается: ответ читаем «мягко»,
            // но HTTP-ошибку (образ отклонён) всё равно надо показать.
            boolean got = false;
            int code = -1;
            try {
                code = c.getResponseCode();
                got = true;
            } catch (IOException e) {
                if (done < size) throw e;                 // не всё передали — это настоящая ошибка
            }
            if (got && code >= 400) throw new IOException("устройство отклонило прошивку (HTTP " + code + ")");
        } finally {
            c.disconnect();
        }
        if (done < size) throw new IOException("передано только " + done + " из " + size + " байт");
    }
}
