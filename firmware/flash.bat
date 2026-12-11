@echo off
chcp 65001 >nul
setlocal
set FW=%~dp0StickS3-Notes-Remote.bin
set FONT=%~dp0ufont.bin
set PORT=%~1
set EXTRA=

echo.
echo  StickS3 Notes Remote v3 - flashing
echo  ----------------------------------
echo  v2 -> v3: заметки и файлы СОХРАНЯЮТСЯ (раздел LittleFS на прежнем адресе).
echo  v1 -> v3: старые заметки будут стёрты - сохраните их заранее.
echo  Обновление без кабеля: Настройки -^> Обновить прошивку, файл *-ota.bin.
echo.
if not exist "%FW%" ( echo  ERROR: %FW% not found & pause & exit /b 1 )
if not exist "%FONT%" ( echo  ERROR: %FONT% not found & pause & exit /b 1 )

if not "%PORT%"=="" set EXTRA=--port %PORT%
if /I "%~2"=="erase" (
  esptool %EXTRA% --chip esp32s3 --baud 921600 erase_flash
  if errorlevel 1 goto fail
)
rem 0x0 = загрузчик + таблица разделов (два слота OTA) + прошивка;
rem 0x5A0000 = шрифт Unicode. Раздел заметок 0x310000 не стирается.
esptool %EXTRA% --chip esp32s3 --baud 921600 write_flash 0x0 "%FW%" 0x5A0000 "%FONT%"
if errorlevel 1 goto fail

echo.
echo  Done. Board reboots into StickS3 Notes v3.
echo  Bluetooth: StickS3-XXXX   Wi-Fi: StickS3-Notes / passw0rd   http://192.168.4.1
pause
exit /b 0

:fail
echo.
echo  FAILED. Hold KEY2 (side button) while plugging USB and run again.
pause
exit /b 1
