import ru.sticks3.remote.Proto;
import java.nio.file.*;
import java.util.*;

/** Проверяет, что Java-декодер раскрывает ровно то, что закодировала прошивка (общие тестовые данные из proto_test.cpp). */
public class ProtoTest {
    static byte[] hex(String s) { byte[] b = new byte[s.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16); return b; }
    static int rgb565of(int argb) { int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255; return -1; }
    public static void main(String[] a) throws Exception {
        int fails = 0;
        for (String line : Files.readAllLines(Paths.get(a[0]))) {
            String[] p = line.trim().split(" ");
            int w = Integer.parseInt(p[0]), h = Integer.parseInt(p[1]);
            long want = Long.parseLong(p[3]);
            int[] px = Proto.decodePalRle(hex(p[2]), 0, p[2].length() / 2, w, h);
            if (px == null) { System.out.println("FAIL decode " + w + "x" + h); fails++; continue; }
            // восстановим RGB565 из ARGB (преобразование обратимо для значений, полученных из 565) и посчитаем FNV-1a как в C++
            long hsh = 2166136261L;
            for (int c : px) {
                int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                int r5 = Math.round(r * 31f / 255f), g6 = Math.round(g * 63f / 255f), b5 = Math.round(b * 31f / 255f);
                int v = (r5 << 11) | (g6 << 5) | b5;
                hsh = ((hsh ^ (v >> 8)) * 16777619L) & 0xFFFFFFFFL;
                hsh = ((hsh ^ (v & 255)) * 16777619L) & 0xFFFFFFFFL;
            }
            boolean ok = hsh == want;
            System.out.println((ok ? "OK   " : "FAIL ") + w + "x" + h + " hash " + hsh + " want " + want);
            if (!ok) fails++;
        }
        // парсер: кадр, порезанный на куски по 1 байту, с мусором перед ним
        Proto.Parser ps = new Proto.Parser();
        byte[] fr = Proto.build(Proto.OP_NOTE_PUT, 513, Proto.utf8("Привет, 世界 😀"));
        byte[] stream = new byte[3 + fr.length];
        stream[0] = 1; stream[1] = 2; stream[2] = 3;
        System.arraycopy(fr, 0, stream, 3, fr.length);
        Proto.Frame got = null;
        for (byte b : stream) { ps.feed(new byte[]{b}); Proto.Frame f = ps.next(); if (f != null) got = f; }
        boolean pok = got != null && got.op == Proto.OP_NOTE_PUT && got.id == 513 && Proto.str(got.data).equals("Привет, 世界 😀");
        System.out.println((pok ? "OK   " : "FAIL ") + "parser");
        if (!pok) fails++;
        System.out.println(fails == 0 ? "ALL OK" : "FAILED " + fails);
        System.exit(fails == 0 ? 0 : 1);
    }
}
