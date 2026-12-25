# 人工验收一键准备：启动带窗口模拟器 + 假书源服务器，可选重新构建并安装
param(
    [switch]$Build,
    [int]$Port = 8765
)
$ErrorActionPreference = "Stop"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..\..")).Path

Write-Host "===== 1/4 启动模拟器（带窗口，可直接查看）====="
& (Join-Path $PSScriptRoot "Start-Emulator.ps1")

Write-Host "`n===== 2/4 启动假书源服务器 ====="
& (Join-Path $PSScriptRoot "Start-MockServer.ps1")

if ($Build) {
    Write-Host "`n===== 3/4 构建并安装 APK ====="
    & (Join-Path $PSScriptRoot "Build-App.ps1")
    & (Join-Path $PSScriptRoot "Install-App.ps1")
} else {
    Write-Host "`n===== 3/4 跳过构建（需要重新构建请加 -Build）====="
    $sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
    $installed = (& (Join-Path $sdk "platform-tools\adb.exe") -e shell "pm list packages | grep -E 'legado|kazusa'" 2>$null)
    if ($installed) {
        & (Join-Path $PSScriptRoot "Install-App.ps1")
    } else {
        Write-Host "模拟器里还没有安装 Legado；请先运行 .\Build-App.ps1，再运行 .\Install-App.ps1，或直接运行 .\Run-Manual.ps1 -Build"
    }
}

Write-Host "`n===== 4/4 人工验收步骤见 tools\acceptance\docs\MANUAL_ACCEPTANCE.md ====="
Write-Host "如需把 4 个测试书源导入 App，运行："
Write-Host "  adb -e shell am start -a android.intent.action.VIEW -d `"legado://import/bookSource?src=http://10.0.2.2:$Port/__sources`""
Write-Host "然后在弹出的导入确认框里点“确定/导入”。"
Write-Host "模拟器内访问宿主机的地址是 http://10.0.2.2:$Port （不是 127.0.0.1）。"