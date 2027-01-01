# Build the standalone no-root Android local DNS filter APK.
param(
    [string]$Version = ''
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'version.ps1')
$canonicalVersion = Assert-DtouVersionConsistency $root
Assert-DtouRequestedVersion $Version $canonicalVersion
$Version = $canonicalVersion

$localProps = Join-Path $root 'keystore.properties'
$keystorePath = $env:DTOU_KEYSTORE_PATH
if (-not $keystorePath -and (Test-Path -LiteralPath $localProps)) {
    $storeLine = Get-Content -LiteralPath $localProps -Encoding UTF8 |
        Where-Object { $_ -match '^\s*storeFile\s*=' } | Select-Object -First 1
    if ($storeLine) { $keystorePath = ($storeLine -replace '^\s*storeFile\s*=', '').Trim() }
}
if (-not $keystorePath) {
    throw '未配置签名密钥：请创建 keystore.properties 或设置 DTOU_KEYSTORE_PATH。'
}
$resolvedKeystore = if ([System.IO.Path]::IsPathRooted($keystorePath)) {
    $keystorePath
} else {
    Join-Path $root $keystorePath
}
if (-not (Test-Path -LiteralPath $resolvedKeystore)) {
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

$assetDir = Join-Path $root 'nonroot\src\main\assets'
New-Item -ItemType Directory -Force -Path $assetDir | Out-Null
$ruleFiles = @{
    'android\rethinkdns-domains.txt' = 'blocklist-base.txt'
    'android\domains-extended.txt' = 'blocklist-extended.txt'
}
foreach ($entry in $ruleFiles.GetEnumerator()) {
    $source = Join-Path $root $entry.Key
    if (-not (Test-Path -LiteralPath $source)) { throw "missing blocklist: $source" }
    Copy-Item -LiteralPath $source -Destination (Join-Path $assetDir $entry.Value) -Force
}
$extendedCount = @(Get-Content -LiteralPath (Join-Path $root 'android\domains-extended.txt') -Encoding UTF8 |
    Where-Object { $_.Trim() -and -not $_.TrimStart().StartsWith('#') }).Count
if ($extendedCount -lt 1000) { throw "extended blocklist unexpectedly small: $extendedCount" }

Push-Location $root
try {
    & "$root\gradlew.bat" :nonroot:assembleRelease --no-daemon --console=plain
    if ($LASTEXITCODE -ne 0) { throw "gradle failed: exit $LASTEXITCODE" }
} finally {
    Pop-Location
}

$apk = Join-Path $root 'nonroot\build\outputs\apk\release\nonroot-release.apk'
if (-not (Test-Path -LiteralPath $apk)) { throw "APK not found: $apk" }

$dist = Join-Path $root 'dist'
New-Item -ItemType Directory -Force -Path $dist | Out-Null
$out = Join-Path $dist "DtouJingYue-NoRoot-v$Version.apk"
Copy-Item -LiteralPath $apk -Destination $out -Force

$hash = (Get-FileHash -LiteralPath $out -Algorithm SHA256).Hash.ToLowerInvariant()
"$hash  $(Split-Path -Leaf $out)" |
    Set-Content -LiteralPath (Join-Path $dist 'SHA256SUMS-NoRoot.txt') -Encoding ASCII
Write-Host "No-root APK: $out"
Write-Host "SHA256: $hash"
