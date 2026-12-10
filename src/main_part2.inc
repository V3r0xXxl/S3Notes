// ================== ЧАСТЬ 2: поворот, сеть, API, BLE, цикл ==================
// (подключается из main.cpp)

// ---------- поворот экрана ----------
// Спрайт пересоздаётся только под новый размер. Экран НЕ очищается: следующий
// render() целиком перерисовывает буфер, поэтому моргания при повороте нет.
static void applyRotation(uint8_t r) {
  r &= 3;
  curRot = r;
  M5.Display.setRotation(r);
  W = M5.Display.width();
  H = M5.Display.height();
  canvas.deleteSprite();
  canvas.setColorDepth(16);
  bool ok = canvas.createSprite(W, H);
  if (!ok) {                                   // heap/PSRAM фрагментирован — пробуем ещё раз
    Serial.println("[rot] createSprite retry");
    delay(20);
    ok = canvas.createSprite(W, H);
  }
  if (!ok) Serial.printf("[rot] createSprite FAILED %dx%d, heap %u\n", W, H, (unsigned)ESP.getFreeHeap());
  else Serial.printf("[rot] display %dx%d rot %u\n", W, H, r);
  canvas.setTextWrap(false);
  dirty = true;
}

// Авто-поворот: ориентация по направлению силы тяжести в плоскости экрана.
// Оси M5Unified для StickS3: X вправо, Y вверх (при rot=0), Z из экрана.
// rot=1 — верх картинки смотрит на +X устройства, rot=2 — на -Y, rot=3 — на -X.
static void autoRotateTick() {
  if (cfg.rot != 4 || !M5.Imu.isEnabled()) return;
  static uint32_t last = 0, since = 0;
  static int cand = -1;
  if (millis() - last < 100) return;
  last = millis();
  float ax, ay, az;
  if (!M5.Imu.getAccel(&ax, &ay, &az)) return;
  float mag = sqrtf(ax * ax + ay * ay + az * az);
  if (mag < 0.6f || mag > 1.4f || fabsf(az) > 0.8f) { cand = -1; return; }   // тряска или лежит плашмя
  int r;
  if (fabsf(ay) >= fabsf(ax) * 1.25f) r = ay > 0 ? 0 : 2;
  else if (fabsf(ax) >= fabsf(ay) * 1.25f) r = ax > 0 ? 1 : 3;
  else { cand = -1; return; }
  if (cfg.rinv) r = (r + 2) & 3;
  if (r == curRot) { cand = -1; return; }
  if (r != cand) { cand = r; since = millis(); return; }
  if (millis() - since >= 700) { applyRotation(r); cand = -1; }
}

// ---------- ночной режим и авто-затухание ----------
static uint32_t timeBase = 0;             // millis() в момент установки времени
static uint32_t lastActivity = 0;
static bool screenDimmed = false;

static uint32_t epochNow() {
  return cfg.epoch ? cfg.epoch + (millis() - timeBase) / 1000UL : 0;
}

// Час местного времени (телефон присылает уже сдвинутое время), -1 — время неизвестно.
static int localHour() {
  if (!cfg.epoch) return -1;
  return (int)((epochNow() / 3600UL) % 24UL);
}

static bool nightActive() {
  if (cfg.night == 2) return true;                       // всегда
  if (cfg.night != 1) return false;                      // выключен
  int h = localHour();
  if (h < 0) return false;                               // время ещё не приходило с телефона
  if (cfg.nightStart == cfg.nightEnd) return false;
  if (cfg.nightStart < cfg.nightEnd) return h >= cfg.nightStart && h < cfg.nightEnd;
  return h >= cfg.nightStart || h < cfg.nightEnd;        // через полночь
}

static void setBacklight(uint8_t pct) {
  if (pct < 1) pct = 1;
  if (pct > 100) pct = 100;
  static int last = -1;
  int v = map(pct, 0, 100, 0, 255);
  if (v != last) { M5.Display.setBrightness(v); last = v; }
}

static void markActivity() { lastActivity = millis(); }

// Раз в ~400 мс: ночь/простой -> приглушить, любое действие -> вернуть яркость.
static void brightnessTick() {
  static uint32_t last = 0;
  if (millis() - last < 400) return;
  last = millis();
  uint32_t idle = millis() - lastActivity;
  uint8_t want;
  if (nightActive()) want = cfg.nightBright;
  else if (cfg.dimSec > 0 && idle > (uint32_t)cfg.dimSec * 1000UL) want = cfg.dimBright;
  else want = cfg.bright;
  screenDimmed = (want != cfg.bright);
  setBacklight(want);
}

// ---------- Wi-Fi ----------
static uint32_t wstateSince = 0, staLostSince = 0, apIdleSince = 0, lastStaRetry = 0;
static bool mdnsPending = false;
static bool serverUp = false;
static uint8_t prevWmode = 1;

static void startAP(bool withSta) {
  WiFi.mode(withSta ? WIFI_AP_STA : WIFI_AP);
  WiFi.softAPConfig(IPAddress(192, 168, 4, 1), IPAddress(192, 168, 4, 1), IPAddress(255, 255, 255, 0));
  WiFi.softAP(AP_SSID, AP_PASS, 1, 0, 4);
  WiFi.setSleep(false);
}

static void applyWifi() {
  needWifiApply = false;
  if (WiFi.getMode() != WIFI_OFF) MDNS.end();
  WiFi.setHostname(AP_HOST);
  if (cfg.wmode == 0) {
    if (serverUp) { server.stop(); serverUp = false; }
    WiFi.softAPdisconnect(true);
    WiFi.disconnect(true);
    WiFi.mode(WIFI_OFF);
    wstate = WS_OFF;
  } else {
    if (cfg.wmode == 2 && cfg.ssid.length() > 0) {
      WiFi.softAPdisconnect(true);
      WiFi.mode(WIFI_STA);
      WiFi.setAutoReconnect(true);
      WiFi.begin(cfg.ssid.c_str(), cfg.wpass.c_str());
      wstate = WS_STA_TRY;
    } else {
      WiFi.disconnect(false);
      startAP(false);
      wstate = WS_AP;
    }
    // Сетевой стек (lwip) поднимается только вместе с режимом Wi-Fi, поэтому
    // HTTP-сервер можно запускать лишь после WiFi.mode()/softAP(). Иначе
    // netconn_new возвращает NULL и устройство падает на assert внутри lwip.
    if (!serverUp && WiFi.getMode() != WIFI_OFF) { server.begin(); serverUp = true; }
    mdnsPending = true;
  }
  wstateSince = millis();
  staLostSince = apIdleSince = 0;
  dirty = true;
}

static void startMdns() {
  mdnsPending = false;
  if (!MDNS.begin(AP_HOST)) return;
  MDNS.addService("http", "tcp", 80);
  MDNS.addService("sticks3", "tcp", 80);                      // для поиска из приложения
  MDNS.addServiceTxt("sticks3", "tcp", "name", bleName.c_str());
  MDNS.addServiceTxt("sticks3", "tcp", "ver", FW_VER);
}

static void wifiTick() {
  static uint32_t last = 0;
  if (needWifiApply) { applyWifi(); return; }
  if (millis() - last < 500) return;
  last = millis();
  bool sta = WiFi.status() == WL_CONNECTED;
  switch (wstate) {
    case WS_STA_TRY:
      if (sta) { wstate = WS_STA_OK; mdnsPending = true; dirty = true; }
      else if (millis() - wstateSince > 15000) {              // не вышло — поднимаем резервную точку
        startAP(true); wstate = WS_AP_STA; wstateSince = millis(); lastStaRetry = millis();
        mdnsPending = true; dirty = true;
      }
      break;
    case WS_STA_OK:
      if (sta) staLostSince = 0;
      else if (!staLostSince) staLostSince = millis();
      else if (millis() - staLostSince > 20000) { startAP(true); wstate = WS_AP_STA; lastStaRetry = millis(); mdnsPending = true; dirty = true; }
      break;
    case WS_AP_STA:
      if (sta) {
        if (WiFi.softAPgetStationNum() == 0) {
          if (!apIdleSince) apIdleSince = millis();
          else if (millis() - apIdleSince > 8000) {            // дом снова доступен, к точке никто не подключён
            WiFi.softAPdisconnect(true); WiFi.mode(WIFI_STA); wstate = WS_STA_OK;
            apIdleSince = 0; mdnsPending = true; dirty = true;
          }
        } else apIdleSince = 0;
      } else if (millis() - lastStaRetry > 30000 && cfg.ssid.length()) {
        lastStaRetry = millis();
        WiFi.begin(cfg.ssid.c_str(), cfg.wpass.c_str());
      }
      break;
    default: break;
  }
  if (mdnsPending && (wstate == WS_AP || (wstate != WS_OFF && sta) || wstate == WS_AP_STA)) startMdns();
}

// ---------- общий API (HTTP и Bluetooth используют одни и те же функции) ----------
static String jsonEscape(const String& s) {
  String o;
  o.reserve(s.length() + 8);
  for (size_t i = 0; i < s.length(); i++) {
    char c = s.charAt(i);
    switch (c) {
      case '"': o += "\\\""; break;
      case '\\': o += "\\\\"; break;
      case '\n': o += "\\n"; break;
      case '\r': o += "\\r"; break;
      case '\t': o += "\\t"; break;
      default:
        if ((uint8_t)c < 0x20) { char b[8]; snprintf(b, sizeof(b), "\\u%04x", (uint8_t)c); o += b; }
        else o += c;
    }
  }
  return o;
}

static String sanitize(const String& in) {
  String n = in;
  int slash = n.lastIndexOf('/');
  if (slash >= 0) n = n.substring(slash + 1);
  slash = n.lastIndexOf('\\');
  if (slash >= 0) n = n.substring(slash + 1);
  n.replace(":", "_");
  if (n == "." || n == ".." || n.length() == 0) n = "file";
  if (n.length() > 64) {
    int cut = n.length() - 64;
    while (cut < (int)n.length() && ((uint8_t)n[cut] & 0xC0) == 0x80) cut++;
    n = n.substring(cut);
  }
  return n;
}

static unsigned long fsFree() { return (unsigned long)(LittleFS.totalBytes() - LittleFS.usedBytes()); }

static String stateJson() {
  const std::vector<int>& ids = noteIds();
  int idx = 0;
  for (int i = 0; i < (int)ids.size(); i++) if (ids[i] == curNote) idx = i + 1;
  int batt = M5.Power.getBatteryLevel();
  if (batt < 0) batt = 0;
  String j = "{\"fw\":\"" + String(FW_VER) + "\",\"proto\":3,\"ok\":1";
  j += ",\"wifi\":" + String(wstate != WS_OFF ? 1 : 0);
  j += ",\"ssid\":\"" + String(AP_SSID) + "\",\"pass\":\"" + String(AP_PASS) + "\"";
  j += ",\"ip\":\"" + jsonEscape(curIp()) + "\"";
  j += ",\"home\":\"" + jsonEscape(cfg.ssid) + "\"";
  j += ",\"sta\":" + String(WiFi.status() == WL_CONNECTED ? 1 : 0);
  j += ",\"staip\":\"" + (WiFi.status() == WL_CONNECTED ? WiFi.localIP().toString() : String("")) + "\"";
  j += ",\"note\":" + String(curNote) + ",\"index\":" + String(idx) + ",\"count\":" + String((int)ids.size());
  j += ",\"batt\":" + String(batt) + ",\"chg\":" + String(M5.Power.isCharging() ? 1 : 0);
  j += ",\"free\":" + String(fsFree()) + ",\"total\":" + String((unsigned long)LittleFS.totalBytes());
  j += ",\"heap\":" + String((unsigned long)ESP.getFreeHeap());
  j += ",\"w\":" + String(W) + ",\"h\":" + String(H);
  j += ",\"rot\":" + String(curRot) + ",\"rotmode\":" + String(cfg.rot) + ",\"rinv\":" + String(cfg.rinv ? 1 : 0);
  j += ",\"wmode\":" + String(cfg.wmode) + ",\"ble\":" + String(cfg.ble ? 1 : 0) + ",\"blesec\":" + String(cfg.blesec ? 1 : 0);
  j += ",\"blename\":\"" + bleName + "\",\"bright\":" + String(cfg.bright) + ",\"uf\":" + String(ufOk ? 1 : 0);
  j += ",\"night\":" + String(cfg.night) + ",\"nstart\":" + String(cfg.nightStart) + ",\"nend\":" + String(cfg.nightEnd);
  j += ",\"nbright\":" + String(cfg.nightBright) + ",\"dimsec\":" + String(cfg.dimSec) + ",\"dbright\":" + String(cfg.dimBright);
  j += ",\"hour\":" + String(localHour()) + ",\"dim\":" + String(screenDimmed ? 1 : 0) + ",\"nighton\":" + String(nightActive() ? 1 : 0);
  j += ",\"frame\":" + String(frameNo) + "}";
  return j;
}

static String notesJson() {
  const std::vector<int> ids = noteIds();
  String j = "{\"count\":" + String((int)ids.size()) + ",\"notes\":[";
  for (size_t i = 0; i < ids.size(); i++) {
    int id = ids[i];
    File f = LittleFS.open(notePath(id), "r");
    size_t sz = f ? f.size() : 0;
    if (f) f.close();
    bool img = hasImage(id);
    if (img && sz == 0) sz = proto::IMG_BYTES;
    if (i) j += ",";
    j += "{\"id\":" + String(id) + ",\"name\":\"" + jsonEscape(noteTitle(id)) + "\",\"size\":" + String((unsigned long)sz) + ",\"img\":" + String(img ? 1 : 0) + "}";
  }
  j += "]}";
  return j;
}

static String filesJson() {
  File dir = LittleFS.open(DIR_FILES);
  String j = "{\"free\":" + String(fsFree()) + ",\"total\":" + String((unsigned long)LittleFS.totalBytes()) + ",\"files\":[";
  bool first = true;
  if (dir) {
    File f = dir.openNextFile();
    while (f) {
      if (!f.isDirectory()) {
        String n = f.name();
        int slash = n.lastIndexOf('/');
        if (slash >= 0) n = n.substring(slash + 1);
        if (!first) j += ",";
        first = false;
        j += "{\"name\":\"" + jsonEscape(n) + "\",\"size\":" + String((unsigned long)f.size()) + "}";
      }
      f = dir.openNextFile();
    }
  }
  j += "]}";
  return j;
}

static int apiNoteNew(const String& nameIn) {
  int id = nextNoteId();
  String name = nameIn;
  name.trim();
  writeNote(id, name.length() ? name + "\n" : String());
  curNote = id;
  scrollLine = 0;
  dirty = true;
  return id;
}

static bool apiNoteRename(int id, const String& nameIn) {
  if (id <= 0 || (!LittleFS.exists(notePath(id)) && !hasImage(id))) return false;
  String name = nameIn;
  name.trim();
  String t = readNote(id);
  int nl = t.indexOf('\n');
  String rest = (nl >= 0) ? t.substring(nl + 1) : String();
  writeNote(id, name + "\n" + rest);
  if (id == curNote) dirty = true;
  return true;
}

static void apiNoteDelete(int id) {
  LittleFS.remove(notePath(id));
  LittleFS.remove(imgPath(id));
  freeImgCache();
  invalidateNotes();
  if (id == curNote) {
    const std::vector<int>& ids = noteIds();
    curNote = ids.empty() ? 0 : ids.front();
    scrollLine = 0;
  }
  dirty = true;
}

static void apiFormat() {
  imgAbort();
  freeImgCache();
  LittleFS.format();
  LittleFS.begin(true);
  ensureDirs();
  invalidateNotes();
  curNote = 0; scrollLine = 0; dirty = true;
}

static void goNote(int dir) {
  const std::vector<int>& ids = noteIds();
  if (ids.empty()) return;
  int idx = 0;
  for (int i = 0; i < (int)ids.size(); i++) if (ids[i] == curNote) idx = i;
  curNote = ids[(idx + dir + ids.size()) % ids.size()];
  scrollLine = 0;
  dirty = true;
}

static void bleSetEnabled(bool on);
static void bleForget();

static void wifiToggle() {
  if (cfg.wmode != 0) { prevWmode = cfg.wmode; cfg.wmode = 0; }
  else cfg.wmode = prevWmode ? prevWmode : 1;
  saveSettings();
  needWifiApply = true;
  dirty = true;
}

static void setRotMode(uint8_t m) {
  cfg.rot = m > 4 ? 0 : m;
  saveSettings();
  if (cfg.rot < 4) applyRotation(cfg.rot);
  dirty = true;
}

static void scheduleReboot() { rebootAt = millis() + 900; }

// Изменение пункта меню; dir: +1 / -1; activate — нажатие OK на «действии».
static void menuChange(int item, int dir, bool activate) {
  switch (item) {
    case M_ROT: setRotMode((cfg.rot + (dir > 0 ? 1 : 4)) % 5); break;
    case M_RINV: cfg.rinv = !cfg.rinv; saveSettings(); break;
    case M_WIFI: cfg.wmode = (cfg.wmode + (dir > 0 ? 1 : 2)) % 3; saveSettings(); needWifiApply = true; break;
    case M_BLE: cfg.ble = !cfg.ble; saveSettings(); bleSetEnabled(cfg.ble); break;
    case M_BLESEC: cfg.blesec = !cfg.blesec; saveSettings(); scheduleReboot(); break;
    case M_BRIGHT: {
      int b = cfg.bright + (dir > 0 ? 20 : -20);
      if (b > 100) b = 20;
      if (b < 20) b = 100;
      cfg.bright = b; saveSettings();
      setBacklight(b);
      break;
    }
    case M_NIGHT: {
      cfg.night = (uint8_t)((cfg.night + (dir > 0 ? 1 : 2)) % 3);   // выкл -> авто -> вкл
      saveSettings();
      markActivity();
      break;
    }
    case M_DIM: {
      static const uint16_t steps[] = {0, 15, 30, 60, 120, 300};
      int idx = 2;
      for (int i = 0; i < 6; i++) if (steps[i] == cfg.dimSec) { idx = i; break; }
      idx = (idx + (dir > 0 ? 1 : 5)) % 6;
      cfg.dimSec = steps[idx];
      saveSettings();
      markActivity();
      break;
    }
    case M_NEW: if (activate) { apiNoteNew("Новая заметка"); uiMode = UI_NOTES; } break;
    case M_INFO: if (activate) { infoFromMenu = true; uiMode = UI_INFO; } break;
    case M_FORGET: if (activate) bleForget(); break;
    case M_EXIT: if (activate) uiMode = UI_NOTES; break;
  }
  dirty = true;
}

// Виртуальные кнопки: u d l r o b (вверх, вниз, влево, вправо, OK, назад)
static void uiKey(char k) {
  markActivity();
  if (uiMode == UI_INFO) { uiMode = infoFromMenu ? UI_MENU : UI_NOTES; infoFromMenu = false; splashUntil = 0; dirty = true; return; }
  if (uiMode == UI_MENU) {
    switch (k) {
      case 'u': menuSel = (menuSel + M_COUNT - 1) % M_COUNT; break;
      case 'd': menuSel = (menuSel + 1) % M_COUNT; break;
      case 'l': menuChange(menuSel, -1, false); break;
      case 'r': menuChange(menuSel, +1, false); break;
      case 'o': menuChange(menuSel, +1, true); break;
      case 'b': uiMode = UI_NOTES; break;
    }
    dirty = true;
    return;
  }
  switch (k) {
    case 'u': scrollLine -= 2; clampScroll(); break;
    case 'd': scrollLine += 2; clampScroll(); break;
    case 'l': goNote(-1); break;
    case 'r': goNote(+1); break;
    case 'o': uiMode = UI_MENU; menuSel = 0; break;
    case 'b': scrollLine = 0; break;
  }
  dirty = true;
}

// Кнопки удалённого пульта (HTTP /key и Bluetooth OP_KEY)
static bool applyKey(const String& b) {
  if (b == "up") uiKey('u');
  else if (b == "down") uiKey('d');
  else if (b == "left" || b == "prev") uiKey('l');
  else if (b == "right" || b == "next") uiKey('r');
  else if (b == "ok") uiKey('o');
  else if (b == "back") uiKey('b');
  else if (b == "pageup") { scrollLine -= 6; clampScroll(); dirty = true; }
  else if (b == "pagedown") { scrollLine += 6; clampScroll(); dirty = true; }
  else if (b == "menu") { uiMode = uiMode == UI_MENU ? UI_NOTES : UI_MENU; menuSel = 0; dirty = true; }
  else if (b == "wifi") wifiToggle();
  else if (b == "new") { apiNoteNew("Новая заметка"); }
  else if (b == "rot") setRotMode((cfg.rot + 1) % 5);        // 0 → 90 → 180 → 270 → авто
  else if (b == "rot0") setRotMode(0);
  else if (b == "rot1") setRotMode(1);
  else if (b == "rot2") setRotMode(2);
  else if (b == "rot3") setRotMode(3);
  else if (b == "rotauto") setRotMode(4);
  else return false;
  return true;
}

// Настройки в виде строк "ключ=значение" (HTTP /api/set и Bluetooth OP_SET_PUT)
static void applySettingsKV(const String& kv) {
  bool wifiChg = false;
  int pos = 0;
  while (pos < (int)kv.length()) {
    int nl = kv.indexOf('\n', pos);
    if (nl < 0) nl = kv.length();
    String line = kv.substring(pos, nl);
    pos = nl + 1;
    if (line.endsWith("\r")) line.remove(line.length() - 1);
    int eq = line.indexOf('=');
    if (eq <= 0) continue;
    String k = line.substring(0, eq), v = line.substring(eq + 1);
    if (k == "rot") { setRotMode(v == "auto" ? 4 : (uint8_t)(v.toInt() & 3)); }
    else if (k == "rinv") { cfg.rinv = v.toInt() != 0; }
    else if (k == "wmode") { cfg.wmode = constrain(v.toInt(), 0, 2); wifiChg = true; }
    else if (k == "ssid") { cfg.ssid = v; wifiChg = true; }
    else if (k == "wpass") { cfg.wpass = v; wifiChg = true; }
    else if (k == "ble") { cfg.ble = v.toInt() != 0; saveSettings(); bleSetEnabled(cfg.ble); }
    else if (k == "blesec") { bool n = v.toInt() != 0; if (n != cfg.blesec) { cfg.blesec = n; scheduleReboot(); } }
    else if (k == "bright") { cfg.bright = constrain(v.toInt(), 10, 100); setBacklight(cfg.bright); }
    else if (k == "night") { cfg.night = constrain(v.toInt(), 0, 2); }
    else if (k == "nstart") { cfg.nightStart = constrain(v.toInt(), 0, 23); }
    else if (k == "nend") { cfg.nightEnd = constrain(v.toInt(), 0, 23); }
    else if (k == "nbright") { cfg.nightBright = constrain(v.toInt(), 1, 100); }
    else if (k == "dimsec") { cfg.dimSec = constrain(v.toInt(), 0, 3600); }
    else if (k == "dbright") { cfg.dimBright = constrain(v.toInt(), 1, 100); }
    else if (k == "time") {
      uint32_t t = (uint32_t)v.toDouble();
      if (t > 1000000000UL) { cfg.epoch = t; timeBase = millis(); }
    }
    else if (k == "act") {
      if (v == "bleforget") bleForget();
      else if (v == "reboot") scheduleReboot();
    }
  }
  saveSettings();
  if (wifiChg) needWifiApply = true;
  dirty = true;
}

// ---------- кадр экрана для телефона ----------
static void renderNow() {
  render();
  if (canvas.width() > 0 && canvas.height() > 0) canvas.pushSprite(0, 0);   // буфер мог не создаться
  frameNo++;
  dirty = false;
}

// Заголовок [u32 кадр][u16 w][u16 h][u8 enc] + тело. Возвращает malloc-буфер (или nullptr).
static uint8_t* buildScreenReply(uint32_t since, size_t* outLen) {
  if (dirty) renderNow();
  size_t cap = proto::SCREEN_HDR + proto::rleCapacity(W, H);
  uint8_t* b = (uint8_t*)malloc(cap);
  if (!b) return nullptr;
  proto::put32(b, frameNo);
  proto::put16(b + 4, W);
  proto::put16(b + 6, H);
  if (since == frameNo) { b[8] = proto::ENC_SAME; *outLen = proto::SCREEN_HDR; return b; }
  size_t n = proto::encodePalRle([](int x, int y) -> uint16_t { return (uint16_t)canvas.readPixel(x, y); },
                                 W, H, b + proto::SCREEN_HDR, cap - proto::SCREEN_HDR);
  if (!n) { free(b); return nullptr; }
  b[8] = proto::ENC_PAL_RLE;
  *outLen = proto::SCREEN_HDR + n;
  return b;
}

// ---------- обновление прошивки (OTA) ----------
// Образ пишется во второй слот приложения. Работающая прошивка остаётся целой,
// переключение происходит только после успешной проверки; при обрыве связи
// устройство продолжает работать как раньше.
static esp_ota_handle_t otaHandle = 0;
static const esp_partition_t* otaPart = nullptr;
static uint32_t otaWritten = 0, otaCrc = 0;
static volatile bool otaActive = false;
static volatile bool otaCancel = false;   // связь оборвалась — отменить в основном цикле
static bool otaFailed = false;

static void otaAbort() {
  if (otaActive) esp_ota_abort(otaHandle);
  otaActive = false;
  otaPart = nullptr;
  otaWritten = otaCrc = 0;
}

static bool otaBegin(uint32_t size) {
  if (otaActive) otaAbort();
  otaPart = esp_ota_get_next_update_partition(nullptr);
  if (!otaPart) { Serial.println("[ota] нет второго слота"); return false; }
  if (size && size > otaPart->size) {
    Serial.printf("[ota] образ %u > слота %u\n", size, (unsigned)otaPart->size);
    otaPart = nullptr;
    return false;
  }
  size_t imageSize = size ? size : OTA_SIZE_UNKNOWN;
  if (esp_ota_begin(otaPart, imageSize, &otaHandle) != ESP_OK) {
    Serial.println("[ota] esp_ota_begin failed");
    otaPart = nullptr;
    return false;
  }
  otaWritten = otaCrc = 0;
  otaFailed = false;
  otaActive = true;
  markActivity();
  Serial.printf("[ota] старт: слот %s, до %u байт\n", otaPart->label, (unsigned)otaPart->size);
  return true;
}

static bool otaWrite(uint32_t off, const uint8_t* d, size_t n) {
  if (!otaActive || !otaPart || off != otaWritten) return false;
  if ((uint64_t)otaWritten + n > (uint64_t)otaPart->size) return false;   // не влезает в слот
  if (esp_ota_write(otaHandle, d, n) != ESP_OK) return false;
  otaCrc = esp_rom_crc32_le(otaCrc, d, n);
  otaWritten += n;
  return true;
}

static bool otaFinish(uint32_t crc) {
  if (!otaActive) return false;
  if (crc && crc != otaCrc) {
    Serial.printf("[ota] CRC не совпал: %08X != %08X\n", (unsigned)crc, (unsigned)otaCrc);
    otaAbort();
    return false;
  }
  if (esp_ota_end(otaHandle) != ESP_OK) {
    Serial.println("[ota] esp_ota_end failed");
    otaActive = false;
    otaPart = nullptr;
    return false;
  }
  otaActive = false;
  if (esp_ota_set_boot_partition(otaPart) != ESP_OK) {
    Serial.println("[ota] set_boot failed");
    otaPart = nullptr;
    return false;
  }
  Serial.printf("[ota] готово: %u байт, CRC %08X, перезагрузка\n", (unsigned)otaWritten, (unsigned)otaCrc);
  otaPart = nullptr;
  return true;
}
// ---------- HTTP ----------
static void sendJson(int code, const String& body) {
  server.sendHeader("Cache-Control", "no-store");
  server.send(code, "application/json; charset=utf-8", body);
}

static void hRoot() { server.sendHeader("Cache-Control", "no-store"); server.send_P(200, "text/html; charset=utf-8", WEB_HTML); }
static void hState() { sendJson(200, stateJson()); }
static void hNotes() { sendJson(200, notesJson()); }

static void hNoteGet() {
  int id = server.hasArg("id") ? server.arg("id").toInt() : curNote;
  if (!LittleFS.exists(notePath(id))) { sendJson(404, "{\"err\":\"no note\"}"); return; }
  server.sendHeader("Cache-Control", "no-store");
  server.send(200, "text/plain; charset=utf-8", readNote(id));
}

static void hNotePost() {
  int id = server.hasArg("id") ? server.arg("id").toInt() : curNote;
  if (id <= 0) { sendJson(400, "{\"err\":\"bad id\"}"); return; }
  String body = server.arg("plain");
  if (!writeNote(id, body)) { sendJson(500, "{\"err\":\"write\"}"); return; }
  if (id == curNote) dirty = true;
  sendJson(200, "{\"ok\":1,\"size\":" + String((int)body.length()) + "}");
}

static void hNew() { int id = apiNoteNew(server.hasArg("name") ? server.arg("name") : String()); sendJson(200, "{\"ok\":1,\"id\":" + String(id) + "}"); }

static void hRename() {
  int id = server.hasArg("id") ? server.arg("id").toInt() : curNote;
  if (!apiNoteRename(id, server.arg("name"))) { sendJson(404, "{\"err\":\"no note\"}"); return; }
  sendJson(200, "{\"ok\":1}");
}

static void hDelete() {
  int id = server.hasArg("id") ? server.arg("id").toInt() : curNote;
  if (id <= 0) { sendJson(400, "{\"err\":\"bad id\"}"); return; }
  apiNoteDelete(id);
  sendJson(200, "{\"ok\":1}");
}

static void hFiles() { sendJson(200, filesJson()); }

// Photo note upload over Wi-Fi: raw chunks at ?id=N&off=O, then finalize.
static void hImgPost() {
  int id = server.hasArg("id") ? server.arg("id").toInt() : 0;
  uint32_t off = server.hasArg("off") ? (uint32_t)server.arg("off").toInt() : 0;
  String body = server.arg("plain");
  if (id <= 0) { sendJson(400, "{\"err\":\"id\"}"); return; }
  if (!imgWrite(id, off, (const uint8_t*)body.c_str(), body.length())) { sendJson(500, "{\"err\":\"write\"}"); return; }
  sendJson(200, "{\"ok\":1,\"off\":" + String((unsigned long)g_imgOff) + "}");
}

static void hImgEnd() {
  int id = server.hasArg("id") ? server.arg("id").toInt() : 0;
  uint32_t total = server.hasArg("size") ? (uint32_t)server.arg("size").toInt() : 0;
  if (!imgFinish(id, total)) { sendJson(400, "{\"err\":\"size\"}"); return; }
  sendJson(200, "{\"ok\":1}");
}

static void hFileGet() {
  if (!server.hasArg("name")) { sendJson(400, "{\"err\":\"name\"}"); return; }
  String n = sanitize(server.arg("name"));
  File f = LittleFS.open(String(DIR_FILES) + "/" + n, "r");
  if (!f) { sendJson(404, "{\"err\":\"not found\"}"); return; }
  server.sendHeader("Content-Disposition", "attachment; filename=\"" + n + "\"");
  server.streamFile(f, "application/octet-stream");
  f.close();
}

static void hDeleteFile() { LittleFS.remove(String(DIR_FILES) + "/" + sanitize(server.arg("name"))); sendJson(200, "{\"ok\":1}"); }
static void hFormat() { apiFormat(); sendJson(200, "{\"ok\":1}"); }

// Обновление прошивки по Wi-Fi: multipart-файл "firmware".
static void hOtaDone() {
  if (otaFailed || !otaActive) { otaAbort(); sendJson(400, "{\"err\":\"ota\"}"); return; }
  if (!otaFinish(0)) { sendJson(500, "{\"err\":\"ota end\"}"); return; }
  sendJson(200, "{\"ok\":1}");
  scheduleReboot();
}

static void hOtaUpload() {
  HTTPUpload& up = server.upload();
  if (up.status == UPLOAD_FILE_START) {
    otaFailed = false;
    if (!otaBegin((uint32_t)up.totalSize)) otaFailed = true;
  } else if (up.status == UPLOAD_FILE_WRITE) {
    if (!otaFailed && (!otaActive || !otaWrite(otaWritten, up.buf, up.currentSize))) otaFailed = true;
  } else if (up.status == UPLOAD_FILE_END) {
    if (otaActive && otaWritten == 0) otaFailed = true;
  } else if (up.status == UPLOAD_FILE_ABORTED) {
    otaAbort();
    otaFailed = true;
  }
}

static void hKey() {
  if (!applyKey(server.arg("b"))) { sendJson(400, "{\"err\":\"bad key\"}"); return; }
  sendJson(200, "{\"ok\":1}");
}

static void hSet() {
  markActivity();
  String kv = server.arg("plain");
  if (!kv.length()) {                                   // ?k=v&k2=v2
    for (int i = 0; i < server.args(); i++) kv += server.argName(i) + "=" + server.arg(i) + "\n";
  }
  applySettingsKV(kv);
  sendJson(200, stateJson());
}

static void hScreenRle() {
  size_t n = 0;
  uint32_t since = server.hasArg("f") ? (uint32_t)server.arg("f").toInt() : 0;
  uint8_t* b = buildScreenReply(since, &n);
  if (!b) { sendJson(500, "{\"err\":\"mem\"}"); return; }
  server.sendHeader("Cache-Control", "no-store");
  server.setContentLength(n);
  server.send(200, "application/octet-stream", "");
  server.sendContent((const char*)b, n);
  free(b);
}

static void hScreenRaw() {
  if (dirty) renderNow();
  const uint32_t total = (uint32_t)W * H * 2;
  server.sendHeader("X-Frame", String(frameNo));
  server.sendHeader("X-W", String(W));
  server.sendHeader("X-H", String(H));
  server.sendHeader("Cache-Control", "no-store");
  server.setContentLength(total);
  server.send(200, "application/octet-stream", "");
  uint8_t row[2 * 256];
  for (int y = 0; y < H; y++) {
    int i = 0;
    for (int x = 0; x < W; x++) { uint16_t c = canvas.readPixel(x, y); row[i++] = c >> 8; row[i++] = c & 0xFF; }
    server.sendContent((const char*)row, W * 2);
  }
}

static void hScreenBmp() {
  if (dirty) renderNow();
  const int rowBytes = ((W * 3 + 3) / 4) * 4;
  const uint32_t total = 54 + (uint32_t)rowBytes * H;
  server.setContentLength(total);
  server.sendHeader("X-Frame", String(frameNo));
  server.sendHeader("X-W", String(W));
  server.sendHeader("X-H", String(H));
  server.sendHeader("Cache-Control", "no-store");
  server.send(200, "image/bmp", "");
  uint8_t hdr[54] = {0};
  hdr[0] = 'B'; hdr[1] = 'M';
  memcpy(hdr + 2, &total, 4);
  uint32_t off = 54; memcpy(hdr + 10, &off, 4);
  uint32_t ihs = 40; memcpy(hdr + 14, &ihs, 4);
  int32_t w32 = W; memcpy(hdr + 18, &w32, 4);
  int32_t h32 = H; memcpy(hdr + 22, &h32, 4);
  uint16_t planes = 1; memcpy(hdr + 26, &planes, 2);
  uint16_t bpp = 24; memcpy(hdr + 28, &bpp, 2);
  memcpy(hdr + 34, &total, 4);
  server.sendContent((const char*)hdr, 54);
  uint8_t row[3 * 256];
  for (int y = H - 1; y >= 0; y--) {
    int i = 0;
    for (int x = 0; x < W; x++) {
      uint16_t c = canvas.readPixel(x, y);
      row[i++] = (uint8_t)(((c >> 0) & 0x1F) * 255 / 31);
      row[i++] = (uint8_t)(((c >> 5) & 0x3F) * 255 / 63);
      row[i++] = (uint8_t)(((c >> 11) & 0x1F) * 255 / 31);
    }
    while (i < rowBytes) row[i++] = 0;
    server.sendContent((const char*)row, rowBytes);
  }
}

static int uploadCount = 0;
static File uploadFile;
static String uploadName;

static void hUploadDone() {
  if (uploadCount == 0) { sendJson(400, "{\"err\":\"no file\"}"); return; }
  sendJson(200, "{\"ok\":1,\"name\":\"" + jsonEscape(uploadName) + "\",\"size\":" + String(uploadCount) + "}");
  uploadCount = 0;
}

static void hUploadData() {
  HTTPUpload& up = server.upload();
  if (up.status == UPLOAD_FILE_START) {
    uploadName = sanitize(up.filename);
    uploadFile = LittleFS.open(String(DIR_FILES) + "/" + uploadName, "w");
    uploadCount = 0;
  } else if (up.status == UPLOAD_FILE_WRITE) {
    if (uploadFile) { uploadFile.write(up.buf, up.currentSize); uploadCount += up.currentSize; }
  } else if (up.status == UPLOAD_FILE_END) {
    if (uploadFile) uploadFile.close();
  } else if (up.status == UPLOAD_FILE_ABORTED) {
    if (uploadFile) uploadFile.close();
    uploadCount = 0;
  }
}

static void setupHttp() {
  server.on("/", HTTP_GET, hRoot);
  server.on("/screen.bmp", HTTP_GET, hScreenBmp);
  server.on("/screen.raw", HTTP_GET, hScreenRaw);
  server.on("/screen.rle", HTTP_GET, hScreenRle);
  server.on("/key", HTTP_GET, hKey);
  server.on("/api/state", HTTP_GET, hState);
  server.on("/api/set", HTTP_ANY, hSet);
  server.on("/api/notes", HTTP_GET, hNotes);
  server.on("/api/note", HTTP_GET, hNoteGet);
  server.on("/api/note", HTTP_POST, hNotePost);
  server.on("/api/new", HTTP_ANY, hNew);
  server.on("/api/rename", HTTP_POST, hRename);
  server.on("/api/delete", HTTP_POST, hDelete);
  server.on("/api/files", HTTP_GET, hFiles);
server.on("/api/img", HTTP_POST, hImgPost);
server.on("/api/imgend", HTTP_POST, hImgEnd);
  server.on("/api/upload", HTTP_POST, hUploadDone, hUploadData);
  server.on("/api/deletefile", HTTP_POST, hDeleteFile);
  server.on("/api/format", HTTP_POST, hFormat);
  server.on("/api/ota", HTTP_POST, hOtaDone, hOtaUpload);
  server.on("/file", HTTP_GET, hFileGet);
  server.onNotFound([]() { sendJson(404, "{\"err\":\"not found\"}"); });
}

// ---------- Bluetooth LE ----------
static NimBLECharacteristic* bleTx = nullptr;
static volatile uint16_t bleConn = 0xFFFF;
static volatile bool bleSubscribed = false;
static volatile bool bleReset = false;
static SemaphoreHandle_t bleMtx = nullptr;
static std::vector<uint8_t> bleRxBuf;
static proto::Parser bleParser;

static File bleUp;
static String bleUpName;
static uint32_t bleUpOff = 0;
static bool bleUpOpen = false;

static void bleUpAbort() {
  if (bleUpOpen) { bleUp.close(); LittleFS.remove(String(DIR_FILES) + "/" + bleUpName); bleUpOpen = false; }
}

class SrvCb : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* s, NimBLEConnInfo& ci) override {
    bleConnected = true;
    bleConn = ci.getConnHandle();
    markActivity();
    s->updateConnParams(ci.getConnHandle(), 12, 24, 0, 400);      // 15–30 мс: быстрее передача
    if (cfg.blesec) NimBLEDevice::startSecurity(ci.getConnHandle());
    dirty = true;
  }
  void onDisconnect(NimBLEServer*, NimBLEConnInfo&, int) override {
    bleConnected = false; bleSubscribed = false; bleReset = true; blePin = 0; bleConn = 0xFFFF;
    if (otaActive) otaCancel = true;                              // отменим из основного цикла
    if (cfg.ble) NimBLEDevice::startAdvertising();
    dirty = true;
  }
  uint32_t onPassKeyDisplay() override {
    uint32_t p = esp_random() % 1000000;
    if (p == 0) p = 123457;
    blePin = p;
    blePinUntil = millis() + 120000;
    dirty = true;
    return p;
  }
  void onAuthenticationComplete(NimBLEConnInfo& ci) override {
    blePin = 0;
    dirty = true;
    if (cfg.blesec && !ci.isEncrypted()) NimBLEDevice::getServer()->disconnect(ci.getConnHandle());
  }
};

class RxCb : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* c, NimBLEConnInfo&) override {
    const NimBLEAttValue& v = c->getValue();
    if (bleMtx && xSemaphoreTake(bleMtx, pdMS_TO_TICKS(50))) {
      if (bleRxBuf.size() < proto::MAX_PAYLOAD + 4096) bleRxBuf.insert(bleRxBuf.end(), v.data(), v.data() + v.size());
      xSemaphoreGive(bleMtx);
    }
  }
};

class TxCb : public NimBLECharacteristicCallbacks {
  void onSubscribe(NimBLECharacteristic*, NimBLEConnInfo&, uint16_t subValue) override { bleSubscribed = subValue != 0; }
};

static SrvCb srvCb;
static RxCb rxCb;
static TxCb txCb;

// отправка кадра: режем на пакеты по (MTU-3) и ждём, если стек занят
static bool bleSend(uint8_t op, uint16_t id, const uint8_t* data, size_t len) {
  if (!bleConnected || !bleTx) return false;
  NimBLEServer* s = NimBLEDevice::getServer();
  uint16_t mtu = s ? s->getPeerMTU(bleConn) : 23;
  size_t chunk = mtu > 23 ? mtu - 3 : 20;
  if (chunk > 244) chunk = 244;                                   // один пакет Data Length Extension
  uint8_t hdr[proto::HDR];
  proto::putHeader(hdr, op, id, len);
  uint8_t buf[256];
  size_t total = proto::HDR + len, sent = 0;
  while (sent < total) {
    size_t n = total - sent < chunk ? total - sent : chunk;
    for (size_t i = 0; i < n; i++) {
      size_t p = sent + i;
      buf[i] = p < proto::HDR ? hdr[p] : data[p - proto::HDR];
    }
    bool ok = false;
    for (int t = 0; t < 400; t++) {
      if (!bleConnected) return false;
      if (bleTx->notify(buf, n, bleConn)) { ok = true; break; }
      delay(2);
    }
    if (!ok) return false;
    sent += n;
  }
  return true;
}

static void bleEvtFrame() {
  if (!bleConnected || !bleSubscribed) return;
  uint8_t b[4];
  proto::put32(b, frameNo);
  bleSend(proto::OP_EVT_FRAME, 0, b, 4);
}

static void bleReplyStr(const proto::Frame& f, const String& s) { bleSend(f.op | proto::OP_RESP, f.id, (const uint8_t*)s.c_str(), s.length()); }
static void bleReplyOk(const proto::Frame& f) { bleSend(f.op | proto::OP_RESP, f.id, nullptr, 0); }
static void bleErr(const proto::Frame& f, const char* m) { bleSend(proto::OP_ERR, f.id, (const uint8_t*)m, strlen(m)); }

static String strFrom(const uint8_t* d, size_t n) {
  String s;
  s.reserve(n);
  for (size_t i = 0; i < n; i++) s += (char)d[i];
  return s;
}

static void bleHandle(const proto::Frame& f) {
  using namespace proto;
  if (f.op != OP_SCREEN) markActivity();
  const uint8_t* d = f.data.data();
  size_t n = f.data.size();
  switch (f.op) {
    case OP_HELLO:
    case OP_SET_GET: bleReplyStr(f, stateJson()); break;
    case OP_KEY:
      if (applyKey(strFrom(d, n))) bleReplyOk(f); else bleErr(f, "bad key");
      break;
    case OP_SCREEN: {
      uint32_t since = n >= 4 ? get32(d) : 0;
      size_t len = 0;
      uint8_t* b = buildScreenReply(since, &len);
      if (!b) { bleErr(f, "mem"); break; }
      bleSend(f.op | OP_RESP, f.id, b, len);
      free(b);
      break;
    }
    case OP_NOTES: bleReplyStr(f, notesJson()); break;
    case OP_NOTE_GET: {
      if (n < 4) { bleErr(f, "args"); break; }
      int id = (int)get32(d);
      if (!LittleFS.exists(notePath(id))) { bleErr(f, "no note"); break; }
      bleReplyStr(f, readNote(id));
      break;
    }
    case OP_NOTE_PUT: {
      if (n < 4) { bleErr(f, "args"); break; }
      int id = (int)get32(d);
      if (id <= 0) { bleErr(f, "bad id"); break; }
      if (!writeNote(id, strFrom(d + 4, n - 4))) { bleErr(f, "write"); break; }
      if (id == curNote) dirty = true;
      bleReplyOk(f);
      break;
    }
    case OP_NOTE_NEW: {
      int id = apiNoteNew(strFrom(d, n));
      bleReplyStr(f, "{\"ok\":1,\"id\":" + String(id) + "}");
      break;
    }
    case OP_NOTE_REN: {
      if (n < 4) { bleErr(f, "args"); break; }
      if (apiNoteRename((int)get32(d), strFrom(d + 4, n - 4))) bleReplyOk(f); else bleErr(f, "no note");
      break;
    }
    case OP_NOTE_DEL: {
      if (n < 4) { bleErr(f, "args"); break; }
      apiNoteDelete((int)get32(d));
      bleReplyOk(f);
      break;
    }
    case OP_FILES: bleReplyStr(f, filesJson()); break;
    case OP_FILE_READ: {
      if (n < 9) { bleErr(f, "args"); break; }
      uint32_t off = get32(d), maxLen = get32(d + 4);
      if (maxLen > 4096) maxLen = 4096;
      File fl = LittleFS.open(String(DIR_FILES) + "/" + sanitize(strFrom(d + 8, n - 8)), "r");
      if (!fl) { bleErr(f, "not found"); break; }
      uint32_t total = fl.size();
      std::vector<uint8_t> out(4 + maxLen);
      put32(out.data(), total);
      size_t got = 0;
      if (off < total && fl.seek(off)) got = fl.read(out.data() + 4, maxLen);
      fl.close();
      bleSend(f.op | OP_RESP, f.id, out.data(), 4 + got);
      break;
    }
    case OP_FILE_BEGIN: {
      if (n < 5) { bleErr(f, "args"); break; }
      uint32_t size = get32(d);
      bleUpAbort();
      if (fsFree() < size + 8192UL) { bleErr(f, "no space"); break; }
      bleUpName = sanitize(strFrom(d + 4, n - 4));
      bleUp = LittleFS.open(String(DIR_FILES) + "/" + bleUpName, "w");
      if (!bleUp) { bleErr(f, "open"); break; }
      bleUpOpen = true; bleUpOff = 0;
      bleReplyOk(f);
      break;
    }
    case OP_FILE_WRITE: {
      if (!bleUpOpen || n < 4) { bleErr(f, "no upload"); break; }
      uint32_t off = get32(d);
      if (off != bleUpOff) { bleErr(f, "offset"); break; }
      size_t w = bleUp.write(d + 4, n - 4);
      if (w != n - 4) { bleUpAbort(); bleErr(f, "write"); break; }
      bleUpOff += w;
      uint8_t r[4]; put32(r, bleUpOff);
      bleSend(f.op | OP_RESP, f.id, r, 4);
      break;
    }
    case OP_FILE_END: {
      if (!bleUpOpen) { bleErr(f, "no upload"); break; }
      bleUp.close(); bleUpOpen = false;
      bleReplyStr(f, "{\"ok\":1,\"name\":\"" + jsonEscape(bleUpName) + "\",\"size\":" + String(bleUpOff) + "}");
      break;
    }
    case OP_FILE_DEL:
      LittleFS.remove(String(DIR_FILES) + "/" + sanitize(strFrom(d, n)));
      bleReplyOk(f);
      break;
    // --- photo note upload (v3.1) ---
    case OP_IMG_PUT: {
      if (n < 9) { bleErr(f, "args"); break; }
      int id = (int)get32(d);
      uint32_t off = get32(d + 4);
      if (!imgWrite(id, off, d + 8, n - 8)) { bleErr(f, "img write"); break; }
      uint8_t r[4]; put32(r, g_imgOff);
      bleSend(f.op | OP_RESP, f.id, r, 4);
      break;
    }
    case OP_IMG_END: {
      if (n < 8) { bleErr(f, "args"); break; }
      int id = (int)get32(d);
      uint32_t total = get32(d + 4);
      if (!imgFinish(id, total)) { bleErr(f, "img size"); break; }
      bleReplyOk(f);
      break;
    }
    case OP_FORMAT: apiFormat(); bleReplyOk(f); break;
    case OP_SET_PUT:
      applySettingsKV(strFrom(d, n));
      bleReplyStr(f, stateJson());
      break;
    // --- обновление прошивки по Bluetooth ---
    case OP_OTA_BEGIN: {
      if (n < 4) { bleErr(f, "args"); break; }
      uint32_t size = get32(d);
      if (!otaBegin(size)) { bleErr(f, "ota begin"); break; }
      bleReplyStr(f, "{\"ok\":1,\"max\":" + String((unsigned long)otaPart->size) + "}");
      break;
    }
    case OP_OTA_DATA: {
      if (n < 4) { bleErr(f, "args"); break; }
      uint32_t off = get32(d);
      if (!otaWrite(off, d + 4, n - 4)) { otaAbort(); bleErr(f, "ota write"); break; }
      uint8_t r[4]; put32(r, otaWritten);
      bleSend(f.op | OP_RESP, f.id, r, 4);
      break;
    }
    case OP_OTA_END: {
      uint32_t crc = n >= 4 ? get32(d) : 0;
      if (!otaFinish(crc)) { bleErr(f, "ota end"); break; }
      bleReplyStr(f, "{\"ok\":1}");
      scheduleReboot();
      break;
    }
    case OP_OTA_ABORT:
      otaAbort();
      bleReplyOk(f);
      break;
    default: bleErr(f, "unknown op"); break;
  }
}

static void bleProcess() {
  if (!bleStarted) return;
  if (otaCancel) { otaCancel = false; otaAbort(); }
  if (bleReset) { bleParser.reset(); bleUpAbort(); bleReset = false; }
  if (bleMtx && xSemaphoreTake(bleMtx, 0)) {
    if (!bleRxBuf.empty()) { bleParser.feed(bleRxBuf.data(), bleRxBuf.size()); bleRxBuf.clear(); }
    xSemaphoreGive(bleMtx);
  }
  proto::Frame f;
  for (int guard = 0; guard < 6 && bleParser.next(f); guard++) bleHandle(f);
}

static void bleInit() {
  if (bleStarted) return;
  bleMtx = xSemaphoreCreateMutex();
  NimBLEDevice::init(bleName.c_str());
  NimBLEDevice::setMTU(517);
  if (cfg.blesec) {
    NimBLEDevice::setSecurityAuth(true, true, true);              // bonding + MITM (PIN) + LE Secure Connections
    NimBLEDevice::setSecurityIOCap(BLE_HS_IO_DISPLAY_ONLY);
  } else {
    NimBLEDevice::setSecurityAuth(false, false, false);
    NimBLEDevice::setSecurityIOCap(BLE_HS_IO_NO_INPUT_OUTPUT);
  }
  NimBLEServer* s = NimBLEDevice::createServer();
  s->setCallbacks(&srvCb, false);
  s->advertiseOnDisconnect(true);
  NimBLEService* svc = s->createService(BLE_SVC);
  uint32_t rxProps = NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_NR;
  if (cfg.blesec) rxProps |= NIMBLE_PROPERTY::WRITE_ENC | NIMBLE_PROPERTY::WRITE_AUTHEN;
  NimBLECharacteristic* rx = svc->createCharacteristic(BLE_RX, rxProps);
  rx->setCallbacks(&rxCb);
  bleTx = svc->createCharacteristic(BLE_TX, NIMBLE_PROPERTY::NOTIFY);
  bleTx->setCallbacks(&txCb);
  s->start();
  NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
  adv->setName(bleName.c_str());
  adv->addServiceUUID(BLE_SVC);
  adv->enableScanResponse(true);
  adv->start();
  bleStarted = true;
}

static void bleSetEnabled(bool on) {
  if (on) {
    if (!bleStarted) bleInit();
    else NimBLEDevice::getAdvertising()->start();
  } else if (bleStarted) {
    NimBLEDevice::getAdvertising()->stop();
    NimBLEServer* s = NimBLEDevice::getServer();
    if (s && bleConnected) s->disconnect(bleConn);
  }
  dirty = true;
}

static void bleForget() {
  if (bleStarted) NimBLEDevice::deleteAllBonds();
}

// ---------- setup / loop ----------
void setup() {
  Serial.begin(115200);
  delay(200);
  Serial.printf("\n[boot] StickS3 Notes Remote v%s\n", FW_VER);

  auto mcfg = M5.config();
  M5.begin(mcfg);
  Serial.printf("[boot] board %d, display %dx%d, PSRAM %u\n",
                (int)M5.getBoard(), M5.Display.width(), M5.Display.height(),
                (unsigned)ESP.getPsramSize());
  loadSettings();
  timeBase = millis();
  lastActivity = millis();
  setBacklight(cfg.bright);
  canvas.setColorDepth(16);
  applyRotation(cfg.rot == 4 ? 0 : cfg.rot);
  ufontBegin();

  // Если только что работала OTA — подтверждаем новую прошивку (откат не нужен).
  if (esp_ota_mark_app_valid_cancel_rollback() != ESP_OK)
    Serial.println("[ota] rollback marker: нет поддержки (не страшно)");

  uint8_t mac[6] = {0};
  esp_read_mac(mac, ESP_MAC_BT);
  char nm[24]; snprintf(nm, sizeof(nm), "StickS3-%02X%02X", mac[4], mac[5]);
  bleName = nm;

  if (!fsGeometryOk()) {
    Serial.println("[boot] в разделе заметок ФС другого размера — форматирую");
    esp_littlefs_format("spiffs");
  }
  if (!LittleFS.begin(true)) Serial.println("[boot] LittleFS mount failed");
  else Serial.printf("[boot] LittleFS %lu / %lu free\n", fsFree(), (unsigned long)LittleFS.totalBytes());
  ensureDirs();

  setupHttp();
  if (cfg.ble) bleInit();
  const std::vector<int>& ids = noteIds();
  if (!ids.empty()) curNote = ids.front();

  uiMode = UI_INFO;                      // заставка: сеть и Bluetooth
  splashUntil = millis() + 3500;
  hintUntil = millis() + 3500 + 7000;
  needWifiApply = true;
  Serial.printf("[boot] heap %u, ble %s, font %s\n", (unsigned)ESP.getFreeHeap(), bleName.c_str(), ufOk ? "ok" : "none");
}

void loop() {
  M5.update();
  if (M5.BtnA.isPressed() || M5.BtnB.isPressed()) markActivity();   // любое нажатие будит экран

  // --- кнопки ---
  bool menu = uiMode == UI_MENU;
  if (uiMode == UI_INFO) {
    if (splashUntil && millis() > splashUntil) uiKey('b');
    if (M5.BtnA.wasClicked() || M5.BtnB.wasClicked()) uiKey('b');
  } else if (menu) {
    if (M5.BtnA.wasClicked()) uiKey('d');
    if (M5.BtnB.wasClicked()) uiKey('o');
    if (M5.BtnA.wasHold()) uiKey('b');
    if (M5.BtnB.wasHold()) uiKey('l');
  } else {
    if (M5.BtnA.wasClicked()) uiKey('u');
    if (M5.BtnB.wasClicked()) uiKey('d');
    if (M5.BtnA.wasDoubleClicked()) { uiMode = UI_MENU; menuSel = 0; dirty = true; }
    if (M5.BtnB.wasDoubleClicked()) { scrollLine += 6; clampScroll(); dirty = true; }
    if (M5.BtnA.wasHold()) wifiToggle();
    if (M5.BtnB.wasHold()) goNote(+1);
  }

  autoRotateTick();
  brightnessTick();
  wifiTick();
  if (wstate != WS_OFF) server.handleClient();
  bleProcess();

  // PIN-код исчез по таймеру — перерисуем
  static bool pinShown = false;
  bool pinNow = blePin && millis() < blePinUntil;
  if (pinNow != pinShown) { pinShown = pinNow; dirty = true; }
  static bool hintShown = true;
  bool hintNow = millis() < hintUntil;
  if (hintNow != hintShown) { hintShown = hintNow; dirty = true; }

  if (dirty) { renderNow(); bleEvtFrame(); }

  if (rebootAt && millis() > rebootAt) ESP.restart();
  delay(2);
}
