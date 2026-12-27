# Dtou 静阅 iOS 过滤包构建脚本
# 用法：.\ios\build-ios.ps1
# 产物：dist\DtouJingYue-iOS-v1.0.4.zip + dist\DtouJingYue-AdGuard-DNS.mobileconfig + SHA256SUMS-iOS.txt
param(
    [string]$Version = '1.0.4'
)

$ErrorActionPreference = 'Stop'
$iosRoot = $PSScriptRoot
$root = Split-Path -Parent $iosRoot
$dist = Join-Path $root 'dist'
New-Item -ItemType Directory -Force -Path $dist | Out-Null

$profile = Join-Path (Join-Path $iosRoot 'profiles') 'DtouJingYue-AdGuard-DNS.mobileconfig'
if (-not (Test-Path -LiteralPath $profile)) {
    throw "missing profile: $profile"
}

# 校验 mobileconfig 是合法 XML / plist 文本
try {
    $doc = New-Object System.Xml.XmlDocument
    $doc.Load($profile)
    if ($doc.DocumentElement.Name -ne 'plist') { throw 'root element is not plist' }
} catch {
    throw "invalid mobileconfig: $($_.Exception.Message)"
}

$rules = Join-Path $iosRoot 'rules'
$tempRoot = [System.IO.Path]::GetTempPath()
$staging = Join-Path $tempRoot ('dtou-ios-pack-' + [guid]::NewGuid().ToString('N'))
$stagingRules = Join-Path $staging 'rules'
New-Item -ItemType Directory -Force -Path $stagingRules | Out-Null

Copy-Item -LiteralPath $profile -Destination (Join-Path $staging 'DtouJingYue-AdGuard-DNS.mobileconfig')
Copy-Item -LiteralPath (Join-Path $iosRoot 'README.md') -Destination (Join-Path $staging 'README.md')
foreach ($name in @('domains.txt', 'adguard.txt', 'surge-loon-stash.conf', 'quantumultx.conf', 'NOTICE.md')) {
    $src = Join-Path $rules $name
    if (-not (Test-Path -LiteralPath $src)) { throw "missing rule file: $src" }
    Copy-Item -LiteralPath $src -Destination (Join-Path $stagingRules $name)
}

$domainCount = @(Get-Content -LiteralPath (Join-Path $rules 'domains.txt') -Encoding UTF8 |
    Where-Object { $_.Trim() -and -not $_.TrimStart().StartsWith('#') }).Count
if ($domainCount -lt 2000) { throw "iOS domain list unexpectedly small: $domainCount" }
$adguardCount = @(Get-Content -LiteralPath (Join-Path $rules 'adguard.txt') -Encoding UTF8 |
    Where-Object { $_ -match '^\|\|[a-z0-9*._-]+\^$' }).Count
if ($adguardCount -lt 2000) { throw "iOS AdGuard rule list unexpectedly small: $adguardCount" }

$zip = Join-Path $dist "DtouJingYue-iOS-v$Version.zip"
Compress-Archive -Path (Join-Path $staging '*') -DestinationPath $zip -Force

$distProfile = Join-Path $dist 'DtouJingYue-AdGuard-DNS.mobileconfig'
Copy-Item -LiteralPath $profile -Destination $distProfile -Force

$hash = (Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash.ToLowerInvariant()
$sums = Join-Path $dist 'SHA256SUMS-iOS.txt'
@(
    "$hash  $(Split-Path -Leaf $zip)",
    "$((Get-FileHash -LiteralPath $distProfile -Algorithm SHA256).Hash.ToLowerInvariant())  $(Split-Path -Leaf $distProfile)"
) | Set-Content -LiteralPath $sums -Encoding ASCII

Write-Host "iOS package: $zip"
Write-Host "Profile:     $distProfile"
Write-Host "SHA256(zip): $hash"
