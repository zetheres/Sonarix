# Sonarix APK builder - downloads JDK 17, Android command-line tools and Gradle (first run only),
# then builds Sonarix.apk. No Android Studio needed.
$ErrorActionPreference = "Continue"
$ProgressPreference = "SilentlyContinue"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root
$tools = Join-Path $root ".tools"
New-Item -ItemType Directory -Force $tools | Out-Null

function Fail($m) { Write-Host ""; Write-Host "ERROR: $m" -ForegroundColor Red; exit 1 }
function Get-File($url, $dest) {
    Write-Host "Downloading $url" -ForegroundColor Cyan
    Invoke-WebRequest -Uri $url -OutFile $dest -UseBasicParsing
    if (-not (Test-Path $dest)) { Fail "Download failed: $url" }
}

# ---- 1. JDK 17
$jdk = Join-Path $tools "jdk17"
if (-not (Test-Path "$jdk\bin\java.exe")) {
    $zip = Join-Path $tools "jdk17.zip"
    Get-File "https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse" $zip
    $tmp = Join-Path $tools "jdk_tmp"
    if (Test-Path $tmp) { Remove-Item $tmp -Recurse -Force }
    Write-Host "Extracting JDK..." -ForegroundColor Cyan
    Expand-Archive -Path $zip -DestinationPath $tmp -Force
    $inner = Get-ChildItem $tmp -Directory | Select-Object -First 1
    Move-Item $inner.FullName $jdk
    Remove-Item $tmp -Recurse -Force
    Remove-Item $zip -Force
}
$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;$env:PATH"

# ---- 2. Android SDK command-line tools
$sdk = Join-Path $tools "android-sdk"
$sdkmanager = Join-Path $sdk "cmdline-tools\latest\bin\sdkmanager.bat"
if (-not (Test-Path $sdkmanager)) {
    $zip = Join-Path $tools "cmdline-tools.zip"
    Get-File "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip" $zip
    $tmp = Join-Path $sdk "tmp"
    New-Item -ItemType Directory -Force $tmp | Out-Null
    Expand-Archive -Path $zip -DestinationPath $tmp -Force
    New-Item -ItemType Directory -Force (Join-Path $sdk "cmdline-tools") | Out-Null
    Move-Item (Join-Path $tmp "cmdline-tools") (Join-Path $sdk "cmdline-tools\latest")
    Remove-Item $tmp -Recurse -Force
    Remove-Item $zip -Force
}
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk

if (-not (Test-Path (Join-Path $sdk "platforms\android-34"))) {
    Write-Host "Accepting licenses and installing SDK packages (one time, ~1 GB)..." -ForegroundColor Cyan
    $yes = ("y`n" * 40)
    $yes | & $sdkmanager "--sdk_root=$sdk" --licenses | Out-Null
    & $sdkmanager "--sdk_root=$sdk" "platform-tools" "platforms;android-34" "build-tools;34.0.0"
    if (-not (Test-Path (Join-Path $sdk "platforms\android-34"))) { Fail "SDK install failed. Check your internet and run build.bat again." }
}
$sdkPath = $sdk -replace '\\', '/'
Set-Content -Path (Join-Path $root "local.properties") -Value "sdk.dir=$sdkPath" -Encoding ASCII

# ---- 3. Gradle
$gradleHome = Join-Path $tools "gradle-8.7"
if (-not (Test-Path "$gradleHome\bin\gradle.bat")) {
    $zip = Join-Path $tools "gradle.zip"
    Get-File "https://services.gradle.org/distributions/gradle-8.7-bin.zip" $zip
    Write-Host "Extracting Gradle..." -ForegroundColor Cyan
    Expand-Archive -Path $zip -DestinationPath $tools -Force
    Remove-Item $zip -Force
}

# ---- 4. Build
Write-Host ""
Write-Host "Building APK (first build takes a few minutes)..." -ForegroundColor Green
& "$gradleHome\bin\gradle.bat" assembleRelease --console=plain
if ($LASTEXITCODE -ne 0) { Fail "Build failed. Scroll up to see the error." }

$apk = Join-Path $root "app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $apk)) { Fail "APK not found after build." }
Copy-Item $apk (Join-Path $root "Sonarix.apk") -Force
Write-Host ""
Write-Host "DONE:  $root\Sonarix.apk" -ForegroundColor Green

# ---- 5. Optional: install on a USB-connected phone
$adb = Join-Path $sdk "platform-tools\adb.exe"
if (Test-Path $adb) {
    $devs = & $adb devices | Select-String "\tdevice$"
    if ($devs) {
        Write-Host "Phone found over USB - installing..." -ForegroundColor Cyan
        & $adb install -r (Join-Path $root "Sonarix.apk")
    } else {
        Write-Host "Copy Sonarix.apk to your phone and install it (allow 'Unknown sources')." -ForegroundColor Yellow
    }
}
