// StickS3 Notes Remote v2
// Заметки на M5Stack StickS3 + управление с телефона по Bluetooth LE или Wi-Fi.
//  * экран поворачивается в любую сторону (вручную или автоматически по акселерометру);
//  * Unicode: пиксельный шрифт 6x13 + GNU Unifont из раздела "ufont" (вся плоскость BMP + эмодзи);
//  * Bluetooth LE (как у Flipper): сопряжение по PIN-коду с экрана, экран/заметки/файлы;
//  * Wi-Fi: своя точка доступа ИЛИ подключение к домашней сети (с резервной точкой доступа).

#include <M5Unified.h>
#include <WiFi.h>
#include <WebServer.h>
#include <LittleFS.h>
#include <esp_littlefs.h>
#include <ESPmDNS.h>
#include <Preferences.h>
#include <NimBLEDevice.h>
#include <esp_partition.h>
#include <esp_ota_ops.h>
#include <esp_rom_crc.h>
#include <esp_mac.h>
#include <esp_heap_caps.h>
#include <vector>
#include <algorithm>

#include "font6x13.h"
#include "ufont_tables.h"
#include "proto.h"
#include "webui.h"

// ---------- константы ----------
static const char* AP_SSID = "StickS3-Notes";
static const char* AP_PASS = "passw0rd";       // минимум 8 символов
static const char* AP_HOST = "sticks3";        // http://sticks3.local
static const char* FW_VER  = "3.1.0";

static const char* DIR_NOTES = "/n";
static const char* DIR_FILES = "/f";

static const char* BLE_SVC = "a7c10000-5333-4a5f-9b6e-4e6f74657353";
static const char* BLE_RX  = "a7c10001-5333-4a5f-9b6e-4e6f74657353";   // телефон -> устройство
static const char* BLE_TX  = "a7c10002-5333-4a5f-9b6e-4e6f74657353";   // устройство -> телефон

// цвета RGB565
static const uint16_t C_BG    = 0x0000;
static const uint16_t C_HEAD  = 0x1126;
static const uint16_t C_ACC   = 0x2D9F;
static const uint16_t C_TEXT  = 0xEF7D;
static const uint16_t C_DIM   = 0x8410;
static const uint16_t C_TITLE = 0xFFE0;
static const uint16_t C_OK    = 0x07E0;
static const uint16_t C_SEL   = 0x0A2C;

static const int FONT_H = 13;     // строка из символов 6x13
static const int FONT_T = 16;     // строка, где есть символы Unifont

// ---------- настройки (хранятся в NVS) ----------
struct Settings {
  uint8_t rot = 0;          // 0..3 — зафиксирован, 4 — авто по акселерометру
  bool rinv = false;        // инвертировать направление авто-поворота
  uint8_t wmode = 1;        // 0 выкл, 1 своя точка, 2 домашняя сеть (+ резервная точка)
  String ssid, wpass;       // домашняя сеть
  bool ble = true;
  bool blesec = true;       // требовать PIN при сопряжении
  uint8_t bright = 80;      // 10..100
  uint8_t night = 0;        // ночной режим: 0 выкл, 1 авто по времени, 2 всегда
  uint8_t nightStart = 22;  // час начала (местное время)
  uint8_t nightEnd = 7;     // час окончания
  uint8_t nightBright = 12;// яркость экрана ночью, %
  uint16_t dimSec = 30;     // погасить подсветку после простоя, сек (0 — не гасить)
  uint8_t dimBright = 5;    // яркость «затухания», %
  uint32_t epoch = 0;       // местное время из телефона, секунд с 1970
} cfg;

static Preferences prefs;

static void loadSettings() {
  prefs.begin("s3n", true);
  cfg.rot    = prefs.getUChar("rot", 0);
  cfg.rinv   = prefs.getBool("rinv", false);
  cfg.wmode  = prefs.getUChar("wmode", 1);
  cfg.ssid   = prefs.getString("ssid", "");
  cfg.wpass  = prefs.getString("wpass", "");
  cfg.ble    = prefs.getBool("ble", true);
  cfg.blesec = prefs.getBool("blesec", true);
  cfg.bright = prefs.getUChar("bright", 80);
  cfg.night = prefs.getUChar("night", 0);
  cfg.nightStart = prefs.getUChar("nstart", 22);
  cfg.nightEnd = prefs.getUChar("nend", 7);
  cfg.nightBright = prefs.getUChar("nbright", 12);
  cfg.dimSec = prefs.getUShort("dimsec", 30);
  cfg.dimBright = prefs.getUChar("dbright", 5);
  cfg.epoch = prefs.getULong("epoch", 0);
  prefs.end();
  if (cfg.rot > 4) cfg.rot = 0;
  if (cfg.wmode > 2) cfg.wmode = 1;
  if (cfg.bright < 10 || cfg.bright > 100) cfg.bright = 80;
  if (cfg.night > 2) cfg.night = 0;
  if (cfg.nightStart > 23) cfg.nightStart = 22;
  if (cfg.nightEnd > 23) cfg.nightEnd = 7;
  if (cfg.nightBright < 1 || cfg.nightBright > 100) cfg.nightBright = 12;
  if (cfg.dimBright < 1 || cfg.dimBright > 100) cfg.dimBright = 5;
  if (cfg.dimSec > 3600) cfg.dimSec = 30;
}

static void saveSettings() {
  prefs.begin("s3n", false);
  prefs.putUChar("rot", cfg.rot);
  prefs.putBool("rinv", cfg.rinv);
  prefs.putUChar("wmode", cfg.wmode);
  prefs.putString("ssid", cfg.ssid);
  prefs.putString("wpass", cfg.wpass);
  prefs.putBool("ble", cfg.ble);
  prefs.putBool("blesec", cfg.blesec);
  prefs.putUChar("bright", cfg.bright);
  prefs.putUChar("night", cfg.night);
  prefs.putUChar("nstart", cfg.nightStart);
  prefs.putUChar("nend", cfg.nightEnd);
  prefs.putUChar("nbright", cfg.nightBright);
  prefs.putUShort("dimsec", cfg.dimSec);
  prefs.putUChar("dbright", cfg.dimBright);
  prefs.putULong("epoch", cfg.epoch);
  prefs.end();
}

// ---------- глобальное состояние ----------
WebServer server(80);
M5Canvas canvas(&M5.Display);

int W = 135, H = 240;
uint8_t curRot = 0;               // фактический поворот 0..3
uint32_t frameNo = 1;
bool dirty = true;
bool needWifiApply = true;
uint32_t rebootAt = 0;

enum UiMode { UI_NOTES, UI_MENU, UI_INFO };
UiMode uiMode = UI_NOTES;
int menuSel = 0;
uint32_t hintUntil = 0;
uint32_t splashUntil = 0;
bool infoFromMenu = false;

int curNote = 0;
int scrollLine = 0;

struct Line { String s; uint8_t h; };
std::vector<Line> noteLines;

String bleName;                   // StickS3-ABCD
String lastFrameNote;

// ---------- Unicode: Unifont из раздела ufont ----------
static const uint8_t* UF = nullptr;
static bool ufOk = false;
static const uint32_t UF_WBITS = 0x10, UF_BMP = 0x2100, UF_EMO = 0x2100 + 65536u * 32u;
static const uint32_t EMO_LO = 0x1F000, EMO_HI = 0x1FBFF;

static void ufontBegin() {
  const esp_partition_t* p = esp_partition_find_first(ESP_PARTITION_TYPE_DATA, (esp_partition_subtype_t)0x40, "ufont");
  if (!p) { Serial.println("[font] раздел ufont не найден"); return; }
  const void* ptr = nullptr;
  esp_partition_mmap_handle_t h;
  if (esp_partition_mmap(p, 0, p->size, ESP_PARTITION_MMAP_DATA, &ptr, &h) != ESP_OK) {
    Serial.println("[font] mmap не удался");
    return;
  }
  UF = (const uint8_t*)ptr;
  ufOk = memcmp(UF, "UFN1", 4) == 0;
  Serial.printf("[font] Unifont %s\n", ufOk ? "OK" : "нет данных (прошейте ufont.bin)");
}

struct UfGlyph { const uint8_t* rows; bool full; };   // rows: 16 или 32 байта

static bool ufGet(uint32_t cp, UfGlyph* g) {
  if (!ufOk) return false;
  if (cp < 0x10000) {
    if (cp >= 0xD800 && cp <= 0xF8FF) return false;
    g->full = (UF[UF_WBITS + cp / 8] >> (cp & 7)) & 1;
    g->rows = UF + UF_BMP + cp * 32;
  } else if (cp >= EMO_LO && cp <= EMO_HI) {
    g->full = true;
    g->rows = UF + UF_EMO + (cp - EMO_LO) * 32;
  } else {
    return false;
  }
  for (int i = 0; i < (g->full ? 32 : 16); i++) if (g->rows[i]) return true;   // пустой слот = нет глифа
  return cp == 0x20 || cp == 0xA0 || cp == 0x3000;
}

static bool isInvisible(uint32_t cp) {
  for (int i = 0; i < UF_INVIS_N; i++) if (cp >= UF_INVIS[i][0] && cp <= UF_INVIS[i][1]) return true;
  return false;
}

static int combOffset(uint32_t cp) {      // 0 — не комбинируемый
  if (cp < 0x300 || cp > 0xFFFF) return 0;
  int lo = 0, hi = UF_COMB_N - 1;
  while (lo <= hi) {
    int m = (lo + hi) / 2;
    if (cp < UF_COMB[m].lo) hi = m - 1;
    else if (cp > UF_COMB[m].hi) lo = m + 1;
    else return UF_COMB[m].off;
  }
  return 0;
}

// ---------- UTF-8 и шрифты ----------
static uint32_t u8decode(const char* s, int* adv) {
  const uint8_t* p = (const uint8_t*)s;
  uint8_t c = p[0];
  if (c < 0x80) { *adv = 1; return c; }
  if ((c & 0xE0) == 0xC0 && (p[1] & 0xC0) == 0x80) { *adv = 2; return ((c & 0x1F) << 6) | (p[1] & 0x3F); }
  if ((c & 0xF0) == 0xE0 && (p[1] & 0xC0) == 0x80 && (p[2] & 0xC0) == 0x80) {
    *adv = 3; return ((c & 0x0F) << 12) | ((p[1] & 0x3F) << 6) | (p[2] & 0x3F);
  }
  if ((c & 0xF8) == 0xF0 && (p[1] & 0xC0) == 0x80 && (p[2] & 0xC0) == 0x80 && (p[3] & 0xC0) == 0x80) {
    *adv = 4; return ((c & 0x07) << 18) | ((p[1] & 0x3F) << 12) | ((p[2] & 0x3F) << 6) | (p[3] & 0x3F);
  }
  *adv = 1; return 0xFFFD;
}

static const PxGlyph* findGlyph(uint32_t cp, PxGlyph* out) {
  if (cp > 0xFFFF) return nullptr;
  int lo = 0, hi = PX_GLYPH_COUNT - 1;
  while (lo <= hi) {
    int mid = (lo + hi) / 2;
    PxGlyph g;
    memcpy_P(&g, &PX_GLYPHS[mid], sizeof(PxGlyph));
    if (g.cp == cp) { *out = g; return out; }
    if (g.cp < cp) lo = mid + 1; else hi = mid - 1;
  }
  return nullptr;
}

// Описание символа для отрисовки
struct Gl {
  int adv = 0;          // на сколько сдвинуть перо
  bool tall = false;    // нужен Unifont (строка станет 16 px)
  int comb = 0;         // сдвиг для комбинируемого знака (<0), иначе 0
  bool small = false;
  PxGlyph pg;
  UfGlyph ug;
  bool hasUf = false;
};

static void lookup(uint32_t cp, Gl* g) {
  g->adv = 0; g->tall = false; g->comb = 0; g->small = false; g->hasUf = false;
  if (cp == '\t') { g->adv = 8; return; }
  if (cp == '\n' || cp == '\r' || cp == 0xFFFE) return;
  if (isInvisible(cp)) return;
  if (findGlyph(cp, &g->pg)) { g->small = true; g->adv = g->pg.w + 1; return; }
  g->tall = true;
  int co = combOffset(cp);
  if (ufGet(cp, &g->ug)) {
    g->hasUf = true;
    if (co < 0) { g->comb = co; g->adv = 0; return; }
    g->adv = g->ug.full ? 16 : 8;
    return;
  }
  if (co < 0) { g->adv = 0; g->tall = false; return; }
  g->adv = 8;           // неизвестный символ: пустая клетка (рамку рисуем при отрисовке)
}

static int textWidth(const String& s) {
  int w = 0, adv = 0;
  const char* p = s.c_str();
  Gl g;
  while (*p) { uint32_t cp = u8decode(p, &adv); p += adv; lookup(cp, &g); w += g.adv; }
  return w;
}

static bool hasTall(const String& s) {
  int adv = 0;
  const char* p = s.c_str();
  Gl g;
  while (*p) { uint32_t cp = u8decode(p, &adv); p += adv; lookup(cp, &g); if (g.tall) return true; }
  return false;
}

static void drawSmall(int x, int y, const PxGlyph& g, uint16_t color) {
  for (int row = 0; row < FONT_H; row++) {
    uint16_t bits = g.rows[row];
    if (!bits) continue;
    for (int col = 0; col < g.w; col++)
      if (bits & (1u << (g.w - 1 - col))) canvas.drawPixel(x + col, y + row, color);
  }
}

static void drawUf(int x, int y, const UfGlyph& u, uint16_t color) {
  int bytes = u.full ? 2 : 1;
  for (int row = 0; row < 16; row++) {
    uint16_t v = u.full ? (uint16_t)((u.rows[row * 2] << 8) | u.rows[row * 2 + 1]) : (uint16_t)(u.rows[row] << 8);
    if (!v) continue;
    for (int col = 0; col < bytes * 8; col++)
      if (v & (0x8000 >> col)) canvas.drawPixel(x + col, y + row, color);
  }
}

// Рисует строку. tallLine — строка высотой 16 (мелкие символы сдвигаются на 2 px вниз).
// Если maxW > 0, обрезает по ширине. Возвращает занятую ширину.
static int drawText(int x, int y, const String& s, uint16_t color, bool tallLine = false, int maxW = 0) {
  int cx = x, adv = 0;
  const char* p = s.c_str();
  Gl g;
  while (*p) {
    uint32_t cp = u8decode(p, &adv);
    p += adv;
    lookup(cp, &g);
    if (maxW > 0 && g.adv > 0 && cx + g.adv > x + maxW) break;
    if (g.small) {
      drawSmall(cx, y + (tallLine ? 2 : 0), g.pg, color);
    } else if (g.hasUf) {
      drawUf(cx + g.comb, y - (tallLine ? 0 : 1), g.ug, color);
    } else if (g.tall && g.adv > 0) {
      canvas.drawRect(cx + 1, y + 2, g.adv - 2, 11, C_DIM);       // нет глифа: рамка
    }
    cx += g.adv;
  }
  return cx - x;
}

static void drawTextRight(int right, int y, const String& s, uint16_t color) {
  drawText(right - textWidth(s), y, s, color);
}

// ---------- файловая система ----------
// В разделе заметок могла остаться файловая система другого размера (например,
// от старой прошивки с большим разделом). esp_littlefs в этом случае падает на
// assert внутри lfs_fs_grow, и устройство уходит в цикл перезагрузки. Поэтому
// геометрию проверяем сами: не совпала — форматируем раздел.
static bool fsGeometryOk() {
  const esp_partition_t* p = esp_partition_find_first(
      ESP_PARTITION_TYPE_DATA, (esp_partition_subtype_t)ESP_PARTITION_SUBTYPE_DATA_SPIFFS, "spiffs");
  if (!p) return true;
  uint8_t h[64];
  if (esp_partition_read(p, 0, h, sizeof h) != ESP_OK) return true;
  auto rd32 = [](const uint8_t* q) {
    return (uint32_t)q[0] | ((uint32_t)q[1] << 8) | ((uint32_t)q[2] << 16) | ((uint32_t)q[3] << 24);
  };
  for (int off = 8; off + 12 <= (int)sizeof h; off += 4) {
    uint32_t ver = rd32(h + off);
    if ((ver & 0xFFFF0000u) != 0x00020000u) continue;          // littlefs: major = 2
    uint32_t bs = rd32(h + off + 4), bc = rd32(h + off + 8);
    if (bs < 256 || bs > 65536 || (bs & (bs - 1))) continue;
    if ((uint64_t)bs * bc != (uint64_t)p->size) return false;  // раздел другого размера
    return true;
  }
  return true;                                                 // суперблока нет — пустой раздел
}

// ---------- заметки ----------
static String notePath(int id) { return String(DIR_NOTES) + "/" + String(id) + ".txt"; }

static std::vector<int> g_ids;
static bool g_idsValid = false;

static const std::vector<int>& noteIds() {
  if (g_idsValid) return g_ids;
  g_ids.clear();
  File dir = LittleFS.open(DIR_NOTES);
  if (dir) {
    File f = dir.openNextFile();
    while (f) {
      if (!f.isDirectory()) {
        String n = f.name();
        int slash = n.lastIndexOf('/');
        if (slash >= 0) n = n.substring(slash + 1);
        if (n.endsWith(".txt") || n.endsWith(".img")) g_ids.push_back(n.substring(0, n.length() - 4).toInt());
      }
      f = dir.openNextFile();
    }
  }
  std::sort(g_ids.begin(), g_ids.end());
  g_ids.erase(std::unique(g_ids.begin(), g_ids.end()), g_ids.end());
  g_idsValid = true;
  return g_ids;
}
static void invalidateNotes() { g_idsValid = false; }

static int nextNoteId() {
  int m = 0;
  for (int id : noteIds()) if (id > m) m = id;
  return m + 1;
}

static String readNote(int id) {
  File f = LittleFS.open(notePath(id), "r");
  if (!f) return String();
  String s = f.readString();
  f.close();
  return s;
}

static bool writeNote(int id, const String& text) {
  File f = LittleFS.open(notePath(id), "w");
  if (!f) return false;
  size_t n = f.write((const uint8_t*)text.c_str(), text.length());
  f.close();
  invalidateNotes();
  return n == text.length();
}

// ---------- photo notes (v3.1) ----------
// A photo note is a raw RGB565 135x240 framebuffer in /n/<id>.img.
static String imgPath(int id) { return String(DIR_NOTES) + "/" + String(id) + ".img"; }
static bool hasImage(int id) { return LittleFS.exists(imgPath(id)); }

static uint16_t* g_imgBuf = nullptr;
static int g_imgId = 0;
static void freeImgCache() {
  if (g_imgBuf) { free(g_imgBuf); g_imgBuf = nullptr; }
  g_imgId = 0;
}

static uint16_t* loadImg(int id) {
  if (g_imgBuf && g_imgId == id) return g_imgBuf;
  freeImgCache();
  File f = LittleFS.open(imgPath(id), "r");
  if (!f) return nullptr;
  if (f.size() != proto::IMG_BYTES) { f.close(); return nullptr; }
  uint16_t* b = (uint16_t*)heap_caps_malloc(proto::IMG_BYTES, MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
  if (!b) b = (uint16_t*)malloc(proto::IMG_BYTES);
  if (!b) { f.close(); Serial.println("[img] no memory"); return nullptr; }
  size_t got = f.read((uint8_t*)b, proto::IMG_BYTES);
  f.close();
  if (got != proto::IMG_BYTES) { free(b); return nullptr; }
  g_imgBuf = b; g_imgId = id;
  return b;
}

// upload state (BLE / HTTP chunks)
static File g_imgFile;
static bool g_imgOpen = false;
static int g_imgUpId = 0;
static uint32_t g_imgOff = 0;

static void imgAbort() {
  if (g_imgOpen) g_imgFile.close();
  g_imgOpen = false; g_imgUpId = 0; g_imgOff = 0;
}

static bool imgWrite(int id, uint32_t off, const uint8_t* p, size_t n) {
  if (id <= 0) return false;
  if (off == 0) {
    imgAbort();
    g_imgFile = LittleFS.open(imgPath(id), "w");
    if (!g_imgFile) return false;
    g_imgOpen = true; g_imgUpId = id; g_imgOff = 0;
  } else if (!g_imgOpen || g_imgUpId != id || off != g_imgOff) {
    return false;
  }
  if (g_imgOff + n > proto::IMG_BYTES) return false;
  size_t w = g_imgFile.write(p, n);
  if (w != n) { imgAbort(); return false; }
  g_imgOff += (uint32_t)w;
  return true;
}

static bool imgFinish(int id, uint32_t total) {
  if (!g_imgOpen || g_imgUpId != id) return false;
  g_imgFile.close();
  g_imgOpen = false;
  bool ok = (total == proto::IMG_BYTES && g_imgOff == total);
  if (!ok) LittleFS.remove(imgPath(id));
  g_imgUpId = 0; g_imgOff = 0;
  if (!ok) return false;
  if (g_imgId == id) freeImgCache();
  invalidateNotes();
  if (id == curNote) dirty = true;
  return true;
}

static String noteTitle(int id) {
  String t = readNote(id);
  int nl = t.indexOf('\n');
  if (nl >= 0) t = t.substring(0, nl);
  t.trim();
  if (t.length() == 0) t = String("Заметка ") + String(id);
  if (t.length() > 60) {                     // режем по границе символа UTF-8
    int cut = 58;
    while (cut > 0 && ((uint8_t)t[cut] & 0xC0) == 0x80) cut--;
    t = t.substring(0, cut) + "…";
  }
  return t;
}

static void ensureDirs() {
  if (!LittleFS.exists(DIR_NOTES)) LittleFS.mkdir(DIR_NOTES);
  if (!LittleFS.exists(DIR_FILES)) LittleFS.mkdir(DIR_FILES);
}

// ---------- перенос строк с учётом Unicode ----------
static void pushLine(String& line) {
  while (line.length() && line.charAt(line.length() - 1) == ' ') line.remove(line.length() - 1);
  Line l; l.s = line; l.h = hasTall(line) ? FONT_T : FONT_H;
  noteLines.push_back(l);
  line = "";
}

static void wrapNote(const String& text, int maxW) {
  noteLines.clear();
  String line;
  int lineW = 0, lastSp = -1;
  const char* p = text.c_str();
  int adv = 0;
  Gl g;
  while (*p && noteLines.size() < 1500) {
    uint32_t cp = u8decode(p, &adv);
    if (cp == '\r') { p += adv; continue; }
    if (cp == '\n') { pushLine(line); lineW = 0; lastSp = -1; p += adv; continue; }
    if (cp == '\t') cp = ' ';
    lookup(cp, &g);
    if (cp == ' ' && line.length() == 0) { p += adv; continue; }
    if (lineW + g.adv > maxW && line.length()) {
      if (lastSp > 0) {                      // переносим по пробелу
        String rest = line.substring(lastSp + 1);
        line.remove(lastSp);
        pushLine(line);
        line = rest;
        lineW = textWidth(line);
      } else {
        pushLine(line);
        lineW = 0;
      }
      lastSp = -1;
    }
    if (cp == ' ' && line.length() == 0) { p += adv; continue; }
    if (cp == ' ') lastSp = line.length();
    for (int k = 0; k < adv; k++) line += p[k];
    lineW += g.adv;
    p += adv;
  }
  pushLine(line);
  if (noteLines.empty()) { Line l; l.h = FONT_H; noteLines.push_back(l); }
}

// ---------- вёрстка ----------
static const int HEAD_H = 15, FOOT_H = 12;
static int bodyTop() { return HEAD_H + 3; }
static int bodyBottom() { return H - FOOT_H - 2; }
static int bodyH() { return bodyBottom() - bodyTop(); }

// максимальный scrollLine, при котором последний экран заполнен целиком
static int calcMaxScroll() {
  int acc = 0, i = (int)noteLines.size();
  while (i > 0 && acc + noteLines[i - 1].h <= bodyH()) { acc += noteLines[i - 1].h; i--; }
  return i;
}

static void clampScroll() {
  int mx = calcMaxScroll();
  if (scrollLine > mx) scrollLine = mx;
  if (scrollLine < 0) scrollLine = 0;
}

// ---------- состояние сети и BLE (объявления) ----------
enum WState { WS_OFF, WS_AP, WS_STA_TRY, WS_STA_OK, WS_AP_STA };
static WState wstate = WS_OFF;
static volatile bool bleConnected = false;
static volatile uint32_t blePin = 0;
static volatile uint32_t blePinUntil = 0;
static bool bleStarted = false;

static String curIp() {
  if (wstate == WS_STA_OK || (wstate == WS_AP_STA && WiFi.status() == WL_CONNECTED)) return WiFi.localIP().toString();
  if (wstate == WS_AP || wstate == WS_AP_STA) return WiFi.softAPIP().toString();
  return String("—");
}

// ---------- отрисовка ----------
static void drawBtIcon(int x, int y, uint16_t c) {
  canvas.drawFastVLine(x + 2, y, 9, c);
  canvas.drawLine(x + 2, y, x + 4, y + 2, c);
  canvas.drawLine(x + 4, y + 2, x, y + 6, c);
  canvas.drawLine(x + 2, y + 8, x + 4, y + 6, c);
  canvas.drawLine(x + 4, y + 6, x, y + 2, c);
}

static void drawWifiIcon(int x, int y, uint16_t c) {
  canvas.fillRect(x, y, 7, 1, c);
  canvas.fillRect(x + 1, y + 2, 5, 1, c);
  canvas.fillRect(x + 2, y + 4, 3, 1, c);
  canvas.drawPixel(x + 3, y + 6, c);
}

static void drawHeader(const char* title) {
  canvas.fillRect(0, 0, W, HEAD_H, C_HEAD);
  drawText(3, 1, title, C_ACC);
  int rx = W - 3;
  if (uiMode == UI_NOTES) {
    const std::vector<int>& ids = noteIds();
    int idx = 0;
    for (int i = 0; i < (int)ids.size(); i++) if (ids[i] == curNote) idx = i + 1;
    String right = ids.empty() ? String("—") : (String(idx) + "/" + String((int)ids.size()));
    rx -= textWidth(right);
    drawText(rx, 1, right, C_TEXT);
    rx -= 4;
  }
  bool wifiOn = wstate != WS_OFF;
  rx -= 8;
  drawWifiIcon(rx, 4, wifiOn ? ((wstate == WS_STA_OK) ? C_OK : C_ACC) : 0x4208);
  if (cfg.ble) {
    rx -= 8;
    drawBtIcon(rx, 3, bleConnected ? C_OK : C_ACC);
  }
}

static void arrowUp(int cx, int y, uint16_t c)   { canvas.fillTriangle(cx - 3, y + 4, cx + 3, y + 4, cx, y, c); }
static void arrowDown(int cx, int y, uint16_t c) { canvas.fillTriangle(cx - 3, y, cx + 3, y, cx, y + 4, c); }

static void drawFooter() {
  canvas.fillRect(0, H - FOOT_H, W, FOOT_H, C_HEAD);
  if (millis() < hintUntil) {                            // подсказка в первые секунды
    drawText(3, H - FOOT_H, "A", C_ACC);
    arrowUp(15, H - FOOT_H + 3, C_TEXT);
    drawText(22, H - FOOT_H, "B", C_ACC);
    arrowDown(34, H - FOOT_H + 3, C_TEXT);
    drawText(42, H - FOOT_H, "A2 меню", C_DIM);
    return;
  }
  int b = M5.Power.getBatteryLevel();
  String bat = (b >= 0 ? String(b) + "%" : String("--")) + (M5.Power.isCharging() ? "+" : "");
  drawText(3, H - FOOT_H, bat, b >= 0 && b < 20 ? 0xF800 : C_DIM);
  int total = (int)noteLines.size();
  if (uiMode == UI_NOTES && total > 0)
    drawTextRight(W - 3, H - FOOT_H, String(scrollLine + 1) + "/" + String(total), C_DIM);
}

static void drawNoteScreen() {
  canvas.fillScreen(C_BG);
  drawHeader("ЗАМЕТКИ");

  const std::vector<int>& ids = noteIds();
  if (ids.empty()) {
    noteLines.clear();
    drawText(8, 30, "Заметок нет", C_TEXT);
    drawText(8, 48, "Создайте в", C_DIM);
    drawText(8, 61, "приложении или", C_DIM);
    drawText(8, 74, "в меню (A2)", C_DIM);
    drawFooter();
    return;
  }
  if (curNote == 0 || std::find(ids.begin(), ids.end(), curNote) == ids.end()) curNote = ids.front();

  if (hasImage(curNote)) {                       // photo note
    uint16_t* img = loadImg(curNote);
    canvas.fillScreen(0x0000);
    if (!img) {
      drawHeader("PHOTO");
      drawText(8, 40, "No memory", C_TEXT);
      drawFooter();
      return;
    }
    if (W == proto::IMG_W && H == proto::IMG_H) {
      canvas.pushImage(0, 0, proto::IMG_W, proto::IMG_H, img);
    } else {
      // landscape canvas: transpose the portrait photo, one row at a time
      uint16_t* line = (uint16_t*)malloc((size_t)W * 2);
      if (line) {
        for (int cy = 0; cy < H; cy++) {
          for (int cx = 0; cx < W; cx++) {
            int py = (curRot == 1) ? (proto::IMG_H - 1 - cx) : cx;
            int px = (curRot == 1) ? cy : (proto::IMG_W - 1 - cy);
            line[cx] = img[py * proto::IMG_W + px];
          }
          canvas.pushImage(0, cy, W, 1, line);
        }
        free(line);
      }
    }
    drawHeader("PHOTO");
    drawFooter();
    return;
  }

  wrapNote(readNote(curNote), W - 10);
  clampScroll();

  int y = bodyTop();
  int total = noteLines.size();
  for (int i = scrollLine; i < total && y + noteLines[i].h <= bodyBottom() + 1; i++) {
    bool isTitle = (i == 0);
    bool tall = noteLines[i].h == FONT_T;
    drawText(4, y, noteLines[i].s, isTitle ? C_TITLE : C_TEXT, tall);
    if (isTitle) canvas.drawFastHLine(4, y + noteLines[i].h - 1, W - 8, 0x18C3);
    y += noteLines[i].h;
  }
  if (scrollLine > 0) canvas.fillTriangle(W - 7, bodyTop() + 2, W - 3, bodyTop() + 2, W - 5, bodyTop() - 1, C_ACC);
  if (scrollLine < calcMaxScroll()) canvas.fillTriangle(W - 7, bodyBottom() - 2, W - 3, bodyBottom() - 2, W - 5, bodyBottom() + 1, C_ACC);
  drawFooter();
}

// ---------- меню ----------
enum MenuItem { M_ROT, M_RINV, M_WIFI, M_BLE, M_BLESEC, M_BRIGHT, M_NIGHT, M_DIM, M_NEW, M_INFO, M_FORGET, M_EXIT, M_COUNT };

static String menuLabel(int i) {
  switch (i) {
    case M_ROT:    return "Поворот";
    case M_RINV:   return "Авто: инверсия";
    case M_WIFI:   return "Wi-Fi";
    case M_BLE:    return "Bluetooth";
    case M_BLESEC: return "BLE PIN-код";
    case M_BRIGHT: return "Яркость";
    case M_NIGHT:  return "Ночной режим";
    case M_DIM:    return "Затухание";
    case M_NEW:    return "Новая заметка";
    case M_INFO:   return "Сеть и сопряжение";
    case M_FORGET: return "Забыть пары BT";
    default:       return "Выход";
  }
}

static String menuValue(int i) {
  switch (i) {
    case M_ROT:    return cfg.rot == 4 ? String("авто") : String(cfg.rot * 90);
    case M_RINV:   return cfg.rinv ? "да" : "нет";
    case M_WIFI:   return cfg.wmode == 0 ? "выкл" : (cfg.wmode == 1 ? "точка" : "сеть");
    case M_BLE:    return cfg.ble ? "вкл" : "выкл";
    case M_BLESEC: return cfg.blesec ? "вкл" : "выкл";
    case M_BRIGHT: return String(cfg.bright) + "%";
    case M_NIGHT:  return cfg.night == 0 ? "выкл" : (cfg.night == 1 ? "авто" : "вкл");
    case M_DIM:    return cfg.dimSec == 0 ? "выкл" : String(cfg.dimSec) + "с";
    default:       return "";
  }
}

static void drawMenu() {
  canvas.fillScreen(C_BG);
  drawHeader("МЕНЮ");
  const int rowH = 16;
  int vis = (H - HEAD_H - FOOT_H - 4) / rowH;
  int top = 0;
  if (menuSel >= vis) top = menuSel - vis + 1;
  int y = HEAD_H + 3;
  for (int i = top; i < M_COUNT && i < top + vis; i++, y += rowH) {
    bool sel = (i == menuSel);
    if (sel) canvas.fillRect(0, y - 1, W, rowH - 1, C_SEL);
    drawText(4, y, menuLabel(i), sel ? C_TITLE : C_TEXT);
    String v = menuValue(i);
    if (v.length()) drawTextRight(W - 4, y, v, sel ? C_TITLE : C_ACC);
  }
  canvas.fillRect(0, H - FOOT_H, W, FOOT_H, C_HEAD);
  drawText(3, H - FOOT_H, "A дальше B изм", C_DIM);
}

static void drawInfo() {
  canvas.fillScreen(C_BG);
  drawHeader("СЕТЬ");
  int y = HEAD_H + 4;
  const int step = 15;
  auto row = [&](const String& label, const String& val, uint16_t col) {
    drawText(4, y, label, C_DIM);
    y += 12;
    drawText(4, y, val, col, false, W - 8);
    y += step - 2;
  };
  if (wstate == WS_STA_OK || (wstate == WS_AP_STA && WiFi.status() == WL_CONNECTED))
    row("Wi-Fi (дом)", cfg.ssid, C_OK);
  if (wstate == WS_AP || wstate == WS_AP_STA) {
    row("Wi-Fi точка", AP_SSID, C_TEXT);
    row("Пароль", AP_PASS, C_TEXT);
  }
  if (wstate == WS_OFF) row("Wi-Fi", "выключен", C_DIM);
  if (wstate == WS_STA_TRY) row("Wi-Fi (дом)", "подключаюсь…", C_ACC);
  row("Адрес", curIp(), C_ACC);
  if (cfg.ble) row("Bluetooth", bleName, bleConnected ? C_OK : C_TEXT);
  else row("Bluetooth", "выключен", C_DIM);
  canvas.fillRect(0, H - FOOT_H, W, FOOT_H, C_HEAD);
  drawText(3, H - FOOT_H, String("v") + FW_VER + "  A назад", C_DIM);
}

// большая надпись для PIN: цифры 3x
static void drawBig(int x, int y, const String& s, int scale, uint16_t color) {
  int adv = 0;
  const char* p = s.c_str();
  while (*p) {
    uint32_t cp = u8decode(p, &adv);
    p += adv;
    PxGlyph g;
    if (findGlyph(cp, &g)) {
      for (int row = 0; row < FONT_H; row++) {
        uint16_t bits = g.rows[row];
        for (int col = 0; col < g.w; col++)
          if (bits & (1u << (g.w - 1 - col))) canvas.fillRect(x + col * scale, y + row * scale, scale, scale, color);
      }
      x += (g.w + 1) * scale;
    }
  }
}

static void drawPinOverlay() {
  if (!blePin || millis() > blePinUntil) return;
  int bw = W - 8, bh = 70;
  int bx = 4, by = (H - bh) / 2;
  canvas.fillRect(bx, by, bw, bh, 0x0000);
  canvas.drawRect(bx, by, bw, bh, C_ACC);
  drawText(bx + 6, by + 5, "Bluetooth PIN", C_ACC);
  char b[8]; snprintf(b, sizeof(b), "%06u", (unsigned)blePin);
  int pw = 6 * 4 * 3 + 5 * 3 * 1;                   // примерная ширина
  drawBig(bx + (bw - pw) / 2 - 2, by + 22, String(b), 3, C_TITLE);
  drawText(bx + 6, by + bh - 17, "введите на телефоне", C_DIM, false, bw - 8);
}

static void render() {
  switch (uiMode) {
    case UI_MENU: drawMenu(); break;
    case UI_INFO: drawInfo(); break;
    default:      drawNoteScreen(); break;
  }
  drawPinOverlay();
}

// ================== ЧАСТЬ 2 ==================
#include "main_part2.inc"
