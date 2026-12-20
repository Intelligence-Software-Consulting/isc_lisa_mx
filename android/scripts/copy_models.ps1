# Copia los modelos privados de LISA Mx a los assets de Android (Windows). No se versionan en Git.
#
# Uso (PowerShell, desde la carpeta del repo isc_lisa_mx):
#   powershell -ExecutionPolicy Bypass -File android\scripts\copy_models.ps1 -Origen C:\LISA\modelos
#
# -Origen: carpeta donde dejaste los archivos que te pasó ISC por un canal privado.
#          Si no se indica, usa ios\App\Model (cuando el repo también tiene los modelos de iOS).
param(
    [string]$Origen = ""
)
$ErrorActionPreference = "Stop"
$Root = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
if ([string]::IsNullOrWhiteSpace($Origen)) { $Origen = Join-Path $Root "ios\App\Model" }
$Destino = Join-Path $Root "android\app\src\main\assets\model"
New-Item -ItemType Directory -Force -Path $Destino | Out-Null

$archivos = @(
    "lstm_64_128_v2norm.weights.json", "lstm_64_128_v2norm.weights.bin",
    "lstm_64_128_v46.weights.json",    "lstm_64_128_v46.weights.bin",
    "holistic_landmarker.task"
)
$faltan = 0
foreach ($f in $archivos) {
    $src = Join-Path $Origen $f
    if ((Test-Path $src) -and ((Get-Item $src).Length -gt 0)) {
        Copy-Item $src (Join-Path $Destino $f) -Force
        Write-Host "copiado  $f"
    } else {
        Write-Host "FALTA    $f" -ForegroundColor Yellow
        $faltan++
    }
}

# Comprueba cada .bin contra el weights_sha256 de su .json.
$ok = $true
foreach ($m in @("lstm_64_128_v2norm", "lstm_64_128_v46")) {
    $json = Join-Path $Destino "$m.weights.json"
    $bin  = Join-Path $Destino "$m.weights.bin"
    if ((Test-Path $json) -and (Test-Path $bin)) {
        $esperado = ((Get-Content $json -Raw) | ConvertFrom-Json).weights_sha256
        $real = (Get-FileHash $bin -Algorithm SHA256).Hash.ToLower()
        if ($esperado -and $real -eq $esperado.ToLower()) {
            Write-Host "SHA-256 correcto  $m" -ForegroundColor Green
        } else {
            Write-Host "SHA-256 NO coincide  $m  (no sigas: pide otra copia)" -ForegroundColor Red
            $ok = $false
        }
    }
}
if ($faltan -gt 0) { Write-Host "Faltan $faltan archivo(s). La app abrirá en modo «Simulado»." -ForegroundColor Yellow }
if ($ok -and $faltan -eq 0) { Write-Host "Listo. Comprueba con 'git status' que assets\model NO aparece." -ForegroundColor Green }
