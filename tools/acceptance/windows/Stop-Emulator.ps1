# 关闭验收模拟器
$ErrorActionPreference = "SilentlyContinue"
$Sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$Adb = Join-Path $Sdk "platform-tools\adb.exe"
if (Test-Path $Adb) {
    & $Adb -e emu kill | Out-Null
    Start-Sleep -Seconds 2
}
Get-Process | Where-Object { $_.ProcessName -match "^(emulator|qemu-system-x86_64)$" } | Stop-Process -Force
Write-Host "模拟器已关闭。"