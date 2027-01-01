# Dtou 静阅（JingYue）构建脚本
# 用法：
#   .\scripts\build.ps1            # 构建 release APK 并复制到 dist\
#   .\scripts\build.ps1 -Debug     # 构建 debug APK
param(
    [switch]$Debug
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'version.ps1')
$version = Assert-DtouVersionConsistency $root

$localProps = Join-Path $root 'keystore.properties'
$keystorePath = $env:DTOU_KEYSTORE_PATH
if (-not $keystorePath -and (Test-Path -LiteralPath $localProps)) {
    $storeLine = Get-Content -LiteralPath $localProps -Encoding UTF8 | Where-Object { $_ -match '^\s*storeFile\s*=' } | Select-Object -First 1
    if ($storeLine) { $keystorePath = ($storeLine -replace '^\s*storeFile\s*=', '').Trim() }
}
$resolvedKeystore = if ($keystorePath -and [System.IO.Path]::IsPathRooted($keystorePath)) {
    $keystorePath
} elseif ($keystorePath) {
    Join-Path $root $keystorePath
} else {
    ''
}
if (-not $Debug -and -not $keystorePath) {
    throw "未配置签名密钥：请把 keystore 放在仓库外，并在项目根目录创建未跟踪的 keystore.properties，或设置 DTOU_KEYSTORE_PATH（见 README）。"
}
if ($resolvedKeystore -and -not (Test-Path -LiteralPath $resolvedKeystore)) {
    throw "签名密钥文件不存在：$resolvedKeystore"
}

if (-not $env:JAVA_HOME -and (Test-Path 'F:\environment\Java\jdk-17')) {
    $env:JAVA_HOME = 'F:\environment\Java\jdk-17'
}
if (-not $env:ANDROID_HOME -and (Test-Path 'F:\environment\android-sdk')) {
    $env:ANDROID_HOME = 'F:\environment\android-sdk'
}
if (-not $env:GRADLE_USER_HOME -and (Test-Path 'F:\environment\gradle-home')) {
    $env:GRADLE_USER_HOME = 'F:\environment\gradle-home'
}

$task = if ($Debug) { ':app:assembleDebug' } else { ':app:assembleRelease' }
Push-Location $root
try {
    & "$root\gradlew.bat" $task --no-daemon --console=plain
    if ($LASTEXITCODE -ne 0) { throw "gradle failed: exit $LASTEXITCODE" }
} finally {
    Pop-Location
}

$variant = if ($Debug) { 'debug' } else { 'release' }
$apk = Join-Path $root "app\build\outputs\apk\$variant\app-$variant.apk"
if (-not (Test-Path $apk)) { throw "APK not found: $apk" }

$dist = Join-Path $root 'dist'
New-Item -ItemType Directory -Force -Path $dist | Out-Null
$suffix = if ($Debug) { '-debug' } else { '' }
$out = Join-Path $dist "DtouJingYue-v$version$suffix.apk"
Copy-Item $apk $out -Force

$hash = (Get-FileHash $out -Algorithm SHA256).Hash.ToLowerInvariant()
$sums = Join-Path $dist $(if ($Debug) { 'SHA256SUMS-debug.txt' } else { 'SHA256SUMS.txt' })
"$hash  $(Split-Path -Leaf $out)" | Set-Content $sums -Encoding ASCII

Write-Host "APK: $out"
Write-Host "SHA256: $hash"
