# Dtou JingYue Android no-root filter package builder
# Usage: .\android\build-android-nonroot.ps1
param(
    [string]$Version = ''
)

$ErrorActionPreference = 'Stop'
$androidRoot = $PSScriptRoot
$root = Split-Path -Parent $androidRoot
. (Join-Path $root 'scripts\version.ps1')
$canonicalVersion = Assert-DtouVersionConsistency $root
Assert-DtouRequestedVersion $Version $canonicalVersion
$Version = $canonicalVersion
$dist = Join-Path $root 'dist'
New-Item -ItemType Directory -Force -Path $dist | Out-Null

$required = @('README.md', 'NOTICE.md', 'adguard-dtou.txt', 'rethinkdns-domains.txt',
    'domains-extended.txt', 'rethinkdns-domains-full.txt')
foreach ($name in $required) {
    $path = Join-Path $androidRoot $name
    if (-not (Test-Path -LiteralPath $path)) { throw "missing file: $path" }
}

$adguardRules = Get-Content -LiteralPath (Join-Path $androidRoot 'adguard-dtou.txt') -Encoding UTF8
if (-not ($adguardRules | Where-Object { $_ -match '^\|\|ad\.zijieapi\.com\^$' })) {
    throw 'adguard-dtou.txt is missing the base ad domain rule'
}
if (-not ($adguardRules | Where-Object { $_ -match '^\|\|ad\.oceanengine\.com\^$' })) {
    throw 'adguard-dtou.txt is missing the Oceanengine ad rule'
}
$activeAdguard = @($adguardRules | Where-Object {
    $line = $_.Trim()
    $line -and -not $line.StartsWith('!')
})
$badAdguard = @($activeAdguard | Where-Object { $_ -notmatch '^\|\|[a-z0-9*._-]+\^$' })
if ($badAdguard.Count -gt 0) { throw "invalid AdGuard rules: $($badAdguard -join ', ')" }
$duplicateAdguard = $activeAdguard | Group-Object | Where-Object Count -gt 1
if ($duplicateAdguard) { throw "duplicate AdGuard rules: $($duplicateAdguard.Name -join ', ')" }
if ($activeAdguard.Count -lt 2000) { throw "full AdGuard list unexpectedly small: $($activeAdguard.Count)" }

$domains = Get-Content -LiteralPath (Join-Path $androidRoot 'rethinkdns-domains.txt') -Encoding UTF8 |
    Where-Object { $_.Trim() -and -not $_.TrimStart().StartsWith('#') }
if (@($domains).Count -lt 20) { throw 'RethinkDNS domain list is unexpectedly small' }
$badDomains = @($domains | Where-Object {
    $_ -notmatch '^[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?$' -or $_ -notmatch '\.'
})
if ($badDomains.Count -gt 0) { throw "invalid RethinkDNS domains: $($badDomains -join ', ')" }
$duplicates = $domains | Group-Object | Where-Object Count -gt 1
if ($duplicates) { throw "duplicate RethinkDNS domains: $($duplicates.Name -join ', ')" }

$fullDomains = Get-Content -LiteralPath (Join-Path $androidRoot 'rethinkdns-domains-full.txt') -Encoding UTF8 |
    Where-Object { $_.Trim() -and -not $_.TrimStart().StartsWith('#') }
if (@($fullDomains).Count -lt 2000) { throw 'full RethinkDNS domain list is unexpectedly small' }
$duplicateFull = $fullDomains | Group-Object | Where-Object Count -gt 1
if ($duplicateFull) { throw "duplicate full RethinkDNS domains: $($duplicateFull.Name -join ', ')" }

$tempRoot = [System.IO.Path]::GetFullPath([System.IO.Path]::GetTempPath())
$staging = [System.IO.Path]::GetFullPath((Join-Path $tempRoot ('dtou-android-nonroot-' + [guid]::NewGuid().ToString('N'))))
if (-not $staging.StartsWith($tempRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
    throw 'unsafe staging path'
}
New-Item -ItemType Directory -Force -Path $staging | Out-Null

try {
    foreach ($name in $required) {
        Copy-Item -LiteralPath (Join-Path $androidRoot $name) -Destination (Join-Path $staging $name)
    }
    $zip = Join-Path $dist "DtouJingYue-Android-NoRoot-v$Version.zip"
    Compress-Archive -Path (Join-Path $staging '*') -DestinationPath $zip -Force
} finally {
    if ((Test-Path -LiteralPath $staging) -and
        $staging.StartsWith($tempRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
        Remove-Item -LiteralPath $staging -Recurse -Force
    }
}

$hash = (Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash.ToLowerInvariant()
"$hash  $(Split-Path -Leaf $zip)" | Set-Content -LiteralPath (Join-Path $dist 'SHA256SUMS-Android-NoRoot.txt') -Encoding ASCII
Write-Host "Android no-root package: $zip"
Write-Host "SHA256: $hash"
