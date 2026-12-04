# Windows 에서 앱(native exe 또는 jlink java)을 띄워 기동 시간·대기 메모리·CHECK 줄을 낸다.
# 사용: powershell -NoProfile -File win-run.ps1 -Exe <실행 파일> [-Jar <spike.jar>] -Work <작업 폴더>
# -Jar 를 주면 Exe 는 jlink java.exe 이고 "-XX:+UseSerialGC -jar <Jar>" 로 띄운다.
param(
    [Parameter(Mandatory = $true)][string]$Exe,
    [string]$Jar = "",
    [Parameter(Mandatory = $true)][string]$Work
)
$ErrorActionPreference = 'Stop'
$port = 18081
$url = "http://127.0.0.1:$port"
if (Test-Path $Work) { Remove-Item -Recurse -Force $Work }
New-Item -ItemType Directory -Force $Work | Out-Null
Set-Content -Path (Join-Path $Work '.env') -Value 'SPIKE_DOTENV=from-dotenv' -Encoding ascii
$env:SERVER_PORT = "$port"
$env:SPIKE_SECRET_TOKEN = 's3cret-value'
$env:SPIKE_COND = 'b'

function Start-App([string]$adapter) {
    $env:SPIKE_ADAPTER = $adapter
    Remove-Item (Join-Path $Work 'spike.db*') -ErrorAction SilentlyContinue
    $sp = @{
        FilePath = $Exe; WorkingDirectory = $Work; PassThru = $true; WindowStyle = 'Hidden'
        RedirectStandardOutput = (Join-Path $Work 'app.log'); RedirectStandardError = (Join-Path $Work 'app.err')
    }
    if ($Jar) { $sp.ArgumentList = "-XX:+UseSerialGC -jar `"$Jar`"" }
    $script:sw = [Diagnostics.Stopwatch]::StartNew()
    return (Start-Process @sp)
}

function Wait-Status {
    while ($script:sw.ElapsedMilliseconds -lt 60000) {
        $code = & curl.exe -s -o NUL -w '%{http_code}' "$url/status" 2>$null
        if ($code -eq '200') { return [int]$script:sw.ElapsedMilliseconds }
        Start-Sleep -Milliseconds 20
    }
    return -1
}

function Stop-App($p) {
    Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue
    $p.WaitForExit()
}

$times = @()
1..3 | ForEach-Object { $p = Start-App 'b'; $times += (Wait-Status); Stop-App $p }
$median = ($times | Sort-Object)[1]
Write-Output "MEASURE startup-median $median ms"
Write-Output ("MEASURE startup-runs " + ($times -join ',') + " ms")

$p = Start-App 'b'
if ((Wait-Status) -lt 0) {
    Write-Output 'CHECK a-web FAIL not-started (see app.err)'
    Stop-App $p
    exit 1
}
Start-Sleep -Seconds 30
$p.Refresh()
$mem = [math]::Round($p.PrivateMemorySize64 / 1MB, 1)
Write-Output "MEASURE idle-memory-private $mem MiB"

$st = (& curl.exe -s "$url/status") -join "`n"
$idx = (& curl.exe -s "$url/index.html") -join "`n"
$js = (& curl.exe -s "$url/vendor/mini.js") -join "`n"
if (($st -match 'ok') -and ($idx -match 'SPIKE-INDEX-MARKER') -and ($js -match 'SPIKE-VENDOR-MARKER')) {
    Write-Output 'CHECK a-web PASS status=200 html+vendor-js served'
} else {
    Write-Output "CHECK a-web FAIL status=$st"
}
& curl.exe -s "$url/checks"
Stop-App $p

$p = Start-App 'a'
[void](Wait-Status)
(& curl.exe -s "$url/checks") | Where-Object { $_ -like 'CHECK e-runtime-select*' } |
    ForEach-Object { $_ -replace '^CHECK e-runtime-select', 'CHECK e-runtime-select-a' }
Stop-App $p
