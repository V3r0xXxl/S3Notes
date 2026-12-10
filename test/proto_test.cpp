// Тест протокола на ПК:  g++ -std=c++17 -O1 -I../src proto_test.cpp -o proto_test && ./proto_test [vectors.txt]
#include "proto.h"
#include <cstdio>
#include <cstdlib>
#include <vector>
#include <string>
using namespace proto;

static uint32_t rng = 12345;
static uint32_t rnd() { rng = rng * 1664525u + 1013904223u; return rng >> 8; }

static std::vector<uint16_t> makeText(int w, int h, int ncolors) {
  std::vector<uint16_t> img((size_t)w * h, 0x0000);
  uint16_t cols[] = {0x1126, 0x2D9F, 0xEF7D, 0x8410, 0xFFE0, 0x18C3};
  for (int y = 0; y < 15; y++) for (int x = 0; x < w; x++) img[y * w + x] = cols[0];
  for (int line = 0; line < 14; line++)
    for (int r = 0; r < 13; r++)
      for (int x = 4; x < w - 8; x++)
        if (rnd() % 5 < 2) img[(18 + line * 13 + r) % h * w + x] = cols[1 + (line % (ncolors > 5 ? 5 : ncolors))];
  return img;
}

static int fails = 0;
#define CHECK(c, msg) do { if (!(c)) { printf("FAIL: %s\n", msg); fails++; } } while (0)

int main(int argc, char** argv) {
  // 1. кодек: разные размеры (портрет и ландшафт)
  FILE* vf = argc > 1 ? fopen(argv[1], "w") : nullptr;
  int sizes[][2] = {{135, 240}, {240, 135}};
  for (auto& sz : sizes) {
    int w = sz[0], h = sz[1];
    auto img = makeText(w, h, 5);
    std::vector<uint8_t> out(rleCapacity(w, h));
    size_t n = encodePalRle([&](int x, int y) { return img[y * w + x]; }, w, h, out.data(), out.size());
    CHECK(n > 0, "encode returned 0");
    std::vector<uint16_t> dec((size_t)w * h);
    bool ok = decodePalRle(out.data(), n, w, h, dec.data());
    CHECK(ok, "decode failed");
    CHECK(dec == img, "roundtrip mismatch");
    printf("%dx%d: %zu bytes (raw %d) ratio %.1f%%\n", w, h, n, w * h * 2, 100.0 * n / (w * h * 2));
    if (vf) {
      fprintf(vf, "%d %d ", w, h);
      for (size_t i = 0; i < n; i++) fprintf(vf, "%02x", out[i]);
      fprintf(vf, " ");
      uint32_t h32 = 2166136261u;                                   // FNV-1a по пикселям
      for (auto p : img) { h32 = (h32 ^ (p >> 8)) * 16777619u; h32 = (h32 ^ (p & 255)) * 16777619u; }
      fprintf(vf, "%u\n", h32);
    }
  }
  // 2. пустой экран и один цвет, длинные серии > 271
  { int w = 135, h = 240; std::vector<uint8_t> out(rleCapacity(w, h));
    size_t n = encodePalRle([](int, int) { return (uint16_t)0; }, w, h, out.data(), out.size());
    std::vector<uint16_t> dec(w * h, 1); CHECK(decodePalRle(out.data(), n, w, h, dec.data()), "blank decode");
    for (auto p : dec) CHECK(p == 0, "blank px"); printf("blank: %zu bytes\n", n); }
  // 3. > 16 цветов: должно закодироваться без ошибки, количество пикселей верное
  { int w = 135, h = 240; std::vector<uint8_t> out(rleCapacity(w, h));
    size_t n = encodePalRle([&](int x, int y) { return (uint16_t)((x * 7 + y * 13) * 97); }, w, h, out.data(), out.size());
    std::vector<uint16_t> dec(w * h); CHECK(n > 0 && decodePalRle(out.data(), n, w, h, dec.data()), "many colors"); printf("gradient: %zu bytes\n", n); }
  // 4. худший случай: шахматка из двух цветов
  { int w = 135, h = 240; std::vector<uint8_t> out(rleCapacity(w, h));
    size_t n = encodePalRle([&](int x, int y) { return (uint16_t)(((x + y) & 1) ? 0xFFFF : 0); }, w, h, out.data(), out.size());
    std::vector<uint16_t> dec(w * h); CHECK(n > 0 && n <= rleCapacity(w, h) && decodePalRle(out.data(), n, w, h, dec.data()), "worst"); printf("checker: %zu bytes\n", n); }
  // 5. парсер: кадры, порезанные случайно, с мусором между ними
  { Parser p; std::vector<uint8_t> stream; std::vector<Frame> want;
    for (int i = 0; i < 40; i++) {
      Frame f; f.op = 1 + i % 30; f.id = (uint16_t)(i * 977); f.data.resize(rnd() % 3000);
      for (auto& b : f.data) b = rnd();
      uint8_t h[HDR]; putHeader(h, f.op, f.id, f.data.size());
      if (i % 7 == 3) for (int k = 0; k < 5; k++) stream.push_back(0x11 + k);       // мусор
      stream.insert(stream.end(), h, h + HDR); stream.insert(stream.end(), f.data.begin(), f.data.end());
      want.push_back(f);
    }
    size_t pos = 0; std::vector<Frame> got; Frame f;
    while (pos < stream.size()) { size_t n = 1 + rnd() % 240; if (pos + n > stream.size()) n = stream.size() - pos;
      p.feed(&stream[pos], n); pos += n; while (p.next(f)) got.push_back(f); }
    CHECK(got.size() == want.size(), "parser count");
    for (size_t i = 0; i < got.size() && i < want.size(); i++) CHECK(got[i].op == want[i].op && got[i].id == want[i].id && got[i].data == want[i].data, "parser frame");
    printf("parser: %zu/%zu frames\n", got.size(), want.size()); }
  // 6. слишком большая длина в заголовке не должна подвесить парсер
  { Parser p; uint8_t h[HDR]; putHeader(h, 1, 1, 0x7FFFFFFF); p.feed(h, HDR);
    uint8_t ok[HDR]; putHeader(ok, 2, 7, 0); p.feed(ok, HDR); Frame f;
    bool g = p.next(f); CHECK(g && f.op == 2 && f.id == 7, "resync after oversize"); }
  if (vf) fclose(vf);
  printf(fails ? "FAILED %d\n" : "ALL OK\n", fails);
  return fails ? 1 : 0;
}
