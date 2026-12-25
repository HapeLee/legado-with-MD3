# 启动 Android 模拟器（默认带窗口，人工可直接查看；AI 可加 -Headless）
param(
    [string]$Avd = "legado_test36",
    [switch]$Headless,
    [switch]$ColdBoot,
    [int]$TimeoutSeconds = 300
)

$ErrorActionPreference = "Stop"
$Sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$Emulator = Join-Path $Sdk "emulator\emulator.exe"
$Adb = Join-Path $Sdk "platform-tools\adb.exe"
if (-not (Test-Path $Emulator)) { throw "找不到模拟器: $Emulator（请先安装 Android SDK emulator）" }
if (-not (Test-Path $Adb)) { throw "找不到 adb: $Adb" }

& $Adb start-server | Out-Null
$devices = & $Adb devices | Select-String "emulator-\d+\s+device"
if ($devices) {
    $boot = (& $Adb -e shell getprop sys.boot_completed 2>$null).Trim()
    if ($boot -eq "1") {
        Write-Host "模拟器已启动且已完成开机: $($devices.ToString().Trim())"
        & $Adb -e shell "settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0" | Out-Null
        exit 0
    }
}

$logDir = Join-Path $PSScriptRoot "..\artifacts"
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$outLog = Join-Path $logDir "emulator-stdout.log"
$errLog = Join-Path $logDir "emulator-stderr.log"

$argList = @(
    "-avd", $Avd,
    "-no-boot-anim",
    "-gpu", "swiftshader_indirect",
    "-no-metrics",
    "-memory", "4096",
    "-cores", "4",
    "-netdelay", "none",
    "-netspeed", "full"
)
if ($ColdBoot) { $argList += "-no-snapshot" }
if ($Headless) { $argList += "-no-window" }

if ($Headless) {
    $proc = Start-Process -FilePath $Emulator -ArgumentList $argList -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru -WindowStyle Hidden
} else {
    $proc = Start-Process -FilePath $Emulator -ArgumentList $argList -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru
}
Write-Host "模拟器进程已启动 (PID=$($proc.Id))，等待开机完成..."

$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
$booted = $false
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 2
    $dev = & $Adb devices | Select-String "emulator-\d+\s+device"
    if ($dev) {
        $boot = (& $Adb -e shell getprop sys.boot_completed 2>$null).Trim()
        if ($boot -eq "1") { $booted = $true; break }
    }
    if ($proc.HasExited) { throw "模拟器进程提前退出，请查看日志: $errLog" }
}
if (-not $booted) { throw "模拟器在 $TimeoutSeconds 秒内未完成开机，请查看日志: $errLog" }

& $Adb -e shell "settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0" | Out-Null
Write-Host "模拟器已就绪（Android $((& $Adb -e shell getprop ro.build.version.release).Trim())）。"
if (-not $Headless) {
    Write-Host "模拟器窗口已打开，可以直接在窗口里用鼠标点击操作；也可使用 adb 自动化脚本。"
}