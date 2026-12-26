# 构建 Legado Debug APK（Windows / PowerShell）
param(
    [switch]$RunUnitTests,
    [string]$Task = ":app:assembleAppCoreDebug",
    [switch]$Clean
)
$ErrorActionPreference = "Stop"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..\..")).Path
Set-Location $RepoRoot

$jdk = if ($env:JAVA_HOME) { $env:JAVA_HOME } else {
    $candidate = Get-ChildItem "C:\Program Files\Microsoft" -Directory -Filter "jdk-21*" -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($candidate) { $candidate.FullName } else { "" }
}
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
if (-not (Test-Path (Join-Path $jdk "bin\java.exe"))) { throw "找不到 JDK 21: $jdk" }
if (-not (Test-Path $sdk)) { throw "找不到 Android SDK: $sdk" }

$env:JAVA_HOME = $jdk
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$env:PATH = "$jdk\bin;$sdk\platform-tools;$env:PATH"

if ($RunUnitTests) {
    Write-Host "==> 运行章节标题匹配单元测试"
    & .\gradlew.bat ":app:testAppCoreDebugUnitTest" "--tests" "io.legado.app.help.book.ChapterTitleMatcherTest" --console=plain
    if ($LASTEXITCODE -ne 0) { throw "单元测试失败 (exit=$LASTEXITCODE)" }
}

$argsList = @($Task, "--console=plain")
if ($Clean) { $argsList += "--rerun-tasks" }
Write-Host "==> gradlew $($argsList -join ' ')"
& .\gradlew.bat @argsList
if ($LASTEXITCODE -ne 0) { throw "构建失败 (exit=$LASTEXITCODE)" }

$apk = Get-ChildItem -Path (Join-Path $RepoRoot "app\build\outputs\apk") -Recurse -Filter "*.apk" -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
if ($apk) {
    Write-Host "构建成功: $($apk.FullName) ($([math]::Round($apk.Length/1MB,1)) MB)"
} else {
    Write-Host "构建完成，但未在 app\build\outputs\apk 找到 APK。"
}