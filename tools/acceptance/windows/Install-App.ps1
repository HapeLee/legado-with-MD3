# 安装并打开 Legado Debug APK
param(
    [string]$Apk = "",
    [switch]$NoLaunch
)
$ErrorActionPreference = "Stop"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..\..")).Path
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$adb = Join-Path $sdk "platform-tools\adb.exe"
if (-not (Test-Path $adb)) { throw "找不到 adb: $adb" }

if (-not $Apk) {
    $apks = Get-ChildItem -Path (Join-Path $RepoRoot "app\build\outputs\apk") -Recurse -Filter "*.apk" -ErrorAction SilentlyContinue
    # 模拟器是 x86_64：优先安装包含全部 ABI 的 universal 包
    $found = $apks | Where-Object { $_.Name -like "*universal*" } | Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $found) { $found = $apks | Sort-Object LastWriteTime -Descending | Select-Object -First 1 }
    if (-not $found) { throw "没有找到 APK，请先运行 Build-App.ps1" }
    $Apk = $found.FullName
}
& $adb start-server | Out-Null
$devices = & $adb devices | Select-String "emulator-\d+\s+device"
if (-not $devices) { throw "没有在线的模拟器/设备，请先运行 Start-Emulator.ps1" }

Write-Host "==> 安装 $Apk"
& $adb -e install -r -d "$Apk"
if ($LASTEXITCODE -ne 0) { throw "adb install 失败" }

if (-not $NoLaunch) {
    # 应用内是中文界面验收，单独给 App 指定中文环境（不改系统语言）
    & $adb -e shell "cmd locale set-app-locales io.legato.kazusa.debug --locales zh-CN" 2>$null | Out-Null
    & $adb -e shell "cmd locale set-app-locales com.google.android.inputmethod.latin --locales zh-CN" 2>$null | Out-Null
    & $adb -e shell "monkey -p io.legato.kazusa.debug -c android.intent.category.LAUNCHER 1" | Out-Null
    Start-Sleep -Seconds 3
    Write-Host "已启动 Legado（包名 io.legato.kazusa.debug）"
}