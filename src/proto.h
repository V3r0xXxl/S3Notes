// proto.h — протокол Bluetooth LE и сжатие картинки экрана.
// Здесь нет ничего от Arduino/ESP, поэтому файл компилируется и тестируется на обычном ПК
// (см. test/proto_test.cpp). Зеркальная реализация на стороне телефона — Proto.java.
#pragma once
#include <stdint.h>
#include <stddef.h>
#include <string.h>
#include <vector>

namespace proto {

// ---------- кадр ----------
// [0]=0xA5  [1]=op  [2..3]=id (LE, номер запроса)  [4..7]=длина данных (LE)  [8..]=данные
// Кадр режется на пакеты по (MTU-3) байт и идёт через RX (телефон -> устройство, write)
// и TX (устройство -> телефон, notify) как обычный поток байт.
static const uint8_t  MAGIC       = 0xA5;
static const size_t   HDR         = 8;
static const uint32_t MAX_PAYLOAD = 28u * 1024u;

enum Op : uint8_t {
  OP_HELLO     = 0x01,  // -> JSON состояния
  OP_KEY       = 0x02,  // data: имя кнопки (ASCII)
  OP_SCREEN    = 0x03,  // data: u32 номер кадра, который уже есть у телефона
  OP_NOTES     = 0x10,  // -> JSON списка заметок
  OP_NOTE_GET  = 0x11,  // data: u32 id -> текст
  OP_NOTE_PUT  = 0x12,  // data: u32 id + текст
  OP_NOTE_NEW  = 0x13,  // data: название -> JSON {ok,id}
  OP_NOTE_REN  = 0x14,  // data: u32 id + новое название
  OP_NOTE_DEL  = 0x15,  // data: u32 id
  OP_FILES     = 0x20,  // -> JSON списка файлов
  OP_FILE_READ = 0x21,  // data: u32 offset, u32 maxLen, имя -> u32 total + кусок файла
  OP_FILE_BEGIN= 0x22,  // data: u32 размер, имя
  OP_FILE_WRITE= 0x23,  // data: u32 offset + кусок файла -> u32 принято
  OP_FILE_END  = 0x24,  // -> JSON {ok,size}
  OP_FILE_DEL  = 0x25,  // data: имя
  OP_FORMAT    = 0x30,  // очистить память
  OP_SET_GET   = 0x40,  // -> JSON настроек (то же, что состояние)
  OP_SET_PUT   = 0x41,  // data: строки "ключ=значение\n" -> JSON состояния
  OP_OTA_BEGIN = 0x50,  // data: u32 размер образа -> JSON {ok,max}
  OP_OTA_DATA  = 0x51,  // data: u32 смещение + кусок образа -> u32 записано всего
  OP_OTA_END   = 0x52,  // data: u32 CRC32 всего образа; устройство перезагружается
  OP_OTA_ABORT = 0x53,
  // --- photo notes (v3.1) ---
  OP_IMG_PUT   = 0x60,  // data: u32 id, u32 offset, raw RGB565 LE pixels (135*240*2)
  OP_IMG_END   = 0x61,  // data: u32 id, u32 total bytes -> {"ok":1}  // отменить приём, старую прошивку не трогаем

  OP_RESP      = 0x80,  // ответ = op | 0x80, тот же id
  OP_EVT_FRAME = 0xE0,  // событие от устройства: экран изменился, data: u32 номер кадра
  OP_ERR       = 0xFF   // ошибка, data: текст
};

static inline void put16(uint8_t* p, uint16_t v) { p[0] = v & 0xFF; p[1] = v >> 8; }
static inline void put32(uint8_t* p, uint32_t v) { p[0] = v; p[1] = v >> 8; p[2] = v >> 16; p[3] = v >> 24; }
static inline uint16_t get16(const uint8_t* p) { return (uint16_t)(p[0] | (p[1] << 8)); }
static inline uint32_t get32(const uint8_t* p) { return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24); }

static inline void putHeader(uint8_t* h, uint8_t op, uint16_t id, uint32_t len) {
  h[0] = MAGIC; h[1] = op; put16(h + 2, id); put32(h + 4, len);
}

struct Frame {
  uint8_t op = 0;
  uint16_t id = 0;
  std::vector<uint8_t> data;
};

// Собирает кадры из потока байт. Если поток испортился — ищет следующий MAGIC.
class Parser {
 public:
  void feed(const uint8_t* p, size_t n) { buf_.insert(buf_.end(), p, p + n); }
  void reset() { buf_.clear(); }
  size_t pending() const { return buf_.size(); }

  // true — в f лежит очередной кадр. oversize++ если пришёл кадр больше лимита.
  bool next(Frame& f) {
    for (;;) {
      // пропускаем мусор до MAGIC
      size_t skip = 0;
      while (skip < buf_.size() && buf_[skip] != MAGIC) skip++;
      if (skip) buf_.erase(buf_.begin(), buf_.begin() + skip);
      if (buf_.size() < HDR) return false;
      uint32_t len = get32(&buf_[4]);
      if (len > MAX_PAYLOAD) {          // это не заголовок — сдвигаемся на байт
        oversize++;
        buf_.erase(buf_.begin());
        continue;
      }
      if (buf_.size() < HDR + len) return false;
      f.op = buf_[1];
      f.id = get16(&buf_[2]);
      f.data.assign(buf_.begin() + HDR, buf_.begin() + HDR + len);
      buf_.erase(buf_.begin(), buf_.begin() + HDR + len);
      return true;
    }
  }
  uint32_t oversize = 0;

 private:
  std::vector<uint8_t> buf_;
};

// ---------- сжатие экрана ----------
// Ответ на OP_SCREEN: [u32 номер кадра][u16 w][u16 h][u8 enc][тело]
//   enc 0 — не изменился (тела нет)
//   enc 1 — палитра + RLE (см. ниже)
//   enc 2 — «сырой» RGB565, big-endian, w*h*2 байт
static const uint8_t ENC_SAME = 0, ENC_PAL_RLE = 1, ENC_RAW = 2;
static const size_t  SCREEN_HDR = 9;

// Photo note: stored exactly as the panel's native portrait framebuffer.
// 135 x 240 RGB565 little-endian, 64800 bytes.
static const int IMG_W = 135, IMG_H = 240;
static const size_t IMG_BYTES = (size_t)IMG_W * IMG_H * 2;
static const int     PAL_MAX = 16;

// Тело enc=1:
//   u8 n (1..16), n * u16 (RGB565, big-endian), затем токены, пока не наберётся w*h пикселей.
//   Токен: старший полубайт = индекс цвета, младший L: L<15 => длина L+1 (1..15);
//          L==15 => следующий байт e, длина 16+e (16..271).
// Худший случай — один байт на пиксель, поэтому буфер: 33 + w*h.
static inline size_t rleCapacity(int w, int h) { return 33 + (size_t)w * h; }

// px(x,y) -> RGB565. Возвращает размер тела (0 — если буфер мал).
// Если цветов больше PAL_MAX, лишние цвета заменяются ближайшим из палитры.
static inline int colorDist565(uint16_t a, uint16_t b) {
  int ar = (a >> 11) & 31, ag = (a >> 5) & 63, ab = a & 31;
  int br = (b >> 11) & 31, bg = (b >> 5) & 63, bb = b & 31;
  int dr = (ar - br) * 8, dg = (ag - bg) * 4, db = (ab - bb) * 8;
  return dr * dr + dg * dg + db * db;
}

template <class PixelFn>
size_t encodePalRle(PixelFn px, int w, int h, uint8_t* out, size_t cap) {
  if (cap < rleCapacity(w, h)) return 0;
  uint16_t pal[PAL_MAX];
  int n = 0;
  size_t o = 1 + PAL_MAX * 2;          // место под палитру (потом сдвинем)
  int runIdx = -1;
  int run = 0;
  uint16_t lastC = 0;
  int lastI = -1;

  auto flush = [&]() {
    while (run > 0) {
      int l = run > 271 ? 271 : run;
      if (l <= 15) {
        out[o++] = (uint8_t)((runIdx << 4) | (l - 1));
      } else {
        out[o++] = (uint8_t)((runIdx << 4) | 15);
        out[o++] = (uint8_t)(l - 16);
      }
      run -= l;
    }
  };

  for (int y = 0; y < h; y++) {
    for (int x = 0; x < w; x++) {
      uint16_t c = px(x, y);
      int idx;
      if (lastI >= 0 && c == lastC) {
        idx = lastI;
      } else {
        idx = -1;
        for (int i = 0; i < n; i++) if (pal[i] == c) { idx = i; break; }
        if (idx < 0) {
          if (n < PAL_MAX) {
            pal[n] = c; idx = n++;
          } else {                          // палитра полна: берём ближайший цвет
            int best = 0x7FFFFFFF;
            for (int i = 0; i < n; i++) { int d = colorDist565(pal[i], c); if (d < best) { best = d; idx = i; } }
          }
        }
        lastC = c; lastI = idx;
      }
      if (idx == runIdx) {
        run++;
      } else {
        flush();
        runIdx = idx; run = 1;
      }
    }
  }
  flush();

  // палитра вперёд, тело сдвигаем вплотную
  size_t bodyStart = 1 + PAL_MAX * 2;
  size_t bodyLen = o - bodyStart;
  size_t newStart = 1 + (size_t)n * 2;
  out[0] = (uint8_t)n;
  for (int i = 0; i < n; i++) { out[1 + i * 2] = pal[i] >> 8; out[2 + i * 2] = pal[i] & 0xFF; }
  memmove(out + newStart, out + bodyStart, bodyLen);
  return newStart + bodyLen;
}

// Раскрытие (нужно для тестов; на телефоне то же самое написано на Java).
// Возвращает true, если получилось ровно w*h пикселей.
static inline bool decodePalRle(const uint8_t* in, size_t len, int w, int h, uint16_t* out) {
  if (len < 1) return false;
  int n = in[0];
  if (n < 1 || n > PAL_MAX || len < 1 + (size_t)n * 2) return false;
  uint16_t pal[PAL_MAX];
  for (int i = 0; i < n; i++) pal[i] = (uint16_t)((in[1 + i * 2] << 8) | in[2 + i * 2]);
  size_t p = 1 + (size_t)n * 2;
  size_t total = (size_t)w * h, k = 0;
  while (p < len && k < total) {
    uint8_t t = in[p++];
    int idx = t >> 4;
    int l = t & 15;
    if (l == 15) { if (p >= len) return false; l = 16 + in[p++]; } else { l += 1; }
    if (idx >= n) return false;
    while (l-- > 0 && k < total) out[k++] = pal[idx];
  }
  return k == total;
}

}  // namespace proto
