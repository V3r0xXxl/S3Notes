# Build APK without Gradle: aapt2 + javac + d8 + zipalign + apksigner
$ErrorActionPreference = "Stop"
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
# Путь к Android SDK: переменная ANDROID_HOME / ANDROID_SDK_ROOT или стандартное место установки.
$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$bt = Join-Path $sdk "build-tools\36.0.0"
$plat = Join-Path $sdk "platforms\android-35\android.jar"
$build = Join-Path $here "build"
$out = Join-Path $here "StickS3.apk"

if (!(Test-Path $plat)) { throw "android.jar not found: $plat" }

Write-Host "[1/7] clean" -ForegroundColor Cyan
if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Force $build, "$build\classes", "$build\dex" | Out-Null

Write-Host "[2/7] resources (aapt2 compile)" -ForegroundColor Cyan
& "$bt\aapt2.exe" compile --dir "$here\res" -o "$build\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[3/7] manifest (aapt2 link)" -ForegroundColor Cyan
& "$bt\aapt2.exe" link -o "$build\base.apk" -I $plat --manifest "$here\AndroidManifest.xml" --min-sdk-version 23 --target-sdk-version 34 --version-code 4 --version-name 3.1 --java "$build\gen" "$build\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[4/7] javac" -ForegroundColor Cyan
$src = Get-ChildItem "$here\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$src += Get-ChildItem "$build\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& javac -encoding UTF-8 -source 11 -target 11 -nowarn -classpath $plat -d "$build\classes" $src
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[5/7] dex (d8)" -ForegroundColor Cyan
# Собираем классы в jar: иначе список файлов не влезает в лимит длины командной строки Windows.
& jar --create --file "$build\classes.jar" -C "$build\classes" .
if ($LASTEXITCODE -ne 0) { throw "jar failed" }
& "$bt\d8.bat" --lib $plat --min-api 23 --output "$build\dex" "$build\classes.jar"
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$build\base.apk", "Update")
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$build\dex\classes.dex", "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
$zip.Dispose()

Write-Host "[6/7] zipalign" -ForegroundColor Cyan
& "$bt\zipalign.exe" -f 4 "$build\base.apk" "$build\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "[7/7] sign (apksigner)" -ForegroundColor Cyan
$ks = Join-Path $here "debug.keystore"
if (!(Test-Path $ks)) {
  & keytool -genkeypair -keystore $ks -storepass android -keypass android -alias androiddebugkey `
    -dname "CN=Android Debug,O=Android,C=US" -keyalg RSA -keysize 2048 -validity 10000 | Out-Null
}
& "$bt\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android --out $out "$build\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

Write-Host "OK: $out" -ForegroundColor Green
Get-Item $out | Select-Object Name, Length, LastWriteTime | Format-Table -AutoSize
