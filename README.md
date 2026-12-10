# StickS3 Notes Remote

🇷🇺 Русский · [🇬🇧 English below](#english)

Карманная **шпаргалка** на базе **M5StickS3**: формулы, определения, даты и любой текст лежат прямо в памяти устройства и листаются двумя кнопками. Заполнять и править заметки удобно с телефона — по Bluetooth, по Wi-Fi или голосом.

Подобных готовых проектов для StickS3 я не нашёл, поэтому выкладываю свой. Если пригодится — пользуйтесь.

> Правила проведения контрольных и экзаменов у вас в школе или вузе — ваша ответственность. Проект сделан как технический пример «заметки на маленьком экране».

## Возможности

- Текстовые заметки с Unicode: кириллица и латиница компактным шрифтом 6×13, остальные символы — Unifont.
- Фото-заметки: картинка из галереи телефона показывается на экране как обычная заметка.
- Управление двумя кнопками A/B, меню на самом устройстве.
- Android-приложение: Bluetooth LE (с PIN-кодом), Wi-Fi, голосовой ввод, виджет «быстрая заметка», резервная копия в JSON.
- Веб-интерфейс прямо на устройстве (`http://192.168.4.1` или `http://sticks3.local`) — работает в любом браузере.
- Обновление прошивки без кабеля (OTA) по Bluetooth или Wi-Fi, два слота прошивки.
- Ночной режим и авто-затухание подсветки.

## Железо

M5StickS3 (ESP32-S3-PICO-1-N8R8: 8 МБ flash + 8 МБ OPI PSRAM). Другие платы не проверялись.

## Быстрая установка (готовые файлы)

Скачайте файлы из раздела **[Releases](../../releases)**:

| Файл | Что это |
|---|---|
| `StickS3-Notes-Remote.bin` | полный образ для прошивки по USB |
| `ufont.bin` | шрифт Unicode (отдельный раздел флеш-памяти) |
| `StickS3-Notes-Remote-v3.1.0-ota.bin` | образ только приложения — для обновления по воздуху |
| `StickS3.apk` | Android-приложение |

1. Положите `StickS3-Notes-Remote.bin` и `ufont.bin` рядом со скриптом `scripts/flash.bat`.
2. Установите [esptool](https://github.com/espressif/esptool) (`pip install esptool`) и запустите `flash.bat` (или `flash.bat COM7`, если порт не нашёлся сам). Если плата не отвечает — зажмите боковую кнопку и воткните USB.
3. Установите `StickS3.apk` на телефон. При первом подключении по Bluetooth на экране StickS3 появится 6-значный PIN.

Подробная инструкция (кнопки, Wi-Fi, OTA, HTTP API, раскладка флеш-памяти): [`docs/GUIDE.ru.txt`](docs/GUIDE.ru.txt).

## Сборка из исходников

```bash
# Прошивка (PlatformIO)
pio run
# factory-образ: .pio/build/sticks3-notes-remote/firmware.factory.bin
# OTA-образ:     .pio/build/sticks3-notes-remote/firmware.bin

# Шрифт Unicode (нужен unifont_all.hex из GNU Unifont: https://unifoundry.com/unifont/)
python tools/make_font.py unifont_all.hex ufont.bin
```

Android-приложение (Windows, Android SDK, JDK 11+):

```powershell
$env:ANDROID_HOME = "C:\path\to\Android\Sdk"   # если SDK не в стандартном месте
.\android\build_apk.ps1
```

Скрипт сам создаёт отладочный ключ подписи `android/debug.keystore`. Он не хранится в репозитории: APK, собранный вами, будет подписан вашим ключом и не встанет поверх APK из Releases без удаления старого.

Тесты протокола (C++ ↔ Java):

```bash
g++ -std=c++17 -Isrc test/proto_test.cpp -o proto_test && ./proto_test vectors.txt
javac -d out android/src/ru/sticks3/remote/Proto.java test/ProtoTest.java
java -cp out ProtoTest vectors.txt
```

## Безопасность

- Точка доступа по умолчанию: сеть `StickS3-Notes`, пароль `passw0rd` — он публичный, потому что написан в этом репозитории. Включайте Wi-Fi только когда нужно, а в публичных местах держите его выключенным.
- Bluetooth защищён PIN-кодом, который можно сменить в меню устройства.
- Приложение разрешает обычный HTTP (`usesCleartextTraffic`), потому что общается с устройством по локальной сети.

## Статус

Прошивка собирается, APK собирается и подписывается, кодек экрана проверен тестами C++ ↔ Java. На живом железе в среде разработки не проверялись: работа дисплея после правки настроек платы, направление авто-поворота, сопряжение по PIN на разных телефонах, скорость OTA по Bluetooth, голосовой ввод. Нашли проблему — откройте Issue и приложите лог Serial (115200).

## Лицензия

[MIT](LICENSE) для кода проекта. Сторонние компоненты и шрифты — см. [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

---

<a name="english"></a>
## English

**StickS3 Notes Remote** turns an **M5StickS3** into a pocket cheat sheet: formulas, definitions, dates or any text stored on the device and scrolled with its two buttons. You edit the notes from an Android phone over Bluetooth LE, Wi-Fi or voice input, or from the built-in web page.

**Features:** Unicode text (Cyrillic/Latin 6×13 font + Unifont), photo notes, Android app (BLE with PIN, Wi-Fi, voice input, home-screen widget, JSON backup), on-device web UI, OTA firmware updates over BLE/Wi-Fi (dual app slots), night mode and auto-dimming.

**Hardware:** M5StickS3 (ESP32-S3-PICO-1-N8R8, 8 MB flash + 8 MB OPI PSRAM).

**Install:** download the files from [Releases](../../releases), put `StickS3-Notes-Remote.bin` and `ufont.bin` next to `scripts/flash.bat`, run it (needs [esptool](https://github.com/espressif/esptool)), then install `StickS3.apk`.

**Build:** `pio run` for the firmware; `tools/make_font.py` builds the font partition from GNU Unifont; `android/build_apk.ps1` builds the APK (Windows + Android SDK, set `ANDROID_HOME`).

**Note:** the default Wi-Fi AP password (`passw0rd`) is public. The user guide in `docs/` is in Russian.

**Status:** the code builds and the protocol codec is tested C++ ↔ Java; display behaviour, auto-rotation, PIN pairing on various phones, BLE OTA speed and voice input have not been verified on real hardware yet. Issues and logs welcome.

License: MIT (see `LICENSE`), third-party notices in `THIRD_PARTY_NOTICES.md`.
