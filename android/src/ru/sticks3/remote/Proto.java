package ru.sticks3.remote;

import java.nio.charset.StandardCharsets;

/** Протокол Bluetooth LE и распаковка кадров экрана. Зеркало firmware/src/proto.h. Без зависимостей от Android. */
public final class Proto {
    private Proto() {}

    public static final int MAGIC = 0xA5, HDR = 8, MAX_PAYLOAD = 28 * 1024;
    /** Версия протокола (3 = прошивка с OTA и ночным режимом). */
    public static final int PROTO_VER = 3;

    public static final int OP_HELLO = 0x01, OP_KEY = 0x02, OP_SCREEN = 0x03,
            OP_NOTES = 0x10, OP_NOTE_GET = 0x11, OP_NOTE_PUT = 0x12, OP_NOTE_NEW = 0x13, OP_NOTE_REN = 0x14, OP_NOTE_DEL = 0x15,
            OP_FILES = 0x20, OP_FILE_READ = 0x21, OP_FILE_BEGIN = 0x22, OP_FILE_WRITE = 0x23, OP_FILE_END = 0x24, OP_FILE_DEL = 0x25,
            OP_FORMAT = 0x30, OP_SET_GET = 0x40, OP_SET_PUT = 0x41,
            OP_OTA_BEGIN = 0x50, OP_OTA_DATA = 0x51, OP_OTA_END = 0x52, OP_OTA_ABORT = 0x53,
            OP_IMG_PUT = 0x60, OP_IMG_END = 0x61,
            OP_RESP = 0x80, OP_EVT_FRAME = 0xE0, OP_ERR = 0xFF;

    /** Фото-заметка: ровно 135x240, RGB565 little-endian. */
    public static final int IMG_W = 135, IMG_H = 240, IMG_BYTES = IMG_W * IMG_H * 2;

    public static final int ENC_SAME = 0, ENC_PAL_RLE = 1, ENC_RAW = 2;

    public static final class Frame {
        public int op, id;
        public byte[] data;
    }

    public static final class Screen {
        public int no, w, h, enc;
        public int[] px;           // ARGB; null, если кадр не изменился
        public boolean same() { return enc == ENC_SAME; }
    }

    public static int u16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8); }

    public static int u32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    public static void put32(byte[] b, int o, int v) {
        b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); b[o + 2] = (byte) (v >> 16); b[o + 3] = (byte) (v >> 24);
    }

    public static byte[] header(int op, int id, int len) {
        byte[] h = new byte[HDR];
        h[0] = (byte) MAGIC; h[1] = (byte) op; h[2] = (byte) id; h[3] = (byte) (id >> 8);
        put32(h, 4, len);
        return h;
    }

    /** Заголовок + данные одним массивом. */
    public static byte[] build(int op, int id, byte[] data) {
        int n = data == null ? 0 : data.length;
        byte[] out = new byte[HDR + n];
        System.arraycopy(header(op, id, n), 0, out, 0, HDR);
        if (n > 0) System.arraycopy(data, 0, out, HDR, n);
        return out;
    }

    public static byte[] withId(int id, byte[] tail) {
        byte[] out = new byte[4 + tail.length];
        put32(out, 0, id);
        System.arraycopy(tail, 0, out, 4, tail.length);
        return out;
    }

    public static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    public static String str(byte[] d) { return new String(d, StandardCharsets.UTF_8); }

    // ---------- CRC32 (как в прошивке: стандартный zlib) ----------
    private static int[] crcTable;

    private static int[] crcTable() {
        int[] t = crcTable;
        if (t != null) return t;
        t = new int[256];
        for (int i = 0; i < 256; i++) {
            int c = i;
            for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? (0xEDB88320 ^ (c >>> 1)) : (c >>> 1);
            t[i] = c;
        }
        crcTable = t;
        return t;
    }

    /** Продолжение CRC32: start — из crc32Start(), либо предыдущее значение. */
    public static int crc32Update(int crc, byte[] d, int off, int len) {
        int[] t = crcTable();
        int c = crc;
        for (int i = 0; i < len; i++) c = t[(c ^ d[off + i]) & 0xFF] ^ (c >>> 8);
        return c;
    }

    public static int crc32Start() { return 0xFFFFFFFF; }

    public static int crc32Finish(int crc) { return crc ^ 0xFFFFFFFF; }

    /** Собирает кадры из потока байт (пакеты BLE приходят кусками). */
    public static final class Parser {
        private byte[] buf = new byte[4096];
        private int len = 0;

        public synchronized void feed(byte[] p) { feed(p, 0, p.length); }

        public synchronized void feed(byte[] p, int off, int n) {
            if (len + n > buf.length) {
                byte[] nb = new byte[Math.max(buf.length * 2, len + n)];
                System.arraycopy(buf, 0, nb, 0, len);
                buf = nb;
            }
            System.arraycopy(p, off, buf, len, n);
            len += n;
        }

        public synchronized void reset() { len = 0; }

        private void drop(int n) {
            System.arraycopy(buf, n, buf, 0, len - n);
            len -= n;
        }

        public synchronized Frame next() {
            for (;;) {
                int skip = 0;
                while (skip < len && (buf[skip] & 0xFF) != MAGIC) skip++;
                if (skip > 0) drop(skip);
                if (len < HDR) return null;
                long pl = u32(buf, 4) & 0xFFFFFFFFL;
                if (pl > MAX_PAYLOAD) { drop(1); continue; }
                if (len < HDR + pl) return null;
                Frame f = new Frame();
                f.op = buf[1] & 0xFF;
                f.id = u16(buf, 2);
                f.data = new byte[(int) pl];
                System.arraycopy(buf, HDR, f.data, 0, (int) pl);
                drop(HDR + (int) pl);
                return f;
            }
        }
    }

    private static int argb565(int v) {
        int r = ((v >> 11) & 0x1F) * 255 / 31;
        int g = ((v >> 5) & 0x3F) * 255 / 63;
        int b = (v & 0x1F) * 255 / 31;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Тело enc=1 (палитра + RLE) -> ARGB. null, если данные испорчены. */
    public static int[] decodePalRle(byte[] in, int off, int end, int w, int h) {
        if (end - off < 1) return null;
        int n = in[off] & 0xFF;
        if (n < 1 || n > 16 || end - off < 1 + n * 2) return null;
        int[] pal = new int[n];
        for (int i = 0; i < n; i++) pal[i] = argb565(((in[off + 1 + i * 2] & 0xFF) << 8) | (in[off + 2 + i * 2] & 0xFF));
        int p = off + 1 + n * 2;
        int total = w * h, k = 0;
        int[] px = new int[total];
        while (p < end && k < total) {
            int t = in[p++] & 0xFF;
            int idx = t >> 4;
            int l = t & 15;
            if (l == 15) {
                if (p >= end) return null;
                l = 16 + (in[p++] & 0xFF);
            } else {
                l += 1;
            }
            if (idx >= n) return null;
            int c = pal[idx];
            while (l-- > 0 && k < total) px[k++] = c;
        }
        return k == total ? px : null;
    }

    /** Ответ на OP_SCREEN / GET /screen.rle: [u32 кадр][u16 w][u16 h][u8 enc][тело]. */
    public static Screen decodeScreen(byte[] d) {
        if (d == null || d.length < 9) return null;
        Screen s = new Screen();
        s.no = u32(d, 0);
        s.w = u16(d, 4);
        s.h = u16(d, 6);
        s.enc = d[8] & 0xFF;
        if (s.enc == ENC_SAME) return s;
        if (s.w <= 0 || s.h <= 0 || s.w > 1024 || s.h > 1024) return null;
        if (s.enc == ENC_PAL_RLE) {
            s.px = decodePalRle(d, 9, d.length, s.w, s.h);
        } else if (s.enc == ENC_RAW) {
            if (d.length < 9 + s.w * s.h * 2) return null;
            s.px = new int[s.w * s.h];
            for (int i = 0; i < s.px.length; i++)
                s.px[i] = argb565(((d[9 + i * 2] & 0xFF) << 8) | (d[10 + i * 2] & 0xFF));
        }
        return s.px == null ? null : s;
    }
}
