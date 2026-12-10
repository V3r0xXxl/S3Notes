# Third-party notices

Эти компоненты не входят в лицензию MIT проекта и распространяются на своих условиях.

| Компонент | Где используется | Лицензия |
|---|---|---|
| [M5Unified](https://github.com/m5stack/M5Unified), [M5GFX](https://github.com/m5stack/M5GFX) | прошивка (подтягиваются PlatformIO) | MIT |
| [NimBLE-Arduino](https://github.com/h2zero/NimBLE-Arduino) | прошивка, Bluetooth LE | Apache-2.0 |
| [Arduino-ESP32](https://github.com/espressif/arduino-esp32) / [pioarduino](https://github.com/pioarduino/platform-espressif32) | платформа сборки | LGPL-2.1 / Apache-2.0 |
| [GNU Unifont](https://unifoundry.com/unifont/) | `src/ufont_tables.h` (данные о комбинируемых знаках), `ufont.bin` (шрифт, собирается `tools/make_font.py`) | SIL OFL 1.1 или GNU GPL v2+ с исключением для встраивания шрифтов (на выбор) — см. https://unifoundry.com/unifont/ |

## Шрифт 6×13

`src/font6x13.h` — растровый шрифт 6×13 для кириллицы и латиницы. По комментарию в файле он сгенерирован из Tahoma 11px. Tahoma — проприетарный шрифт Microsoft; прежде чем распространять файл, убедитесь, что это допустимо, либо замените его свободным растровым шрифтом (например, 6x13 из X11 misc-fixed или Unifont).
