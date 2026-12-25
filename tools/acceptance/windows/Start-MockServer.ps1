# 启动本地验收用假书源服务器（127.0.0.1:8765）
param([switch]$KeepRunning)

$ErrorActionPreference = "Stop"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..\..")).Path
$Server = Join-Path $RepoRoot "tools\acceptance\mock_server\server.py"
$logDir = Join-Path $RepoRoot "tools\acceptance\artifacts"
New-Item -ItemType Directory -Force -Path $logDir | Out-Null

try {
    $resp = Invoke-WebRequest "http://127.0.0.1:8765/__health" -TimeoutSec 2 -UseBasicParsing
    if ($resp.StatusCode -eq 200) {
        Write-Host "Mock 书源服务器已在运行: http://127.0.0.1:8765"
        exit 0
    }
} catch {}

$outLog = Join-Path $logDir "mock-server-out.log"
$errLog = Join-Path $logDir "mock-server-err.log"
$proc = Start-Process -FilePath "python" -ArgumentList "`"$Server`"" -WorkingDirectory $RepoRoot `
    -RedirectStandardOutput $outLog -RedirectStandardError $errLog -PassThru -WindowStyle Hidden
for ($i = 0; $i -lt 30; $i++) {
    Start-Sleep -Milliseconds 500
    try {
        $resp = Invoke-WebRequest "http://127.0.0.1:8765/__health" -TimeoutSec 2 -UseBasicParsing
        if ($resp.StatusCode -eq 200) {
            Write-Host "Mock 书源服务器已启动 (PID=$($proc.Id)): http://127.0.0.1:8765"
            if (-not $KeepRunning) { }
            exit 0
        }
    } catch {}
    if ($proc.HasExited) { throw "Mock 服务器启动失败，请查看 $errLog" }
}
throw "Mock 服务器启动超时，请查看 $errLog"