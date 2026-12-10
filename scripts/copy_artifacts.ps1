# Копирует собранные образы в папку firmware\ и печатает размеры/CRC.
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$b = Join-Path $root ".pio\build\sticks3-notes-remote"

$fw = Join-Path $b "firmware.bin"
$fac = Join-Path $b "firmware.factory.bin"
if (!(Test-Path $fw)) { throw "нет $fw - сначала pio run" }
if (!(Test-Path $fac)) { throw "нет $fac - сначала pio run" }

Copy-Item $fac (Join-Path $root "firmware\StickS3-Notes-Remote.bin") -Force
Copy-Item $fw (Join-Path $root "firmware\StickS3-Notes-Remote-v3.1.0-ota.bin") -Force

Get-ChildItem $root\firmware -File | Where-Object { $_.Name -match "\.bin$|\.bat$" } |
    Select-Object Name, Length, LastWriteTime | Format-Table -AutoSize
"--- CRC32"
Get-ChildItem $root\firmware\*.bin | ForEach-Object {
    $h = (Get-FileHash $_.FullName -Algorithm SHA256).Hash.Substring(0, 16)
    "{0,-40} {1,10} B  sha256:{2}" -f $_.Name, $_.Length, $h
}
$app = (Get-Item $fw).Length
"--- OTA slot limit 0x180000 = {0} B, запас {1} B" -f 1572864, (1572864 - $app)
