#!/usr/bin/env python3
"""Собирает ufont.bin из GNU Unifont (.hex) для раздела 'ufont' (0x5A0000, 0x220000).

Формат (все числа little-endian):
  0x0000  'UFN1'            (4 байта) + 12 байт резерва
  0x0010  биты ширины BMP   (8192 байта; бит=1 -> глиф 16x16, иначе 8x16)
  0x2100  слоты BMP         (65536 * 32 байт, слот = кодпоинт)
  0x202100 слоты эмодзи     (U+1F000..U+1FBFF, 3072 * 32 байт, всегда 16x16)
Глиф: 16 строк; 8x16 -> 1 байт на строку (16 байт), 16x16 -> 2 байта на строку (32 байта).
Старший бит байта = левый пиксель.
"""
import sys

HDR, WBITS, BMP, EMO = 0x10, 0x10, 0x2100, 0x2100 + 65536 * 32
EMO_LO, EMO_HI = 0x1F000, 0x1FBFF
SIZE = 0x220000

def main(hexfile, out):
    img = bytearray(b"\xff" * 0) + bytearray(SIZE)
    img[0:4] = b"UFN1"
    n_bmp = n_emo = n_full = 0
    with open(hexfile) as f:
        for line in f:
            line = line.strip()
            if not line or ":" not in line:
                continue
            cp_s, data = line.split(":", 1)
            cp = int(cp_s, 16)
            raw = bytes.fromhex(data)
            if len(raw) not in (16, 32):
                continue
            if cp < 0x10000:
                if 0xD800 <= cp <= 0xDFFF or 0xE000 <= cp <= 0xF8FF:
                    continue                      # суррогаты и PUA не нужны
                off = BMP + cp * 32
                n_bmp += 1
                if len(raw) == 32:
                    img[WBITS + cp // 8] |= 1 << (cp % 8)
                    n_full += 1
            elif EMO_LO <= cp <= EMO_HI:
                off = EMO + (cp - EMO_LO) * 32
                n_emo += 1
                if len(raw) == 16:                # эмодзи всегда 16 px: расширим до 2 байт/строку
                    raw = b"".join(bytes([b, 0]) for b in raw)
            else:
                continue
            img[off:off + len(raw)] = raw
    open(out, "wb").write(img)
    print(f"BMP glyphs: {n_bmp} (full-width {n_full}), emoji glyphs: {n_emo}, size {len(img)} bytes")

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
